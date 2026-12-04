package ua.kpi.coursework.irc.remote;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/** Налаштування клієнта HTTPS API збережених профілів. */
public record ApiConfig(URI baseUri, Duration requestTimeout) {
    public ApiConfig {
        Objects.requireNonNull(baseUri, "baseUri");
        Objects.requireNonNull(requestTimeout, "requestTimeout");
        String scheme = baseUri.getScheme();
        String host = baseUri.getHost();
        if (scheme == null
                || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))
                || host == null) {
            throw new IllegalArgumentException("API потребує абсолютний http(s) URL");
        }
        if (scheme.equalsIgnoreCase("http") && !isLoopback(host)) {
            throw new IllegalArgumentException(
                    "Для віддаленого API потрібен HTTPS; HTTP дозволено лише для localhost");
        }
        if (requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("Тайм-аут API має бути додатним");
        }
        if (!baseUri.toString().endsWith("/")) {
            baseUri = URI.create(baseUri + "/");
        }
        if (baseUri.getQuery() != null || baseUri.getFragment() != null) {
            throw new IllegalArgumentException("Адреса API не може містити query або fragment");
        }
    }

    public static ApiConfig of(String url) {
        return new ApiConfig(URI.create(url), Duration.ofSeconds(10));
    }

    static boolean isLoopback(String host) {
        return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "[::1]".equals(host);
    }
}
