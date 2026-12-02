package ua.kpi.coursework.irc.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
 * потік читання IRC. Вибір сервера виконується окремим обмеженим за часом
 * запитом, а підтверджені IRC-зміни завжди пишуться в профіль тієї сесії,
 * у якій вони відбулися.
 */
public final class SettingsSaver implements AutoCloseable {
    static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(20);
    public static final Duration DEFAULT_SELECTION_TIMEOUT = Duration.ofSeconds(15);

    private final SettingsStore store;
    private final MessageOutput output;
    private final Duration closeTimeout;
    private final ExecutorService executor;
    private final ExecutorService selector;
    private final AtomicBoolean accepting = new AtomicBoolean(true);
    private final AtomicInteger pending = new AtomicInteger();
    private final Object idleLock = new Object();
    private final Object keyLock = new Object();
    private ProfileKey key;
    private ProfileKey sessionKey;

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
        this.selector = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "irc-profile-selector");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Результат явного вибору IRC-сервера. {@code selectionSaved == false}
     * означає, що профіль завантажено або використано defaults, але вибір не
     * підтверджено сховищем.
     */
    public record Selection(Settings settings, boolean profileFound,
                            boolean selectionSaved, String warning) {
    }

    /**
     * Вибирає сервер і завантажує його профіль. Якщо профіль відсутній,
     * використовуються початкові значення. Помилка або тайм-аут не блокують
     * подальшу роботу, але вибір позначається як незбережений.
     */
    public Selection selectServer(String host, int port, Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        ProfileKey target = new ProfileKey(key().owner(), host, port);

        String idleWarning = awaitIdle(timeout)
                ? null : "Попередні зміни ще не завершили збереження.";

        Future<Selection> request = selector.submit(() -> {
            Optional<Settings> profile = store.load(target);
            String warning = null;
            boolean saved = true;
            try {
                store.rememberServer(target);
            } catch (SettingsStoreException e) {
                saved = false;
                warning = "Не вдалося зберегти вибір сервера: " + e.getMessage();
            }
            Settings settings = profile.orElseGet(
                    () -> Settings.defaults().withServer(host, port));
            return new Selection(settings, profile.isPresent(), saved, warning);
        });

        try {
            Selection result = request.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            synchronized (keyLock) {
                key = target;
                sessionKey = null;
            }
            return new Selection(result.settings(), result.profileFound(),
                    result.selectionSaved(), combine(idleWarning, result.warning()));
        } catch (TimeoutException e) {
            request.cancel(true);
            return fallbackSelection(target, host, port,
                    combine(idleWarning, "Час очікування вибору сервера вичерпано."));
        } catch (ExecutionException e) {
            String reason = e.getCause() == null ? e.getMessage() : e.getCause().getMessage();
            return fallbackSelection(target, host, port,
                    combine(idleWarning, "Не вдалося завантажити профіль сервера: " + reason));
        } catch (InterruptedException e) {
            request.cancel(true);
            Thread.currentThread().interrupt();
            return fallbackSelection(target, host, port,
                    combine(idleWarning, "Очікування вибору сервера перервано."));
        }
    }

    /** Фіксує ключ поточної IRC-сесії для підтверджених сервером змін. */
    public void beginSession() {
        synchronized (keyLock) {
            sessionKey = key;
        }
    }

    /** Завершує сесію: наступні зміни знову належать поточному вибору сервера. */
    public void endSession() {
        synchronized (keyLock) {
            sessionKey = null;
        }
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

    /** @return ключ поточного вибору профілю */
    public ProfileKey key() {
        synchronized (keyLock) {
            return key;
        }
    }

    /** @return ключ підтвердженої IRC-сесії або поточного вибору */
    public ProfileKey activeProfileKey() {
        synchronized (keyLock) {
            return sessionKey != null ? sessionKey : key;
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
     * в межах тайм-ауту й закриває фонові потоки.
     */
    @Override
    public void close() {
        if (!accepting.compareAndSet(true, false)) {
            return;
        }
        executor.shutdown();
        selector.shutdownNow();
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

    private Selection fallbackSelection(ProfileKey target, String host, int port, String warning) {
        synchronized (keyLock) {
            key = target;
            sessionKey = null;
        }
        Settings fallback = Settings.defaults().withServer(host, port);
        return new Selection(fallback, false, false, warning);
    }

    private ProfileKey targetKey(SettingsChange change) {
        synchronized (keyLock) {
            if (change.changesServer()) {
                String host = change.host() != null ? change.host() : key.host();
                int port = change.port() != null ? change.port() : key.port();
                key = key.withServer(host, port);
            }
            return sessionKey != null ? sessionKey : key;
        }
    }

    private static String combine(String first, String second) {
        if (first == null || first.isBlank()) {
            return second;
        }
        if (second == null || second.isBlank()) {
            return first;
        }
        return first + " " + second;
    }
}
