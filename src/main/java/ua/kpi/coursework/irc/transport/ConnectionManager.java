package ua.kpi.coursework.irc.transport;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public final class ConnectionManager {
    private static final ConnectionManager INSTANCE = new ConnectionManager();

    private Socket socket;
    private BufferedReader reader;

    private ConnectionManager() {
    }

    public static ConnectionManager getInstance() {
        return INSTANCE;
    }

    public void connect(String host, int port) throws IOException {
        if (isConnected()) {
            throw new IllegalStateException("З'єднання вже відкрите");
        }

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

    public void disconnect() throws IOException {
        if (socket == null) {
            reader = null;
            return;
        }

        try {
            socket.close();
        } finally {
            socket = null;
            reader = null;
        }
    }
}
