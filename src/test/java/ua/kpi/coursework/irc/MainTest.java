package ua.kpi.coursework.irc;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStore;
import ua.kpi.coursework.irc.settings.SettingsStoreException;
import ua.kpi.coursework.irc.transport.ConnectionManager;
import ua.kpi.coursework.irc.ui.ScriptUiFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MainTest {
    @Test
    void stopsReadingCommandsAfterQuit() throws IOException {
        ScriptUiFactory factory = new ScriptUiFactory(List.of("/foo", "/quit", "/foo"));

        Main.run(factory);

        assertEquals(List.of("Невідома команда.", "Роботу завершено."), factory.messages());
    }

    @Test
    void disconnectsAfterQuitAndEndOfInput() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            for (List<String> commands : List.of(List.of("/quit"), List.<String>of())) {
                manager.connect("127.0.0.1", server.getLocalPort());
                Main.run(new ScriptUiFactory(commands));
                assertFalse(manager.isConnected());
            }
        } finally {
            manager.disconnect();
        }
    }

    @Test
    void appliesStoredSettingsAndCliOverridesToRegistration() throws IOException {
        ConnectionManager manager = ConnectionManager.getInstance();
        manager.disconnect();

        try (ServerSocket server = new ServerSocket(0)) {
            Settings stored = new Settings(
                    "127.0.0.1", server.getLocalPort(), "stored-nick", "stored-user", "Stored Real Name");
            SettingsStore store = new SettingsStore() {
                @Override
                public Optional<Settings> load() {
                    return Optional.of(stored);
                }

                @Override
                public void save(Settings settings) {
                    throw new UnsupportedOperationException("not used in this test");
                }

                @Override
                public Settings update(SettingsChange change) {
                    return change.applyTo(stored);
                }
            };
            LaunchOptions options = LaunchOptions.parse(new String[]{"--nick", "cli-nick"}, Map.of());

            Main.run(new ScriptUiFactory(List.of("/connect", "/quit")), options, store);

            try (Socket accepted = server.accept()) {
                accepted.setSoTimeout(2000);
                BufferedReader serverInput = new BufferedReader(
                        new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                assertEquals("NICK cli-nick", serverInput.readLine());
                assertEquals("USER stored-user 0 * :Stored Real Name", serverInput.readLine());
            }
        } finally {
            manager.disconnect();
        }
    }

    @Test
    void reportsUnavailableStoreAndContinuesWithDefaults() throws IOException {
        ScriptUiFactory factory = new ScriptUiFactory(List.of("/foo", "/quit"));
        SettingsStore failingStore = new SettingsStore() {
            @Override
            public Optional<Settings> load() throws SettingsStoreException {
                throw new SettingsStoreException("db is down");
            }

            @Override
            public void save(Settings settings) {
                throw new UnsupportedOperationException("not used in this test");
            }

            @Override
            public Settings update(SettingsChange change) {
                throw new UnsupportedOperationException("not used in this test");
            }
        };

        Main.run(factory, LaunchOptions.parse(new String[0], Map.of()), failingStore);

        assertEquals("Не вдалося завантажити збережені налаштування: db is down",
                factory.messages().get(0));
        assertEquals("Невідома команда.", factory.messages().get(1));
    }

    @Test
    void savesSettingsChangesBeforeQuit() throws IOException {
        RecordingStore store = new RecordingStore();
        ScriptUiFactory factory = new ScriptUiFactory(List.of(
                "/nick saved-nick",
                "/user new_user New Real Name",
                "/quit"));

        Main.run(factory, LaunchOptions.parse(new String[0], Map.of()), store);

        assertEquals("saved-nick", store.current.nickname());
        assertEquals("new_user", store.current.username());
        assertEquals("New Real Name", store.current.realname());
        assertEquals(List.of(
                SettingsChange.nickname("saved-nick"),
                SettingsChange.user("new_user", "New Real Name")), store.changes);
        assertEquals(List.of(
                "Нік збережено.",
                "Дані користувача збережено.",
                "Роботу завершено."), factory.messages());
    }

    private static class RecordingStore implements SettingsStore {
        private final List<SettingsChange> changes = new CopyOnWriteArrayList<>();
        private volatile Settings current = Settings.defaults();

        @Override
        public Optional<Settings> load() {
            return Optional.of(current);
        }

        @Override
        public void save(Settings settings) {
            current = settings;
        }

        @Override
        public Settings update(SettingsChange change) {
            changes.add(change);
            current = change.applyTo(current);
            return current;
        }
    }
}
