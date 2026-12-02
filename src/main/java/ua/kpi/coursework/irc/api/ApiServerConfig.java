package ua.kpi.coursework.irc.api;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Map;
import java.util.Objects;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import ua.kpi.coursework.irc.settings.DatabaseConfig;

/**
 * Параметри сервісу API. Якщо задано сховище ключів, сервер працює через
 * HTTPS; інакше — через HTTP (придатний для локальних тестів і роботи за
 * reverse proxy, який завершує TLS).
 */
public record ApiServerConfig(String host, int port, DatabaseConfig database,
                              Path keyStore, String keyStorePassword, String keyStoreType) {

    public ApiServerConfig {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(database, "database");
        if (host.isBlank()) {
            throw new IllegalArgumentException("Хост API не може бути порожнім");
        }
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("Порт API має бути від 0 до 65535");
        }
        if (keyStore == null && !isLoopback(host)) {
            throw new IllegalArgumentException(
                    "Без HTTPS API можна прив'язати лише до localhost");
        }
        if (keyStore != null) {
            Objects.requireNonNull(keyStorePassword, "keyStorePassword");
            if (keyStoreType == null || keyStoreType.isBlank()) {
                keyStoreType = "PKCS12";
            }
        }
    }

    public boolean usesHttps() {
        return keyStore != null;
    }

    public static ApiServerConfig fromEnvironment(Map<String, String> env) {
        String host = env.getOrDefault("IRC_API_HOST", "127.0.0.1");
        int port = parsePort(env.getOrDefault("IRC_API_PORT", "8080"));
        DatabaseConfig database = new DatabaseConfig(
                env.getOrDefault("IRC_DB_URL", "jdbc:postgresql://localhost:5432/irc"),
                env.getOrDefault("IRC_DB_USER", "postgres"),
                env.get("IRC_DB_PASSWORD"));
        String keyStore = env.get("IRC_API_KEYSTORE");
        return new ApiServerConfig(
                host,
                port,
                database,
                keyStore == null || keyStore.isBlank() ? null : Path.of(keyStore),
                env.get("IRC_API_KEYSTORE_PASSWORD"),
                env.getOrDefault("IRC_API_KEYSTORE_TYPE", "PKCS12"));
    }

    SSLContext createSslContext() throws GeneralSecurityException, IOException {
        if (!usesHttps()) {
            return null;
        }
        KeyStore store = KeyStore.getInstance(keyStoreType);
        try (InputStream input = Files.newInputStream(keyStore)) {
            store.load(input, keyStorePassword.toCharArray());
        }
        KeyManagerFactory managerFactory =
                KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managerFactory.init(store, keyStorePassword.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(managerFactory.getKeyManagers(), null, null);
        return context;
    }

    private static boolean isLoopback(String host) {
        return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "[::1]".equals(host);
    }

    private static int parsePort(String raw) {
        try {
            int port = Integer.parseInt(raw);
            if (port < 0 || port > 65535) {
                throw new NumberFormatException();
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("IRC_API_PORT: очікується 0..65535, отримано \"" + raw + "\"");
        }
    }
}
