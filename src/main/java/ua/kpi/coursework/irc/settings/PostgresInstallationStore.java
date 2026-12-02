package ua.kpi.coursework.irc.settings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

/**
 * Реєструє інсталяції Windows-клієнта й перевіряє токени доступу до API.
 * У БД зберігається лише SHA-256 хеш токена, а не сам токен.
 */
public final class PostgresInstallationStore {

    public record Installation(String ownerId, String token) {
    }

    private static final String INSERT_INSTALLATION = """
            INSERT INTO irc_installations (owner_id, token_hash)
            VALUES (?, ?)
            """;

    private static final String SELECT_OWNER = """
            SELECT owner_id FROM irc_installations WHERE token_hash = ?
            """;

    private static final String TOUCH_INSTALLATION = """
            UPDATE irc_installations SET last_seen_at = now() WHERE owner_id = ?
            """;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final DatabaseConfig config;

    private PostgresInstallationStore(DatabaseConfig config) {
        this.config = config;
    }

    public static PostgresInstallationStore open(DatabaseConfig config)
            throws SettingsStoreException {
        Objects.requireNonNull(config, "config");
        PostgresInstallationStore store = new PostgresInstallationStore(config);
        try (Connection connection = store.connect()) {
            PostgresSchema.initialize(connection);
            return store;
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося підготувати БД для інсталяцій: " + e.getMessage(), e);
        }
    }

    /** Створює нового власника й повертає одноразово показаний токен. */
    public Installation register() throws SettingsStoreException {
        for (int attempt = 0; attempt < 3; attempt++) {
            String ownerId = UUID.randomUUID().toString();
            String token = generateToken();
            try (Connection connection = connect();
                 PreparedStatement statement = connection.prepareStatement(INSERT_INSTALLATION)) {
                statement.setString(1, ownerId);
                statement.setString(2, hash(token));
                statement.executeUpdate();
                return new Installation(ownerId, token);
            } catch (SQLException e) {
                if (isUniqueViolation(e) && attempt < 2) {
                    continue;
                }
                throw new SettingsStoreException(
                        "Не вдалося зареєструвати інсталяцію: " + e.getMessage(), e);
            }
        }
        throw new SettingsStoreException("Не вдалося згенерувати унікальний токен інсталяції");
    }

    /** @return ідентифікатор власника для чинного токена або empty, якщо токен невідомий */
    public Optional<String> authenticate(String token) throws SettingsStoreException {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try (Connection connection = connect()) {
            String ownerId;
            try (PreparedStatement statement = connection.prepareStatement(SELECT_OWNER)) {
                statement.setString(1, hash(token));
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    ownerId = rows.getString(1);
                }
            }
            touch(connection, ownerId);
            return Optional.of(ownerId);
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося перевірити токен інсталяції: " + e.getMessage(), e);
        }
    }

    static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступний", e);
        }
    }

    private static String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "irc_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void touch(Connection connection, String ownerId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(TOUCH_INSTALLATION)) {
            statement.setString(1, ownerId);
            statement.executeUpdate();
        }
    }

    private static boolean isUniqueViolation(SQLException error) {
        return "23505".equals(error.getSQLState());
    }

    private Connection connect() throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", config.user());
        if (config.password() != null) {
            properties.setProperty("password", config.password());
        }
        properties.setProperty("connectTimeout", "5");
        properties.setProperty("socketTimeout", "15");
        properties.setProperty("ApplicationName", "irc-settings-api");
        return DriverManager.getConnection(config.url(), properties);
    }
}
