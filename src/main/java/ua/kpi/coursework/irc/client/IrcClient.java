package ua.kpi.coursework.irc.client;

import java.io.IOException;
import java.util.List;

import ua.kpi.coursework.irc.protocol.IrcMessage;
import ua.kpi.coursework.irc.protocol.IrcMessageBuilder;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.transport.ConnectionManager;
import ua.kpi.coursework.irc.ui.MessageOutput;

public class IrcClient {
    private volatile Settings settings = Settings.defaults();
    private volatile boolean registered;
    private volatile String registeredNickname;
    private volatile MessageOutput output;
    private Thread readerThread;

    public void setServer(String host, int port) {
        settings = new Settings(host, port, settings.nickname());
    }

    public void setNickname(String nickname) {
        settings = new Settings(settings.host(), settings.port(), nickname);
    }

    public void requestNicknameChange(String nickname) throws IOException {
        Settings requestedSettings = new Settings(settings.host(), settings.port(), nickname);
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
        byte[] nicknameMessage = new IrcMessageBuilder("NICK")
                .parameter(settings.nickname())
                .build();
        byte[] userMessage = new IrcMessageBuilder("USER")
                .parameter("student")
                .parameter("0")
                .parameter("*")
                .trailing("IRC coursework")
                .build();

        ConnectionManager connectionManager = ConnectionManager.getInstance();
        connectionManager.connect(settings.host(), settings.port());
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

    public boolean isRegistered() {
        return registered;
    }

    public void joinChannel(String channel) throws IOException {
        if (!"#coursework".equals(channel)) {
            throw new IllegalArgumentException("Підтримується лише канал #coursework.");
        }
        if (!isRegistered()) {
            throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
        }

        byte[] joinMessage = new IrcMessageBuilder("JOIN")
                .parameter(channel)
                .build();
        ConnectionManager.getInstance().send(joinMessage);
    }

    public void partChannel(String channel) throws IOException {
        if (!"#coursework".equals(channel)) {
            throw new IllegalArgumentException("Підтримується лише канал #coursework.");
        }
        if (!isRegistered()) {
            throw new IllegalStateException("IRC-реєстрацію ще не підтверджено.");
        }

        byte[] partMessage = new IrcMessageBuilder("PART")
                .parameter(channel)
                .build();
        ConnectionManager.getInstance().send(partMessage);
    }

    public List<String> getChannels() {
        return ConnectionManager.getInstance().getChannels();
    }

    public void sendChannelMessage(String channel, String text) throws IOException {
        if (!"#coursework".equals(channel)) {
            throw new IllegalArgumentException("Підтримується лише канал #coursework.");
        }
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

        IrcMessage message = IrcMessage.parse(line);
        if (message.command().equals("PING")) {
            if (message.params().isEmpty()) {
                return;
            }

            String token = message.params().get(0);
            if (token.isEmpty()) {
                return;
            }

            byte[] pong = new IrcMessageBuilder("PONG").trailing(token).build();
            connectionManager.send(pong);
            return;
        }

        if (message.command().equals("001")) {
            if (!registered) {
                if (!message.params().isEmpty()) {
                    registeredNickname = message.params().get(0);
                }
                registered = true;
                MessageOutput currentOutput = output;
                if (currentOutput != null) {
                    currentOutput.writeLine("IRC-реєстрацію підтверджено.");
                }
            }
            return;
        }

        if (message.command().equals("433") && registered) {
            MessageOutput currentOutput = output;
            if (currentOutput != null) {
                currentOutput.writeLine("Нік зайнятий.");
            }
            return;
        }

        if (message.command().equals("NICK") && isOwnEvent(message) && !message.params().isEmpty()) {
            String nickname = message.params().get(0);
            if (!nickname.isBlank() && nickname.chars().noneMatch(Character::isWhitespace)) {
                settings = new Settings(settings.host(), settings.port(), nickname);
                registeredNickname = nickname;
                MessageOutput currentOutput = output;
                if (currentOutput != null) {
                    currentOutput.writeLine("Нік змінено на " + nickname + ".");
                }
            }
            return;
        }

        if (message.command().equals("JOIN") && isOwnEvent(message) && !message.params().isEmpty()) {
            String channel = message.params().get(0);
            connectionManager.addChannel(channel);
            MessageOutput currentOutput = output;
            if (currentOutput != null) {
                currentOutput.writeLine("Ви приєдналися до каналу " + channel + ".");
            }
        }

        if (message.command().equals("PART") && isOwnEvent(message) && !message.params().isEmpty()) {
            connectionManager.removeChannel(message.params().get(0));
        }

        if (message.command().equals("PRIVMSG")
                && message.prefix() != null
                && message.params().size() >= 2) {
            int nicknameEnd = message.prefix().indexOf('!');
            String nickname = nicknameEnd >= 0
                    ? message.prefix().substring(0, nicknameEnd)
                    : message.prefix();
            MessageOutput currentOutput = output;
            if (currentOutput != null) {
                currentOutput.writeLine("[" + message.params().get(0) + "] " + nickname + ": "
                        + message.params().get(1));
            }
        }
    }

    private boolean isOwnEvent(IrcMessage message) {
        if (registeredNickname == null || message.prefix() == null) {
            return false;
        }

        return registeredNickname.equals(nicknameFromPrefix(message.prefix()));
    }

    private String nicknameFromPrefix(String prefix) {
        int nicknameEnd = prefix.indexOf('!');
        return nicknameEnd >= 0 ? prefix.substring(0, nicknameEnd) : prefix;
    }

    public void disconnect() throws IOException {
        Thread currentReader;
        synchronized (this) {
            currentReader = readerThread;
        }

        try {
            ConnectionManager.getInstance().disconnect();
        } finally {
            registered = false;
            registeredNickname = null;
            if (currentReader != null && currentReader != Thread.currentThread()) {
                try {
                    currentReader.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}