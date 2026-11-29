package ua.kpi.coursework.irc;

import java.util.List;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.ui.ScriptUiFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MainTest {
    @Test
    void stopsReadingCommandsAfterQuit() {
        ScriptUiFactory factory = new ScriptUiFactory(List.of("/foo", "/quit", "/foo"));

        Main.run(factory);

        assertEquals(List.of("Невідома команда.", "Роботу завершено."), factory.messages());
    }
}