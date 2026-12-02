package ua.kpi.coursework.irc.settings;

import java.util.Optional;

public interface SettingsStore {
    /** @return профіль для вказаного ключа або {@link Optional#empty()}, якщо його ще не створювали */
    Optional<Settings> load(ProfileKey key) throws SettingsStoreException;

    /** @return останній вибраний профіль власника або {@link Optional#empty()} */
    Optional<Settings> loadLastSelected(String owner) throws SettingsStoreException;

    /** Створює профіль або повністю перезаписує значення для вказаного ключа. */
    Settings save(ProfileKey key, Settings settings) throws SettingsStoreException;

    /**
     * Частково оновлює профіль і повертає актуальні значення.
     * Змінюються лише поля, задані в {@link SettingsChange}. Адреса й порт є
     * частиною ключа, тому зміна сервера означає перехід до іншого профілю.
     */
    Settings update(ProfileKey key, SettingsChange change) throws SettingsStoreException;
}
