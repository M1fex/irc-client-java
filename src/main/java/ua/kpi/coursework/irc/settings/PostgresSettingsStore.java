package ua.kpi.coursework.irc.settings;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/** Зберігає налаштування одного профілю в таблиці {@code settings} PostgreSQL. */
public final class PostgresSettingsStore implements SettingsStore {

    private static final String CREATE_TABLE = """
            CREATE TABLE IF NOT EXISTS settings (
                profile    TEXT PRIMARY KEY,
                host       TEXT NOT NULL,
                port       INTEGER NOT NULL CHECK (port BETWEEN 1 AND 65535),
                nickname   TEXT NOT NULL,
                username   TEXT NOT NULL,
                realname   TEXT NOT NULL,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """;

    private static final String UPSERT = """
            INSERT INTO settings (profile, host, port, nickname, username, realname)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (profile) DO UPDATE SET
                host = EXCLUDED.host,
                port = EXCLUDED.port,
                nickname = EXCLUDED.nickname,
                username = EXCLUDED.username,
                realname = EXCLUDED.realname,
                updated_at = now()
            """;

    private static final String SELECT_ONE = """
            SELECT host, port, nickname, username, realname
            FROM settings
            WHERE profile = ?
            """;

    private final DatabaseConfig config;

    private PostgresSettingsStore(DatabaseConfig config) {
        this.config = config;
    }

    /** Перевіряє з'єднання і створює таблицю, якщо її ще немає. */
    public static PostgresSettingsStore open(DatabaseConfig config) throws SettingsStoreException {
        Objects.requireNonNull(config, "config");
        PostgresSettingsStore store = new PostgresSettingsStore(config);
        try (Connection connection = store.connect();
             Statement statement = connection.createStatement()) {
            statement.execute(CREATE_TABLE);
            return store;
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося підготувати БД '" + config + "': " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<Settings> load() throws SettingsStoreException {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(SELECT_ONE)) {
            statement.setString(1, config.profile());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(new Settings(
                        rows.getString("host"),
                        rows.getInt("port"),
                        rows.getString("nickname"),
                        rows.getString("username"),
                        rows.getString("realname")));
            }
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося прочитати профіль '" + config.profile() + "': " + e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new SettingsStoreException(
                    "У БД некоректні налаштування профілю '" + config.profile() + "': " + e.getMessage(), e);
        }
    }

    @Override
    public void save(Settings settings) throws SettingsStoreException {
        Objects.requireNonNull(settings, "settings");
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(UPSERT)) {
            statement.setString(1, config.profile());
            statement.setString(2, settings.host());
            statement.setInt(3, settings.port());
            statement.setString(4, settings.nickname());
            statement.setString(5, settings.username());
            statement.setString(6, settings.realname());
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося зберегти профіль '" + config.profile() + "': " + e.getMessage(), e);
        }
    }

    private Connection connect() throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", config.user());
        if (config.password() != null) {
            properties.setProperty("password", config.password());
        }
        properties.setProperty("connectTimeout", "5");
        properties.setProperty("socketTimeout", "15");
        properties.setProperty("ApplicationName", "irc-client");
        return DriverManager.getConnection(config.url(), properties);
    }
}
