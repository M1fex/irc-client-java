package ua.kpi.coursework.irc.remote;

import java.io.IOException;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Міжпроцесна блокировка першої реєстрації інсталяції. Захищає від ситуації,
 * коли два запуски клієнта одночасно не знаходять токен і створюють двох
 * різних власників.
 */
final class InstallationLock implements AutoCloseable {
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);
    private static final ConcurrentHashMap<Path, ReentrantLock> JVM_LOCKS =
            new ConcurrentHashMap<>();

    private final ReentrantLock jvmLock;
    private final FileChannel channel;
    private final FileLock fileLock;

    private InstallationLock(ReentrantLock jvmLock, FileChannel channel, FileLock fileLock) {
        this.jvmLock = jvmLock;
        this.channel = channel;
        this.fileLock = fileLock;
    }

    static InstallationLock acquire(URI apiBase) throws IOException {
        Path directory = Path.of(System.getProperty("user.home"), ".irc-client", "locks");
        Files.createDirectories(directory);
        Path path = directory.resolve(DefaultTokenStore.namespace(apiBase) + ".lock");
        ReentrantLock jvmLock = JVM_LOCKS.computeIfAbsent(path, ignored -> new ReentrantLock());
        try {
            if (!jvmLock.tryLock(DEFAULT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IOException("Не вдалося дочекатися блокування реєстрації");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Очікування блокування реєстрації перервано", e);
        }

        FileChannel channel = null;
        try {
            channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            long deadline = System.nanoTime() + DEFAULT_TIMEOUT.toNanos();
            while (true) {
                FileLock lock = channel.tryLock();
                if (lock != null) {
                    return new InstallationLock(jvmLock, channel, lock);
                }
                if (System.nanoTime() >= deadline) {
                    throw new IOException("Інший процес утримує блокування реєстрації");
                }
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            closeQuietly(channel);
            jvmLock.unlock();
            throw new IOException("Очікування міжпроцесного блокування перервано", e);
        } catch (IOException | RuntimeException e) {
            closeQuietly(channel);
            jvmLock.unlock();
            throw e;
        }
    }

    @Override
    public void close() throws IOException {
        try {
            if (fileLock.isValid()) {
                fileLock.release();
            }
        } finally {
            try {
                channel.close();
            } finally {
                jvmLock.unlock();
            }
        }
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException ignored) {
            // Основна помилка вже готується до викидання.
        }
    }
}
