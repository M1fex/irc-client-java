package ua.kpi.coursework.irc.remote;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ua.kpi.coursework.irc.settings.ProfileKey;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsAccessException;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStore;
import ua.kpi.coursework.irc.settings.SettingsStoreException;

/**
 * Реалізація {@link SettingsStore} через HTTPS API. Сам токен інсталяції
 * визначає власника на сервері, тому клієнт не передає ідентифікатор власника
 * в запитах.
 */
public final class RemoteSettingsStore implements SettingsStore {
    private static final String AUTHORIZATION = "Authorization";
    private static final String BEARER = "Bearer ";
    private static final String JSON = "application/json; charset=utf-8";

    private final ApiConfig config;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();
    private final String token;

    public RemoteSettingsStore(ApiConfig config, HttpClient http, String token) {
        this.config = Objects.requireNonNull(config, "config");
        this.http = Objects.requireNonNull(http, "http");
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Токен інсталяції не може бути порожнім");
        }
        this.token = token;
    }

    /**
     * Завантажує збережений токен або реєструє нову інсталяцію, якщо токена
     * ще немає. Помилка доступу не створює новий набір налаштувань.
     */
    public static RemoteSettingsStore open(ApiConfig config, TokenStore tokenStore)
            throws SettingsStoreException {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(tokenStore, "tokenStore");
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(config.requestTimeout())
                .build();
        return open(config, tokenStore, http);
    }

    static RemoteSettingsStore open(ApiConfig config, TokenStore tokenStore, HttpClient http)
            throws SettingsStoreException {
        try (InstallationLock ignored = InstallationLock.acquire(config.baseUri())) {
            String token;
            try {
                token = tokenStore.load().orElse(null);
            } catch (IOException e) {
                throw new SettingsStoreException(
                        "Не вдалося прочитати токен інсталяції: " + e.getMessage(), e);
            }
            if (token == null) {
                token = register(config, http);
                try {
                    tokenStore.save(token);
                } catch (IOException e) {
                    throw new SettingsStoreException(
                            "Не вдалося зберегти токен інсталяції: " + e.getMessage(), e);
                }
            }
            return new RemoteSettingsStore(config, http, token);
        } catch (IOException e) {
            throw new SettingsStoreException(
                    "Не вдалося заблокувати першу реєстрацію інсталяції: " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<Settings> load(ProfileKey key) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        String query = "?host=" + encode(key.host()) + "&port=" + key.port();
        JsonNode body = send("GET", "settings" + query, null, true);
        return body == null ? Optional.empty() : Optional.of(toSettings(body));
    }

    @Override
    public Optional<Settings> loadLastSelected(String owner) throws SettingsStoreException {
        JsonNode body = send("GET", "settings", null, true);
        return body == null ? Optional.empty() : Optional.of(toSettings(body));
    }

    @Override
    public Optional<ProfileKey> lastSelectedKey(String owner) throws SettingsStoreException {
        JsonNode body = send("GET", "selection", null, true);
        if (body == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(new ProfileKey(owner,
                    requiredText(body, "host"), requiredInt(body, "port")));
        } catch (IllegalArgumentException e) {
            throw new SettingsStoreException(
                    "API повернув некоректний вибір сервера: " + e.getMessage(), e);
        }
    }

    @Override
    public void rememberServer(ProfileKey key) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        var body = json.createObjectNode();
        body.put("host", key.host());
        body.put("port", key.port());
        sendRequired("POST", "selection", body.toString(), true);
    }

    @Override
    public Settings save(ProfileKey key, Settings settings) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(settings, "settings");
        var body = json.createObjectNode();
        body.put("host", settings.host());
        body.put("port", settings.port());
        body.put("nickname", settings.nickname());
        body.put("username", settings.username());
        body.put("realname", settings.realname());
        return toSettings(sendRequired("PATCH", "settings", body.toString(), true));
    }

    @Override
    public Settings update(ProfileKey key, SettingsChange change) throws SettingsStoreException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(change, "change");
        var body = json.createObjectNode();
        body.put("host", key.host());
        body.put("port", key.port());
        if (change.nickname() != null) {
            body.put("nickname", change.nickname());
        }
        if (change.username() != null) {
            body.put("username", change.username());
        }
        if (change.realname() != null) {
            body.put("realname", change.realname());
        }
        return toSettings(sendRequired("PATCH", "settings", body.toString(), true));
    }

    private static String register(ApiConfig config, HttpClient http) throws SettingsStoreException {
        var request = HttpRequest.newBuilder(config.baseUri().resolve("installations"))
                .timeout(config.requestTimeout())
                .header("Content-Type", JSON)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = execute(http, request);
        if (response.statusCode() != 201 && response.statusCode() != 200) {
            throw error("Не вдалося зареєструвати інсталяцію", response);
        }
        try {
            JsonNode body = new ObjectMapper().readTree(response.body());
            String token = body.path("token").asText("");
            if (token.isBlank()) {
                throw new SettingsStoreException("API не повернув токен інсталяції");
            }
            return token;
        } catch (IOException e) {
            throw new SettingsStoreException("API повернув некоректну відповідь: " + e.getMessage(), e);
        }
    }

    private JsonNode sendRequired(String method, String path, String body, boolean authenticated)
            throws SettingsStoreException {
        JsonNode result = send(method, path, body, authenticated);
        if (result == null) {
            throw new SettingsStoreException("Профіль не знайдено");
        }
        return result;
    }

    private JsonNode send(String method, String path, String body, boolean authenticated)
            throws SettingsStoreException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(config.baseUri().resolve(path))
                .timeout(config.requestTimeout())
                .header("Accept", "application/json");
        if (body != null) {
            builder.header("Content-Type", JSON);
        }
        if (authenticated) {
            builder.header(AUTHORIZATION, BEARER + token);
        }
        switch (method) {
            case "GET" -> builder.GET();
            case "POST", "PATCH" -> builder.method(method, HttpRequest.BodyPublishers.ofString(body));
            default -> throw new IllegalArgumentException("Непідтримуваний метод: " + method);
        }
        HttpResponse<String> response = execute(http, builder.build());
        int status = response.statusCode();
        if (status == 404) {
            return null;
        }
        if (status == 401 || status == 403) {
            throw new SettingsAccessException("Токен інсталяції відхилено API");
        }
        if (status < 200 || status >= 300) {
            throw error("API налаштувань повернуло помилку", response);
        }
        try {
            return json.readTree(response.body());
        } catch (IOException e) {
            throw new SettingsStoreException("API повернув некоректний JSON: " + e.getMessage(), e);
        }
    }

    private static HttpResponse<String> execute(HttpClient http, HttpRequest request)
            throws SettingsStoreException {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new SettingsStoreException("API налаштувань недоступне: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SettingsStoreException("Запит до API перервано", e);
        }
    }

    private Settings toSettings(JsonNode body) throws SettingsStoreException {
        try {
            return new Settings(
                    requiredText(body, "host"),
                    requiredInt(body, "port"),
                    requiredText(body, "nickname"),
                    requiredText(body, "username"),
                    requiredText(body, "realname"));
        } catch (IllegalArgumentException e) {
            throw new SettingsStoreException(
                    "API повернув некоректні налаштування: " + e.getMessage(), e);
        }
    }

    private static String requiredText(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("відсутнє поле " + field);
        }
        return value.asText();
    }

    private static int requiredInt(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.canConvertToInt()) {
            throw new IllegalArgumentException("відсутнє поле " + field);
        }
        return value.asInt();
    }

    private static SettingsStoreException error(String prefix, HttpResponse<String> response) {
        String detail = response.body();
        try {
            JsonNode body = new ObjectMapper().readTree(response.body());
            if (body.hasNonNull("error")) {
                detail = body.get("error").asText();
            }
        } catch (IOException ignored) {
            // Тіло не є JSON — покажемо його як є.
        }
        String message = prefix + " (HTTP " + response.statusCode() + ")"
                + (detail == null || detail.isBlank() ? "" : ": " + detail);
        return new SettingsStoreException(message);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
