package chatapp.server;

import chatapp.server.config.ServerConfig;
import chatapp.server.network.TcpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerAppTest {

    @TempDir
    Path dir;

    @Test
    void theApplicationStartsListensAndStops() throws IOException {
        Path config = dir.resolve("chatapp.properties");
        Files.writeString(config, "server.port=0\n");
        System.setProperty(ServerConfig.PROPERTY, config.toString());
        try (ConfigurableApplicationContext ctx = SpringApplication.run(ServerApp.class,
                "--spring.main.banner-mode=off")) {
            int port = ctx.getBean(TcpServer.class).boundPort();
            assertTrue(port > 0);
            try (Socket s = new Socket("localhost", port)) {
                assertTrue(s.isConnected());
            }
        } finally {
            System.clearProperty(ServerConfig.PROPERTY);
        }
    }
}
