package ua.kpi.coursework.irc.settings;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * Зберігає профілі в PostgreSQL. Унікальний ключ профілю — власник, адреса
 * IRC-сервера й порт. Завдяки цьому один власник має окремі налаштування для
 * кожного IRC-сервера, а різні власники не бачать профілів одне одного.
 */
public final class PostgresSettingsStore implements SettingsStore {

    private static final String UPSERT_PROFILE = """
            INSERT INTO irc_profiles (owner_id, host, port, nickname, username, realname)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (owner_id, host, port) DO UPDATE SET
                nickname = EXCLUDED.nickname,
                username = EXCLUDED.username,
                realname = EXCLUDED.realname,
                updated_at = now()
            """;

    private static final String INSERT_IF_ABSENT = """
            INSERT INTO irc_profiles (owner_id, host, port, nickname, username, realname)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (owner_id, host, port) DO NOTHING
            """;

    private static final String SELECT_ONE = """
            SELECT host, port, nickname, username, realname
            FROM irc_profiles
            WHERE owner_id = ? AND host = ? AND port = ?
            """;

    private static final String SELECT_ONE_FOR_UPDATE = SELECT_ONE + " FOR UPDATE";

    private static final String SELECT_LAST_KEY = """
            SELECT last_host, last_port FROM irc_owner_state WHERE owner_id = ?
            """;

    private static final String SELECT_MOST_RECENT = """
            SELECT host, port, nickname, username, realname
            FROM irc_profiles
            WHERE owner_id = ?
            ORDER BY updated_at DESC, host, port
            LIMIT 1
            """;

    private static final String UPSERT_OWNER_STATE = """
            INSERT INTO irc_owner_state (owner_id, last_host, last_port)
            VALUES (?, ?, ?)
            ON CONFLICT (owner_id) DO UPDATE SET
                last_host = EXCLUDED.last_host,
                last_port = EXCLUDED.last_port,
                updated_at = now()
            """;

    private final DatabaseConfig config;

    private PostgresSettingsStore(DatabaseConfig config) {
        this.config = config;
    }

    /** Перевіряє з'єднання і створює потрібні таблиці, якщо їх ще немає. */
    public static PostgresSettingsStore open(DatabaseConfig config) throws SettingsStoreException {
        Objects.requireNonNull(config, "config");
        PostgresSettingsStore store = new PostgresSettingsStore(config);
        try (Connection connection = store.connect()) {
            PostgresSchema.initialize(connection);
            return store;
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося підготувати БД '" + config + "': " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<Settings> load(ProfileKey key) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(SELECT_ONE)) {
            bindKey(statement, 1, key);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(readSettings(rows, key));
            }
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося прочитати профіль " + key + ": " + e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new SettingsStoreException(
                    "У БД некоректні налаштування профілю " + key + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<ProfileKey> lastSelectedKey(String owner) throws SettingsStoreException {
        requireOwner(owner);
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(SELECT_LAST_KEY)) {
            statement.setString(1, owner);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ProfileKey(
                        owner, rows.getString("last_host"), rows.getInt("last_port")));
            }
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося прочитати вибраний сервер власника '" + owner + "': "
                            + e.getMessage(), e);
        }
    }

    @Override
    public void rememberServer(ProfileKey key) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(UPSERT_OWNER_STATE)) {
            statement.setString(1, key.owner());
            statement.setString(2, key.host());
            statement.setInt(3, key.port());
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося запам'ятати сервер " + key + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<Settings> loadLastSelected(String owner) throws SettingsStoreException {
        requireOwner(owner);
        try (Connection connection = connect()) {
            Optional<ProfileKey> selectedKey = lastSelectedKey(connection, owner);
            if (selectedKey.isPresent()) {
                try (PreparedStatement statement = connection.prepareStatement(SELECT_ONE)) {
                    bindKey(statement, 1, selectedKey.get());
                    try (ResultSet rows = statement.executeQuery()) {
                        return rows.next()
                                ? Optional.of(readSettings(rows, selectedKey.get()))
                                : Optional.empty();
                    }
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(SELECT_MOST_RECENT)) {
                statement.setString(1, owner);
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(readSettings(rows, new ProfileKey(
                            owner, rows.getString("host"), rows.getInt("port"))));
                }
            }
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося прочитати останній профіль власника '" + owner + "': "
                            + e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new SettingsStoreException(
                    "У БД некоректні налаштування власника '" + owner + "': " + e.getMessage(), e);
        }
    }

    @Override
    public Settings save(ProfileKey key, Settings settings) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(settings, "settings");
        requireSameKey(key, settings);
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try {
                upsertProfile(connection, key, settings);
                connection.commit();
                return settings;
            } catch (SQLException | RuntimeException e) {
                rollback(connection, e);
                throw e;
            }
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося зберегти профіль " + key + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Settings update(ProfileKey key, SettingsChange change) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(change, "change");
        requireChangeMatchesKey(key, change);

        Settings seed = new Settings(
                key.host(),
                key.port(),
                change.nickname() != null ? change.nickname() : Settings.DEFAULT_NICKNAME,
                change.username() != null ? change.username() : Settings.DEFAULT_USERNAME,
                change.realname() != null ? change.realname() : Settings.DEFAULT_REALNAME);

        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement insert = connection.prepareStatement(INSERT_IF_ABSENT)) {
                    bindKey(insert, 1, key);
                    insert.setString(4, seed.nickname());
                    insert.setString(5, seed.username());
                    insert.setString(6, seed.realname());
                    insert.executeUpdate();
                }

                Settings current;
                try (PreparedStatement select = connection.prepareStatement(SELECT_ONE_FOR_UPDATE)) {
                    bindKey(select, 1, key);
                    try (ResultSet rows = select.executeQuery()) {
                        if (!rows.next()) {
                            throw new SQLException("Профіль не знайдено після створення");
                        }
                        current = readSettings(rows, key);
                    }
                }

                Settings updated = new Settings(
                        key.host(),
                        key.port(),
                        change.nickname() != null ? change.nickname() : current.nickname(),
                        change.username() != null ? change.username() : current.username(),
                        change.realname() != null ? change.realname() : current.realname());

                updateChangedFields(connection, key, change);
                connection.commit();
                return updated;
            } catch (SQLException | RuntimeException e) {
                rollback(connection, e);
                throw e;
            }
        } catch (SQLException e) {
            throw new SettingsStoreException(
                    "Не вдалося оновити профіль " + key + ": " + e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new SettingsStoreException(
                    "У БД некоректні налаштування профілю " + key + ": " + e.getMessage(), e);
        }
    }

    private Optional<ProfileKey> lastSelectedKey(Connection connection, String owner)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_LAST_KEY)) {
            statement.setString(1, owner);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ProfileKey(
                        owner, rows.getString("last_host"), rows.getInt("last_port")));
            }
        }
    }

    private void upsertProfile(Connection connection, ProfileKey key, Settings settings)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(UPSERT_PROFILE)) {
            bindKey(statement, 1, key);
            statement.setString(4, settings.nickname());
            statement.setString(5, settings.username());
            statement.setString(6, settings.realname());
            statement.executeUpdate();
        }
    }

    private void updateChangedFields(Connection connection, ProfileKey key, SettingsChange change)
            throws SQLException {
        if (!change.changesNickname() && !change.changesUser()) {
            return;
        }
        StringBuilder sql = new StringBuilder("UPDATE irc_profiles SET updated_at = now()");
        if (change.nickname() != null) {
            sql.append(", nickname = ?");
        }
        if (change.username() != null) {
            sql.append(", username = ?");
        }
        if (change.realname() != null) {
            sql.append(", realname = ?");
        }
        sql.append(" WHERE owner_id = ? AND host = ? AND port = ?");

        try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            int index = 1;
            if (change.nickname() != null) {
                statement.setString(index++, change.nickname());
            }
            if (change.username() != null) {
                statement.setString(index++, change.username());
            }
            if (change.realname() != null) {
                statement.setString(index++, change.realname());
            }
            bindKey(statement, index, key);
            statement.executeUpdate();
        }
    }

    private static Settings readSettings(ResultSet rows, ProfileKey key) throws SQLException {
        return new Settings(
                key.host(),
                key.port(),
                rows.getString("nickname"),
                rows.getString("username"),
                rows.getString("realname"));
    }

    private static void bindKey(PreparedStatement statement, int index, ProfileKey key)
            throws SQLException {
        statement.setString(index, key.owner());
        statement.setString(index + 1, key.host());
        statement.setInt(index + 2, key.port());
    }

    private static void requireOwner(String owner) {
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("Власник профілю не може бути порожнім");
        }
    }

    private static void requireSameKey(ProfileKey key, Settings settings) {
        if (!key.host().equals(settings.host()) || key.port() != settings.port()) {
            throw new IllegalArgumentException(
                    "Адреса й порт у налаштуваннях мають збігатися з ключем профілю");
        }
    }

    private static void requireChangeMatchesKey(ProfileKey key, SettingsChange change) {
        if ((change.host() != null && !change.host().equals(key.host()))
                || (change.port() != null && change.port() != key.port())) {
            throw new IllegalArgumentException(
                    "Зміна сервера має виконуватися для профілю нового сервера");
        }
    }

    private static void rollback(Connection connection, Exception cause) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            cause.addSuppressed(rollbackException);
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
