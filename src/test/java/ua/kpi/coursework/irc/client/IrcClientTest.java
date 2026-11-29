package ua.kpi.coursework.irc.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.transport.ConnectionManager;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrcClientTest {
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