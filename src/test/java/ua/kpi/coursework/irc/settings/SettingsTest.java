package ua.kpi.coursework.irc.settings;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SettingsTest {
    @Test
    void acceptsNicknameWithoutWhitespace() {
        assertDoesNotThrow(() -> new Settings("127.0.0.1", 6667, "student"));
    }

    @Test
    void rejectsEmptyOrWhitespaceNickname() {
        for (String nickname : new String[]{null, "", "   ", "two words", "tab\tname"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Settings("127.0.0.1", 6667, nickname));
        }
    }

    @Test
    void defaultsIncludeUserFields() {
        Settings settings = Settings.defaults();
        assertEquals("student", settings.username());
        assertEquals("IRC coursework", settings.realname());
    }

    @Test
    void threeArgumentConstructorUsesDefaultUserFields() {
        Settings settings = new Settings("irc.example.org", 6667, "alice");
        assertEquals("student", settings.username());
        assertEquals("IRC coursework", settings.realname());
    }

    @Test
    void allowsSpacesInRealname() {
        assertDoesNotThrow(() -> new Settings("127.0.0.1", 6667, "alice", "alice", "Alice KPI"));
    }

    @Test
    void rejectsEmptyOrWhitespaceUsername() {
        for (String username : new String[]{null, "", "   ", "two words", "tab\tname"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Settings("127.0.0.1", 6667, "alice", username, "Alice"));
        }
    }

    @Test
    void rejectsEmptyRealname() {
        for (String realname : new String[]{null, "", "   "}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Settings("127.0.0.1", 6667, "alice", "alice", realname));
        }
    }

    @Test
    void rejectsLineBreaksInRealname() {
        for (String realname : new String[]{"Alice\nQUIT", "Alice\rQUIT", "Alice\r\nQUIT"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Settings("127.0.0.1", 6667, "alice", "alice", realname));
        }
    }

    @Test
    void withNicknamePreservesUserFields() {
        Settings base = new Settings("127.0.0.1", 6667, "alice", "alice", "Alice KPI");
        Settings renamed = base.withNickname("alice_");
        assertEquals("alice_", renamed.nickname());
        assertEquals("alice", renamed.username());
        assertEquals("Alice KPI", renamed.realname());
        assertEquals("127.0.0.1", renamed.host());
        assertEquals(6667, renamed.port());
    }

    @Test
    void withServerPreservesUserFieldsAndNickname() {
        Settings base = new Settings("127.0.0.1", 6667, "alice", "alice", "Alice KPI");
        Settings moved = base.withServer("irc.example.org", 7000);
        assertEquals("irc.example.org", moved.host());
        assertEquals(7000, moved.port());
        assertEquals("alice", moved.nickname());
        assertEquals("alice", moved.username());
        assertEquals("Alice KPI", moved.realname());
    }

    @Test
    void withUserPreservesServerAndNickname() {
        Settings base = new Settings("irc.example.org", 7000, "alice", "alice", "Alice KPI");
        Settings updated = base.withUser("alice2", "Alice Two");
        assertEquals("alice2", updated.username());
        assertEquals("Alice Two", updated.realname());
        assertEquals("irc.example.org", updated.host());
        assertEquals("alice", updated.nickname());
    }
}