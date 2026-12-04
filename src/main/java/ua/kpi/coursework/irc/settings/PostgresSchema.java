package ua.kpi.coursework.irc.settings;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Ідемпотентне створення схеми й версійована міграція старих профілів. */
final class PostgresSchema {
    private static final int BASELINE_VERSION = 1;

    private static final String CREATE_PROFILES = """
            CREATE TABLE IF NOT EXISTS irc_profiles (
                owner_id   TEXT NOT NULL,
                host       TEXT NOT NULL,
                port       INTEGER NOT NULL CHECK (port BETWEEN 1 AND 65535),
                nickname   TEXT NOT NULL,
                username   TEXT NOT NULL,
                realname   TEXT NOT NULL,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                PRIMARY KEY (owner_id, host, port)
            )
            """;

    private static final String CREATE_OWNER_STATE = """
            CREATE TABLE IF NOT EXISTS irc_owner_state (
                owner_id   TEXT PRIMARY KEY,
                last_host  TEXT NOT NULL,
                last_port  INTEGER NOT NULL CHECK (last_port BETWEEN 1 AND 65535),
                updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """;

    private static final String CREATE_INSTALLATIONS = """
            CREATE TABLE IF NOT EXISTS irc_installations (
                owner_id     TEXT PRIMARY KEY,
                token_hash   TEXT NOT NULL UNIQUE,
                created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
                last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """;

    private static final String CREATE_MIGRATIONS = """
            CREATE TABLE IF NOT EXISTS irc_schema_migrations (
                version    INTEGER PRIMARY KEY,
                applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """;

    private static final String CREATE_MIGRATION_AUDIT = """
            CREATE TABLE IF NOT EXISTS irc_migration_audit (
                id         BIGSERIAL PRIMARY KEY,
                version    INTEGER NOT NULL,
                code       TEXT NOT NULL,
                detail     TEXT NOT NULL,
                created_at TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """;

    /** Переносить іменовані профілі, а не зводить їх до одного власника default. */
    private static final String MIGRATE_NAMED_SETTINGS = """
            INSERT INTO irc_profiles (owner_id, host, port, nickname, username, realname, updated_at)
            SELECT profile, host, port, nickname, username, realname, updated_at
            FROM settings
            WHERE profile IS NOT NULL AND btrim(profile) <> ''
            ON CONFLICT (owner_id, host, port) DO NOTHING
            """;

    /** Попередня версія могла скопіювати кілька профілів під owner_id = 'default'. */
    private static final String RECORD_DEFAULT_DUPLICATES = """
            INSERT INTO irc_migration_audit (version, code, detail)
            SELECT 1, 'default_duplicate',
                   'owner=default host=' || p.host || ' port=' || p.port
                           || ' source_profile=' || s.profile
            FROM irc_profiles p
            JOIN settings s
              ON s.host = p.host AND s.port = p.port
             AND s.nickname = p.nickname AND s.username = p.username
             AND s.realname = p.realname
            WHERE p.owner_id = 'default' AND s.profile <> 'default'
            """;

    private PostgresSchema() {
    }

    static void initialize(Connection connection) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        if (autoCommit) {
            connection.setAutoCommit(false);
        }
        try (Statement statement = connection.createStatement()) {
            // Серіалізує одночасний запуск API та локального клієнта на спільній БД.
            statement.execute("SELECT pg_advisory_xact_lock(731447201)");
            statement.execute(CREATE_INSTALLATIONS);
            statement.execute(CREATE_PROFILES);
            statement.execute(CREATE_OWNER_STATE);
            statement.execute(CREATE_MIGRATIONS);
            statement.execute(CREATE_MIGRATION_AUDIT);
            statement.execute("CREATE INDEX IF NOT EXISTS irc_profiles_owner_updated_idx "
                    + "ON irc_profiles (owner_id, updated_at DESC)");

            if (!migrationApplied(connection, BASELINE_VERSION)
                    && oldSettingsTableExists(connection)) {
                statement.execute(MIGRATE_NAMED_SETTINGS);
                int duplicates = statement.executeUpdate(RECORD_DEFAULT_DUPLICATES);
                if (duplicates > 0) {
                    System.err.println("Міграція: знайдено " + duplicates
                            + " запис(ів) default, які відповідають старим іменованим профілям. "
                            + "Їх не видалено; деталі в irc_migration_audit.");
                }
            }
            statement.execute("INSERT INTO irc_schema_migrations (version) VALUES ("
                    + BASELINE_VERSION + ") ON CONFLICT (version) DO NOTHING");
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            rollback(connection, e);
            throw e;
        } finally {
            if (autoCommit) {
                connection.setAutoCommit(true);
            }
        }
    }

    private static boolean migrationApplied(Connection connection, int version)
            throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT 1 FROM irc_schema_migrations WHERE version = " + version)) {
            return rows.next();
        }
    }

    private static boolean oldSettingsTableExists(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT to_regclass('public.settings') IS NOT NULL")) {
            rows.next();
            return rows.getBoolean(1);
        }
    }

    private static void rollback(Connection connection, Exception cause) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            cause.addSuppressed(rollbackException);
        }
    }
}
