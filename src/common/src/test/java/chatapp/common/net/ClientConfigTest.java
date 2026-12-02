package chatapp.common.net;

import chatapp.common.ServiceException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClientConfigTest {

    @TempDir
    Path dir;

    @Test
    void readsOnlyTheServerKeys() throws IOException {
        Path f = dir.resolve("chatapp.properties");
        Files.writeString(f, "server.host=10.0.0.5\nserver.port=6000\ndb.password=secret\n");
        assertEquals(new ClientConfig("10.0.0.5", 6000), ClientConfig.load(f));
    }

    @Test
    void missingFileGivesDefaults() {
        assertEquals(new ClientConfig("localhost", 5555), ClientConfig.load(dir.resolve("none.properties")));
    }

    @Test
    void badPortIsAConnectionError() throws IOException {
        Path f = dir.resolve("a.properties");
        Files.writeString(f, "server.port=abc\n");
        assertEquals(ServiceException.Code.CONNECTION,
                assertThrows(ServiceException.class, () -> ClientConfig.load(f)).code());
        Files.writeString(f, "server.port=70000\n");
        assertThrows(ServiceException.class, () -> ClientConfig.load(f));
    }

    @Test
    void systemPropertyPicksTheFile() throws IOException {
        Path f = dir.resolve("custom.properties");
        Files.writeString(f, "server.port=7001\n");
        System.setProperty(ClientConfig.PROPERTY, f.toString());
        try {
            assertEquals(7001, ClientConfig.load().port());
        } finally {
            System.clearProperty(ClientConfig.PROPERTY);
        }
    }
}
