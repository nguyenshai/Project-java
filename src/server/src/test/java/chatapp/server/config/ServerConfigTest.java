package chatapp.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerConfigTest {

    @TempDir
    Path dir;

    @Test
    void readsPortAndDatabaseSettings() throws IOException {
        Path f = dir.resolve("c.properties");
        Files.writeString(f, "server.port=6001\ndb.url=jdbc:postgresql://h:1/x\ndb.user=u\ndb.password=pw\n");
        ServerConfig c = ServerConfig.load(f);
        assertEquals(6001, c.port());
        assertEquals("jdbc:postgresql://h:1/x", c.dbUrl());
        assertEquals("u", c.dbUser());
        assertEquals("pw", c.dbPassword());
    }

    @Test
    void missingFileGivesDefaults() {
        ServerConfig c = ServerConfig.load(dir.resolve("none.properties"));
        assertEquals(5555, c.port());
        assertEquals("postgres", c.dbUser());
    }

    @Test
    void badPortIsAStartupError() throws IOException {
        Path f = dir.resolve("c.properties");
        Files.writeString(f, "server.port=abc\n");
        assertThrows(IllegalStateException.class, () -> ServerConfig.load(f));
        Files.writeString(f, "server.port=70000\n");
        assertThrows(IllegalStateException.class, () -> ServerConfig.load(f));
    }

    @Test
    void toStringDoesNotLeakThePassword() {
        assertFalse(new ServerConfig(1, "u", "x", "topsecret").toString().contains("topsecret"));
    }

    @Test
    void systemPropertyPicksTheFile() throws IOException {
        Path f = dir.resolve("custom.properties");
        Files.writeString(f, "server.port=7002\n");
        System.setProperty(ServerConfig.PROPERTY, f.toString());
        try {
            assertEquals(7002, ServerConfig.load().port());
        } finally {
            System.clearProperty(ServerConfig.PROPERTY);
        }
    }
}
