package ua.kpi.coursework.irc.settings;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseConfigTest {

    @Test
    void rejectsBlankUrl() {
        assertThrows(IllegalArgumentException.class,
                () -> new DatabaseConfig(" ", "postgres", "secret", "default"));
    }

    @Test
    void rejectsBlankUser() {
        assertThrows(IllegalArgumentException.class,
                () -> new DatabaseConfig("jdbc:postgresql://localhost/irc", "", "secret", "default"));
    }

    @Test
    void rejectsBlankProfile() {
        assertThrows(IllegalArgumentException.class,
                () -> new DatabaseConfig("jdbc:postgresql://localhost/irc", "postgres", "secret", null));
    }

    @Test
    void toStringMasksPassword() {
        String text = new DatabaseConfig(
                "jdbc:postgresql://localhost/irc", "postgres", "supersecret", "alice").toString();
        assertFalse(text.contains("supersecret"), text);
        assertTrue(text.contains("***"), text);
        assertTrue(text.contains("alice"), text);
    }
}