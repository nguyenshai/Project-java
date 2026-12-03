package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class SmtpMailerTest {

    private static final String PASSWORD = "N3w-Secret-Pass";

    private static MailSettings settingsFor(int port, int timeout) {
        return new MailSettings("127.0.0.1", port, "bot@chatapp.test", "mail-secret", timeout);
    }

    @Test
    void sendsTheMessageWithTheRightEnvelopeSubjectAndUtf8Body() throws Exception {
        try (FakeSmtp smtp = new FakeSmtp()) {
            SmtpMailer mailer = new SmtpMailer(settingsFor(smtp.port(), 5000));
            mailer.sendNewPassword("maya@example.com", "Nguyễn Thị Hải", "haintt", PASSWORD);

            assertEquals(1, smtp.mails().size());
            FakeSmtp.Mail mail = smtp.mails().getFirst();
            assertEquals("bot@chatapp.test", mail.from());
            assertEquals(List.of("maya@example.com"), mail.to());
            MimeMessage message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(mail.data()));
            assertEquals("Your new ChatApp password", message.getSubject());
            String text = (String) message.getContent();
            assertTrue(text.contains("Nguyễn Thị Hải"), "UTF-8 name survives");
            assertTrue(text.contains("haintt"));
            assertTrue(text.contains(PASSWORD));
        }
    }

    @Test
    void notConfiguredIsAServerError() {
        for (MailSettings settings : List.of(new MailSettings("", 25, "bot@chatapp.test", ""),
                new MailSettings("localhost", 25, " ", "x"), new MailSettings(null, 25, null, null))) {
            ServiceException e = assertThrows(ServiceException.class,
                    () -> new SmtpMailer(settings).sendNewPassword("maya@example.com", "Maya", "maya", PASSWORD));
            assertEquals(Code.SERVER, e.code());
            assertEquals("Email is not set up on this server.", e.getMessage());
        }
    }

    @Test
    void aBadAddressIsARuleErrorAndNothingIsSent() throws Exception {
        try (FakeSmtp smtp = new FakeSmtp()) {
            SmtpMailer mailer = new SmtpMailer(settingsFor(smtp.port(), 5000));
            for (String bad : new String[]{null, "", "   ", "no-at-sign", "@example.com", "a b@example.com", "a@example.com\r\nBcc: x@y.z"}) {
                ServiceException e = assertThrows(ServiceException.class,
                        () -> mailer.sendNewPassword(bad, "Maya", "maya", PASSWORD), String.valueOf(bad));
                assertEquals(Code.RULE, e.code());
                assertEquals("Enter a valid email address.", e.getMessage());
            }
            assertTrue(smtp.mails().isEmpty());
        }
    }

    @Test
    void nothingListeningIsAServerErrorWithoutTheSecrets() throws Exception {
        int freePort;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            freePort = probe.getLocalPort();
        }
        SmtpMailer mailer = new SmtpMailer(settingsFor(freePort, 2000));
        ServiceException e = assertThrows(ServiceException.class,
                () -> mailer.sendNewPassword("maya@example.com", "Maya", "maya", PASSWORD));
        assertEquals(Code.SERVER, e.code());
        assertEquals("Could not send the email. Check the mail settings or try again later.", e.getMessage());
        assertFalse(e.getMessage().contains(PASSWORD));
        assertFalse(e.getMessage().contains("mail-secret"));
        assertFalse(e.getMessage().contains("maya@example.com"));
    }

    @Test
    void aServerThatNeverAnswersTimesOut() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            List<Socket> held = new ArrayList<>();
            Thread holder = new Thread(() -> {
                try {
                    while (true) {
                        held.add(silent.accept());   // accepted, never answered
                    }
                } catch (Exception e) {
                    // closed at the end of the test
                }
            });
            holder.setDaemon(true);
            holder.start();

            SmtpMailer mailer = new SmtpMailer(settingsFor(silent.getLocalPort(), 500));
            long start = System.nanoTime();
            ServiceException e = assertThrows(ServiceException.class,
                    () -> mailer.sendNewPassword("maya@example.com", "Maya", "maya", PASSWORD));
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertEquals(Code.SERVER, e.code());
            assertTrue(millis < 3000, "failed within about 3 s but took " + millis + " ms");
            for (Socket s : held) {
                s.close();
            }
        }
    }

    @Test
    void settingsNeverPrintTheirSecrets() {
        assertFalse(settingsFor(25, 1000).toString().contains("mail-secret"));
        assertFalse(new LlmSettings("http://x/v1", "m", "sk-secret").toString().contains("sk-secret"));
    }
}
