package ua.kpi.coursework.irc;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.transport.ConnectionManager;
import ua.kpi.coursework.irc.ui.ScriptUiFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MainTest {
    @Test
    void stopsReadingCommandsAfterQuit() throws IOException {
        ScriptUiFactory factory = new ScriptUiFactory(List.of("/foo", "/quit", "/foo"));

        Main.run(factory);

        assertEquals(List.of("Невідома команда.", "Роботу завершено."), factory.messages());
    }

    @Test
    void disconnectsAfterQuitAndEndOfInput() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            for (List<String> commands : List.of(List.of("/quit"), List.<String>of())) {
                manager.connect("127.0.0.1", server.getLocalPort());
                Main.run(new ScriptUiFactory(commands));
                assertFalse(manager.isConnected());
            }
        } finally {
            manager.disconnect();
        }
    }
}