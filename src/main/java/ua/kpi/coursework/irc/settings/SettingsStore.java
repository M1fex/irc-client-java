package ua.kpi.coursework.irc.settings;

import java.util.Optional;

public interface SettingsStore {
    /** @return збережені налаштування профілю або {@link Optional#empty()}, якщо профіль ще не створювався */
    Optional<Settings> load() throws SettingsStoreException;

    /** Створює профіль або повністю перезаписує його (upsert). */
    void save(Settings settings) throws SettingsStoreException;

    /**
     * Частково оновлює профіль і повертає актуальні значення.
     * Змінюються лише поля, задані в {@link SettingsChange}.
     */
    Settings update(SettingsChange change) throws SettingsStoreException;
}
