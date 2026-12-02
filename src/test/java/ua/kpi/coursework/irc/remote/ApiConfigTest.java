package ua.kpi.coursework.irc.remote;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApiConfigTest {

    @Test
    void allowsHttpOnlyForLoopback() {
        assertEquals("https://irc.example.org/api/",
                new ApiConfig(URI.create("https://irc.example.org/api"),
                        Duration.ofSeconds(3)).baseUri().toString());
        assertEquals("http://127.0.0.1:8080/",
                ApiConfig.of("http://127.0.0.1:8080").baseUri().toString());
        assertEquals("http://localhost:8080/",
                ApiConfig.of("http://localhost:8080").baseUri().toString());
        assertThrows(IllegalArgumentException.class,
                () -> ApiConfig.of("http://irc.example.org"));
    }

    @Test
    void tokenNamespaceDependsOnApiAddress() {
        assertNotEquals(
                DefaultTokenStore.namespace(URI.create("https://one.example.org/")),
                DefaultTokenStore.namespace(URI.create("https://two.example.org/")));
    }
}
