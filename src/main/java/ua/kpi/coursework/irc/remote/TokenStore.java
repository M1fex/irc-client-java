package ua.kpi.coursework.irc.remote;

import java.io.IOException;
import java.util.Optional;

/** Захищене сховище токена інсталяції на боці Windows-клієнта. */
public interface TokenStore {
    Optional<String> load() throws IOException;

    void save(String token) throws IOException;

    void clear() throws IOException;
}
