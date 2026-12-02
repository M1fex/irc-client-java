package ua.kpi.coursework.irc.remote;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Вибирає захищене сховище токена відповідно до платформи й адреси API. */
public final class DefaultTokenStore {
    private DefaultTokenStore() {
    }

    public static TokenStore create(URI apiBase) {
        String namespace = namespace(apiBase);
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            return new WindowsCredentialTokenStore(namespace);
        }
        Path path = Path.of(System.getProperty("user.home"),
                ".irc-client", "tokens", namespace);
        return new FileTokenStore(path);
    }

    static String namespace(URI apiBase) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(apiBase.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 24);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступний", e);
        }
    }
}
