package ua.kpi.coursework.irc.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.transport.ConnectionManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleCommandHandlerTest {
    @Test
    void helpListsConnectCommand() {
        List<String> messages = new ArrayList<>();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);

        assertTrue(handler.handle("/help"));
        assertTrue(messages.contains("/connect - підключення до сервера"));
    }

    @Test
    void reportsUnknownCommandAndContinues() {
        List<String> messages = new ArrayList<>();
        IrcClient client = new IrcClient();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        boolean shouldContinue = handler.handle("/foo");

        assertTrue(shouldContinue);
        assertEquals(List.of("Невідома команда."), messages);
    }

    @Test
    void connectsAndReportsSuccess() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        List<String> messages = new ArrayList<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);
            try {
                assertTrue(handler.handle("/connect"));
                assertTrue(manager.isConnected());
            } finally {
                client.disconnect();
            }
        }

        assertEquals(List.of("TCP-з’єднання встановлено."), messages);
    }

    @Test
    void connectStartsBackgroundReaderAndReportsRegistrationOnce() throws Exception {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("alice");
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);
            try {
                assertTrue(handler.handle("/connect"));

                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    assertEquals("TCP-з’єднання встановлено.", messages.poll(2, TimeUnit.SECONDS));

                    accepted.getOutputStream().write((
                            ":server 001 alice :Welcome\r\n"
                                    + ":server 001 alice :Welcome again\r\n"
                                    + "PING :probe\r\n").getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();

                    assertEquals("PONG :probe", serverInput.readLine());
                    assertEquals(List.of("IRC-реєстрацію підтверджено."), List.copyOf(messages));
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void reportsUnavailableServerAndContinues() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        int unavailablePort;
        try (ServerSocket server = new ServerSocket(0)) {
            unavailablePort = server.getLocalPort();
        }

        List<String> messages = new ArrayList<>();
        IrcClient client = new IrcClient();
        client.setServer("127.0.0.1", unavailablePort);
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);
        try {
            assertTrue(handler.handle("/connect"));
            assertTrue(handler.handle("/foo"));
        } finally {
            client.disconnect();
        }

        assertEquals(List.of("Не вдалося підключитися до сервера.", "Невідома команда."), messages);
    }

    @Test
    void reportsAlreadyOpenConnectionAndContinues() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        List<String> messages = new ArrayList<>();

        try (ServerSocket server = new ServerSocket(0)) {
            manager.connect("127.0.0.1", server.getLocalPort());
            try {
                ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);
                assertTrue(handler.handle("/connect"));
                assertTrue(handler.handle("/foo"));
            } finally {
                manager.disconnect();
            }
        }

        assertEquals(List.of("З’єднання вже відкрите.", "Невідома команда."), messages);
    }
}