package ua.kpi.coursework.irc.settings;

import java.util.Objects;

/**
 * Часткова зміна профілю. Поле {@code null} означає, що відповідне значення
 * залишається без змін. Саме такий набір полів передається до сховища, щоб
 * паралельні оновлення різних полів не перезаписували одне одного.
 */
public record SettingsChange(String host, Integer port, String nickname,
                             String username, String realname) {

    public SettingsChange {
        if (host == null && port == null && nickname == null
                && username == null && realname == null) {
            throw new IllegalArgumentException("Порожня зміна налаштувань");
        }
        validate(host, port, nickname, username, realname);
    }

    public static SettingsChange server(String host, int port) {
        return new SettingsChange(host, port, null, null, null);
    }

    public static SettingsChange nickname(String nickname) {
        return new SettingsChange(null, null, nickname, null, null);
    }

    public static SettingsChange user(String username, String realname) {
        return new SettingsChange(null, null, null, username, realname);
    }

    /** Застосовує зміну до поточних налаштувань і перевіряє результат. */
    public Settings applyTo(Settings base) {
        Objects.requireNonNull(base, "base");
        return new Settings(
                host != null ? host : base.host(),
                port != null ? port : base.port(),
                nickname != null ? nickname : base.nickname(),
                username != null ? username : base.username(),
                realname != null ? realname : base.realname());
    }

    /** Чи змінює ця операція адресу або порт IRC-сервера. */
    public boolean changesServer() {
        return host != null || port != null;
    }

    /** Чи змінює ця операція нік. */
    public boolean changesNickname() {
        return nickname != null;
    }

    /** Чи змінює ця операція дані користувача. */
    public boolean changesUser() {
        return username != null || realname != null;
    }

    private static void validate(String host, Integer port, String nickname,
                                 String username, String realname) {
        Settings defaults = Settings.defaults();
        new Settings(
                host != null ? host : defaults.host(),
                port != null ? port : defaults.port(),
                nickname != null ? nickname : defaults.nickname(),
                username != null ? username : defaults.username(),
                realname != null ? realname : defaults.realname());
    }
}
