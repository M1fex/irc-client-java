package ua.kpi.coursework.irc.client;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import ua.kpi.coursework.irc.chat.ChatChannel;
import ua.kpi.coursework.irc.chat.ChatServer;
import ua.kpi.coursework.irc.protocol.IrcMessage;
import ua.kpi.coursework.irc.protocol.IrcMessageBuilder;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.transport.ConnectionManager;
import ua.kpi.coursework.irc.ui.MessageOutput;

public class IrcClient extends IncomingProcessor {
    private final long infoTimeoutMillis;

    private volatile Settings settings = Settings.defaults();
    private volatile boolean registered;
    private volatile String registeredNickname;
    private volatile MessageOutput output;
    private volatile Consumer<SettingsChange> settingsChangeListener = change -> { };
    private volatile Runnable disconnectListener = () -> { };
    private Thread readerThread;

    private final ChatServer chat = new ChatServer("irc");
    private final Object infoLock = new Object();
    private ChannelInfoRequest activeInfoRequest;
    private ScheduledFuture<?> activeInfoTimeout;
    private final ScheduledExecutorService infoScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "irc-info-timeout");
                thread.setDaemon(true);
                return thread;
            });

    public IrcClient() {
        this(Settings.defaults(), 3000L);
    }

    IrcClient(long infoTimeoutMillis) {
        this(Settings.defaults(), infoTimeoutMillis);
    }

    public IrcClient(Settings settings) {
        this(settings, 3000L);
    }

    IrcClient(Settings settings, long infoTimeoutMillis) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.infoTimeoutMillis = infoTimeoutMillis;
    }

    /** Замінює активні налаштування, наприклад після завантаження профілю. */
    public synchronized void applySettings(Settings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /**
     * Застосовує профіль вибраного сервера, лише якщо користувач не змінив
     * налаштування, доки тривав запис.
     */
    public synchronized void applySettingsIfCurrent(Settings expected, Settings updated) {
        if (settings.equals(expected)) {
            settings = Objects.requireNonNull(updated, "updated");
        }
    }

    public Settings settings() {
        return settings;
    }

    /** Отримує підтверджені зміни, які треба зберегти у профілі. */
    public void setSettingsChangeListener(Consumer<SettingsChange> listener) {
        this.settingsChangeListener = Objects.requireNonNull(listener, "listener");
    }

    /** Повідомляє про закриття з'єднання, зокрема через обрив зв'язку. */
    public void setDisconnectListener(Runnable listener) {
        this.disconnectListener = Objects.requireNonNull(listener, "listener");
    }

    public synchronized void setServer(String host, int port) {
        settings = settings.withServer(host, port);
    }

    public synchronized void setNickname(String nickname) {
        settings = settings.withNickname(nickname);
    }

    public synchronized void setUser(String username, String realname) {
        settings = settings.withUser(username, realname);
    }

    /** @return Composite-дерево каналів і учасників поточного сеансу */
    public ChatServer chatServer() {
        return chat;
    }

    public void requestNicknameChange(String nickname) throws IOException {
        Settings requestedSettings = settings.withNickname(nickname);
        if (!isRegistered()) {
            throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
        }

        byte[] nicknameMessage = new IrcMessageBuilder("NICK")
                .parameter(requestedSettings.nickname())
                .build();
        ConnectionManager.getInstance().send(nicknameMessage);
    }

    public void connect() throws IOException {
        registered = false;
        registeredNickname = null;
        chat.clearChannels();

        Settings current = settings;
        byte[] nicknameMessage = new IrcMessageBuilder("NICK")
                .parameter(current.nickname())
                .build();
        byte[] userMessage = new IrcMessageBuilder("USER")
                .parameter(current.username())
                .parameter("0")
                .parameter("*")
                .trailing(current.realname())
                .build();

        ConnectionManager connectionManager = ConnectionManager.getInstance();
        connectionManager.connect(current.host(), current.port());
        try {
            connectionManager.send(nicknameMessage);
            connectionManager.send(userMessage);
        } catch (IOException e) {
            try {
                connectionManager.disconnect();
            } catch (IOException closeException) {
                e.addSuppressed(closeException);
            }
            throw e;
        }
    }

    public void disconnect() throws IOException {
        Thread currentReader;
        synchronized (this) {
            currentReader = readerThread;
        }

        try {
            ConnectionManager.getInstance().disconnect();
        } finally {
            clearActiveInfoRequest(null);
            registered = false;
            registeredNickname = null;
            chat.clearChannels();
            try {
                disconnectListener.run();
            } catch (RuntimeException ignored) {
                // Слухач не повинен заважати закриттю з'єднання.
            }
            if (currentReader != null && currentReader != Thread.currentThread()) {
                try {
                    currentReader.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    public boolean isRegistered() {
        return registered;
    }

    public boolean isConnected() {
        return ConnectionManager.getInstance().isConnected();
    }

    public void joinChannel(String channel) throws IOException {
        validateChannelName(channel);
        if (!isRegistered()) {
            throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
        }

        byte[] joinMessage = new IrcMessageBuilder("JOIN")
                .parameter(channel)
                .build();
        ConnectionManager.getInstance().send(joinMessage);
    }

    public void partChannel(String channel) throws IOException {
        validateChannelName(channel);
        if (!isRegistered()) {
            throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
        }

        byte[] partMessage = new IrcMessageBuilder("PART")
                .parameter(channel)
                .build();
        ConnectionManager.getInstance().send(partMessage);
    }

    public List<String> getChannels() {
        return chat.channelNames();
    }

    public void getChannelInfo(String channel) throws IOException {
        validateChannelName(channel);
        if (!isRegistered()) {
            throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
        }

        ChannelInfoRequest request;
        synchronized (infoLock) {
            if (activeInfoRequest != null) {
                throw new IllegalStateException("Запит інформації про канал уже виконується.");
            }

            request = new ChannelInfoRequest(channel);
            activeInfoRequest = request;
            activeInfoTimeout = infoScheduler.schedule(
                    () -> handleInfoTimeout(request),
                    infoTimeoutMillis,
                    TimeUnit.MILLISECONDS);
        }

        try {
            ConnectionManager connectionManager = ConnectionManager.getInstance();
            connectionManager.send(new IrcMessageBuilder("TOPIC").parameter(channel).build());
            connectionManager.send(new IrcMessageBuilder("NAMES").parameter(channel).build());
            connectionManager.send(new IrcMessageBuilder("LIST").parameter(channel).build());
        } catch (IOException e) {
            clearActiveInfoRequest(request);
            throw e;
        }
    }

    public void sendChannelMessage(String channel, String text) throws IOException {
        validateChannelName(channel);
        if (!isRegistered()) {
            throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Текст повідомлення не може бути порожнім.");
        }

        byte[] message = new IrcMessageBuilder("PRIVMSG")
                .parameter(channel)
                .trailing(text)
                .build();
        ConnectionManager.getInstance().send(message);
    }

    public synchronized void startReading(MessageOutput output) {
        this.output = output;
        if (readerThread != null && readerThread.isAlive()) {
            return;
        }

        readerThread = new Thread(() -> {
            try {
                while (ConnectionManager.getInstance().isConnected()) {
                    readServerMessage();
                }
            } catch (IOException e) {
                try {
                    disconnect();
                } catch (IOException closeException) {
                    e.addSuppressed(closeException);
                }
            } finally {
                synchronized (IrcClient.this) {
                    if (readerThread == Thread.currentThread()) {
                        readerThread = null;
                    }
                }
            }
        }, "irc-server-reader");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    public void readServerMessage() throws IOException {
        ConnectionManager connectionManager = ConnectionManager.getInstance();
        String line = connectionManager.readLine();
        if (line == null) {
            disconnect();
            return;
        }
        process(IrcMessage.parse(line));
    }

    @Override
    protected void handlePing(IrcMessage message) {
        if (message.params().isEmpty()) {
            return;
        }
        String token = message.params().get(0);
        if (token.isEmpty()) {
            return;
        }
        try {
            ConnectionManager.getInstance().send(
                    new IrcMessageBuilder("PONG").trailing(token).build());
        } catch (IOException e) {
            try {
                disconnect();
            } catch (IOException closeException) {
                e.addSuppressed(closeException);
            }
        }
    }

    @Override
    protected void handleTextCommand(IrcMessage message) {
        switch (message.command()) {
            case "NICK" -> handleNicknameEvent(message);
            case "JOIN" -> handleJoinEvent(message);
            case "PART" -> handlePartEvent(message);
            case "QUIT" -> handleQuitEvent(message);
            case "KICK" -> handleKickEvent(message);
            case "PRIVMSG" -> handlePrivateMessage(message);
            default -> {
                // Інші текстові команди цього клієнта не змінюють стан.
            }
        }
    }

    @Override
    protected void handleNumericReply(IrcMessage message) {
        switch (message.command()) {
            case "001" -> {
                if (!registered) {
                    if (!message.params().isEmpty()) {
                        registeredNickname = message.params().get(0);
                    }
                    registered = true;
                    writeLine("IRC-реєстрацію підтверджено.");
                }
                return;
            }
            case "433" -> {
                writeLine("Нік зайнятий.");
                return;
            }
            case "353" -> {
                if (message.params().size() >= 4) {
                    chat.addMembers(message.params().get(2), message.params().get(3));
                }
            }
            default -> {
                // Нижче обробляються відповіді активного запиту /info.
            }
        }
        handleChannelInfoReply(message);
    }

    private void handleNicknameEvent(IrcMessage message) {
        if (message.params().isEmpty()) {
            return;
        }
        String nickname = message.params().get(0);
        if (nickname.isBlank() || nickname.chars().anyMatch(Character::isWhitespace)) {
            return;
        }
        if (isOwnEvent(message)) {
            String oldNickname = registeredNickname;
            settings = settings.withNickname(nickname);
            registeredNickname = nickname;
            if (oldNickname != null) {
                chat.renameMember(oldNickname, nickname);
            }
            settingsChangeListener.accept(SettingsChange.nickname(nickname));
            writeLine("Нік змінено на " + nickname + ".");
        } else if (isUserEvent(message)) {
            chat.renameMember(nicknameFromPrefix(message.prefix()), nickname);
        }
    }

    private void handleJoinEvent(IrcMessage message) {
        if (message.params().isEmpty()) {
            return;
        }
        String channel = message.params().get(0);
        if (isOwnEvent(message)) {
            chat.joinChannel(channel);
            if (registeredNickname != null) {
                chat.addMember(channel, registeredNickname);
            }
            writeLine("Ви приєдналися до каналу " + channel + ".");
        } else if (isUserEvent(message)) {
            chat.addMember(channel, nicknameFromPrefix(message.prefix()));
        }
    }

    private void handlePartEvent(IrcMessage message) {
        if (message.params().isEmpty()) {
            return;
        }
        String channel = message.params().get(0);
        if (isOwnEvent(message)) {
            chat.partChannel(channel);
        } else if (isUserEvent(message)) {
            chat.removeMember(channel, nicknameFromPrefix(message.prefix()));
        }
    }

    private void handleQuitEvent(IrcMessage message) {
        if (isUserEvent(message)) {
            chat.removeMemberEverywhere(nicknameFromPrefix(message.prefix()));
        }
    }

    private void handleKickEvent(IrcMessage message) {
        if (message.params().size() < 2) {
            return;
        }
        String channel = message.params().get(0);
        String target = message.params().get(1);
        if (registeredNickname != null
                && registeredNickname.equalsIgnoreCase(target)) {
            chat.partChannel(channel);
        } else {
            chat.removeMember(channel, target);
        }
    }

    private void handlePrivateMessage(IrcMessage message) {
        if (message.prefix() == null || message.params().size() < 2) {
            return;
        }
        String nickname = nicknameFromPrefix(message.prefix());
        writeLine("[" + message.params().get(0) + "] " + nickname + ": "
                + message.params().get(1));
    }

    private void handleChannelInfoReply(IrcMessage message) {
        String summaryToPrint = null;

        synchronized (infoLock) {
            if (activeInfoRequest == null) {
                return;
            }

            List<String> params = message.params();
            switch (message.command()) {
                case "331" -> {
                    if (params.size() >= 2 && activeInfoRequest.matchesChannel(params.get(1))) {
                        activeInfoRequest.setNoTopic();
                    }
                }
                case "332" -> {
                    if (params.size() >= 3 && activeInfoRequest.matchesChannel(params.get(1))) {
                        activeInfoRequest.setTopic(params.get(2));
                    }
                }
                case "353" -> {
                    if (params.size() >= 4 && activeInfoRequest.matchesChannel(params.get(2))) {
                        activeInfoRequest.addMembers(params.get(3));
                    }
                }
                case "366" -> {
                    if (params.size() >= 2 && activeInfoRequest.matchesChannel(params.get(1))) {
                        activeInfoRequest.markNamesComplete();
                    }
                }
                case "322" -> {
                    if (params.size() >= 3 && activeInfoRequest.matchesChannel(params.get(1))) {
                        try {
                            activeInfoRequest.setMemberCount(Integer.parseInt(params.get(2)));
                        } catch (NumberFormatException ignored) {
                            // Залишимо memberCount як null -> "недоступно"
                        }
                    }
                }
                case "323" -> activeInfoRequest.markListComplete();
                default -> {
                    return;
                }
            }

            if (activeInfoRequest.isComplete()) {
                summaryToPrint = activeInfoRequest.formatSummary();
                clearActiveInfoRequestLocked();
            }
        }

        if (summaryToPrint != null) {
            writeLine(summaryToPrint);
        }
    }

    private void handleInfoTimeout(ChannelInfoRequest expected) {
        String summaryToPrint = null;
        synchronized (infoLock) {
            if (activeInfoRequest != expected) {
                return;
            }
            summaryToPrint = activeInfoRequest.formatSummary();
            clearActiveInfoRequestLocked();
        }
        writeLine(summaryToPrint);
    }

    private void clearActiveInfoRequest(ChannelInfoRequest expected) {
        synchronized (infoLock) {
            if (expected != null && activeInfoRequest != expected) {
                return;
            }
            clearActiveInfoRequestLocked();
        }
    }

    private void clearActiveInfoRequestLocked() {
        if (activeInfoTimeout != null) {
            activeInfoTimeout.cancel(false);
        }
        activeInfoTimeout = null;
        activeInfoRequest = null;
    }

    private void writeLine(String text) {
        MessageOutput currentOutput = output;
        if (currentOutput != null) {
            currentOutput.writeLine(text);
        }
    }

    private boolean isOwnEvent(IrcMessage message) {
        if (registeredNickname == null || message.prefix() == null) {
            return false;
        }
        return registeredNickname.equals(nicknameFromPrefix(message.prefix()));
    }

    private boolean isUserEvent(IrcMessage message) {
        return message.prefix() != null && message.prefix().indexOf('!') > 0;
    }

    private String nicknameFromPrefix(String prefix) {
        int nicknameEnd = prefix.indexOf('!');
        return nicknameEnd >= 0 ? prefix.substring(0, nicknameEnd) : prefix;
    }

    private static void validateChannelName(String channel) {
        if (channel == null
                || channel.length() < 2
                || !channel.startsWith("#")
                || channel.contains(" ")
                || channel.contains(",")
                || channel.indexOf('\r') >= 0
                || channel.indexOf('\n') >= 0
                || channel.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Некоректна назва каналу.");
        }
    }
}
