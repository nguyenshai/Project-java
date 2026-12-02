package chatapp.server.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Server settings from {@code chatapp.properties}. Secrets stay in that file, never in git. */
public record ServerConfig(int port, String dbUrl, String dbUser, String dbPassword) {

    public static final int DEFAULT_PORT = 5555;
    public static final String PROPERTY = "chatapp.config";
    public static final String FILE_NAME = "chatapp.properties";
    private static final String DEFAULT_DB_URL = "jdbc:postgresql://localhost:5433/chatapp";

    /** {@code -Dchatapp.config=<path>} if set, else {@code chatapp.properties} in the working directory. */
    public static ServerConfig load() {
        String custom = System.getProperty(PROPERTY);
        return load(Path.of(custom != null && !custom.isBlank() ? custom : FILE_NAME));
    }

    /** A missing file gives the defaults; a bad value is a startup error with a clear message. */
    public static ServerConfig load(Path file) {
        Properties p = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file)) {
                p.load(r);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read " + file + ": " + e.getMessage(), e);
            }
        }
        return new ServerConfig(
                port(p.getProperty("server.port")),
                text(p, "db.url", DEFAULT_DB_URL),
                text(p, "db.user", "postgres"),
                text(p, "db.password", ""));
    }

    private static String text(Properties p, String key, String fallback) {
        String v = p.getProperty(key);
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    private static int port(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_PORT;
        }
        try {
            int port = Integer.parseInt(raw.trim());
            if (port >= 0 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException ignored) {
            // reported below
        }
        throw new IllegalStateException("server.port must be a number from 0 to 65535, but is '" + raw + "'");
    }

    /** The password is left out so a log line cannot leak it. */
    @Override
    public String toString() {
        return "ServerConfig[port=" + port + ", dbUrl=" + dbUrl + ", dbUser=" + dbUser + "]";
    }
}
