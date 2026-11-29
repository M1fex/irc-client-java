package ua.kpi.coursework.irc.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.transport.ConnectionManager;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrcClientTest {
    @Test
    void joinsCourseworkChannelAfterRegistration() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    byte[] registration = "NICK student\r\nUSER student 0 * :IRC coursework\r\n"
                            .getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(registration,
                            accepted.getInputStream().readNBytes(registration.length));

                    accepted.getOutputStream().write(
                            ":server 001 student :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    client.readServerMessage();

                    client.joinChannel("#coursework");

                    byte[] joinMessage = "JOIN #coursework\r\n".getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(joinMessage,
                            accepted.getInputStream().readNBytes(joinMessage.length));
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void partsCourseworkChannelAfterRegistration() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    byte[] registration = "NICK student\r\nUSER student 0 * :IRC coursework\r\n"
                            .getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(registration,
                            accepted.getInputStream().readNBytes(registration.length));

                    accepted.getOutputStream().write(
                            ":server 001 student :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    client.readServerMessage();

                    client.partChannel("#coursework");

                    byte[] partMessage = "PART #coursework\r\n".getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(partMessage,
                            accepted.getInputStream().readNBytes(partMessage.length));
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void sendsChannelMessageAfterRegistration() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    byte[] registration = "NICK student\r\nUSER student 0 * :IRC coursework\r\n"
                            .getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(registration,
                            accepted.getInputStream().readNBytes(registration.length));

                    accepted.getOutputStream().write(
                            ":server 001 student :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    client.readServerMessage();

                    assertThrows(IllegalArgumentException.class,
                            () -> client.sendChannelMessage("#unsupported", "Hello"));
                    assertThrows(IllegalArgumentException.class,
                            () -> client.sendChannelMessage("#coursework", ""));
                    assertThrows(IllegalArgumentException.class,
                            () -> client.sendChannelMessage("#coursework", "   "));

                    client.sendChannelMessage("#coursework", "Привіт з Java!");

                    byte[] message = "PRIVMSG #coursework :Привіт з Java!\r\n"
                            .getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(message,
                            accepted.getInputStream().readNBytes(message.length));
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void reportsOnlyOwnJoinUsingServerConfirmedNickname() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("requested");

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    client.startReading(messages::add);
                    accepted.getOutputStream().write((
                            ":server 001 confirmed :Welcome\r\n"
                                    + ":requested!~student@127.0.0.1 JOIN #other\r\n"
                                    + ":other!~student@127.0.0.1 JOIN #coursework\r\n"
                                    + ":confirmed!~student@127.0.0.1 JOIN #coursework\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();

                    assertEquals("IRC-реєстрацію підтверджено.", messages.poll(2, TimeUnit.SECONDS));
                    assertEquals("Ви приєдналися до каналу #coursework.",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertTrue(messages.isEmpty());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void changesNicknameOnlyAfterServerConfirmationAndHandlesNicknameInUse() throws Exception {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("alice");

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    client.startReading(messages::add);

                    accepted.getOutputStream().write(
                            ":server 001 alice :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("IRC-реєстрацію підтверджено.", messages.poll(2, TimeUnit.SECONDS));

                    client.requestNicknameChange("alice2");
                    assertEquals("NICK alice2", serverInput.readLine());

                    accepted.getOutputStream().write((":server 433 alice alice2 :Nickname is already in use\r\n"
                            + "PING :nick-rejected\r\n").getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :nick-rejected", serverInput.readLine());
                    assertEquals("Нік зайнятий.", messages.poll(2, TimeUnit.SECONDS));

                    accepted.getOutputStream().write((":alice!user@host JOIN #coursework\r\n"
                            + "PING :old-nick-still-current\r\n").getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :old-nick-still-current", serverInput.readLine());
                    assertEquals("Ви приєдналися до каналу #coursework.",
                            messages.poll(2, TimeUnit.SECONDS));

                    accepted.getOutputStream().write((":alice!user@host NICK :alice2\r\n"
                            + ":alice!user@host JOIN #ignored\r\n"
                            + ":alice2!user@host JOIN #other\r\n"
                            + ":alice!user@host PART #coursework\r\n"
                            + "PING :nick-confirmed\r\n").getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :nick-confirmed", serverInput.readLine());
                    assertEquals("Нік змінено на alice2.", messages.poll(2, TimeUnit.SECONDS));
                    assertEquals("Ви приєдналися до каналу #other.",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertTrue(messages.isEmpty());
                    assertEquals(List.of("#coursework", "#other"), client.getChannels());

                    accepted.getOutputStream().write((":alice2!user@host PART #coursework\r\n"
                            + "PING :part-confirmed\r\n").getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :part-confirmed", serverInput.readLine());
                    assertEquals(List.of("#other"), client.getChannels());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void tracksOnlyOwnJoinAndPartAndClearsChannelsOnDisconnect() throws Exception {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("alice");

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    client.startReading(messages::add);

                    accepted.getOutputStream().write((
                            ":server 001 alice :Welcome\r\n"
                                    + ":alice!~student@127.0.0.1 JOIN #coursework\r\n"
                                    + ":alice!~student@127.0.0.1 JOIN #other\r\n"
                                    + ":other!~student@127.0.0.1 PART #coursework :bye\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();

                    assertEquals("IRC-реєстрацію підтверджено.", messages.poll(2, TimeUnit.SECONDS));
                    assertEquals("Ви приєдналися до каналу #coursework.",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertEquals("Ви приєдналися до каналу #other.",
                            messages.poll(2, TimeUnit.SECONDS));
                    List<String> joinedChannels = manager.getChannels();
                    assertEquals(List.of("#coursework", "#other"), joinedChannels);

                    accepted.getOutputStream().write((
                            ":alice!~student@127.0.0.1 PART #other :leaving\r\n"
                                    + "PING :barrier\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :barrier", serverInput.readLine());
                    assertEquals(List.of("#coursework", "#other"), joinedChannels);
                    assertEquals(List.of("#coursework"), manager.getChannels());

                    accepted.getOutputStream().write((
                            ":alice!~student@127.0.0.1 PART #coursework :leaving\r\n"
                                    + "PING :barrier-2\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :barrier-2", serverInput.readLine());
                    assertTrue(manager.getChannels().isEmpty());
                }
            } finally {
                client.disconnect();
            }
            assertTrue(manager.getChannels().isEmpty());
        }
    }

    @Test
    void displaysIncomingChannelMessages() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    client.startReading(messages::add);
                    accepted.getOutputStream().write((
                            ":michel!~student@127.0.0.1 PRIVMSG #coursework :Привіт з Java!\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();

                    assertEquals("[#coursework] michel: Привіт з Java!",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertTrue(messages.isEmpty());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void rejectsUnsupportedChannelsAndJoiningBeforeRegistration() {
        IrcClient client = new IrcClient();

        for (String channel : List.of("", "#", "coursework", "#course work", "#course,work")) {
            assertThrows(IllegalArgumentException.class, () -> client.joinChannel(channel));
        }
        assertThrows(IllegalArgumentException.class, () -> client.joinChannel(null));
        assertThrows(IllegalStateException.class, () -> client.joinChannel("#coursework"));
        for (String channel : List.of("", "#", "coursework", "#course work", "#course,work")) {
            assertThrows(IllegalArgumentException.class, () -> client.partChannel(channel));
        }
        assertThrows(IllegalArgumentException.class, () -> client.partChannel(null));
        assertThrows(IllegalStateException.class, () -> client.partChannel("#coursework"));
        assertThrows(IllegalStateException.class,
                () -> client.sendChannelMessage("#coursework", "Hello"));
    }

    @Test
    void respondsToPingWithoutRegistering() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("alice");

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());

                    accepted.getOutputStream().write("PING\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    client.readServerMessage();

                    accepted.getOutputStream().write("PING :\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    client.readServerMessage();

                    accepted.getOutputStream().write(
                            "PING :probe-42\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();

                    client.readServerMessage();

                    assertEquals("PONG :probe-42", serverInput.readLine());
                    assertFalse(client.isRegistered());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void registersAfterWelcomeMessageAndClearsRegistrationOnDisconnect() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("alice");

            try {
                client.connect();
                assertFalse(client.isRegistered());

                try (Socket accepted = server.accept()) {
                    accepted.getOutputStream().write(
                            ":server 001 alice :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();

                    client.readServerMessage();
                    assertTrue(client.isRegistered());

                    client.disconnect();
                    assertFalse(client.isRegistered());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void sendsRegistrationMessagesOnConnect() throws IOException {
        ConnectionManager.getInstance().disconnect();
        byte[] expected = "NICK alice\r\nUSER student 0 * :IRC coursework\r\n"
                .getBytes(StandardCharsets.UTF_8);

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("alice");

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    assertArrayEquals(expected, accepted.getInputStream().readNBytes(expected.length));
                }
            } finally {
                client.disconnect();
            }
        }
    }
}