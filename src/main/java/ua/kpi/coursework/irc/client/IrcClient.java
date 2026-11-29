package ua.kpi.coursework.irc.client;

import java.io.IOException;

import ua.kpi.coursework.irc.protocol.IrcMessage;
import ua.kpi.coursework.irc.protocol.IrcMessageBuilder;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.transport.ConnectionManager;
import ua.kpi.coursework.irc.ui.MessageOutput;

public class IrcClient {
    private Settings settings = Settings.defaults();
    private volatile boolean registered;
    private volatile MessageOutput output;
    private Thread readerThread;

    public void setServer(String host, int port) {
        settings = new Settings(host, port, settings.nickname());
    }

    public void setNickname(String nickname) {
        settings = new Settings(settings.host(), settings.port(), nickname);
    }

    public void connect() throws IOException {
        registered = false;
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
                registered = true;
                MessageOutput currentOutput = output;
                if (currentOutput != null) {
                    currentOutput.writeLine("IRC-реєстрацію підтверджено.");
                }
            }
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
            registered = false;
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