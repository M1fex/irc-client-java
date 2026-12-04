package ua.kpi.coursework.irc.settings;

/** Помилка доступу до сховища налаштувань, зокрема відхилений токен інсталяції. */
public class SettingsAccessException extends SettingsStoreException {
    public SettingsAccessException(String message) {
        super(message);
    }

    public SettingsAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
