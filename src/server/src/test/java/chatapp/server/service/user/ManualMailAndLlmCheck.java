package chatapp.server.service.user;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Try a real send and a real AI call once. Skipped unless {@code -Dchatapp.manual=true}. Settings come from the
 * file in {@code -Dchatapp.config} (default {@code ../../chatapp.properties}): mail.host, mail.port, mail.user,
 * mail.password, llm.url, llm.model, llm.api-key. The mail goes to {@code -Dchatapp.manual.to}.
 * The name does not end in "Test", so run it on purpose, e.g.
 * {@code ./mvnw -pl src/server test -Dtest=ManualMailAndLlmCheck -Dchatapp.manual=true -Dchatapp.manual.to=me@example.com}.
 * Keys and passwords are never printed.
 */
@EnabledIfSystemProperty(named = "chatapp.manual", matches = "true")
class ManualMailAndLlmCheck {

    @Test
    void sendsARealNewPasswordEmail() {
        String to = System.getProperty("chatapp.manual.to", "").strip();
        if (to.isEmpty()) {
            fail("Set -Dchatapp.manual.to=<your email address>");
        }
        Properties p = load();
        MailSettings settings = new MailSettings(text(p, "mail.host"), port(p), text(p, "mail.user"), text(p, "mail.password"));
        new SmtpMailer(settings).sendNewPassword(to, "Test Person", "testperson", "Sample-Pass-123");
        System.out.println("mail sent");
    }

    @Test
    void callsTheRealAssistant() {
        Properties p = load();
        LlmAssistant ai = new LlmAssistant(new LlmSettings(text(p, "llm.url"), text(p, "llm.model"), text(p, "llm.api-key")));
        List<String> replies = ai.suggest(List.of(
                new LlmMessage(false, "Hi! Are you free for lunch tomorrow?"),
                new LlmMessage(true, "Maybe, what time?"),
                new LlmMessage(false, "Around 12:30 near the office?")));
        System.out.println("suggest:");
        replies.forEach(r -> System.out.println("  - " + r));
        for (String tone : chatapp.common.service.UserService.TONES) {
            System.out.println("improve (" + tone + "): " + ai.improve("pls send me ur msg tmr", tone));
        }
    }

    private static Properties load() {
        Path file = Path.of(System.getProperty("chatapp.config", "../../chatapp.properties"));
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file)) {
            p.load(r);
        } catch (IOException e) {
            fail("Cannot read " + file.toAbsolutePath() + " (set -Dchatapp.config=<path>)");
        }
        return p;
    }

    private static String text(Properties p, String key) {
        return p.getProperty(key, "").strip();
    }

    private static int port(Properties p) {
        String raw = text(p, "mail.port");
        try {
            return raw.isEmpty() ? 587 : Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            fail("mail.port must be a number");
            return 0;
        }
    }
}
