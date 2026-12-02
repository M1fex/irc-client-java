package ua.kpi.coursework.irc.remote;

import java.nio.file.Path;

/** Вибирає захищене сховище токена відповідно до платформи. */
public final class DefaultTokenStore {
    private DefaultTokenStore() {
    }

    public static TokenStore create() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            return new WindowsCredentialTokenStore();
        }
        Path path = Path.of(System.getProperty("user.home"), ".irc-client", "installation-token");
        return new FileTokenStore(path);
    }
}
