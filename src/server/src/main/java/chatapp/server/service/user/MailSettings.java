package chatapp.server.service.user;

/** SMTP settings for {@link SmtpMailer}. An empty password is allowed (a local test server needs none). */
public record MailSettings(String host, int port, String user, String password, int timeoutMillis) {

    public static final int DEFAULT_TIMEOUT_MILLIS = 15_000;

    public MailSettings(String host, int port, String user, String password) {
        this(host, port, user, password, DEFAULT_TIMEOUT_MILLIS);
    }

    /** True when there is a host and a user (the user is also the sender address). */
    public boolean isConfigured() {
        return host != null && !host.isBlank() && user != null && !user.isBlank();
    }

    /** Never prints the password. */
    @Override
    public String toString() {
        return "MailSettings[host=" + host + ", port=" + port + ", user=" + user + ", password=***, timeoutMillis="
                + timeoutMillis + "]";
    }
}
