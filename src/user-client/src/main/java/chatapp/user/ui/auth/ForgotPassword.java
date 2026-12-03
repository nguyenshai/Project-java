package chatapp.user.ui.auth;

import chatapp.common.service.UserService;
import chatapp.common.ServiceException;
import chatapp.user.ui.shared.Background;
import chatapp.user.ui.shared.Form;
import chatapp.user.ui.shared.Ui;
import javax.swing.*;
import java.awt.*;

/**
 * F04 Reset password (Figma A6–A7). The server sets a random password and emails it; the preview
 * confirms it in a card ("Check your email") without showing the password. A real SMTP send comes in Version 2.
 */
public final class ForgotPassword extends JPanel {
    private final UserService server;
    private final Runnable onBack;

    public ForgotPassword(UserService server, Runnable onBack) {
        super(new BorderLayout());
        this.server = server;
        this.onBack = onBack;
        request();
    }

    private void request() {
        Form form = new Form();
        AuthCard page = new AuthCard(400) {{
            JButton back = Ui.button("Back to sign in", Ui.Style.LINK, "back", onBack);
            card.add(back);
            gap(12);
            brand();
            heading("Reset password", "Enter the email on your account. We'll generate a new random password and send it to you.");
            Form.Field email = form.text("email", "Email", "name@example.com", null);
            card.add(email);
            gap(6);
            JButton[] send = new JButton[1];
            Runnable submit = () -> {
                if (!send[0].isEnabled()) return;   // already sending (Enter pressed again)
                String address = form.value("email");
                send[0].setEnabled(false);
                send[0].setText("Sending...");
                Background.run(() -> server.resetPassword(address), sentTo -> sent(sentTo), e -> {
                    send[0].setEnabled(true);
                    send[0].setText("Send new password");
                    if (!form.show(e)) email.error(e.getMessage());
                });
            };
            ((JTextField) email.input).addActionListener(e -> submit.run());
            send[0] = primary("Send new password", "mail", submit);
            card.add(send[0]);
            finish();
        }};
        show(page);
    }

    private void sent(String address) {
        AuthCard page = new AuthCard(480) {{
            brand();
            heading("Check your email", null);
            card.add(Ui.banner(Ui.Banner.SUCCESS, "A new password was sent to " + address + "."));
            gap(14);
            card.add(primary("Back to sign in", null, onBack));
            finish();
        }};
        show(page);
    }

    private void show(JComponent page) {
        removeAll();
        add(page);
        revalidate();
        repaint();
    }
}
