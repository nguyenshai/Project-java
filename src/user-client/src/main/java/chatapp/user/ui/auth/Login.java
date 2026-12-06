package chatapp.user.ui.auth;

import chatapp.common.service.UserService;
import chatapp.common.ServiceException;
import chatapp.user.ui.shared.Background;
import chatapp.user.ui.shared.Form;
import chatapp.user.ui.shared.Ui;
import javax.swing.*;
import java.awt.*;

/**
 * F02 Log in (Figma A1–A3). Separate from the Admin Login. Missing fields are marked under each
 * field; a wrong password or a locked account shows a red banner above the fields.
 */
public final class Login extends AuthCard {
    static final String CANNOT_REACH = "Cannot reach the server. Check that it is running and try again.";

    private final Form form = new Form();
    private final JPanel banner = new JPanel(new BorderLayout());
    private JButton signInButton;
    private boolean signingIn;

    public Login(UserService server, Runnable onSignIn, Runnable onRegister, Runnable onForgot) {
        super(400);
        brand();
        heading("Sign in", "Chat with your friends and groups.");
        banner.setOpaque(false);
        card.add(banner);
        Form.Field username = form.text("username", "Username", "Enter your username", null);
        Form.Field password = form.password("password", "Password", "Enter your password", null);
        card.add(username);
        gap(6);
        card.add(password);
        JPanel forgot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        forgot.setOpaque(false);
        forgot.add(Ui.button("Forgot password?", Ui.Style.LINK, null, onForgot));
        forgot.setMaximumSize(new Dimension(Integer.MAX_VALUE, forgot.getPreferredSize().height));
        card.add(forgot);
        gap(10);
        Runnable submit = () -> submit(server, onSignIn);
        signInButton = primary("Sign in", null, submit);
        card.add(signInButton);
        gap(10);
        card.add(prompt("New to ChatApp?", "Create account", onRegister));
        ((JTextField) username.input).addActionListener(e -> submit.run());
        ((JTextField) password.input).addActionListener(e -> submit.run());
        finish();
    }

    /** Clears the form so the next person starts from an empty page. */
    public void reset() {
        form.get("username").set("");
        form.clearPasswords();
        form.clearErrors();
        banner.removeAll();
        revalidate();
    }

    /** Shows a red banner above the fields, e.g. when the server ended the session. {@link #reset()} clears it. */
    public void showNotice(String text) {
        banner.removeAll();
        addError("alert", text);
        refreshBanner();
    }

    /** Signs in off the Swing thread; the button shows "Signing in..." meanwhile and a second click is ignored. */
    private void submit(UserService server, Runnable onSignIn) {
        if (signingIn) {
            return;
        }
        banner.removeAll();
        String name = form.value("username"), secret = form.value("password");
        setSigningIn(true);
        Background.run(() -> server.signIn(name, secret), account -> {
            setSigningIn(false);
            reset();
            onSignIn.run();
        }, e -> {
            setSigningIn(false);
            if (e.code() == ServiceException.Code.CONNECTION) {
                form.clearErrors();
                addError("alert", CANNOT_REACH);
            } else if (!form.show(e)) {
                form.clearPasswords();
                boolean locked = e.code() == ServiceException.Code.ACCOUNT_LOCKED;
                addError(locked ? "lock" : "alert", e.getMessage());
            }
            refreshBanner();
        });
    }

    private void setSigningIn(boolean running) {
        signingIn = running;
        signInButton.setEnabled(!running);
        signInButton.setText(running ? "Signing in..." : "Sign in");
    }

    private void addError(String icon, String text) {
        banner.add(Ui.banner(Ui.Banner.ERROR, icon, text));
        banner.setBorder(BorderFactory.createEmptyBorder(0, 0, 14, 0));
    }

    private void refreshBanner() {
        banner.setMaximumSize(new Dimension(Integer.MAX_VALUE, banner.getPreferredSize().height));
        revalidate();
        repaint();
    }
}
