package chatapp.user;

import chatapp.common.ServiceException;
import chatapp.common.net.ClientConfig;
import chatapp.user.crypto.EncryptingUserService;
import chatapp.user.net.ReconnectingUserService;
import chatapp.user.ui.UserFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.util.Arrays;

/**
 * Starts the User client. By default it talks to the real server named in {@code chatapp.properties}
 * ({@code server.host}, {@code server.port}); the window opens even when the server is not running, and
 * the first connection is made at the first call. With {@code --preview} (or {@code -Dchatapp.preview=true})
 * it starts the in-memory preview instead: sign in with any sample account, e.g. {@code mayachen}
 * / {@code chatapp123}, or create a new account on the Register page.
 */
public final class UserApp {
    private UserApp() {}

    public static void main(String[] args) {
        if (Arrays.asList(args).contains("--preview") || Boolean.getBoolean("chatapp.preview")) {
            SwingUtilities.invokeLater(() -> new UserFrame().setVisible(true));
            return;
        }
        ClientConfig config;
        try {
            config = ClientConfig.load();
        } catch (ServiceException e) {
            JOptionPane.showMessageDialog(null, e.getMessage(), "ChatApp", JOptionPane.ERROR_MESSAGE);
            System.exit(1);
            return;
        }
        var link = new ReconnectingUserService(config);
        var encrypted = new EncryptingUserService(link.service());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            encrypted.close();
            link.close();
        }, "close-link"));
        SwingUtilities.invokeLater(() -> {
            var frame = new UserFrame(encrypted.service());
            link.onEvent(event -> {
                encrypted.onEvent(event);
                frame.onServerEvent(event);
            });
            frame.setVisible(true);
        });
    }
}
