package chatapp.admin.ui.login;

import chatapp.admin.network.AdminClient.Authenticator;
import chatapp.admin.ui.shared.Ui;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.AdminProfile;
import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * Sign-in page of the Admin client, separate from the User client's login.
 * Empty fields are refused here; the server checks the credentials and the ADMIN role. The call runs off the
 * Swing thread, and the button stays disabled until the server has answered.
 */
public final class AdminLogin extends JPanel {
    private final JTextField username = Ui.field("Enter your username", 22);
    private final JPasswordField password = Ui.password("Enter your password", 22);
    private final JLabel error = Ui.muted(" ");
    private final Authenticator authenticator;
    private final Consumer<AdminProfile> onSignedIn;
    private final JButton signInButton;

    public AdminLogin(Authenticator authenticator, Consumer<AdminProfile> onSignedIn) {
        super(new GridBagLayout());
        this.authenticator = authenticator;
        this.onSignedIn = onSignedIn;
        setBackground(Ui.CANVAS);

        JPanel card = Ui.card(new BorderLayout(0, 18));
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Ui.LINE),
            BorderFactory.createEmptyBorder(28, 32, 28, 32)));

        JPanel brand = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        brand.setOpaque(false);
        JLabel mark = new JLabel(Ui.icon("brand", 22), SwingConstants.CENTER);
        mark.setOpaque(true);
        mark.setBackground(Ui.BLUE);
        mark.setPreferredSize(new Dimension(34, 34));
        brand.add(mark);
        brand.add(Box.createHorizontalStrut(10));
        brand.add(Ui.label("ChatApp Admin", 17, true));
        JPanel heading = Ui.column();
        heading.add(brand);
        heading.add(Box.createVerticalStrut(18));
        heading.add(Ui.label("Sign in", 26, true));
        heading.add(Box.createVerticalStrut(4));
        heading.add(Ui.muted("For system administrators only."));
        for (Component child : heading.getComponents()) ((JComponent) child).setAlignmentX(LEFT_ALIGNMENT);
        card.add(heading, BorderLayout.NORTH);

        JPanel fields = Ui.column();
        Ui.add(fields, labeled("Username", username));
        Ui.add(fields, labeled("Password", password));
        error.setForeground(Ui.RED);
        error.setAlignmentX(LEFT_ALIGNMENT);
        fields.add(error);
        card.add(fields);

        signInButton = Ui.button("Sign in", Ui.BLUE, Color.WHITE, this::submit);
        signInButton.setPreferredSize(new Dimension(0, 40));
        card.add(signInButton, BorderLayout.SOUTH);
        username.addActionListener(e -> submit());
        password.addActionListener(e -> submit());

        card.setPreferredSize(new Dimension(400, card.getPreferredSize().height));
        add(card);
    }

    /** Clears the form so the next administrator starts from an empty page. */
    public void reset() {
        username.setText("");
        password.setText("");
        error.setText(" ");
        signInButton.setEnabled(true);
    }

    /** Shows a message under the password field, for example after the connection was lost. */
    public void showMessage(String message) {
        error.setText(message);
    }

    private void submit() {
        if (!signInButton.isEnabled()) {
            return; // a sign-in is already waiting for the server
        }
        char[] secret = password.getPassword();
        String name = username.getText().strip();
        String pass = new String(secret);
        Arrays.fill(secret, '\0');
        if (name.isEmpty() || pass.isEmpty()) {
            error.setText("Enter your username and password.");
            return;
        }
        signInButton.setEnabled(false);
        error.setText("Signing in...");
        new SwingWorker<AdminProfile, Void>() {
            @Override protected AdminProfile doInBackground() {
                return authenticator.signIn(name, pass);
            }

            @Override protected void done() {
                try {
                    AdminProfile profile = get();
                    reset();
                    onSignedIn.accept(profile);
                } catch (ExecutionException e) {
                    error.setText(e.getCause() instanceof ServiceException se ? se.getMessage()
                        : "Something went wrong. Try again.");
                    password.setText("");
                    signInButton.setEnabled(true);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    signInButton.setEnabled(true);
                }
            }
        }.execute();
    }

    private static JPanel labeled(String title, JComponent field) {
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.setOpaque(false);
        JLabel label = Ui.label(title, 13, true);
        label.setLabelFor(field);
        panel.add(label, BorderLayout.NORTH);
        panel.add(field);
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, panel.getPreferredSize().height));
        return panel;
    }
}
