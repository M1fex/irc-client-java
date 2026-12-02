package ua.kpi.coursework.irc.settings;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseConfigTest {

    @Test
    void rejectsBlankUrl() {
        assertThrows(IllegalArgumentException.class,
                () -> new DatabaseConfig(" ", "postgres", "secret"));
    }

    @Test
    void rejectsBlankUser() {
        assertThrows(IllegalArgumentException.class,
                () -> new DatabaseConfig("jdbc:postgresql://localhost/irc", "", "secret"));
    }

    @Test
    void toStringMasksPassword() {
        String text = new DatabaseConfig(
                "jdbc:postgresql://localhost/irc", "postgres", "supersecret").toString();
        assertFalse(text.contains("supersecret"), text);
        assertTrue(text.contains("***"), text);
    }
}
