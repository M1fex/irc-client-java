package ua.kpi.coursework.irc.transport;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.protocol.IrcMessageBuilder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionManagerTest {
    @Test
    void readsLinesFromConnectedSocketUntilEndOfStream() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        byte[] response = ":server 001 alice :Welcome\r\nPING :probe\r\n"
                .getBytes(StandardCharsets.UTF_8);

        try (ServerSocket server = new ServerSocket(0)) {
            manager.connect("127.0.0.1", server.getLocalPort());
            try (Socket accepted = server.accept()) {
                accepted.getOutputStream().write(response);
                accepted.shutdownOutput();

                assertEquals(":server 001 alice :Welcome", manager.readLine());
                assertEquals("PING :probe", manager.readLine());
                assertNull(manager.readLine());
            } finally {
                manager.disconnect();
            }
        }
    }

    @Test
    void sendRequiresConnection() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();

        assertThrows(IllegalStateException.class, () -> manager.send(new byte[0]));
    }

    @Test
    void sendsMessageToConnectedSocket() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        byte[] message = new IrcMessageBuilder("NICK").parameter("alice").build();
        byte[] expected = "NICK alice\r\n".getBytes(StandardCharsets.UTF_8);

        try (ServerSocket server = new ServerSocket(0)) {
            manager.connect("127.0.0.1", server.getLocalPort());
            try (Socket accepted = server.accept()) {
                accepted.setSoTimeout(2000);
                manager.send(message);

                assertArrayEquals(expected, accepted.getInputStream().readNBytes(expected.length));
            } finally {
                manager.disconnect();
            }
        }
    }

    @Test
    void managesConnectionLifecycle() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();

        assertSame(manager, ConnectionManager.getInstance());
        assertFalse(manager.isConnected());
        assertThrows(IOException.class, () -> manager.connect("127.0.0.1", 0));
        assertFalse(manager.isConnected());

        try (ServerSocket server = new ServerSocket(0)) {
            manager.connect("127.0.0.1", server.getLocalPort());
            try (Socket accepted = server.accept()) {
                assertTrue(manager.isConnected());
                assertThrows(IllegalStateException.class,
                        () -> manager.connect("127.0.0.1", server.getLocalPort()));
            } finally {
                manager.disconnect();
            }
        }

        assertFalse(manager.isConnected());
        manager.disconnect();
    }
}