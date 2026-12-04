package ua.kpi.coursework.irc.remote;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileTokenStoreTest {

    @TempDir
    Path directory;

    @Test
    void returnsEmptyWhenFileDoesNotExist() throws IOException {
        FileTokenStore store = new FileTokenStore(directory.resolve("token"));

        assertEquals(Optional.empty(), store.load());
    }

    @Test
    void savesLoadsAndClearsToken() throws IOException {
        Path path = directory.resolve("nested/token");
        FileTokenStore store = new FileTokenStore(path);

        store.save("irc_secret-token\n");

        assertEquals(Optional.of("irc_secret-token"), store.load());
        assertTrue(path.toFile().exists());

        store.clear();
        assertFalse(path.toFile().exists());
        assertEquals(Optional.empty(), store.load());
    }

    @Test
    void rejectsBlankToken() {
        FileTokenStore store = new FileTokenStore(directory.resolve("token"));

        assertThrows(IllegalArgumentException.class, () -> store.save(" "));
    }
}
