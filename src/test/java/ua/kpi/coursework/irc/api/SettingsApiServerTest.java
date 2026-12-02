package ua.kpi.coursework.irc.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import ua.kpi.coursework.irc.settings.DatabaseConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SettingsApiServerTest {

    private static PostgreSQLContainer<?> postgres;
    private static SettingsApiServer server;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    @BeforeAll
    static void startApi() throws Exception {
        String externalUrl = System.getenv("TEST_DB_URL");
        DatabaseConfig database;
        if (externalUrl != null && !externalUrl.isBlank()) {
            database = new DatabaseConfig(externalUrl,
                    System.getenv().getOrDefault("TEST_DB_USER", "postgres"),
                    System.getenv("TEST_DB_PASSWORD"));
        } else {
            boolean dockerAvailable = DockerClientFactory.instance().isDockerAvailable();
            boolean required = Boolean.parseBoolean(
                    System.getenv().getOrDefault("REQUIRE_DB_TESTS", "false"));
            if (required) {
                assertTrue(dockerAvailable, "REQUIRE_DB_TESTS=true, але Docker недоступний");
            }
            assumeTrue(dockerAvailable,
                    "Docker недоступний — інтеграційні тести API пропущено");
            postgres = new PostgreSQLContainer<>("postgres:17-alpine");
            postgres.start();
            database = new DatabaseConfig(postgres.getJdbcUrl(),
                    postgres.getUsername(), postgres.getPassword());
        }
        server = SettingsApiServer.start(
                new ApiServerConfig("127.0.0.1", 0, database, null, null, null));
    }

    @AfterAll
    static void stopApi() {
        if (server != null) {
            server.close();
        }
        if (postgres != null) {
            postgres.stop();
        }
    }

    @Test
    void registersInstallationAndStoresProfileForServer() throws Exception {
        String token = register();

        HttpResponse<String> patch = patch(token, """
                {"host":"irc.example.org","port":7000,
                 "nickname":"alice","username":"alice_u","realname":"Alice"}
                """);
        assertEquals(200, patch.statusCode(), patch.body());
        JsonNode saved = JSON.readTree(patch.body());
        assertEquals("alice", saved.get("nickname").asText());

        HttpResponse<String> byKey = get(token, "?host=irc.example.org&port=7000");
        assertEquals(200, byKey.statusCode(), byKey.body());
        assertEquals("Alice", JSON.readTree(byKey.body()).get("realname").asText());

        HttpResponse<String> last = get(token, "");
        assertEquals(200, last.statusCode(), last.body());
        assertEquals("irc.example.org", JSON.readTree(last.body()).get("host").asText());
    }

    @Test
    void patchChangesOnlyProvidedFields() throws Exception {
        String token = register();
        patch(token, """
                {"host":"irc.example.org","port":7000,
                 "nickname":"bob","username":"bob_u","realname":"Bob"}
                """);

        HttpResponse<String> patch = patch(token, """
                {"host":"irc.example.org","port":7000,"nickname":"bob2"}
                """);

        assertEquals(200, patch.statusCode(), patch.body());
        JsonNode saved = JSON.readTree(patch.body());
        assertEquals("bob2", saved.get("nickname").asText());
        assertEquals("bob_u", saved.get("username").asText());
        assertEquals("Bob", saved.get("realname").asText());
    }

    @Test
    void installationsCannotReadEachOthersProfiles() throws Exception {
        String alice = register();
        String carol = register();
        patch(alice, """
                {"host":"irc.example.org","port":7000,"nickname":"alice"}
                """);

        HttpResponse<String> carolLast = get(carol, "");
        assertEquals(404, carolLast.statusCode(), carolLast.body());

        HttpResponse<String> carolPatch = patch(carol, """
                {"host":"irc.example.org","port":7000,"nickname":"carol"}
                """);
        assertEquals(200, carolPatch.statusCode(), carolPatch.body());

        assertEquals("alice", JSON.readTree(get(alice, "").body()).get("nickname").asText());
        assertEquals("carol", JSON.readTree(get(carol, "").body()).get("nickname").asText());
    }

    @Test
    void selectionIsExplicitAndProfilePatchDoesNotChangeIt() throws Exception {
        String token = register();
        patch(token, """
                {"host":"a.example.org","port":6667,"nickname":"alice"}
                """);
        HttpResponse<String> select = select(token, "b.example.org", 7000);
        assertEquals(200, select.statusCode(), select.body());

        assertEquals("b.example.org", selection(token).get("host").asText());
        patch(token, """
                {"host":"a.example.org","port":6667,"nickname":"alice2"}
                """);
        assertEquals("b.example.org", selection(token).get("host").asText());

        assertEquals(404, get(token, "").statusCode());
        patch(token, """
                {"host":"b.example.org","port":7000,"nickname":"bob"}
                """);
        assertEquals("bob", JSON.readTree(get(token, "").body()).get("nickname").asText());
    }

    @Test
    void selectionRequiresAuthentication() throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(
                        server.baseUri().resolve("selection"))
                .timeout(Duration.ofSeconds(3)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, response.statusCode());
    }

    @Test
    void rejectsMissingOrInvalidToken() throws Exception {
        HttpResponse<String> missing = HTTP.send(HttpRequest.newBuilder(
                        server.baseUri().resolve("settings"))
                .timeout(Duration.ofSeconds(3)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, missing.statusCode());

        HttpResponse<String> invalid = get("not-a-token", "");
        assertEquals(401, invalid.statusCode());
    }

    @Test
    void rejectsIncompleteServerSelection() throws Exception {
        String token = register();

        HttpResponse<String> response = patch(token, "{\"port\":7000,\"nickname\":\"alice\"}");

        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("host"));
    }

    private static String register() throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(
                        server.baseUri().resolve("installations"))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, response.statusCode(), response.body());
        String token = JSON.readTree(response.body()).get("token").asText();
        assertTrue(token.startsWith("irc_"));
        return token;
    }

    private static HttpResponse<String> get(String token, String query) throws Exception {
        URI uri = server.baseUri().resolve("settings" + query);
        return HTTP.send(HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> select(String token, String host, int port)
            throws Exception {
        return HTTP.send(HttpRequest.newBuilder(server.baseUri().resolve("selection"))
                .timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"host\":\"" + host + "\",\"port\":" + port + "}"))
                .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode selection(String token) throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(
                        server.baseUri().resolve("selection"))
                .timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return JSON.readTree(response.body());
    }

    private static HttpResponse<String> patch(String token, String body) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(server.baseUri().resolve("settings"))
                .timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
                .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
