package ua.kpi.coursework.irc.client;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import ua.kpi.coursework.irc.settings.ProfileKey;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStore;
import ua.kpi.coursework.irc.settings.SettingsStoreException;
import ua.kpi.coursework.irc.ui.MessageOutput;

/**
 * Виконує записи профілю в одному фоновому потоці, щоб сховище не блокувало
 * потік читання IRC. Повідомлення про успіх або помилку з'являється лише
 * після відповіді сховища.
 *
 * <p>Активний ключ профілю змінюється одразу після команди {@code /server},
 * тому наступні зміни ніку чи даних користувача потрапляють до профілю вже
 * вибраного IRC-сервера.</p>
 */
public final class SettingsSaver implements AutoCloseable {
    static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(20);

    private final SettingsStore store;
    private final MessageOutput output;
    private final Duration closeTimeout;
    private final ExecutorService executor;
    private final AtomicBoolean accepting = new AtomicBoolean(true);
    private final AtomicInteger pending = new AtomicInteger();
    private final Object idleLock = new Object();
    private final Object keyLock = new Object();
    private ProfileKey key;

    public SettingsSaver(SettingsStore store, ProfileKey key, MessageOutput output) {
        this(store, key, output, DEFAULT_CLOSE_TIMEOUT);
    }

    SettingsSaver(SettingsStore store, ProfileKey key, MessageOutput output, Duration closeTimeout) {
        this.store = Objects.requireNonNull(store, "store");
        this.key = Objects.requireNonNull(key, "key");
        this.output = Objects.requireNonNull(output, "output");
        this.closeTimeout = Objects.requireNonNull(closeTimeout, "closeTimeout");
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "irc-settings-writer");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Ставить зміну в чергу. Повідомлення виводиться після відповіді сховища. */
    public void save(SettingsChange change, String successMessage) {
        save(change, successMessage, null);
    }

    /**
     * Ставить зміну в чергу. Після успішного запису {@code onSaved} отримує
     * актуальний профіль (наприклад, щоб застосувати нік нового сервера).
     */
    public void save(SettingsChange change, String successMessage,
                     Consumer<Settings> onSaved) {
        Objects.requireNonNull(change, "change");
        Objects.requireNonNull(successMessage, "successMessage");
        if (!accepting.get()) {
            output.writeLine("Зміни не збережено: застосунок завершується.");
            return;
        }

        ProfileKey target = targetKey(change);
        pending.incrementAndGet();
        try {
            executor.execute(() -> {
                try {
                    Settings updated = store.update(target, change);
                    if (onSaved != null) {
                        onSaved.accept(updated);
                    }
                    output.writeLine(successMessage);
                } catch (SettingsStoreException | RuntimeException e) {
                    output.writeLine("Не вдалося зберегти налаштування: " + e.getMessage());
                } finally {
                    if (pending.decrementAndGet() == 0) {
                        synchronized (idleLock) {
                            idleLock.notifyAll();
                        }
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            pending.decrementAndGet();
            output.writeLine("Зміни не збережено: застосунок завершується.");
        }
    }

    /** @return ключ профілю, до якого належать наступні зміни */
    public ProfileKey key() {
        synchronized (keyLock) {
            return key;
        }
    }

    /** Чекає, доки всі поставлені в чергу зміни завершаться. */
    public boolean awaitIdle(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (idleLock) {
            while (pending.get() > 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return false;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(idleLock, remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Припиняє приймати нові зміни, дає вже поставленим записам завершитися
     * в межах тайм-ауту й закриває фоновий потік.
     */
    @Override
    public void close() {
        if (!accepting.compareAndSet(true, false)) {
            return;
        }
        executor.shutdown();
        boolean interrupted = false;
        try {
            if (!executor.awaitTermination(closeTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            interrupted = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private ProfileKey targetKey(SettingsChange change) {
        synchronized (keyLock) {
            if (change.changesServer()) {
                String host = change.host() != null ? change.host() : key.host();
                int port = change.port() != null ? change.port() : key.port();
                key = key.withServer(host, port);
            }
            return key;
        }
    }
}
