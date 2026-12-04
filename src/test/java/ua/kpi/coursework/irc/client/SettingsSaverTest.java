package ua.kpi.coursework.irc.client;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.settings.ProfileKey;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStore;
import ua.kpi.coursework.irc.settings.SettingsStoreException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsSaverTest {

    private static final ProfileKey KEY =
            new ProfileKey("alice", "irc.example.org", 6667);

    @Test
    void savesChangeAndReportsSuccessOnlyAfterStoreResponse() {
        RecordingStore store = new RecordingStore();
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");

            assertTrue(saver.awaitIdle(Duration.ofSeconds(2)));
            assertEquals(List.of(new Change(KEY, SettingsChange.nickname("alice2"))),
                    store.changes);
            assertEquals("alice2", store.current.nickname());
            assertEquals(List.of("Нік збережено."), messages);
        } finally {
            saver.close();
        }
    }

    @Test
    void reportsStoreFailureAndKeepsRunning() {
        RecordingStore store = new RecordingStore() {
            @Override
            public Settings update(ProfileKey key, SettingsChange change)
                    throws SettingsStoreException {
                throw new SettingsStoreException("db is down");
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");

            assertTrue(saver.awaitIdle(Duration.ofSeconds(2)));
            assertEquals(List.of("Не вдалося зберегти налаштування: db is down"), messages);
        } finally {
            saver.close();
        }
    }

    @Test
    void closeWaitsForQueuedWrite() {
        RecordingStore store = new RecordingStore() {
            @Override
            public Settings update(ProfileKey key, SettingsChange change)
                    throws SettingsStoreException {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.update(key, change);
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");
        saver.close();

        assertEquals("alice2", store.current.nickname());
        assertEquals(List.of("Нік збережено."), messages);
    }

    @Test
    void rejectsNewChangeAfterClose() {
        RecordingStore store = new RecordingStore();
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        saver.close();
        saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");

        assertTrue(store.changes.isEmpty());
        assertEquals(List.of("Зміни не збережено: застосунок завершується."), messages);
    }

    @Test
    void serverChangeSwitchesKeyForFollowingChanges() {
        RecordingStore store = new RecordingStore();
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            saver.save(SettingsChange.server("other.example.org", 7000), "Сервер збережено.");
            saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");

            assertTrue(saver.awaitIdle(Duration.ofSeconds(2)));
            ProfileKey other = new ProfileKey("alice", "other.example.org", 7000);
            assertEquals(List.of(
                    new Change(other, SettingsChange.server("other.example.org", 7000)),
                    new Change(other, SettingsChange.nickname("alice2"))), store.changes);
            assertEquals(other, saver.key());
        } finally {
            saver.close();
        }
    }

    @Test
    void selectServerLoadsExistingProfileAndRemembersSelection() {
        ProfileKey target = new ProfileKey("alice", "other.example.org", 7000);
        Settings saved = new Settings("other.example.org", 7000, "bob", "bob_u", "Bob");
        RecordingStore store = new RecordingStore() {
            @Override
            public Optional<Settings> load(ProfileKey key) {
                return key.equals(target) ? Optional.of(saved) : Optional.empty();
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            SettingsSaver.Selection selection = saver.selectServer(
                    "other.example.org", 7000, Duration.ofSeconds(2));

            assertEquals(saved, selection.settings());
            assertTrue(selection.profileFound());
            assertTrue(selection.selectionSaved());
            assertEquals(List.of(target), store.remembered);
            assertEquals(target, saver.key());
        } finally {
            saver.close();
        }
    }

    @Test
    void selectServerUsesDefaultsWhenProfileIsMissing() {
        RecordingStore store = new RecordingStore();
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            SettingsSaver.Selection selection = saver.selectServer(
                    "new.example.org", 7001, Duration.ofSeconds(2));

            assertEquals(new Settings("new.example.org", 7001,
                    Settings.DEFAULT_NICKNAME, Settings.DEFAULT_USERNAME,
                    Settings.DEFAULT_REALNAME), selection.settings());
            assertFalse(selection.profileFound());
            assertTrue(selection.selectionSaved());
        } finally {
            saver.close();
        }
    }

    @Test
    void selectServerReportsFailureAndKeepsWorking() {
        RecordingStore store = new RecordingStore() {
            @Override
            public Optional<Settings> load(ProfileKey key) throws SettingsStoreException {
                throw new SettingsStoreException("api is down");
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, KEY, messages::add);

        try {
            SettingsSaver.Selection selection = saver.selectServer(
                    "other.example.org", 7000, Duration.ofSeconds(2));

            assertEquals("other.example.org", selection.settings().host());
            assertFalse(selection.profileFound());
            assertFalse(selection.selectionSaved());
            assertTrue(selection.warning().contains("api is down"));
        } finally {
            saver.close();
        }
    }

    private record Change(ProfileKey key, SettingsChange change) {
    }

    private static class RecordingStore implements SettingsStore {
        private final List<Change> changes = new CopyOnWriteArrayList<>();
        private final List<ProfileKey> remembered = new CopyOnWriteArrayList<>();
        private volatile Settings current = Settings.defaults();
        private volatile ProfileKey currentKey = KEY;

        @Override
        public Optional<Settings> load(ProfileKey key) throws SettingsStoreException {
            return key.equals(currentKey) ? Optional.of(current) : Optional.empty();
        }

        @Override
        public void rememberServer(ProfileKey key) {
            remembered.add(key);
        }

        @Override
        public Optional<Settings> loadLastSelected(String owner) {
            return Optional.of(current);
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
            changes.add(new Change(key, change));
            Settings base = key.equals(currentKey)
                    ? current
                    : new Settings(key.host(), key.port(), Settings.DEFAULT_NICKNAME,
                            Settings.DEFAULT_USERNAME, Settings.DEFAULT_REALNAME);
            currentKey = key;
            current = change.applyTo(base);
            return current;
        }
    }
}
