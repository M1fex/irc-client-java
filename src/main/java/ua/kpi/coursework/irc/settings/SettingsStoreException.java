package ua.kpi.coursework.irc.settings;

public class SettingsStoreException extends Exception {
    public SettingsStoreException(String message) {
        super(message);
    }

    public SettingsStoreException(String message, Throwable cause) {
        super(message, cause);
    }
}