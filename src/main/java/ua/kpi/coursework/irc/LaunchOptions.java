package ua.kpi.coursework.irc;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import ua.kpi.coursework.irc.settings.DatabaseConfig;
import ua.kpi.coursework.irc.settings.Settings;

/**
 * Розібрані аргументи запуску клієнта.
 * Порядок пріоритету: значення за замовчуванням < збережені в БД < явно задані прапорці CLI.
 */
public record LaunchOptions(
        String host,
        Integer port,
        String nickname,
        String username,
        String realname,
        String profile,
        String databaseUrl,
        String databaseUser,
        String databasePassword,
        boolean databaseDisabled,
        boolean help) {

    public static final String DEFAULT_PROFILE = "default";
    public static final String DEFAULT_DATABASE_HOST = "localhost";
    public static final int DEFAULT_DATABASE_PORT = 5432;
    public static final String DEFAULT_DATABASE_USER = "postgres";
    public static final String DEFAULT_DATABASE_URL = "jdbc:postgresql://"
            + DEFAULT_DATABASE_HOST + ":" + DEFAULT_DATABASE_PORT + "/irc";

    public static LaunchOptions parse(String[] args) {
        return parse(args, System.getenv());
    }

    public static LaunchOptions parse(String[] args, Map<String, String> environment) {
        if (args == null) {
            args = new String[0];
        }
        if (environment == null) {
            environment = Map.of();
        }

        String parsedHost = null;
        Integer parsedPort = null;
        String parsedNickname = null;
        String parsedUsername = null;
        String parsedRealname = null;
        String parsedProfile = null;

        String parsedDb = null;
        String parsedDbHost = null;
        Integer parsedDbPort = null;
        String parsedDbUser = null;
        String parsedDbPassword = null;
        boolean noDb = false;
        boolean helpFlag = false;

        Deque<String> tokens = new ArrayDeque<>(List.of(args));

        while (!tokens.isEmpty() && !helpFlag) {
            String token = tokens.removeFirst();
            if (token == null) {
                continue;
            }

            int eq = token.indexOf('=');
            String name = eq > 0 ? token.substring(0, eq) : token;
            String inline = eq > 0 ? token.substring(eq + 1) : null;

            switch (name) {
                case "-h", "--help" -> {
                    noValue(name, inline);
                    helpFlag = true;
                }
                case "--host" -> parsedHost = token(name, value(name, inline, tokens));
                case "--port" -> parsedPort = parsePort(name, value(name, inline, tokens));
                case "--nick" -> parsedNickname = parseNick(name, value(name, inline, tokens));
                case "--user" -> parsedUsername = parseUser(name, value(name, inline, tokens));
                case "--realname" -> parsedRealname = parseRealname(name, value(name, inline, tokens));
                case "--profile" -> parsedProfile = parseProfile(name, value(name, inline, tokens));
                case "--db" -> parsedDb = parseJdbcUrl(name, value(name, inline, tokens));
                case "--db-host" -> parsedDbHost = token(name, value(name, inline, tokens));
                case "--db-port" -> parsedDbPort = parsePort(name, value(name, inline, tokens));
                case "--db-user" -> parsedDbUser = token(name, value(name, inline, tokens));
                case "--db-password" -> parsedDbPassword = valueOrEmpty(name, inline, tokens);
                case "--no-db" -> {
                    noValue(name, inline);
                    noDb = true;
                }
                default -> {
                    if (token.startsWith("-")) {
                        throw new IllegalArgumentException("Невідомий параметр: " + name + ". Див. --help.");
                    }
                    throw new IllegalArgumentException(
                            "Зайвий аргумент: " + token + ". Усі значення передаються через параметри.");
                }
            }
        }

        if (parsedDb != null && (parsedDbHost != null || parsedDbPort != null)) {
            throw new IllegalArgumentException("--db і --db-host/--db-port взаємовиключні.");
        }
        if (noDb && (parsedDb != null || parsedDbHost != null || parsedDbPort != null
                || parsedDbUser != null || parsedDbPassword != null || parsedProfile != null)) {
            throw new IllegalArgumentException("--no-db не можна поєднувати з параметрами бази даних.");
        }

        String effectiveDbUrl = resolveDbUrl(parsedDb, parsedDbHost, parsedDbPort, environment);
        String effectiveDbUser = resolveDbUser(parsedDbUser, environment);
        String effectiveDbPassword = resolveDbPassword(parsedDbPassword, environment);
        String effectiveProfile = parsedProfile != null ? parsedProfile : DEFAULT_PROFILE;

        return new LaunchOptions(
                parsedHost,
                parsedPort,
                parsedNickname,
                parsedUsername,
                parsedRealname,
                effectiveProfile,
                effectiveDbUrl,
                effectiveDbUser,
                effectiveDbPassword,
                noDb,
                helpFlag);
    }

    public Settings applyTo(Settings stored) {
        if (stored == null) {
            stored = Settings.defaults();
        }
        return new Settings(
                host != null ? host : stored.host(),
                port != null ? port : stored.port(),
                nickname != null ? nickname : stored.nickname(),
                username != null ? username : stored.username(),
                realname != null ? realname : stored.realname());
    }

    public Optional<DatabaseConfig> databaseConfig() {
        if (databaseDisabled || help) {
            return Optional.empty();
        }
        return Optional.of(new DatabaseConfig(databaseUrl, databaseUser, databasePassword, profile));
    }

    public static String usage() {
        return """
                IRC-клієнт (курсова робота, Java 21)
                
                Використання:
                  java -jar irc-client.jar [параметри]
                
                Параметри сервера (перекривають збережені в БД):
                  --host <адреса>          IRC-сервер              (типово: 127.0.0.1)
                  --port <1..65535>        порт IRC-сервера        (типово: 6663)
                  --nick <псевдонім>       псевдонім              (типово: student)
                
                Поля USER:
                  --user <ім'я>            ім'я користувача       (типово: student)
                  --realname <текст>       реальне ім'я           (типово: IRC coursework)
                
                База даних (PostgreSQL):
                  --db <jdbc-url>          повний JDBC URL        (типово: jdbc:postgresql://localhost:5432/irc)
                  --db-host <хост>         хост БД               (типово: localhost)
                  --db-port <порт>         порт БД               (типово: 5432)
                  --db-user <користувач>   користувач БД          (типово: postgres)
                  --db-password <пароль>   пароль БД              (типово: без пароля)
                  --profile <назва>        профіль налаштувань    (типово: default)
                  --no-db                  не використовувати БД (налаштування не зберігаються)
                
                Змінні середовища (застосовуються, якщо прапорець не заданий):
                  IRC_DB_URL, IRC_DB_USER, IRC_DB_PASSWORD
                
                Інше:
                  -h, --help               показати цю довідку
                """;
    }

    @Override
    public String toString() {
        return "LaunchOptions["
                + "host=" + host
                + ", port=" + port
                + ", nickname=" + nickname
                + ", username=" + username
                + ", realname=" + realname
                + ", profile=" + profile
                + ", databaseUrl=" + databaseUrl
                + ", databaseUser=" + databaseUser
                + ", databasePassword=" + (databasePassword != null ? "***" : "null")
                + ", databaseDisabled=" + databaseDisabled
                + ", help=" + help
                + "]";
    }

    private static String value(String name, String inline, Deque<String> tokens) {
        if (inline != null) {
            if (inline.isBlank()) {
                throw new IllegalArgumentException(name + ": не вказано значення");
            }
            return inline;
        }
        if (tokens.isEmpty()) {
            throw new IllegalArgumentException(name + ": не вказано значення");
        }
        String next = tokens.removeFirst();
        if (next == null || next.isBlank()) {
            throw new IllegalArgumentException(name + ": не вказано значення");
        }
        return next;
    }

    private static String valueOrEmpty(String name, String inline, Deque<String> tokens) {
        if (inline != null) {
            return inline;
        }
        if (tokens.isEmpty()) {
            throw new IllegalArgumentException(name + ": не вказано значення");
        }
        return tokens.removeFirst();
    }

    private static void noValue(String name, String inline) {
        if (inline != null) {
            throw new IllegalArgumentException(name + " не приймає значення");
        }
    }

    private static String token(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + ": не може бути порожнім");
        }
        return value;
    }

    private static int parsePort(String name, String raw) {
        int port;
        try {
            port = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    name + ": очікується ціле число 1..65535, отримано \"" + raw + "\"");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(
                    name + ": очікується ціле число 1..65535, отримано \"" + raw + "\"");
        }
        return port;
    }

    private static String parseNick(String name, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + ": не може бути порожнім");
        }
        if (raw.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(name + ": не може містити пробілів");
        }
        return raw;
    }

    private static String parseUser(String name, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + ": не може бути порожнім");
        }
        if (raw.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(name + ": не може містити пробілів");
        }
        return raw;
    }

    private static String parseRealname(String name, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + ": не може бути порожнім");
        }
        if (raw.indexOf('\r') >= 0 || raw.indexOf('\n') >= 0) {
            throw new IllegalArgumentException(name + ": не може містити переводу рядка");
        }
        return raw;
    }

    private static String parseProfile(String name, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + ": не може бути порожнім");
        }
        if (raw.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(name + ": не може містити пробілів");
        }
        return raw;
    }

    private static String parseJdbcUrl(String name, String raw) {
        if (raw == null || raw.isBlank() || !raw.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException(
                    name + ": очікується JDBC URL (jdbc:postgresql://…), отримано \"" + raw + "\"");
        }
        return raw;
    }

    private static String resolveDbUrl(String db, String dbHost, Integer dbPort, Map<String, String> env) {
        if (db != null) {
            return db;
        }
        if (dbHost != null || dbPort != null) {
            String host = dbHost != null ? dbHost : DEFAULT_DATABASE_HOST;
            int port = dbPort != null ? dbPort : DEFAULT_DATABASE_PORT;
            return "jdbc:postgresql://" + host + ":" + port + "/irc";
        }
        String envUrl = env.get("IRC_DB_URL");
        if (envUrl != null && !envUrl.isBlank()) {
            return envUrl;
        }
        return DEFAULT_DATABASE_URL;
    }

    private static String resolveDbUser(String dbUser, Map<String, String> env) {
        if (dbUser != null) {
            return dbUser;
        }
        String envUser = env.get("IRC_DB_USER");
        if (envUser != null && !envUser.isBlank()) {
            return envUser;
        }
        return DEFAULT_DATABASE_USER;
    }

    private static String resolveDbPassword(String dbPassword, Map<String, String> env) {
        if (dbPassword != null) {
            return dbPassword;
        }
        return env.get("IRC_DB_PASSWORD");
    }
}
