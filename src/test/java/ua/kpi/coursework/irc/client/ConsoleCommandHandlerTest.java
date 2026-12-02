package ua.kpi.coursework.irc.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.settings.ProfileKey;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStore;
import ua.kpi.coursework.irc.settings.SettingsStoreException;
import ua.kpi.coursework.irc.transport.ConnectionManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleCommandHandlerTest {
    @Test
    void helpListsConnectCommand() {
        List<String> messages = new ArrayList<>();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);

        assertTrue(handler.handle("/help"));
        assertTrue(messages.contains("/connect - підключення до сервера"));
        assertTrue(messages.contains("/disconnect - закриття з’єднання без виходу"));
        assertTrue(messages.contains("/user <ім’я> <опис> - зміна даних користувача"));
        assertTrue(messages.contains("/join <канал> - приєднання до каналу"));
        assertTrue(messages.contains("/part <канал> - вихід із каналу"));
        assertTrue(messages.contains("/channels - список каналів"));
        assertTrue(messages.contains("/msg <канал> <текст> - надсилання повідомлення до каналу"));
    }

    @Test
    void sendsWholeMessageTextAndContinues() {
        List<String> messages = new ArrayList<>();
        List<String> sentMessages = new ArrayList<>();
        IrcClient client = new IrcClient() {
            @Override
            public void sendChannelMessage(String channel, String text) {
                sentMessages.add(channel + "|" + text);
            }
        };
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        assertTrue(handler.handle("/msg #coursework Привіт з Java!"));

        assertEquals(List.of("#coursework|Привіт з Java!"), sentMessages);
        assertEquals(List.of("Повідомлення до #coursework надіслано."), messages);
    }

    @Test
    void reportsMessageUsageWhenChannelOrTextIsMissing() {
        List<String> messages = new ArrayList<>();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);

        assertTrue(handler.handle("/msg"));
        assertTrue(handler.handle("/msg #coursework"));
        assertTrue(handler.handle("/msg #coursework   "));

        assertEquals(List.of(
                "Використання: /msg <канал> <текст>",
                "Використання: /msg <канал> <текст>",
                "Використання: /msg <канал> <текст>"), messages);
    }

    @Test
    void reportsRegistrationRequirementForInfoWhenNotRegistered() {
        List<String> messages = new ArrayList<>();
        IrcClient client = new IrcClient() {
            @Override
            public boolean isRegistered() {
                return false;
            }

            @Override
            public void getChannelInfo(String channel) {
                throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
            }
        };
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        assertTrue(handler.handle("/info #coursework"));

        assertEquals(List.of(
                "Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації."), messages);
    }

    @Test
    void reportsInfoRequestFailureWhenRegistered() {
        List<String> messages = new ArrayList<>();
        IrcClient client = new IrcClient() {
            @Override
            public boolean isRegistered() {
                return true;
            }

            @Override
            public void getChannelInfo(String channel) {
                throw new IllegalStateException("Запит інформації про канал вже активний.");
            }
        };
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        assertTrue(handler.handle("/info #coursework"));

        assertEquals(List.of("Запит інформації про канал вже активний."), messages);
    }

    @Test
    void sendsInfoCommandAndDisplaysServerSummaryOverLocalSocket() throws Exception {
        ConnectionManager.getInstance().disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient(5000L);
            client.setServer("127.0.0.1", server.getLocalPort());
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

            try {
                assertTrue(handler.handle("/connect"));
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK student", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    assertEquals("TCP-з’єднання встановлено.", messages.poll(2, TimeUnit.SECONDS));

                    accepted.getOutputStream().write(
                            ":server 001 student :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("IRC-реєстрацію підтверджено.", messages.poll(2, TimeUnit.SECONDS));

                    assertTrue(handler.handle("/info #coursework"));
                    assertEquals("Запит інформації про канал #coursework надіслано.",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertEquals("TOPIC #coursework", serverInput.readLine());
                    assertEquals("NAMES #coursework", serverInput.readLine());
                    assertEquals("LIST #coursework", serverInput.readLine());

                    accepted.getOutputStream().write((":server 332 student #coursework :Java and IRC\r\n"
                            + ":server 353 student = #coursework :alice @bob\r\n"
                            + ":server 353 student = #coursework :carol\r\n"
                            + ":server 366 student #coursework :End of /NAMES list\r\n"
                            + ":server 322 student #coursework 3 :course topic\r\n"
                            + ":server 323 student :End of /LIST\r\n").getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();

                    assertEquals("Інформація про #coursework: тема — Java and IRC; "
                                    + "учасники — alice, @bob, carol; кількість — 3.",
                            messages.poll(2, TimeUnit.SECONDS));
                    assertNull(messages.poll(100, TimeUnit.MILLISECONDS));

                    assertTrue(handler.handle("/info #coursework"));
                    assertEquals("Запит інформації про канал #coursework надіслано.",
                            messages.poll(2, TimeUnit.SECONDS));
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
    void reportsJoinUsageForMissingOrUnsupportedChannelAndContinues() {
        List<String> messages = new ArrayList<>();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);

        assertTrue(handler.handle("/join"));
        assertTrue(handler.handle("/join coursework"));

        assertEquals(List.of(
                "Використання: /join #канал",
                "Використання: /join #канал"), messages);
    }

    @Test
    void reportsRegistrationRequirementForJoinAndContinues() {
        List<String> messages = new ArrayList<>();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);

        assertTrue(handler.handle("/join #coursework"));

        assertEquals(List.of(
                "Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації."), messages);
    }

    @Test
    void reportsJoinSendFailureAndContinues() {
        List<String> messages = new ArrayList<>();
        IrcClient client = new IrcClient() {
            @Override
            public void joinChannel(String channel) throws IOException {
                throw new IOException("send failed");
            }
        };
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        assertTrue(handler.handle("/join #coursework"));

        assertEquals(List.of("Не вдалося надіслати запит на приєднання."), messages);
    }

    @Test
    void sendsJoinRequestAndContinues() {
        List<String> messages = new ArrayList<>();
        List<String> joinedChannels = new ArrayList<>();
        IrcClient client = new IrcClient() {
            @Override
            public void joinChannel(String channel) {
                joinedChannels.add(channel);
            }
        };
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        assertTrue(handler.handle("/join   #coursework"));

        assertEquals(List.of("#coursework"), joinedChannels);
        assertEquals(List.of("Запит на приєднання до #coursework надіслано."), messages);
    }

    @Test
    void reportsPartUsageAndRegistrationRequirementAndContinues() {
        List<String> messages = new ArrayList<>();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);

        assertTrue(handler.handle("/part"));
        assertTrue(handler.handle("/part coursework"));
        assertTrue(handler.handle("/part #coursework"));

        assertEquals(List.of(
                "Використання: /part #канал",
                "Використання: /part #канал",
                "Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації."), messages);
    }

    @Test
    void reportsPartSendFailureAndSendsPartRequest() {
        List<String> failureMessages = new ArrayList<>();
        IrcClient failingClient = new IrcClient() {
            @Override
            public void partChannel(String channel) throws IOException {
                throw new IOException("send failed");
            }
        };
        ConsoleCommandHandler failingHandler =
                new ConsoleCommandHandler(failingClient, failureMessages::add);

        assertTrue(failingHandler.handle("/part #coursework"));
        assertEquals(List.of("Не вдалося надіслати запит на вихід."), failureMessages);

        List<String> messages = new ArrayList<>();
        List<String> partedChannels = new ArrayList<>();
        IrcClient client = new IrcClient() {
            @Override
            public void partChannel(String channel) {
                partedChannels.add(channel);
            }
        };
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        assertTrue(handler.handle("/part   #coursework"));

        assertEquals(List.of("#coursework"), partedChannels);
        assertEquals(List.of("Запит на вихід із #coursework надіслано."), messages);
    }

    @Test
    void listsCurrentChannelsOrReportsEmptyList() {
        List<String> emptyMessages = new ArrayList<>();
        ConsoleCommandHandler emptyHandler =
                new ConsoleCommandHandler(new IrcClient(), emptyMessages::add);

        assertTrue(emptyHandler.handle("/channels"));
        assertEquals(List.of("Ви не приєднані до жодного каналу."), emptyMessages);

        List<String> messages = new ArrayList<>();
        IrcClient client = new IrcClient() {
            @Override
            public List<String> getChannels() {
                return List.of("#coursework", "#other");
            }
        };
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

        assertTrue(handler.handle("/channels"));
        assertEquals(List.of("Приєднані канали: #coursework, #other"), messages);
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
    void nickCommandSetsRegistrationNicknameAndRequestsPostRegistrationChange() throws Exception {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);

            try {
                assertTrue(handler.handle("/nick alice"));
                assertEquals("Нік оновлено.", messages.poll(2, TimeUnit.SECONDS));
                assertTrue(handler.handle("/connect"));

                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(2000);
                    BufferedReader serverInput = new BufferedReader(
                            new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                    assertEquals("NICK alice", serverInput.readLine());
                    assertEquals("USER student 0 * :IRC coursework", serverInput.readLine());
                    assertEquals("TCP-з’єднання встановлено.", messages.poll(2, TimeUnit.SECONDS));

                    accepted.getOutputStream().write(
                            ":server 001 alice :Welcome\r\n".getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                    assertEquals("IRC-реєстрацію підтверджено.", messages.poll(2, TimeUnit.SECONDS));

                    assertTrue(handler.handle("/nick alice2"));
                    assertEquals("NICK alice2", serverInput.readLine());
                    assertEquals("Запит на зміну ніку надіслано.", messages.poll(2, TimeUnit.SECONDS));
                }
            } finally {
                client.disconnect();
            }
        }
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

    @Test
    void serverCommandSelectsServerWithoutEditingProfile() {
        RecordingStore store = new RecordingStore();
        List<String> messages = new CopyOnWriteArrayList<>();
        IrcClient client = new IrcClient();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add, saver);

            assertTrue(handler.handle("/server irc.example.org 7000"));

            assertEquals("irc.example.org", client.settings().host());
            assertEquals(7000, client.settings().port());
            assertTrue(store.changes.isEmpty());
            assertEquals(List.of(new ProfileKey("default", "irc.example.org", 7000)),
                    store.remembered);
            assertEquals(List.of(
                    "Сервер вибрано: irc.example.org:7000.",
                    "Профіль для цього сервера не знайдено, використано початкові значення."),
                    messages);
        } finally {
            saver.close();
        }
    }

    @Test
    void serverCommandAppliesProfileStoredForTargetServer() {
        ProfileKey target = new ProfileKey("default", "irc.example.org", 7000);
        Settings saved = new Settings("irc.example.org", 7000, "saved-nick", "saved-user", "Saved");
        RecordingStore store = new RecordingStore() {
            @Override
            public Optional<Settings> load(ProfileKey key) {
                return key.equals(target) ? Optional.of(saved) : Optional.empty();
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        IrcClient client = new IrcClient();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add, saver);

            assertTrue(handler.handle("/server irc.example.org 7000"));

            assertEquals("saved-nick", client.settings().nickname());
            assertEquals("saved-user", client.settings().username());
            assertEquals("Saved", client.settings().realname());
            assertEquals(List.of(
                    "Сервер вибрано: irc.example.org:7000.",
                    "Профіль сервера завантажено."), messages);
        } finally {
            saver.close();
        }
    }

    @Test
    void serverCommandReportsProfileLoadFailureAndKeepsDefaults() {
        RecordingStore store = new RecordingStore() {
            @Override
            public Optional<Settings> load(ProfileKey key) throws SettingsStoreException {
                throw new SettingsStoreException("db is down");
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        IrcClient client = new IrcClient();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add, saver);

            assertTrue(handler.handle("/server irc.example.org 7000"));

            assertEquals("irc.example.org", client.settings().host());
            assertEquals("student", client.settings().nickname());
            assertEquals(3, messages.size());
            assertEquals("Сервер вибрано: irc.example.org:7000.", messages.get(0));
            assertTrue(messages.get(1).contains("початкові значення"));
            assertTrue(messages.get(2).contains("db is down"));
        } finally {
            saver.close();
        }
    }

    @Test
    void rejectsServerChangeWhileConnected() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            IrcClient client = new IrcClient();
            client.setServer("127.0.0.1", server.getLocalPort());
            List<String> messages = new ArrayList<>();
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add);
            try {
                assertTrue(handler.handle("/connect"));
                assertTrue(handler.handle("/server other.example.org 7000"));

                assertEquals("127.0.0.1", client.settings().host());
                assertTrue(messages.contains("Спочатку виконайте /disconnect."));
            } finally {
                client.disconnect();
            }
        }
    }

    @Test
    void userCommandUpdatesSettingsAndPersistsOnlyUserFields() {
        RecordingStore store = new RecordingStore();
        List<String> messages = new CopyOnWriteArrayList<>();
        IrcClient client = new IrcClient();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add, saver);

            assertTrue(handler.handle("/user alice_u Alice Wonderland"));
            assertTrue(saver.awaitIdle(Duration.ofSeconds(2)));

            assertEquals("alice_u", client.settings().username());
            assertEquals("Alice Wonderland", client.settings().realname());
            assertEquals(List.of(SettingsChange.user("alice_u", "Alice Wonderland")), store.changes);
            assertEquals(List.of("Дані користувача збережено."), messages);
        } finally {
            saver.close();
        }
    }

    @Test
    void nickCommandBeforeConnectPersistsNickname() {
        RecordingStore store = new RecordingStore();
        List<String> messages = new CopyOnWriteArrayList<>();
        IrcClient client = new IrcClient();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            ConsoleCommandHandler handler = new ConsoleCommandHandler(client, messages::add, saver);

            assertTrue(handler.handle("/nick alice"));
            assertTrue(saver.awaitIdle(Duration.ofSeconds(2)));

            assertEquals("alice", client.settings().nickname());
            assertEquals(List.of(SettingsChange.nickname("alice")), store.changes);
            assertEquals(List.of("Нік збережено."), messages);
        } finally {
            saver.close();
        }
    }

    @Test
    void reportsDisconnectWhenConnectionIsNotOpen() {
        List<String> messages = new ArrayList<>();
        ConsoleCommandHandler handler = new ConsoleCommandHandler(new IrcClient(), messages::add);

        assertTrue(handler.handle("/disconnect"));

        assertEquals(List.of("З’єднання не відкрито."), messages);
    }

    @Test
    void disconnectClosesConnectionAndKeepsApplicationRunning() throws IOException {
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

                assertTrue(handler.handle("/disconnect"));

                assertFalse(manager.isConnected());
                assertTrue(handler.handle("/foo"));
            } finally {
                client.disconnect();
            }
        }

        assertEquals(List.of("TCP-з’єднання встановлено.", "З’єднання закрито.", "Невідома команда."),
                messages);
    }

    private static final ProfileKey KEY =
            new ProfileKey("default", Settings.DEFAULT_HOST, Settings.DEFAULT_PORT);

    private static class RecordingStore implements SettingsStore {
        private final List<SettingsChange> changes = new CopyOnWriteArrayList<>();
        private final List<ProfileKey> keys = new CopyOnWriteArrayList<>();
        private final List<ProfileKey> remembered = new CopyOnWriteArrayList<>();
        private volatile Settings current = Settings.defaults();
        private volatile ProfileKey currentKey = KEY;

        @Override
        public Optional<Settings> load(ProfileKey key) throws SettingsStoreException {
            return key.equals(currentKey) ? Optional.of(current) : Optional.empty();
        }

        @Override
        public Optional<Settings> loadLastSelected(String owner) {
            return Optional.of(current);
        }

        @Override
        public void rememberServer(ProfileKey key) {
            remembered.add(key);
        }

        @Override
        public Settings save(ProfileKey key, Settings settings) {
            currentKey = key;
            current = settings;
            return current;
        }

        @Override
        public Settings update(ProfileKey key, SettingsChange change)
                throws SettingsStoreException {
            keys.add(key);
            changes.add(change);
            if (!key.equals(currentKey)) {
                current = Settings.defaults().withServer(key.host(), key.port());
                currentKey = key;
            }
            current = change.applyTo(current);
            return current;
        }
    }
}