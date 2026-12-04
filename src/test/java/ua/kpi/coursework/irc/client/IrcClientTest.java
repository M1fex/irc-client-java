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

import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.transport.ConnectionManager;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrcClientTest {
    @Test
    void registersWithNicknameAndUserFieldsFromSettings() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(new Settings(
                    "127.0.0.1", server.getLocalPort(), "alice", "alice_u", "Alice Wonderland"));

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = serverInput(accepted);
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER alice_u 0 * :Alice Wonderland", serverInput.readLine());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void confirmedNicknameChangeKeepsUsernameAndRealname() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(new Settings(
                    "127.0.0.1", server.getLocalPort(), "alice", "alice_u", "Alice Wonderland"));

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = serverInput(accepted);
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER alice_u 0 * :Alice Wonderland", serverInput.readLine());

                    sendServerReplies(accepted, ":server 001 alice :Welcome\r\n");
                    client.readServerMessage();
                    sendServerReplies(accepted, ":alice!~alice@127.0.0.1 NICK :alice2\r\n");
                    client.readServerMessage();

                    assertEquals("alice2", client.settings().nickname());
                    assertEquals("alice_u", client.settings().username());
                    assertEquals("Alice Wonderland", client.settings().realname());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void appliesStoredServerProfileOnlyWhenSettingsWereNotChangedMeanwhile() {
        IrcClient client = new IrcClient(new Settings(
                "a.example.org", 6667, "alice", "alice_u", "Alice"));
        Settings expected = new Settings(
                "b.example.org", 7000, "alice", "alice_u", "Alice");
        Settings stored = new Settings(
                "b.example.org", 7000, "saved", "saved_u", "Saved");

        client.applySettingsIfCurrent(expected, stored);
        assertEquals("alice", client.settings().nickname());

        client.setServer("b.example.org", 7000);
        client.applySettingsIfCurrent(expected, stored);
        assertEquals(stored, client.settings());

        client.setNickname("newer");
        client.applySettingsIfCurrent(expected, stored);
        assertEquals("newer", client.settings().nickname());
    }

    @Test
    void notifiesListenerOnlyForServerConfirmedNicknameChange() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(new Settings(
                    "127.0.0.1", server.getLocalPort(), "alice", "alice_u", "Alice Wonderland"));
            List<SettingsChange> changes = new ArrayList<>();
            client.setSettingsChangeListener(changes::add);

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = serverInput(accepted);
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER alice_u 0 * :Alice Wonderland", serverInput.readLine());

                    sendServerReplies(accepted, ":server 001 alice :Welcome\r\n");
                    client.readServerMessage();

                    sendServerReplies(accepted,
                            ":server 433 alice alice2 :Nickname is already in use\r\n");
                    client.readServerMessage();
                    assertTrue(changes.isEmpty());
                    assertEquals("alice", client.settings().nickname());

                    sendServerReplies(accepted, ":alice!~alice@127.0.0.1 NICK :alice2\r\n");
                    client.readServerMessage();

                    assertEquals(List.of(SettingsChange.nickname("alice2")), changes);
                    assertEquals("alice2", client.settings().nickname());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void reportsNicknameInUseDuringInitialRegistration() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(new Settings(
                    "127.0.0.1", server.getLocalPort(), "alice", "alice_u", "Alice"));

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = serverInput(accepted);
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER alice_u 0 * :Alice", serverInput.readLine());
                    client.startReading(messages::add);

                    sendServerReplies(accepted,
                            ":server 433 * alice :Nickname is already in use\r\n");
                    assertEquals("Нік зайнятий.", messages.poll(2, TimeUnit.SECONDS));
                    assertFalse(client.isRegistered());
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void buildsCompositeTreeFromJoinNamesPartAndNickEvents() throws Exception {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            client.setNickname("alice");

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = serverInput(accepted);
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());

                    sendServerReplies(accepted, ":server 001 alice :Welcome\r\n"
                            + ":alice!u@h JOIN #coursework\r\n"
                            + ":server 353 alice = #coursework :alice @bob\r\n"
                            + ":carol!u@h JOIN #coursework\r\n"
                            + ":bob!u@h NICK :robert\r\n"
                            + ":carol!u@h PART #coursework :bye\r\n");
                    client.readServerMessage();
                    client.readServerMessage();
                    client.readServerMessage();
                    client.readServerMessage();
                    client.readServerMessage();
                    client.readServerMessage();

                    assertEquals(List.of("#coursework"), client.getChannels());
                    assertEquals(List.of("alice", "robert"), client.chatServer()
                            .members("#coursework"));
                }
            } finally {
                client.disconnect();
            }
        }
    }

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
    void joinsAndPartsAnyValidChannel() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = serverInput(accepted);
                    assertEquals("NICK student", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    sendServerReplies(accepted, ":server 001 student :Welcome\r\n");
                    client.readServerMessage();

                    client.joinChannel("#other");
                    assertEquals("JOIN #other", serverInput.readLine());

                    client.partChannel("#other");
                    assertEquals("PART #other", serverInput.readLine());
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
    void collectsCompleteChannelInfoAndAllowsAnotherRequestAfterCompletion() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(5000L);

            try {
                try (Socket accepted = connectAndRegister(server, client, messages)) {
                    BufferedReader serverInput = serverInput(accepted);

                    client.getChannelInfo("#coursework");
                    assertInfoCommandsReceived(serverInput);
                    sendServerReplies(accepted, ":server 332 student #coursework :Java and IRC\r\n"
                            + ":server 353 student = #coursework :alice @bob\r\n"
                            + ":server 353 student = #coursework :carol\r\n"
                            + ":server 366 student #coursework :End of /NAMES list\r\n"
                            + ":server 322 student #coursework 3 :course topic\r\n"
                            + ":server 323 student :End of /LIST\r\n");

                    assertEquals("Інформація про #coursework: тема — Java and IRC; "
                                    + "учасники — alice, @bob, carol; кількість — 3.",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertNull(messages.poll(100, TimeUnit.MILLISECONDS));

                    client.getChannelInfo("#coursework");
                    assertInfoCommandsReceived(serverInput);
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void reportsChannelInfoWithoutTopic() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(5000L);

            try {
                try (Socket accepted = connectAndRegister(server, client, messages)) {
                    BufferedReader serverInput = serverInput(accepted);
                    client.getChannelInfo("#coursework");
                    assertInfoCommandsReceived(serverInput);
                    sendServerReplies(accepted, ":server 331 student #coursework :No topic is set\r\n"
                            + ":server 353 student = #coursework :alice @bob\r\n"
                            + ":server 366 student #coursework :End of /NAMES list\r\n"
                            + ":server 322 student #coursework 2 :course topic\r\n"
                            + ":server 323 student :End of /LIST\r\n");

                    assertEquals("Інформація про #coursework: тема — не встановлено; "
                                    + "учасники — alice, @bob; кількість — 2.",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertNull(messages.poll(100, TimeUnit.MILLISECONDS));
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void rejectsParallelChannelInfoRequestsAndAllowsRetryAfterReply() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(5000L);

            try {
                try (Socket accepted = connectAndRegister(server, client, messages)) {
                    BufferedReader serverInput = serverInput(accepted);
                    client.getChannelInfo("#coursework");
                    assertInfoCommandsReceived(serverInput);

                    IllegalStateException exception = assertThrows(IllegalStateException.class,
                            () -> client.getChannelInfo("#coursework"));
                    assertEquals("Запит інформації про канал уже виконується.", exception.getMessage());

                    sendServerReplies(accepted, ":server 332 student #coursework :Java and IRC\r\n"
                            + ":server 353 student = #coursework :alice\r\n"
                            + ":server 366 student #coursework :End of /NAMES list\r\n"
                            + ":server 322 student #coursework 1 :course topic\r\n"
                            + ":server 323 student :End of /LIST\r\n");
                    assertEquals("Інформація про #coursework: тема — Java and IRC; "
                                    + "учасники — alice; кількість — 1.",
                            messages.poll(2, TimeUnit.SECONDS));

                    client.getChannelInfo("#coursework");
                    assertInfoCommandsReceived(serverInput);
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void printsPartialInfoAndClearsRequestAfterTimeout() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(150L);

            try {
                try (Socket accepted = connectAndRegister(server, client, messages)) {
                    BufferedReader serverInput = serverInput(accepted);
                    client.getChannelInfo("#coursework");
                    sendServerReplies(accepted, ":server 332 student #coursework :Java and IRC\r\n"
                            + ":server 353 student = #coursework :alice @bob\r\n"
                            + ":server 366 student #coursework :End of /NAMES list\r\n");
                    assertInfoCommandsReceived(serverInput);

                    assertEquals("Інформація про #coursework: тема — Java and IRC; "
                                    + "учасники — alice, @bob; кількість — недоступно.",
                            messages.poll(2, TimeUnit.SECONDS));

                    client.getChannelInfo("#coursework");
                    assertInfoCommandsReceived(serverInput);
                }
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void clearsInfoRequestWhenSendingFailsWithIoException() throws Exception {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(5000L);
            client.setServer("127.0.0.1", server.getLocalPort());

            try {
                client.connect();
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = serverInput(accepted);
                    assertEquals("NICK student", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    sendServerReplies(accepted, ":server 001 student :Welcome\r\n");
                    client.readServerMessage();

                    accepted.setSoLinger(true, 0);
                }

                assertThrows(IOException.class, client::readServerMessage);
                assertThrows(IOException.class, () -> client.getChannelInfo("#coursework"));
                assertThrows(IOException.class, () -> client.getChannelInfo("#coursework"));
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void disconnectClearsActiveChannelInfoRequest() throws IOException {
        ConnectionManager.getInstance().disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(5000L);
            client.setServer("127.0.0.1", server.getLocalPort());

            try {
                client.connect();
                try (Socket firstConnection = server.accept()) {
                    firstConnection.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(firstConnection.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK student", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    firstConnection.getOutputStream().write(
                            ":server 001 student :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    firstConnection.getOutputStream().flush();
                    client.readServerMessage();

                    client.getChannelInfo("#coursework");
                    assertEquals("TOPIC #coursework", serverInput.readLine());
                    assertEquals("NAMES #coursework", serverInput.readLine());
                    assertEquals("LIST #coursework", serverInput.readLine());
                    client.disconnect();
                }

                client.connect();
                try (Socket secondConnection = server.accept()) {
                    secondConnection.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(secondConnection.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK student", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    secondConnection.getOutputStream().write(
                            ":server 001 student :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    secondConnection.getOutputStream().flush();
                    client.readServerMessage();

                    client.getChannelInfo("#coursework");
                    assertEquals("TOPIC #coursework", serverInput.readLine());
                    assertEquals("NAMES #coursework", serverInput.readLine());
                    assertEquals("LIST #coursework", serverInput.readLine());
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
                            () -> client.sendChannelMessage("coursework", "Hello"));
                    assertThrows(IllegalArgumentException.class,
                            () -> client.sendChannelMessage("#coursework", ""));
                    assertThrows(IllegalArgumentException.class,
                            () -> client.sendChannelMessage("#coursework", "   "));

                    client.sendChannelMessage("#coursework", "Привіт з Java!");

                    byte[] message = "PRIVMSG #coursework :Привіт з Java!\r\n"
                            .getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(message,
                            accepted.getInputStream().readNBytes(message.length));

                    client.sendChannelMessage("#other", "Hello other");

                    byte[] other = "PRIVMSG #other :Hello other\r\n"
                            .getBytes(StandardCharsets.UTF_8);
                    assertArrayEquals(other,
                            accepted.getInputStream().readNBytes(other.length));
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
                    List<String> joinedChannels = client.getChannels();
                    assertEquals(List.of("#coursework", "#other"), joinedChannels);

                    accepted.getOutputStream().write((
                            ":alice!~student@127.0.0.1 PART #other :leaving\r\n"
                                    + "PING :barrier\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :barrier", serverInput.readLine());
                    assertEquals(List.of("#coursework", "#other"), joinedChannels);
                    assertEquals(List.of("#coursework"), client.getChannels());

                    accepted.getOutputStream().write((
                            ":alice!~student@127.0.0.1 PART #coursework :leaving\r\n"
                                    + "PING :barrier-2\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("PONG :barrier-2", serverInput.readLine());
                    assertTrue(client.getChannels().isEmpty());
                }
            } finally {
                client.disconnect();
            }
            assertTrue(client.getChannels().isEmpty());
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

    private static Socket connectAndRegister(ServerSocket server, IrcClient client,
                                             LinkedBlockingQueue<String> messages) throws Exception {
        client.setServer("127.0.0.1", server.getLocalPort());
        client.connect();
        Socket accepted = server.accept();
        accepted.setSoTimeout(2000);
        BufferedReader serverInput = serverInput(accepted);
        assertEquals("NICK student", serverInput.readLine());
        assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());

        client.startReading(messages::add);
        sendServerReplies(accepted, ":server 001 student :Welcome\r\n");
        assertEquals("IRC-реєстрацію підтверджено.", messages.poll(2, TimeUnit.SECONDS));
        return accepted;
    }

    private static BufferedReader serverInput(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }

    private static void assertInfoCommandsReceived(BufferedReader serverInput) throws IOException {
        assertEquals("TOPIC #coursework", serverInput.readLine());
        assertEquals("NAMES #coursework", serverInput.readLine());
        assertEquals("LIST #coursework", serverInput.readLine());
    }

    private static void sendServerReplies(Socket socket, String replies) throws IOException {
        socket.getOutputStream().write(replies.getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();
    }
}