package ua.kpi.coursework.irc;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ua.kpi.coursework.irc.settings.DatabaseConfig;
import ua.kpi.coursework.irc.settings.Settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LaunchOptionsTest {

    @Test
    void parseDefaultsWhenEmptyArgs() {
        LaunchOptions options = LaunchOptions.parse(new String[0], Map.of());
        assertFalse(options.help());
        assertFalse(options.databaseDisabled());
        assertEquals("default", options.profile());
        assertEquals(LaunchOptions.DEFAULT_DATABASE_URL, options.databaseUrl());
        assertEquals("postgres", options.databaseUser());
        assertNull(options.databasePassword());
        assertTrue(options.databaseConfig().isPresent());
        assertTrue(options.apiUri().isEmpty());
        assertFalse(options.apiDisabled());
    }

    @Test
    void parseApiUrlAndEnvironment() {
        LaunchOptions cli = LaunchOptions.parse(
                new String[]{"--api", "https://irc.example.org/api/"}, Map.of());
        assertEquals(Optional.of("https://irc.example.org/api/"),
                cli.apiUri().map(Object::toString));
        assertTrue(cli.databaseConfig().isEmpty());

        LaunchOptions env = LaunchOptions.parse(new String[0],
                Map.of("IRC_API_URL", "http://127.0.0.1:8080"));
        assertEquals(Optional.of("http://127.0.0.1:8080"),
                env.apiUri().map(Object::toString));
    }

    @Test
    void apiAndDatabaseFlagsAreMutuallyExclusive() {
        assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parse(
                new String[]{"--api", "https://irc.example.org", "--db-user", "app"}, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parse(
                new String[]{"--no-api"}, Map.of("IRC_API_URL", "https://irc.example.org")));
    }

    @Test
    void rejectsInvalidApiUrl() {
        assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--api", "ftp://example.org"}, Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--api", "https://example.org/?x=1"}, Map.of()));
    }

    @Test
    void lastRepeatedFlagWins() {
        LaunchOptions options = LaunchOptions.parse(
                new String[]{"--nick", "alice", "--nick", "bob"}, Map.of());
        assertEquals("bob", options.nickname());
    }

    @Test
    void emptyInlinePasswordIsAllowed() {
        LaunchOptions options = LaunchOptions.parse(
                new String[]{"--db-password="}, Map.of());
        assertEquals("", options.databasePassword());
    }

    @Test
    void flagWithInlineValueThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--no-db=true"}, Map.of()));
        assertTrue(ex.getMessage().contains("--no-db"));
    }

    @Test
    void parseServerAndUserFlags() {
        String[] args = {
                "--host", "irc.libera.chat",
                "--port", "6667",
                "--nick", "alice",
                "--user", "alice_u",
                "--realname", "Alice Wonderland",
                "--profile", "work"
        };
        LaunchOptions options = LaunchOptions.parse(args, Map.of());
        assertEquals("irc.libera.chat", options.host());
        assertEquals(6667, options.port());
        assertEquals("alice", options.nickname());
        assertEquals("alice_u", options.username());
        assertEquals("Alice Wonderland", options.realname());
        assertEquals("work", options.profile());
    }

    @Test
    void parseInlineEqualsSyntax() {
        String[] args = {"--port=7000", "--host=127.0.0.2", "--profile=test"};
        LaunchOptions options = LaunchOptions.parse(args, Map.of());
        assertEquals("127.0.0.2", options.host());
        assertEquals(7000, options.port());
        assertEquals("test", options.profile());
    }

    @Test
    void parseHelpFlags() {
        LaunchOptions helpShort = LaunchOptions.parse(new String[]{"-h"}, Map.of());
        LaunchOptions helpLong = LaunchOptions.parse(new String[]{"--help"}, Map.of());
        assertTrue(helpShort.help());
        assertTrue(helpLong.help());
        assertTrue(helpShort.databaseConfig().isEmpty());
    }

    @Test
    void helpStopsFurtherValidation() {
        LaunchOptions options = LaunchOptions.parse(new String[]{"--help", "--port", "abc"}, Map.of());
        assertTrue(options.help());
    }

    @Test
    void parseDatabaseFlags() {
        String[] args = {
                "--db", "jdbc:postgresql://db.local:5433/custom",
                "--db-user", "app",
                "--db-password", "secret"
        };
        LaunchOptions options = LaunchOptions.parse(args, Map.of());
        assertEquals("jdbc:postgresql://db.local:5433/custom", options.databaseUrl());
        assertEquals("app", options.databaseUser());
        assertEquals("secret", options.databasePassword());
        Optional<DatabaseConfig> dbConfig = options.databaseConfig();
        assertTrue(dbConfig.isPresent());
        assertEquals("secret", dbConfig.get().password());
    }

    @Test
    void parseDbHostAndPortConstructsUrl() {
        LaunchOptions options = LaunchOptions.parse(
                new String[]{"--db-host", "remote.db", "--db-port", "5434"}, Map.of());
        assertEquals("jdbc:postgresql://remote.db:5434/irc", options.databaseUrl());
    }

    @Test
    void parseNoDbFlag() {
        LaunchOptions options = LaunchOptions.parse(new String[]{"--no-db"}, Map.of());
        assertTrue(options.databaseDisabled());
        assertTrue(options.databaseConfig().isEmpty());
    }

    @Test
    void environmentVariablesAppliedWhenNoCliFlags() {
        Map<String, String> env = Map.of(
                "IRC_DB_URL", "jdbc:postgresql://env.db/irc",
                "IRC_DB_USER", "env_user",
                "IRC_DB_PASSWORD", "env_pass"
        );
        LaunchOptions options = LaunchOptions.parse(new String[0], env);
        assertEquals("jdbc:postgresql://env.db/irc", options.databaseUrl());
        assertEquals("env_user", options.databaseUser());
        assertEquals("env_pass", options.databasePassword());
    }

    @Test
    void cliOverridesEnvironmentVariables() {
        Map<String, String> env = Map.of(
                "IRC_DB_URL", "jdbc:postgresql://env.db/irc",
                "IRC_DB_USER", "env_user",
                "IRC_DB_PASSWORD", "env_pass"
        );
        String[] args = {"--db-user", "cli_user"};
        LaunchOptions options = LaunchOptions.parse(args, env);
        assertEquals("jdbc:postgresql://env.db/irc", options.databaseUrl());
        assertEquals("cli_user", options.databaseUser());
        assertEquals("env_pass", options.databasePassword());
    }

    @Test
    void cliDatabaseHostOverridesEnvironmentUrl() {
        Map<String, String> env = Map.of(
                "IRC_DB_URL", "jdbc:postgresql://env.db/irc",
                "IRC_DB_USER", "env_user");
        LaunchOptions options = LaunchOptions.parse(
                new String[]{"--db-host", "cli.db", "--db-port", "6000"}, env);
        assertEquals("jdbc:postgresql://cli.db:6000/irc", options.databaseUrl());
        assertEquals("env_user", options.databaseUser());
    }

    @Test
    void nullEnvironmentBehavesLikeEmpty() {
        LaunchOptions options = LaunchOptions.parse(new String[0], null);
        assertEquals(LaunchOptions.DEFAULT_DATABASE_URL, options.databaseUrl());
        assertEquals("postgres", options.databaseUser());
        assertNull(options.databasePassword());
    }

    @Test
    void unknownParameterThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--foo"}, Map.of()));
        assertTrue(ex.getMessage().contains("--foo"));
    }

    @Test
    void positionalArgumentThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"extra-arg"}, Map.of()));
        assertTrue(ex.getMessage().contains("extra-arg"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "65536", "-1", "1.5"})
    void invalidPortThrows(String invalid) {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--port", invalid}, Map.of()));
        assertTrue(ex.getMessage().contains("--port"));
    }

    @Test
    void missingValueThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--host"}, Map.of()));
        assertTrue(ex.getMessage().contains("--host"));
    }

    @Test
    void nickWithSpacesThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--nick", "alice bob"}, Map.of()));
        assertTrue(ex.getMessage().contains("--nick"));
    }

    @Test
    void realnameWithNewlineThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--realname", "alice\nbob"}, Map.of()));
        assertTrue(ex.getMessage().contains("--realname"));
    }

    @Test
    void dbAndDbHostVulnerableMutualExclusionThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(
                        new String[]{"--db", "jdbc:postgresql://localhost/irc", "--db-host", "other"},
                        Map.of()));
        assertTrue(ex.getMessage().contains("взаємовиключні"));
    }

    @Test
    void noDbCombinedWithDbFlagsThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--no-db", "--db-user", "admin"}, Map.of()));
        assertTrue(ex.getMessage().contains("--no-db"));
    }

    @Test
    void invalidJdbcUrlThrows() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--db", "sqlite:irc.db"}, Map.of()));
        assertTrue(ex.getMessage().contains("--db"));
    }

    @Test
    void toStringMasksPassword() {
        LaunchOptions options = LaunchOptions.parse(
                new String[]{"--db-password", "super-secret"}, Map.of());
        String text = options.toString();
        assertFalse(text.contains("super-secret"));
        assertTrue(text.contains("***"));
    }

    @Test
    void usageContainsFlagsAndNoPasswordValues() {
        String help = LaunchOptions.usage();
        assertTrue(help.contains("--host"));
        assertTrue(help.contains("--port"));
        assertTrue(help.contains("--db-password"));
        assertTrue(help.contains("--api"));
        assertFalse(help.contains("super-secret"));
    }

    @Test
    void applyToPreservesStoredSettingsWhenCliAbsent() {
        Settings stored = new Settings("10.0.0.1", 7000, "bob", "bob_u", "Bob Builder");
        LaunchOptions options = LaunchOptions.parse(new String[0], Map.of());
        Settings effective = options.applyTo(stored);
        assertEquals(stored, effective);
    }

    @Test
    void applyToOverridesOnlySpecifiedFlags() {
        Settings stored = new Settings("10.0.0.1", 7000, "bob", "bob_u", "Bob Builder");
        LaunchOptions options = LaunchOptions.parse(
                new String[]{"--host", "127.0.0.9", "--nick", "charlie"}, Map.of());
        Settings effective = options.applyTo(stored);
        assertEquals("127.0.0.9", effective.host());
        assertEquals(7000, effective.port());
        assertEquals("charlie", effective.nickname());
        assertEquals("bob_u", effective.username());
        assertEquals("Bob Builder", effective.realname());
    }
}
