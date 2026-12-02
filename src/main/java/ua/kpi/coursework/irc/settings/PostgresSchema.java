package ua.kpi.coursework.irc.settings;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** Ідемпотентне створення схеми, спільне для локального JDBC-сховища й сервісу API. */
final class PostgresSchema {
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

    private static final String MIGRATE_OLD_SETTINGS = """
            INSERT INTO irc_profiles (owner_id, host, port, nickname, username, realname, updated_at)
            SELECT 'default', host, port, nickname, username, realname, updated_at
            FROM settings
            ON CONFLICT (owner_id, host, port) DO NOTHING
            """;

    private PostgresSchema() {
    }

    static void initialize(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(CREATE_INSTALLATIONS);
            statement.execute(CREATE_PROFILES);
            statement.execute(CREATE_OWNER_STATE);
            statement.execute("CREATE INDEX IF NOT EXISTS irc_profiles_owner_updated_idx "
                    + "ON irc_profiles (owner_id, updated_at DESC)");
            if (oldSettingsTableExists(connection)) {
                statement.execute(MIGRATE_OLD_SETTINGS);
            }
        }
    }

    private static boolean oldSettingsTableExists(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT to_regclass('public.settings') IS NOT NULL")) {
            rows.next();
            return rows.getBoolean(1);
        }
    }
}
