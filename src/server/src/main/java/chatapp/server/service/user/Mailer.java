package chatapp.server.service.user;

/** Sends the e-mails of the User service. */
public interface Mailer {

    /**
     * Tells a person their new password after "Forgot password".
     *
     * @throws chatapp.common.ServiceException RULE for a bad address; SERVER when mail is not set up or the send fails
     */
    void sendNewPassword(String toEmail, String fullName, String username, String newPassword);
}
