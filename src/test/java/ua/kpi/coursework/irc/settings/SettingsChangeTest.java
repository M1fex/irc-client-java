package ua.kpi.coursework.irc.settings;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsChangeTest {

    private static final Settings BASE =
            new Settings("irc.example.org", 6667, "alice", "alice_u", "Alice Wonderland");

    @Test
    void nicknameChangeKeepsOtherFields() {
        SettingsChange change = SettingsChange.nickname("alice2");

        assertEquals(BASE.withNickname("alice2"), change.applyTo(BASE));
        assertTrue(change.changesNickname());
        assertFalse(change.changesServer());
        assertFalse(change.changesUser());
    }

    @Test
    void serverChangeKeepsNicknameAndUserFields() {
        SettingsChange change = SettingsChange.server("other.example.org", 7000);

        assertEquals(new Settings("other.example.org", 7000, "alice", "alice_u",
                "Alice Wonderland"), change.applyTo(BASE));
        assertTrue(change.changesServer());
    }

    @Test
    void partialServerChangeUsesBaseForMissingPart() {
        SettingsChange change = new SettingsChange("other.example.org", null, null, null, null);

        assertEquals("other.example.org", change.applyTo(BASE).host());
        assertEquals(6667, change.applyTo(BASE).port());
    }

    @Test
    void userChangeKeepsNicknameAndServer() {
        SettingsChange change = SettingsChange.user("new_user", "New Real Name");

        assertEquals(new Settings("irc.example.org", 6667, "alice", "new_user",
                "New Real Name"), change.applyTo(BASE));
        assertTrue(change.changesUser());
    }

    @Test
    void rejectsEmptyChange() {
        assertThrows(IllegalArgumentException.class,
                () -> new SettingsChange(null, null, null, null, null));
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> SettingsChange.nickname("bad nick"));
        assertThrows(IllegalArgumentException.class, () -> SettingsChange.nickname(" "));
        assertThrows(IllegalArgumentException.class, () -> SettingsChange.server(" ", 6667));
        assertThrows(IllegalArgumentException.class, () -> SettingsChange.server("host", 0));
        assertThrows(IllegalArgumentException.class, () -> SettingsChange.user("bad user", "Real"));
    }
}
