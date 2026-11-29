package ua.kpi.coursework.irc.transport;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class ConnectionManager {
    private static final ConnectionManager INSTANCE = new ConnectionManager();

    private Socket socket;
    private BufferedReader reader;
    private final Set<String> channels = new LinkedHashSet<>();

    private ConnectionManager() {
    }

    public static ConnectionManager getInstance() {
        return INSTANCE;
    }

    public synchronized void connect(String host, int port) throws IOException {
        if (isConnected()) {
            throw new IllegalStateException("З'єднання вже відкрите");
        }

        channels.clear();
        Socket newSocket = new Socket();
        try {
            newSocket.connect(new InetSocketAddress(host, port), 3000);
            BufferedReader newReader = new BufferedReader(
                    new InputStreamReader(newSocket.getInputStream(), StandardCharsets.UTF_8));
            socket = newSocket;
            reader = newReader;
        } catch (IOException | RuntimeException e) {
            try {
                newSocket.close();
            } catch (IOException closeException) {
                e.addSuppressed(closeException);
            }
            throw e;
        }
    }

    public void send(byte[] message) throws IOException {
        if (!isConnected()) {
            throw new IllegalStateException("З'єднання не відкрите");
        }

        socket.getOutputStream().write(message);
        socket.getOutputStream().flush();
    }

    public String readLine() throws IOException {
        if (reader == null) {
            throw new IllegalStateException("З'єднання не відкрите");
        }

        return reader.readLine();
    }

    public boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    public synchronized void addChannel(String channel) {
        channels.add(channel);
    }

    public synchronized void removeChannel(String channel) {
        channels.remove(channel);
    }

    public synchronized List<String> getChannels() {
        return List.copyOf(channels);
    }

    public synchronized void disconnect() throws IOException {
        if (socket == null) {
            reader = null;
            channels.clear();
            return;
        }

        try {
            socket.close();
        } finally {
            socket = null;
            reader = null;
            channels.clear();
        }
    }
}
