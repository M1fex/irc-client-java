package ua.kpi.coursework.irc.client;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStore;
import ua.kpi.coursework.irc.settings.SettingsStoreException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsSaverTest {

    @Test
    void savesChangeAndReportsSuccessOnlyAfterStoreResponse() {
        RecordingStore store = new RecordingStore(Settings.defaults());
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, messages::add);

        try {
            saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");

            assertTrue(saver.awaitIdle(Duration.ofSeconds(2)));
            assertEquals(List.of(SettingsChange.nickname("alice2")), store.changes);
            assertEquals("alice2", store.current.nickname());
            assertEquals(List.of("Нік збережено."), messages);
        } finally {
            saver.close();
        }
    }

    @Test
    void reportsStoreFailureAndKeepsRunning() {
        RecordingStore store = new RecordingStore(Settings.defaults()) {
            @Override
            public Settings update(SettingsChange change) throws SettingsStoreException {
                throw new SettingsStoreException("db is down");
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, messages::add);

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
        RecordingStore store = new RecordingStore(Settings.defaults()) {
            @Override
            public Settings update(SettingsChange change) throws SettingsStoreException {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.update(change);
            }
        };
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, messages::add);

        saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");
        saver.close();

        assertEquals("alice2", store.current.nickname());
        assertEquals(List.of("Нік збережено."), messages);
    }

    @Test
    void rejectsNewChangeAfterClose() {
        RecordingStore store = new RecordingStore(Settings.defaults());
        List<String> messages = new CopyOnWriteArrayList<>();
        SettingsSaver saver = new SettingsSaver(store, messages::add);

        saver.close();
        saver.save(SettingsChange.nickname("alice2"), "Нік збережено.");

        assertTrue(store.changes.isEmpty());
        assertEquals(List.of("Зміни не збережено: застосунок завершується."), messages);
    }

    private static class RecordingStore implements SettingsStore {
        private final List<SettingsChange> changes = new CopyOnWriteArrayList<>();
        private volatile Settings current;

        RecordingStore(Settings current) {
            this.current = current;
        }

        @Override
        public Optional<Settings> load() {
            return Optional.of(current);
        }

        @Override
        public void save(Settings settings) {
            current = settings;
        }

        @Override
        public Settings update(SettingsChange change) throws SettingsStoreException {
            changes.add(change);
            current = change.applyTo(current);
            return current;
        }
    }
}
