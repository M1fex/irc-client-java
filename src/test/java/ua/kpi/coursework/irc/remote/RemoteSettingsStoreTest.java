package ua.kpi.coursework.irc.remote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import ua.kpi.coursework.irc.settings.ProfileKey;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsAccessException;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.settings.SettingsStoreException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteSettingsStoreTest {

    private static final String TOKEN = "irc_test-token";
    private static final ProfileKey KEY = new ProfileKey("owner", "irc.example.org", 7000);

    @Test
    void registersInstallationOnlyWhenTokenIsMissing() throws Exception {
        try (FakeApi api = new FakeApi()) {
            InMemoryTokenStore tokens = new InMemoryTokenStore();
            ApiConfig config = api.config();

            RemoteSettingsStore.open(config, tokens);
            RemoteSettingsStore.open(config, tokens);

            assertEquals(1, api.installations.get());
            assertEquals(Optional.of(TOKEN), tokens.load());
        }
    }

    @Test
    void updateSendsKeyAndOnlyChangedFields() throws Exception {
        try (FakeApi api = new FakeApi()) {
            RemoteSettingsStore store = new RemoteSettingsStore(
                    api.config(), HttpClient.newHttpClient(), TOKEN);

            Settings updated = store.update(KEY, SettingsChange.nickname("alice2"));

            assertEquals("alice2", updated.nickname());
            JsonNode body = api.lastPatch.get();
            assertEquals("irc.example.org", body.get("host").asText());
            assertEquals(7000, body.get("port").asInt());
            assertEquals("alice2", body.get("nickname").asText());
            assertFalse(body.has("username"));
            assertFalse(body.has("realname"));
        }
    }

    @Test
    void loadReturnsEmptyWhenProfileIsMissing() throws Exception {
        try (FakeApi api = new FakeApi()) {
            api.profileStatus = 404;
            RemoteSettingsStore store = new RemoteSettingsStore(
                    api.config(), HttpClient.newHttpClient(), TOKEN);

            assertEquals(Optional.empty(), store.load(KEY));
        }
    }

    @Test
    void rejectedTokenRaisesAccessException() throws Exception {
        try (FakeApi api = new FakeApi()) {
            api.rejectToken = true;
            RemoteSettingsStore store = new RemoteSettingsStore(
                    api.config(), HttpClient.newHttpClient(), TOKEN);

            assertThrows(SettingsAccessException.class, () -> store.load(KEY));
            assertThrows(SettingsAccessException.class,
                    () -> store.update(KEY, SettingsChange.nickname("alice2")));
        }
    }

    @Test
    void selectionIsSentSeparatelyFromProfilePatch() throws Exception {
        try (FakeApi api = new FakeApi()) {
            RemoteSettingsStore store = new RemoteSettingsStore(
                    api.config(), HttpClient.newHttpClient(), TOKEN);
            ProfileKey selected = new ProfileKey("owner", "other.example.org", 7001);

            store.rememberServer(selected);

            assertEquals(Optional.of(selected), store.lastSelectedKey("owner"));
            assertEquals("other.example.org", api.selectedHost);
            assertEquals(7001, api.selectedPort);
        }
    }

    @Test
    void concurrentFirstOpenRegistersOnlyOneInstallation() throws Exception {
        try (FakeApi api = new FakeApi()) {
            InMemoryTokenStore tokens = new InMemoryTokenStore();
            HttpClient http = HttpClient.newHttpClient();
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                Future<?> first = executor.submit(() -> open(api, tokens, http, start));
                Future<?> second = executor.submit(() -> open(api, tokens, http, start));
                start.countDown();
                first.get(10, TimeUnit.SECONDS);
                second.get(10, TimeUnit.SECONDS);
            } finally {
                executor.shutdownNow();
            }

            assertEquals(1, api.installations.get());
            assertEquals(Optional.of(TOKEN), tokens.load());
        }
    }

    private static RemoteSettingsStore open(FakeApi api, InMemoryTokenStore tokens, HttpClient http,
                                            CountDownLatch start) throws Exception {
        start.await();
        return RemoteSettingsStore.open(api.config(), tokens, http);
    }

    @Test
    void serverErrorIsReportedWithoutLosingMessage() throws Exception {
        try (FakeApi api = new FakeApi()) {
            api.profileStatus = 503;
            api.error = "db is down";
            RemoteSettingsStore store = new RemoteSettingsStore(
                    api.config(), HttpClient.newHttpClient(), TOKEN);

            SettingsStoreException error = assertThrows(SettingsStoreException.class,
                    () -> store.load(KEY));
            assertTrue(error.getMessage().contains("db is down"));
        }
    }

    private static final class InMemoryTokenStore implements TokenStore {
        private String token;

        @Override
        public Optional<String> load() {
            return Optional.ofNullable(token);
        }

        @Override
        public void save(String token) {
            this.token = token;
        }

        @Override
        public void clear() {
            token = null;
        }
    }

    private static final class FakeApi implements AutoCloseable {
        private final HttpServer server;
        private final ObjectMapper json = new ObjectMapper();
        private final AtomicInteger installations = new AtomicInteger();
        private final AtomicReference<JsonNode> lastPatch = new AtomicReference<>();
        private volatile Settings profile =
                new Settings("irc.example.org", 7000, "alice", "alice_u", "Alice");
        private volatile int profileStatus = 200;
        private volatile boolean rejectToken;
        private volatile String error = "error";
        private volatile String selectedHost = "irc.example.org";
        private volatile int selectedPort = 7000;

        private FakeApi() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/installations", this::installations);
            server.createContext("/settings", this::settings);
            server.createContext("/selection", this::selection);
            server.start();
        }

        private ApiConfig config() {
            return new ApiConfig(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                    Duration.ofSeconds(3));
        }

        private void installations(HttpExchange exchange) throws IOException {
            installations.incrementAndGet();
            respond(exchange, 201, json.createObjectNode()
                    .put("installationId", "owner")
                    .put("token", TOKEN).toString());
        }

        private void settings(HttpExchange exchange) throws IOException {
            if (rejectToken || !("Bearer " + TOKEN).equals(
                    exchange.getRequestHeaders().getFirst("Authorization"))) {
                respond(exchange, 401, "{\"error\":\"token rejected\"}");
                return;
            }
            if (profileStatus != 200) {
                respond(exchange, profileStatus, json.createObjectNode().put("error", error).toString());
                return;
            }
            if ("PATCH".equals(exchange.getRequestMethod())) {
                JsonNode body = json.readTree(exchange.getRequestBody().readAllBytes());
                lastPatch.set(body);
                if (body.has("nickname")) {
                    profile = new Settings(profile.host(), profile.port(), body.get("nickname").asText(),
                            profile.username(), profile.realname());
                }
                if (body.has("username")) {
                    profile = new Settings(profile.host(), profile.port(), profile.nickname(),
                            body.get("username").asText(), profile.realname());
                }
                if (body.has("realname")) {
                    profile = new Settings(profile.host(), profile.port(), profile.nickname(),
                            profile.username(), body.get("realname").asText());
                }
                respond(exchange, 200, json.writeValueAsString(profile(profile)));
                return;
            }
            respond(exchange, 200, json.writeValueAsString(profile(profile)));
        }

        private void selection(HttpExchange exchange) throws IOException {
            if (rejectToken || !("Bearer " + TOKEN).equals(
                    exchange.getRequestHeaders().getFirst("Authorization"))) {
                respond(exchange, 401, "{\"error\":\"token rejected\"}");
                return;
            }
            if ("POST".equals(exchange.getRequestMethod())) {
                JsonNode body = json.readTree(exchange.getRequestBody().readAllBytes());
                selectedHost = body.get("host").asText();
                selectedPort = body.get("port").asInt();
            }
            respond(exchange, 200, json.createObjectNode()
                    .put("host", selectedHost)
                    .put("port", selectedPort).toString());
        }

        private static java.util.Map<String, Object> profile(Settings settings) {
            return java.util.Map.of(
                    "host", settings.host(),
                    "port", settings.port(),
                    "nickname", settings.nickname(),
                    "username", settings.username(),
                    "realname", settings.realname());
        }

        private void respond(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
