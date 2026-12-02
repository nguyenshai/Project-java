package chatapp.common.net;

import chatapp.common.ServiceException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Where the server is. Clients read only the {@code server.*} keys of
 * {@code chatapp.properties}; DB, mail and LLM settings are never read here.
 * <p>
 * Search order: the {@code -Dchatapp.config=<path>} system property, then
 * {@code chatapp.properties} in the working directory, then the defaults.
 */
public record ClientConfig(String host, int port) {

    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_PORT = 5555;
    public static final String PROPERTY = "chatapp.config";
    public static final String FILE_NAME = "chatapp.properties";

    public static ClientConfig load() {
        String override = System.getProperty(PROPERTY);
        return load(override != null && !override.isBlank() ? Path.of(override) : Path.of(FILE_NAME));
    }

    /** Reads {@code file}; a missing file gives the defaults. */
    public static ClientConfig load(Path file) {
        Properties props = new Properties();
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException e) {
                throw new ServiceException(ServiceException.Code.CONNECTION,
                        "Cannot read " + file + ": " + e.getMessage());
            }
        }
        String host = props.getProperty("server.host", DEFAULT_HOST).trim();
        if (host.isEmpty()) {
            host = DEFAULT_HOST;
        }
        String rawPort = props.getProperty("server.port", String.valueOf(DEFAULT_PORT)).trim();
        int port;
        try {
            port = Integer.parseInt(rawPort);
        } catch (NumberFormatException e) {
            throw new ServiceException(ServiceException.Code.CONNECTION,
                    "server.port is not a number: " + rawPort);
        }
        if (port < 1 || port > 65535) {
            throw new ServiceException(ServiceException.Code.CONNECTION,
                    "server.port must be 1-65535: " + port);
        }
        return new ClientConfig(host, port);
    }
}
