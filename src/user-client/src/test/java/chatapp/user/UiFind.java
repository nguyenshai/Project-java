package chatapp.user;

import chatapp.common.service.UserService;
import javax.swing.*;
import java.awt.*;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Finds Swing components the way the other User UI tests do: by visible text, hint or accessible name. */
final class UiFind {
    private UiFind() {}

    static JTextField field(Container root, String hint) {
        return all(root, JTextField.class).stream().filter(f -> !(f instanceof JPasswordField))
            .filter(f -> hint.equals(f.getAccessibleContext().getAccessibleName())).findFirst()
            .orElseThrow(() -> new AssertionError("Missing field: " + hint));
    }

    static JComponent accessible(Container root, String prefix) {
        return all(root, JComponent.class).stream().filter(c -> c.getAccessibleContext() != null)
            .filter(c -> {
                String name = c.getAccessibleContext().getAccessibleName();
                return name != null && name.startsWith(prefix)
                    && (c.getActionMap().get("open") != null || c.getActionMap().get("toggle") != null);
            }).findFirst().orElseThrow(() -> new AssertionError("Missing item: " + prefix));
    }

    /** Opens a conversation in the Chat page's list. */
    static void openChat(Container root, String title) {
        accessible(root, title).getActionMap().get("open").actionPerformed(null);
    }

    static JButton button(Container root, String label) {
        return buttons(root, label).stream().findFirst().orElseThrow(() -> new AssertionError("Missing button: " + label));
    }

    static List<JButton> buttons(Container root, String label) {
        return all(root, JButton.class).stream().filter(b -> label.equals(b.getText())).toList();
    }

    static JButton buttonNamed(Container root, String accessibleName) {
        return all(root, JButton.class).stream()
            .filter(b -> accessibleName.equals(b.getAccessibleContext().getAccessibleName())).findFirst()
            .orElseThrow(() -> new AssertionError("Missing button: " + accessibleName));
    }

    static boolean hasText(Container root, String text) {
        for (Component c : components(root)) {
            if (c instanceof JLabel l && l.getText() != null && l.getText().contains(text)) return true;
            if (c instanceof JTextArea a && a.getText().contains(text)) return true;
            if (c instanceof JButton b && b.getText() != null && b.getText().contains(text)) return true;
        }
        return false;
    }

    static <T> List<T> all(Container root, Class<T> type) {
        return components(root).stream().filter(type::isInstance).map(type::cast).toList();
    }

    static List<Component> components(Container root) {
        List<Component> result = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (!child.isVisible()) continue;
            result.add(child);
            if (child instanceof Container container) result.addAll(components(container));
        }
        return result;
    }

    /** Polls {@code condition} on the Swing thread for at most two seconds. */
    static boolean eventually(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + 2_000_000_000L;
        boolean[] ok = {false};
        do {
            SwingUtilities.invokeAndWait(() -> ok[0] = condition.getAsBoolean());
            if (ok[0]) return true;
            Thread.sleep(25);
        } while (System.nanoTime() < end);
        return false;
    }

    /** A {@link UserService} that behaves like {@code real} except for the methods named in {@code overrides}. */
    static UserService wrap(UserService real, Map<String, Function<Object[], Object>> overrides) {
        return (UserService) Proxy.newProxyInstance(UserService.class.getClassLoader(), new Class<?>[]{UserService.class},
            (proxy, method, args) -> {
                var override = overrides.get(method.getName());
                if (override != null) return override.apply(args);
                try {
                    return method.invoke(real, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }
}
