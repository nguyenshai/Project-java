package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import java.util.Properties;

/** {@link Mailer} over SMTP (Spring's {@code JavaMailSenderImpl}). Nothing secret is ever logged or put in an error. */
public final class SmtpMailer implements Mailer {

    static final String NOT_CONFIGURED = "Email is not set up on this server.";
    static final String BAD_ADDRESS = "Enter a valid email address.";
    static final String SEND_FAILED = "Could not send the email. Check the mail settings or try again later.";
    static final String SUBJECT = "Your new ChatApp password";

    private static final Logger LOG = LoggerFactory.getLogger(SmtpMailer.class);

    private final MailSettings settings;
    private final JavaMailSenderImpl sender;

    public SmtpMailer(MailSettings settings) {
        this.settings = settings;
        this.sender = settings != null && settings.isConfigured() ? build(settings) : null;
    }

    @Override
    public void sendNewPassword(String toEmail, String fullName, String username, String newPassword) {
        String to = toEmail == null ? "" : toEmail.strip();
        if (to.isEmpty() || to.indexOf('@') < 1 || to.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            throw new ServiceException(Code.RULE, BAD_ADDRESS);
        }
        if (sender == null) {
            throw new ServiceException(Code.SERVER, NOT_CONFIGURED);
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(settings.user());
        message.setTo(to);
        message.setSubject(SUBJECT);
        message.setText(body(fullName, username, newPassword));
        try {
            sender.send(message);
        } catch (RuntimeException e) {
            // Only the class name: the cause text may hold the address or the server's reply.
            LOG.warn("Sending the new-password email failed: {}", e.getClass().getSimpleName());
            throw new ServiceException(Code.SERVER, SEND_FAILED);
        }
    }

    static String body(String fullName, String username, String newPassword) {
        String name = fullName == null ? "" : fullName.strip();
        return (name.isEmpty() ? "Hello," : "Hello " + name + ",") + "\n\n"
                + "A new password was set for your ChatApp account.\n\n"
                + "Username: " + username + "\n"
                + "New password: " + newPassword + "\n\n"
                + "Sign in with it, then change it in Account as soon as you can.\n"
                + "If you did not ask for a new password, please contact support.\n";
    }

    private static JavaMailSenderImpl build(MailSettings s) {
        JavaMailSenderImpl impl = new JavaMailSenderImpl();
        impl.setHost(s.host().strip());
        impl.setPort(s.port());
        impl.setUsername(s.user().strip());
        boolean hasPassword = s.password() != null && !s.password().isBlank();
        if (hasPassword) {
            impl.setPassword(s.password());
        }
        impl.setDefaultEncoding("UTF-8");
        String timeout = String.valueOf(s.timeoutMillis() > 0 ? s.timeoutMillis() : MailSettings.DEFAULT_TIMEOUT_MILLIS);
        Properties p = impl.getJavaMailProperties();
        p.put("mail.smtp.auth", String.valueOf(hasPassword));
        if (s.port() == 465) {
            p.put("mail.smtp.ssl.enable", "true");
        } else {
            p.put("mail.smtp.starttls.enable", "true"); // used when the server offers it; not required
        }
        p.put("mail.smtp.ssl.checkserveridentity", "true");
        p.put("mail.smtp.connectiontimeout", timeout);
        p.put("mail.smtp.timeout", timeout);
        p.put("mail.smtp.writetimeout", timeout);
        return impl;
    }
}
