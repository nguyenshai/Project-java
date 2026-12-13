package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.server.config.ServerConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Optional integrations from the same file as the server settings. */
final class UserSettings {
    private final Properties properties;

    private UserSettings(Properties properties) {
        this.properties = properties;
    }

    static UserSettings load() {
        String custom = System.getProperty(ServerConfig.PROPERTY);
        Path file = Path.of(custom == null || custom.isBlank() ? ServerConfig.FILE_NAME : custom);
        Properties values = new Properties();
        if (Files.isRegularFile(file)) {
            try (var reader = Files.newBufferedReader(file)) {
                values.load(reader);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read the User service settings.", e);
            }
        }
        return new UserSettings(values);
    }

    Mailer mailer() {
        String rawPort = properties.getProperty("mail.port", "587").strip();
        try {
            int port = rawPort.isEmpty() ? 587 : Integer.parseInt(rawPort);
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
            return new SmtpMailer(new MailSettings(properties.getProperty("mail.host"), port,
                    properties.getProperty("mail.user"), properties.getProperty("mail.password")));
        } catch (NumberFormatException e) {
            return (email, name, username, password) -> {
                throw new ServiceException(Code.SERVER,
                        "The SMTP port is invalid.");
            };
        }
    }

    Assistant assistant() {
        // Leave time for the server to return a useful error before the User RPC times out.
        return new LlmAssistant(new LlmSettings(properties.getProperty("llm.url"),
                properties.getProperty("llm.model"), properties.getProperty("llm.api-key"), 8_000));
    }
}
