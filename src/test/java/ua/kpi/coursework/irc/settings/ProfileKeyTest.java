package ua.kpi.coursework.irc.settings;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProfileKeyTest {

    @Test
    void buildsFromSettingsAndSwitchesServer() {
        Settings settings = new Settings("irc.example.org", 6667, "alice", "alice", "Alice");
        ProfileKey key = ProfileKey.of("owner-1", settings);

        assertEquals("owner-1", key.owner());
        assertEquals("irc.example.org", key.host());
        assertEquals(6667, key.port());
        assertEquals(new ProfileKey("owner-1", "other.example.org", 7000),
                key.withServer("other.example.org", 7000));
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class,
                () -> new ProfileKey(" ", "irc.example.org", 6667));
        assertThrows(IllegalArgumentException.class,
                () -> new ProfileKey("owner", " ", 6667));
        assertThrows(IllegalArgumentException.class,
                () -> new ProfileKey("owner", "irc example.org", 6667));
        assertThrows(IllegalArgumentException.class,
                () -> new ProfileKey("owner", "irc.example.org", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new ProfileKey("owner", "irc.example.org", 65536));
    }
}
