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
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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

    private static PostgresSettingsStore store() throws SettingsStoreException {
        return PostgresSettingsStore.open(new DatabaseConfig(jdbcUrl, user, password));
    }

    private static ProfileKey key(String owner, String host, int port) {
        return new ProfileKey(owner, host, port);
    }

    @Test
    void saveThenLoadRoundTripsAllFields() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey key = key("alice", "irc.example.org", 7000);
        Settings settings = new Settings("irc.example.org", 7000, "alice", "alice", "Alice KPI");

        assertEquals(settings, store.save(key, settings));
        assertEquals(Optional.of(settings), store.load(key));
    }

    @Test
    void loadReturnsEmptyForUnknownProfile() throws Exception {
        assertEquals(Optional.empty(), store().load(key("nobody", "irc.example.org", 6667)));
    }

    @Test
    void saveOverwritesOnlySameServerProfile() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey keyA = key("bob", "a.example.org", 6667);
        ProfileKey keyB = key("bob", "b.example.org", 6697);
        store.save(keyA, new Settings("a.example.org", 6667, "bob", "bob", "Bob"));
        store.save(keyB, new Settings("b.example.org", 6697, "bob2", "bob", "Bob Two"));

        assertEquals(Optional.of(new Settings("a.example.org", 6667, "bob", "bob", "Bob")),
                store.load(keyA));
        assertEquals(Optional.of(new Settings("b.example.org", 6697, "bob2", "bob", "Bob Two")),
                store.load(keyB));
        assertEquals(1, countRows("bob", "a.example.org", 6667));
        assertEquals(1, countRows("bob", "b.example.org", 6697));
    }

    @Test
    void updateChangesOnlyProvidedFields() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey key = key("frank", "a.example.org", 6667);
        store.save(key, new Settings("a.example.org", 6667, "frank", "frank_u", "Frank"));

        Settings updated = store.update(key, SettingsChange.nickname("frank2"));

        assertEquals(new Settings("a.example.org", 6667, "frank2", "frank_u", "Frank"), updated);
        assertEquals(Optional.of(updated), store.load(key));
    }

    @Test
    void updateCreatesMissingProfileFromDefaults() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey key = key("gina", "other.example.org", 7000);

        Settings updated = store.update(key, SettingsChange.server("other.example.org", 7000));

        Settings expected = new Settings("other.example.org", 7000,
                Settings.DEFAULT_NICKNAME, Settings.DEFAULT_USERNAME, Settings.DEFAULT_REALNAME);
        assertEquals(expected, updated);
        assertEquals(Optional.of(expected), store.load(key));
    }

    @Test
    void updateUserFieldsKeepsServerAndNickname() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey key = key("henry", "a.example.org", 6667);
        store.save(key, new Settings("a.example.org", 6667, "henry", "henry_u", "Henry"));

        store.update(key, SettingsChange.user("henry_new", "Henry New"));

        assertEquals(Optional.of(new Settings("a.example.org", 6667, "henry",
                "henry_new", "Henry New")), store.load(key));
    }

    @Test
    void profilesAreIsolatedByOwnerAndServer() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey aliceA = key("alice", "a.example.org", 6667);
        ProfileKey aliceB = key("alice", "b.example.org", 6697);
        ProfileKey carolA = key("carol", "a.example.org", 6667);
        store.save(aliceA, new Settings("a.example.org", 6667, "alice", "alice", "Alice"));
        store.save(aliceB, new Settings("b.example.org", 6697, "alice", "alice", "Alice B"));
        store.save(carolA, new Settings("a.example.org", 6667, "carol", "carol", "Carol"));

        assertEquals("Alice", store.load(aliceA).orElseThrow().realname());
        assertEquals("Alice B", store.load(aliceB).orElseThrow().realname());
        assertEquals("Carol", store.load(carolA).orElseThrow().realname());
    }

    @Test
    void remembersLastSelectedServerPerOwner() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey first = key("dave", "a.example.org", 6667);
        ProfileKey second = key("dave", "b.example.org", 6697);
        store.save(first, new Settings("a.example.org", 6667, "dave", "dave", "Dave"));
        store.save(second, new Settings("b.example.org", 6697, "dave", "dave", "Dave B"));
        store.rememberServer(second);

        assertEquals("b.example.org",
                store.loadLastSelected("dave").orElseThrow().host());
        assertEquals(Optional.of(second), store.lastSelectedKey("dave"));

        store.update(first, SettingsChange.nickname("dave2"));

        assertEquals("b.example.org",
                store.loadLastSelected("dave").orElseThrow().host());
        assertEquals(Optional.of(second), store.lastSelectedKey("dave"));

        store.rememberServer(first);
        assertEquals("a.example.org",
                store.loadLastSelected("dave").orElseThrow().host());
    }

    @Test
    void concurrentUpdatesOfDifferentFieldsAreNotLost() throws Exception {
        PostgresSettingsStore store = store();
        ProfileKey key = key("erin", "a.example.org", 6667);
        store.save(key, new Settings("a.example.org", 6667, "erin", "erin_u", "Erin"));

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Settings> nickname = executor.submit(() -> {
                start.await();
                return store.update(key, SettingsChange.nickname("erin2"));
            });
            Future<Settings> user = executor.submit(() -> {
                start.await();
                return store.update(key, SettingsChange.user("erin_new", "Erin New"));
            });
            start.countDown();
            nickname.get(10, TimeUnit.SECONDS);
            user.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        Settings stored = store.load(key).orElseThrow();
        assertEquals("erin2", stored.nickname());
        assertEquals("erin_new", stored.username());
        assertEquals("Erin New", stored.realname());
        assertEquals(1, countRows("erin", "a.example.org", 6667));
    }

    @Test
    void migratesNamedLegacyProfilesAndReportsDefaultDuplicatesIdempotently() throws Exception {
        // Схема вже існує; імітуємо базу після попередньої версії застосунку.
        PostgresSettingsStore store = store();
        createLegacySettingsTable();
        insertLegacyProfile("legacy-alice", "a.example.org", 6667, "alice-legacy");
        insertLegacyProfile("legacy-bob", "a.example.org", 6667, "bob-legacy");
        insertDefaultDuplicate("legacy-alice", "a.example.org", 6667, "alice-legacy");
        resetMigrationVersion();

        PostgresSettingsStore reopened = store();

        assertEquals(Optional.of("alice-legacy"),
                reopened.load(key("legacy-alice", "a.example.org", 6667))
                        .map(Settings::nickname));
        assertEquals(Optional.of("bob-legacy"),
                reopened.load(key("legacy-bob", "a.example.org", 6667))
                        .map(Settings::nickname));
        int auditRows = countAudit("default_duplicate");
        assertTrue(auditRows >= 1);

        // Повторний запуск не дублює ні профілі, ні записи аудиту.
        store();
        assertEquals(1, countRows("legacy-alice", "a.example.org", 6667));
        assertEquals(1, countRows("legacy-bob", "a.example.org", 6667));
        assertEquals(auditRows, countAudit("default_duplicate"));
    }

    @Test
    void openFailsWithStoreExceptionWhenServerIsUnreachable() {
        DatabaseConfig unreachable = new DatabaseConfig(
                "jdbc:postgresql://127.0.0.1:1/irc", "postgres", "postgres");

        assertThrows(SettingsStoreException.class, () -> PostgresSettingsStore.open(unreachable));
    }

    @Test
    void loadReportsCorruptedRowAsStoreException() throws Exception {
        ProfileKey key = key("eve", "a.example.org", 6667);
        insertCorruptedRow(key);

        assertThrows(SettingsStoreException.class, () -> store().load(key));
    }

    @Test
    void registerCreatesInstallationAndOnlyTokenHashIsStored() throws Exception {
        PostgresInstallationStore installations =
                PostgresInstallationStore.open(new DatabaseConfig(jdbcUrl, user, password));

        PostgresInstallationStore.Installation installation = installations.register();

        assertEquals(Optional.of(installation.ownerId()),
                installations.authenticate(installation.token()));
        assertEquals(Optional.empty(), installations.authenticate("wrong-token"));
        assertEquals(List.of(installation.ownerId()), ownersWithHash(
                PostgresInstallationStore.hash(installation.token())));
        assertNotEquals(installation.token(),
                tokenHash(installation.ownerId()));
    }

    private static void createLegacySettingsTable() throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement("""
                     CREATE TABLE IF NOT EXISTS settings (
                         profile TEXT PRIMARY KEY,
                         host TEXT NOT NULL,
                         port INTEGER NOT NULL,
                         nickname TEXT NOT NULL,
                         username TEXT NOT NULL,
                         realname TEXT NOT NULL,
                         updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
                     )
                     """)) {
            statement.executeUpdate();
        }
    }

    private static void insertLegacyProfile(String profile, String host, int port, String nick)
            throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO settings (profile, host, port, nickname, username, realname)
                     VALUES (?, ?, ?, ?, 'legacy-user', 'Legacy')
                     ON CONFLICT (profile) DO UPDATE SET nickname = EXCLUDED.nickname
                     """)) {
            statement.setString(1, profile);
            statement.setString(2, host);
            statement.setInt(3, port);
            statement.setString(4, nick);
            statement.executeUpdate();
        }
    }

    private static void insertDefaultDuplicate(String profile, String host, int port, String nick)
            throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO irc_profiles
                         (owner_id, host, port, nickname, username, realname)
                     SELECT 'default', host, port, nickname, username, realname
                     FROM settings WHERE profile = ?
                     ON CONFLICT (owner_id, host, port) DO NOTHING
                     """)) {
            statement.setString(1, profile);
            statement.executeUpdate();
        }
    }

    private static void resetMigrationVersion() throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM irc_schema_migrations WHERE version = 1")) {
            statement.executeUpdate();
        }
    }

    private static int countAudit(String code) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT count(*) FROM irc_migration_audit WHERE code = ?")) {
            statement.setString(1, code);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private static int countRows(String owner, String host, int port) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT count(*) FROM irc_profiles "
                             + "WHERE owner_id = ? AND host = ? AND port = ?")) {
            statement.setString(1, owner);
            statement.setString(2, host);
            statement.setInt(3, port);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private static void insertCorruptedRow(ProfileKey key) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO irc_profiles "
                             + "(owner_id, host, port, nickname, username, realname) "
                             + "VALUES (?, ?, ?, ' ', 'eve', 'Eve') "
                             + "ON CONFLICT (owner_id, host, port) DO NOTHING")) {
            statement.setString(1, key.owner());
            statement.setString(2, key.host());
            statement.setInt(3, key.port());
            statement.executeUpdate();
        }
    }

    private static List<String> ownersWithHash(String hash) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT owner_id FROM irc_installations WHERE token_hash = ?")) {
            statement.setString(1, hash);
            try (ResultSet rows = statement.executeQuery()) {
                List<String> result = new java.util.ArrayList<>();
                while (rows.next()) {
                    result.add(rows.getString(1));
                }
                return result;
            }
        }
    }

    private static String tokenHash(String owner) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT token_hash FROM irc_installations WHERE owner_id = ?")) {
            statement.setString(1, owner);
            try (ResultSet rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getString(1);
            }
        }
    }
}
