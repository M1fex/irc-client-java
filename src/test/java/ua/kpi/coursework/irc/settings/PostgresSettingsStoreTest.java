package ua.kpi.coursework.irc.settings;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PostgresSettingsStoreTest {

    private static PostgreSQLContainer<?> postgres;
    private static String jdbcUrl;
    private static String user;
    private static String password;

    @BeforeAll
    static void prepareDatabase() {
        String externalUrl = System.getenv("TEST_DB_URL");
        if (externalUrl != null && !externalUrl.isBlank()) {
            jdbcUrl = externalUrl;
            user = System.getenv().getOrDefault("TEST_DB_USER", "postgres");
            password = System.getenv("TEST_DB_PASSWORD");
            return;
        }
        boolean dockerAvailable = DockerClientFactory.instance().isDockerAvailable();
        boolean required = Boolean.parseBoolean(
                System.getenv().getOrDefault("REQUIRE_DB_TESTS", "false"));
        if (required) {
            assertTrue(dockerAvailable, "REQUIRE_DB_TESTS=true, але Docker недоступний");
        }
        assumeTrue(dockerAvailable, "Docker недоступний — інтеграційні тести PostgreSQL пропущено");
        postgres = new PostgreSQLContainer<>("postgres:17-alpine");
        postgres.start();
        jdbcUrl = postgres.getJdbcUrl();
        user = postgres.getUsername();
        password = postgres.getPassword();
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    private static PostgresSettingsStore store(String profile) throws SettingsStoreException {
        return PostgresSettingsStore.open(new DatabaseConfig(jdbcUrl, user, password, profile));
    }

    @Test
    void saveThenLoadRoundTripsAllFields() throws Exception {
        PostgresSettingsStore store = store("alice");
        Settings settings = new Settings("irc.example.org", 7000, "alice", "alice", "Alice KPI");

        store.save(settings);

        assertEquals(Optional.of(settings), store.load());
    }

    @Test
    void loadReturnsEmptyForUnknownProfile() throws Exception {
        assertEquals(Optional.empty(), store("nobody").load());
    }

    @Test
    void secondSaveOverwritesInsteadOfDuplicating() throws Exception {
        PostgresSettingsStore store = store("bob");
        store.save(new Settings("a.example.org", 6667, "bob", "bob", "Bob"));
        store.save(new Settings("b.example.org", 6697, "bob2", "bob", "Bob Two"));

        assertEquals(Optional.of(new Settings("b.example.org", 6697, "bob2", "bob", "Bob Two")),
                store.load());
        assertEquals(1, countRows("bob"));
    }

    @Test
    void updateChangesOnlyProvidedFields() throws Exception {
        PostgresSettingsStore store = store("frank");
        store.save(new Settings("a.example.org", 6667, "frank", "frank_u", "Frank"));

        Settings updated = store.update(SettingsChange.nickname("frank2"));

        assertEquals(new Settings("a.example.org", 6667, "frank2", "frank_u", "Frank"), updated);
        assertEquals(Optional.of(updated), store.load());
        assertEquals(1, countRows("frank"));
    }

    @Test
    void updateCreatesMissingProfileFromDefaults() throws Exception {
        PostgresSettingsStore store = store("gina");

        Settings updated = store.update(SettingsChange.server("other.example.org", 7000));

        Settings expected = new Settings("other.example.org", 7000,
                Settings.DEFAULT_NICKNAME, Settings.DEFAULT_USERNAME, Settings.DEFAULT_REALNAME);
        assertEquals(expected, updated);
        assertEquals(Optional.of(expected), store.load());
    }

    @Test
    void updateUserFieldsKeepsServerAndNickname() throws Exception {
        PostgresSettingsStore store = store("henry");
        store.save(new Settings("a.example.org", 6667, "henry", "henry_u", "Henry"));

        store.update(SettingsChange.user("henry_new", "Henry New"));

        assertEquals(Optional.of(new Settings("a.example.org", 6667, "henry",
                "henry_new", "Henry New")), store.load());
    }

    @Test
    void profilesAreIsolated() throws Exception {
        store("carol").save(new Settings("a.example.org", 6667, "carol", "carol", "Carol"));
        store("dave").save(new Settings("b.example.org", 6697, "dave", "dave", "Dave"));

        assertEquals("carol", store("carol").load().orElseThrow().nickname());
        assertEquals("dave", store("dave").load().orElseThrow().nickname());
    }

    @Test
    void openFailsWithStoreExceptionWhenServerIsUnreachable() {
        DatabaseConfig unreachable = new DatabaseConfig(
                "jdbc:postgresql://127.0.0.1:1/irc", "postgres", "postgres", "alice");

        assertThrows(SettingsStoreException.class, () -> PostgresSettingsStore.open(unreachable));
    }

    @Test
    void loadReportsCorruptedRowAsStoreException() throws Exception {
        insertRawRow("eve");

        assertThrows(SettingsStoreException.class, () -> store("eve").load());
    }

    private static int countRows(String profile) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT count(*) FROM settings WHERE profile = ?")) {
            statement.setString(1, profile);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private static void insertRawRow(String profile) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO settings (profile, host, port, nickname, username, realname) "
                             + "VALUES (?, ' ', 6667, 'eve', 'eve', 'Eve') "
                             + "ON CONFLICT (profile) DO NOTHING")) {
            statement.setString(1, profile);
            statement.executeUpdate();
        }
    }
}
