package chatapp.admin.ui.accounts;

import chatapp.admin.ui.shared.Ui;

import javax.swing.*;
import java.awt.Component;

/** The questions and messages the Users pages put in front of the administrator; tests replace them. */
public interface Prompts {

    /** Asks for confirmation. {@code who} names the account, {@code body} says what will happen. */
    boolean confirm(Component parent, String title, String who, String body);

    /** Asks for a new password twice. Returns {password, repeat}, or null when cancelled. */
    String[] newPassword(Component parent, String title);

    void message(Component parent, String title, String text, boolean error);

    Prompts SWING = new Prompts() {
        @Override
        public boolean confirm(Component parent, String title, String who, String body) {
            return JOptionPane.showOptionDialog(parent, new Object[]{Ui.label(who, 14, true), body}, title, JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, new String[]{"Cancel", title}, "Cancel") == 1;
        }

        @Override
        public String[] newPassword(Component parent, String title) {
            JPasswordField first = new JPasswordField(20), second = new JPasswordField(20);
            JPanel fields = Ui.column();
            fields.add(new JLabel("New password (at least 8 characters)"));
            fields.add(first);
            fields.add(new JLabel("Confirm password"));
            fields.add(second);
            boolean ok = JOptionPane.showConfirmDialog(parent, fields, title, JOptionPane.OK_CANCEL_OPTION)
                == JOptionPane.OK_OPTION;
            String[] typed = ok ? new String[]{new String(first.getPassword()), new String(second.getPassword())} : null;
            first.setText("");
            second.setText("");
            return typed;
        }

        @Override
        public void message(Component parent, String title, String text, boolean error) {
            JOptionPane.showMessageDialog(parent, text, title,
                error ? JOptionPane.ERROR_MESSAGE : JOptionPane.INFORMATION_MESSAGE);
        }
    };
}
