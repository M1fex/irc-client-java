package ua.kpi.coursework.irc.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import ua.kpi.coursework.irc.settings.PostgresInstallationStore;
import ua.kpi.coursework.irc.settings.PostgresSettingsStore;
import ua.kpi.coursework.irc.settings.ProfileKey;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStoreException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * HTTP(S) API збережених профілів. Власника визначає токен інсталяції з
 * заголовка {@code Authorization: Bearer …}; клієнт не може вибрати чужий
 * профіль, передавши інший ідентифікатор.
 */
public final class SettingsApiServer implements AutoCloseable {
    private static final String JSON = "application/json; charset=utf-8";
    private static final int MAX_BODY_BYTES = 16 * 1024;

    private final HttpServer server;
    private final ExecutorService executor;
    private final PostgresSettingsStore profiles;
    private final PostgresInstallationStore installations;
    private final ObjectMapper json = new ObjectMapper();
    private final ApiServerConfig config;

    private SettingsApiServer(HttpServer server, ExecutorService executor,
                              PostgresSettingsStore profiles,
                              PostgresInstallationStore installations,
                              ApiServerConfig config) {
        this.server = server;
        this.executor = executor;
        this.profiles = profiles;
        this.installations = installations;
        this.config = config;
    }

    public static SettingsApiServer start(ApiServerConfig config)
            throws IOException, SettingsStoreException, java.security.GeneralSecurityException {
        PostgresSettingsStore profiles = PostgresSettingsStore.open(config.database());
        PostgresInstallationStore installations =
                PostgresInstallationStore.open(config.database());

        InetSocketAddress address = new InetSocketAddress(config.host(), config.port());
        HttpServer server;
        if (config.usesHttps()) {
            HttpsServer https = HttpsServer.create(address, 0);
            https.setHttpsConfigurator(new HttpsConfigurator(config.createSslContext()));
            server = https;
        } else {
            server = HttpServer.create(address, 0);
        }

        ExecutorService executor = Executors.newFixedThreadPool(8, runnable -> {
            Thread thread = new Thread(runnable, "irc-settings-api");
            thread.setDaemon(true);
            return thread;
        });
        SettingsApiServer api = new SettingsApiServer(
                server, executor, profiles, installations, config);
        api.bind();
        server.setExecutor(executor);
        server.start();
        return api;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public URI baseUri() {
        String scheme = config.usesHttps() ? "https" : "http";
        String host = config.host().equals("0.0.0.0") ? "127.0.0.1" : config.host();
        return URI.create(scheme + "://" + host + ":" + port() + "/");
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdown();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void bind() {
        server.createContext("/installations", safe(this::handleInstallations));
        server.createContext("/settings", safe(this::handleSettings));
        server.createContext("/selection", safe(this::handleSelection));
        server.createContext("/health", safe(this::handleHealth));
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        requireMethod(exchange, "GET");
        respond(exchange, 200, json.createObjectNode().put("status", "ok"));
    }

    private void handleInstallations(HttpExchange exchange) throws IOException {
        requireMethod(exchange, "POST");
        drain(exchange);
        try {
            PostgresInstallationStore.Installation installation = installations.register();
            ObjectNode body = json.createObjectNode();
            body.put("installationId", installation.ownerId());
            body.put("token", installation.token());
            respond(exchange, 201, body);
        } catch (SettingsStoreException e) {
            throw new ApiException(503, "Сховище налаштувань недоступне: " + e.getMessage());
        }
    }

    private void handleSelection(HttpExchange exchange) throws IOException {
        String owner = authenticate(exchange);
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                Optional<ProfileKey> key = profiles.lastSelectedKey(owner);
                if (key.isEmpty()) {
                    throw new ApiException(404, "Сервер ще не вибрано");
                }
                respond(exchange, 200, KeyResponse.from(key.get()));
                return;
            }
            if ("POST".equals(method)) {
                JsonNode body = readJson(exchange);
                if (!body.isObject()) {
                    throw new ApiException(400, "Тіло запиту має бути JSON-об'єктом");
                }
                String host = optionalText(body, "host");
                Integer port = optionalInt(body, "port");
                if (host == null || port == null) {
                    throw new ApiException(400, "Потрібно передати і host, і port");
                }
                ProfileKey key = new ProfileKey(owner, host, port);
                profiles.rememberServer(key);
                respond(exchange, 200, KeyResponse.from(key));
                return;
            }
            throw new ApiException(405, "Підтримуються лише GET і POST");
        } catch (SettingsStoreException e) {
            throw new ApiException(503, "Сховище налаштувань недоступне: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, e.getMessage());
        }
    }

    private void handleSettings(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String owner = authenticate(exchange);
        switch (method) {
            case "GET" -> handleGetSettings(exchange, owner);
            case "PATCH" -> handlePatchSettings(exchange, owner);
            default -> throw new ApiException(405, "Підтримуються лише GET і PATCH");
        }
    }

    private void handleGetSettings(HttpExchange exchange, String owner) throws IOException {
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        String host = blankToNull(query.get("host"));
        String portText = blankToNull(query.get("port"));
        try {
            if (host == null && portText == null) {
                Optional<Settings> selected = profiles.loadLastSelected(owner);
                if (selected.isEmpty()) {
                    throw new ApiException(404, "Профіль ще не створено");
                }
                respond(exchange, 200, ProfileResponse.from(selected.get()));
                return;
            }
            if (host == null || portText == null) {
                throw new ApiException(400, "Потрібно передати і host, і port");
            }
            ProfileKey key = new ProfileKey(owner, host, parsePort(portText));
            Optional<Settings> profile = profiles.load(key);
            if (profile.isEmpty()) {
                throw new ApiException(404, "Профіль для вказаного сервера не знайдено");
            }
            respond(exchange, 200, ProfileResponse.from(profile.get()));
        } catch (SettingsStoreException e) {
            throw new ApiException(503, "Сховище налаштувань недоступне: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, e.getMessage());
        }
    }

    private void handlePatchSettings(HttpExchange exchange, String owner) throws IOException {
        JsonNode body = readJson(exchange);
        if (!body.isObject()) {
            throw new ApiException(400, "Тіло запиту має бути JSON-об'єктом");
        }
        try {
            String host = optionalText(body, "host");
            Integer port = optionalInt(body, "port");
            if ((host == null) != (port == null)) {
                throw new ApiException(400, "Потрібно передати і host, і port");
            }

            ProfileKey key;
            if (host != null) {
                key = new ProfileKey(owner, host, port);
            } else {
                Optional<Settings> selected = profiles.loadLastSelected(owner);
                if (selected.isEmpty()) {
                    throw new ApiException(404, "Профіль ще не створено");
                }
                key = ProfileKey.of(owner, selected.get());
            }

            String nickname = optionalText(body, "nickname");
            String username = optionalText(body, "username");
            String realname = optionalText(body, "realname");
            if (host == null && nickname == null && username == null && realname == null) {
                throw new ApiException(400, "Потрібно передати хоча б одну зміну");
            }

            SettingsChange change = new SettingsChange(host, port, nickname, username, realname);
            Settings updated = profiles.update(key, change);
            respond(exchange, 200, ProfileResponse.from(updated));
        } catch (SettingsStoreException e) {
            throw new ApiException(503, "Сховище налаштувань недоступне: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, e.getMessage());
        }
    }

    private String authenticate(HttpExchange exchange) throws IOException {
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        String prefix = "Bearer ";
        if (header == null || !header.regionMatches(true, 0, prefix, 0, prefix.length())) {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
            throw new ApiException(401, "Потрібен токен інсталяції");
        }
        String token = header.substring(prefix.length()).strip();
        try {
            return installations.authenticate(token)
                    .orElseThrow(() -> new ApiException(401, "Токен інсталяції відхилено"));
        } catch (SettingsStoreException e) {
            throw new ApiException(503, "Не вдалося перевірити токен: " + e.getMessage());
        }
    }

    private JsonNode readJson(HttpExchange exchange) throws IOException {
        byte[] data = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (data.length > MAX_BODY_BYTES) {
            throw new ApiException(413, "Тіло запиту завелике");
        }
        if (data.length == 0) {
            throw new ApiException(400, "Тіло запиту порожнє");
        }
        try {
            return json.readTree(data);
        } catch (IOException e) {
            throw new ApiException(400, "Некоректний JSON: " + e.getMessage());
        }
    }

    private static String optionalText(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new ApiException(400, "Поле " + field + " має бути рядком");
        }
        String text = value.asText();
        if (text.isBlank()) {
            throw new ApiException(400, "Поле " + field + " не може бути порожнім");
        }
        return text;
    }

    private static Integer optionalInt(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber()) {
            throw new ApiException(400, "Поле " + field + " має бути цілим числом");
        }
        return value.asInt();
    }

    private static int parsePort(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new ApiException(400, "Порт має бути цілим числом 1..65535");
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> result = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return result;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String name = eq >= 0 ? pair.substring(0, eq) : pair;
            String value = eq >= 0 ? pair.substring(eq + 1) : "";
            result.put(decode(name), decode(value));
        }
        return result;
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static void requireMethod(HttpExchange exchange, String expected) {
        if (!expected.equals(exchange.getRequestMethod())) {
            throw new ApiException(405, "Підтримується лише " + expected);
        }
    }

    private static void drain(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
    }

    private void respond(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = json.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", JSON);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private HttpHandler safe(ThrowingHandler handler) {
        return exchange -> {
            try {
                handler.handle(exchange);
            } catch (ApiException e) {
                respondError(exchange, e.status(), e.getMessage());
            } catch (SettingsStoreException e) {
                respondError(exchange, 503, e.getMessage());
            } catch (RuntimeException e) {
                respondError(exchange, 500, "Внутрішня помилка API");
            }
        };
    }

    private void respondError(HttpExchange exchange, int status, String message) {
        try {
            if (status == 401) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
            }
            respond(exchange, status, json.createObjectNode().put("error", message));
        } catch (IOException ignored) {
            // Клієнт уже закрив з'єднання.
        }
    }

    @FunctionalInterface
    private interface ThrowingHandler {
        void handle(HttpExchange exchange) throws IOException, SettingsStoreException;
    }

    private static final class ApiException extends RuntimeException {
        private final int status;

        private ApiException(int status, String message) {
            super(message);
            this.status = status;
        }

        private int status() {
            return status;
        }
    }

    public record ProfileResponse(String host, int port, String nickname,
                                  String username, String realname) {
        private static ProfileResponse from(Settings settings) {
            return new ProfileResponse(settings.host(), settings.port(), settings.nickname(),
                    settings.username(), settings.realname());
        }
    }

    public record KeyResponse(String host, int port) {
        private static KeyResponse from(ProfileKey key) {
            return new KeyResponse(key.host(), key.port());
        }
    }

    public static void main(String[] args) throws Exception {
        ApiServerConfig config = ApiServerConfig.fromEnvironment(System.getenv());
        SettingsApiServer server = start(config);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close));
        System.out.println("API налаштувань доступне за адресою " + server.baseUri());
        System.out.println("Схема БД: irc_installations, irc_profiles, irc_owner_state");
        Thread.currentThread().join();
    }
}
