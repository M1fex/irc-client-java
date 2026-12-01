package ua.kpi.coursework.irc.settings;

public record Settings(String host, int port, String nickname, String username, String realname) {
    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 6663;
    public static final String DEFAULT_NICKNAME = "student";
    public static final String DEFAULT_USERNAME = "student";
    public static final String DEFAULT_REALNAME = "IRC coursework";

    public Settings {
        requireToken(host, "Хост");
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Порт має бути від 1 до 65535");
        }
        requireToken(nickname, "Нік");
        requireToken(username, "Ім'я користувача");
        requireNoLineBreak(realname, "Realname");
        if (realname.indexOf('\r') >= 0 || realname.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Realname не може містити переводу рядка");
        }
    }

    public Settings(String host, int port, String nickname) {
        this(host, port, nickname, DEFAULT_USERNAME, DEFAULT_REALNAME);
    }

    public static Settings defaults() {
        return new Settings(DEFAULT_HOST, DEFAULT_PORT, DEFAULT_NICKNAME,
                DEFAULT_USERNAME, DEFAULT_REALNAME);
    }

    public Settings withServer(String host, int port) {
        return new Settings(host, port, nickname, username, realname);
    }

    public Settings withNickname(String nickname) {
        return new Settings(host, port, nickname, username, realname);
    }

    public Settings withUser(String username, String realname) {
        return new Settings(host, port, nickname, username, realname);
    }

    private static void requireToken(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " не може бути порожнім");
        }
        if (value.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(field + " не може містити пробілів");
        }
    }

    private static void requireNoLineBreak(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " не може бути порожнім");
        }
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException(field + " не може містити переводу рядка");
        }
    }
}