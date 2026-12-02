package ua.kpi.coursework.irc.api;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import ua.kpi.coursework.irc.settings.DatabaseConfig;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiServerConfigTest {

    private static final DatabaseConfig DB =
            new DatabaseConfig("jdbc:postgresql://localhost/irc", "postgres", null);

    @Test
    void withoutTlsBindsOnlyToLoopback() {
        assertThrows(IllegalArgumentException.class,
                () -> new ApiServerConfig("0.0.0.0", 8080, DB, null, null, null));

        ApiServerConfig local = new ApiServerConfig("127.0.0.1", 8080, DB, null, null, null);
        assertFalse(local.usesHttps());
    }

    @Test
    void withKeystoreAllowsExternalBind() {
        ApiServerConfig config = new ApiServerConfig(
                "0.0.0.0", 8443, DB, Path.of("server.p12"), "secret", "PKCS12");

        assertTrue(config.usesHttps());
    }

    @Test
    void keystoreRequiresPassword() {
        assertThrows(NullPointerException.class,
                () -> new ApiServerConfig(
                        "0.0.0.0", 8443, DB, Path.of("server.p12"), null, "PKCS12"));
    }
}
