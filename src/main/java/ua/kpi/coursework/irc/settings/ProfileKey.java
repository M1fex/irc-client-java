package ua.kpi.coursework.irc.settings;

/**
 * Логічний ключ профілю: власник + адреса IRC-сервера + порт.
 * Один власник може мати окремі профілі для різних IRC-серверів.
 */
public record ProfileKey(String owner, String host, int port) {
    public ProfileKey {
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("Власник профілю не може бути порожнім");
        }
        if (owner.indexOf('\0') >= 0 || owner.indexOf('\r') >= 0 || owner.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Власник профілю містить недопустимі символи");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Хост IRC-сервера не може бути порожнім");
        }
        if (host.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Хост IRC-сервера не може містити пробілів");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Порт має бути від 1 до 65535");
        }
    }

    public static ProfileKey of(String owner, Settings settings) {
        return new ProfileKey(owner, settings.host(), settings.port());
    }

    public ProfileKey withServer(String host, int port) {
        return new ProfileKey(owner, host, port);
    }
}
