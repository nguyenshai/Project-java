package chatapp.admin.ui.accounts;

import chatapp.admin.ui.preview.PreviewAdminService;
import chatapp.admin.ui.preview.PreviewData;
import chatapp.admin.ui.shared.Background;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.service.AdminService;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Users pages against the in-memory service, with scripted dialogs. */
class AccountsTest {

    /** Answers the dialogs from a script and records the messages shown. */
    private static final class Script implements Prompts {
        boolean confirmAnswer = true;
        String[] password;
        final List<String> messages = new ArrayList<>();
        final List<String> confirmations = new ArrayList<>();

        @Override public boolean confirm(Component parent, String title, String who, String body) {
            confirmations.add(title + " | " + who);
            return confirmAnswer;
        }

        @Override public String[] newPassword(Component parent, String title) { return password; }

        @Override public void message(Component parent, String title, String text, boolean error) {
            messages.add((error ? "error: " : "info: ") + text);
        }
    }

    private final PreviewData data = new PreviewData();
    private final PreviewAdminService preview = new PreviewAdminService(data);
    private final Script script = new Script();

    private Accounts screen(AdminService service) {
        return new Accounts(service, new PeriodPicker(2026), Background.INLINE, script);
    }

    private static void onEdt(Runnable body) throws Exception {
        SwingUtilities.invokeAndWait(body);
    }

    private static List<Component> all(Container root) {
        List<Component> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            out.add(c);
            if (c instanceof Container inner) out.addAll(all(inner));
        }
        return out;
    }

    private static <T extends Component> List<T> find(Container root, Class<T> type) {
        return all(root).stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static JButton button(Container root, String text) {
        return find(root, JButton.class).stream().filter(b -> text.equals(b.getText())).findFirst()
            .orElseThrow(() -> new AssertionError("no button " + text));
    }

    private static List<String> labels(Container root) {
        return find(root, JLabel.class).stream().map(JLabel::getText).filter(java.util.Objects::nonNull).toList();
    }

    private static boolean hasLabel(Container root, String part) {
        return labels(root).stream().anyMatch(t -> t.contains(part));
    }

    private static JTable table(Container root) {
        return find(root, JTable.class).get(0);
    }

    private static void openRow(Container root, int row) {
        JTable table = table(root);
        table.setRowSelectionInterval(row, row);
        table.getActionMap().get("openRow").actionPerformed(null);
    }

    private static List<JTextField> textFields(Container root) {
        return find(root, JTextField.class).stream().filter(f -> !(f instanceof JPasswordField)).toList();
    }

    @Test
    void theDirectoryShowsTheServicesUsersAndFiltersThroughIt() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            assertEquals(preview.listUsers(null, null).size(), table(users).getRowCount());
            assertTrue(hasLabel(users, preview.listUsers(null, null).size() + " users"));
            textFields(users).get(0).setText("maya");
            assertEquals(1, table(users).getRowCount());
            textFields(users).get(0).setText("");
            @SuppressWarnings("unchecked") JComboBox<String> status = find(users, JComboBox.class).get(0);
            status.setSelectedItem("Locked");
            assertEquals(preview.listUsers(null, AccountStatus.LOCKED).size(), table(users).getRowCount());
            assertTrue(table(users).getRowCount() > 0);
        });
    }

    @Test
    void aLateDetailReplyDoesNotReplaceTheNewerOne() throws Exception {
        List<Runnable> pending = new ArrayList<>(); // replies held back, so they can arrive out of order
        Background held = new Background() {
            @Override public <T> void run(java.util.function.Supplier<T> work, java.util.function.Consumer<T> ok,
                    java.util.function.Consumer<ServiceException> failed) {
                pending.add(() -> Background.INLINE.run(work, ok, failed));
            }
        };
        onEdt(() -> {
            Accounts users = new Accounts(preview, new PeriodPicker(2026), held, script);
            pending.remove(0).run(); // the list
            String first = (String) table(users).getValueAt(0, 0), second = (String) table(users).getValueAt(1, 0);
            openRow(users, 0);
            openRow(users, 1);
            pending.remove(1).run(); // the second user's page arrives first
            pending.remove(0).run(); // then the first one, late
            assertTrue(hasLabel(users, second));
            assertFalse(hasLabel(users, first));
        });
    }

    @Test
    void aFailedListShowsTheServersMessage() throws Exception {
        AdminService down = failing("listUsers", new ServiceException(Code.CONNECTION, "Not connected to the server."));
        onEdt(() -> assertTrue(hasLabel(screen(down), "Not connected to the server.")));
    }

    @Test
    void aFailedDetailShowsTheMessageAndAWayBack() throws Exception {
        AdminService gone = failing("getUser", new ServiceException("This user does not exist any more."));
        onEdt(() -> {
            Accounts users = screen(gone);
            openRow(users, 0);
            assertTrue(hasLabel(users, "This user does not exist any more."));
            button(users, "Back to Users").doClick(0);
            assertNotNull(table(users));
        });
    }

    @Test
    void theAddFormOffersOnlyTheGendersTheDatabaseHas() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            button(users, "Add user").doClick(0);
            @SuppressWarnings("unchecked") JComboBox<String> gender = find(users, JComboBox.class).get(0);
            List<String> items = new ArrayList<>();
            for (int i = 0; i < gender.getItemCount(); i++) items.add(gender.getItemAt(i));
            assertEquals(List.of("Select", "Female", "Male", "Other"), items);
        });
    }

    @Test
    void theAddFormShowsServerMessagesThenSavesAndOpensTheNewUser() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            button(users, "Add user").doClick(0);
            List<JTextField> text = textFields(users);
            text.get(0).setText("Zed Zero");
            text.get(1).setText("zedzero");
            text.get(2).setText("zed@example.com");
            @SuppressWarnings("unchecked") JComboBox<String> gender = find(users, JComboBox.class).get(0);
            gender.setSelectedItem("Male");
            List<JPasswordField> pass = find(users, JPasswordField.class);
            pass.get(0).setText("short");
            pass.get(1).setText("short");
            button(users, "Add user").doClick(0);
            assertTrue(hasLabel(users, "at least 8 characters"), "the server's password message is shown");
            assertTrue(preview.listUsers("zedzero", null).isEmpty());

            pass.get(0).setText("longenough1");
            pass.get(1).setText("different1");
            button(users, "Add user").doClick(0);
            assertTrue(hasLabel(users, "Enter matching passwords."));
            assertTrue(preview.listUsers("zedzero", null).isEmpty());

            pass.get(1).setText("longenough1");
            button(users, "Add user").doClick(0);
            assertEquals(1, preview.listUsers("zedzero", null).size());
            assertTrue(hasLabel(users, "@zedzero  ·  Active"), "the new user's page is open");
        });
    }

    @Test
    void aDuplicateUsernameIsShownOnTheFormAndTheButtonWorksAgain() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            button(users, "Add user").doClick(0);
            List<JTextField> text = textFields(users);
            text.get(0).setText("Dup Licate");
            text.get(1).setText("MayaChen");
            text.get(2).setText("dup@example.com");
            @SuppressWarnings("unchecked") JComboBox<String> gender = find(users, JComboBox.class).get(0);
            gender.setSelectedItem("Other");
            find(users, JPasswordField.class).forEach(p -> p.setText("longenough1"));
            button(users, "Add user").doClick(0);
            assertTrue(hasLabel(users, "This username is already in use."));
            assertTrue(button(users, "Add user").isEnabled());
        });
    }

    @Test
    void aBadBirthDateIsRefusedBeforeAnyCall() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            button(users, "Add user").doClick(0);
            textFields(users).get(4).setText("03/04/2001");
            button(users, "Add user").doClick(0);
            assertTrue(hasLabel(users, "YYYY-MM-DD"));
        });
    }

    @Test
    void editSavesTheChangedFields() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            openRow(users, 0);
            button(users, "Edit user").doClick(0);
            textFields(users).get(0).setText("Renamed Person");
            button(users, "Save changes").doClick(0);
            assertTrue(hasLabel(users, "Renamed Person"), "the page shows the new name");
            assertTrue(preview.listUsers("Renamed", null).size() == 1);
        });
    }

    @Test
    void updatePasswordReallySavesAndAShortOneIsRefused() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            long id = preview.listUsers(null, null).get(0).id();
            openRow(users, 0);

            script.password = new String[]{"abc", "abc"};
            button(users, "Update password").doClick(0);
            assertEquals(null, preview.lastPassword(id));
            assertTrue(script.messages.get(0).startsWith("error: ") && script.messages.get(0).contains("at least 8"));

            script.password = new String[]{"abcdefgh", "abcdefgX"};
            button(users, "Update password").doClick(0);
            assertEquals("error: Enter matching passwords.", script.messages.get(1));
            assertEquals(null, preview.lastPassword(id));

            script.password = new String[]{"abcdefgh", "abcdefgh"};
            button(users, "Update password").doClick(0);
            assertEquals("abcdefgh", preview.lastPassword(id));
            assertEquals("info: The password was updated.", script.messages.get(2));

            script.password = null; // cancelled: nothing changes
            button(users, "Update password").doClick(0);
            assertEquals(3, script.messages.size());
        });
    }

    @Test
    void lockAndUnlockGoThroughTheServiceOnlyWhenConfirmed() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            UserRow first = preview.listUsers(null, AccountStatus.ACTIVE).get(0);
            int row = preview.listUsers(null, null).indexOf(first);
            openRow(users, row);
            script.confirmAnswer = false;
            button(users, "Lock account").doClick(0);
            assertEquals(AccountStatus.ACTIVE, preview.getUser(first.id()).status());
            script.confirmAnswer = true;
            button(users, "Lock account").doClick(0);
            assertEquals(AccountStatus.LOCKED, preview.getUser(first.id()).status());
            assertTrue(hasLabel(users, "@" + first.username() + "  ·  Locked"));
            assertTrue(script.confirmations.get(0).contains(first.fullName()));
            button(users, "Unlock account").doClick(0);
            assertEquals(AccountStatus.ACTIVE, preview.getUser(first.id()).status());
        });
    }

    @Test
    void deleteRemovesTheUserAndReturnsToTheList() throws Exception {
        onEdt(() -> {
            Accounts users = screen(preview);
            int before = preview.listUsers(null, null).size();
            long id = preview.listUsers(null, null).get(0).id();
            openRow(users, 0);
            script.confirmAnswer = false;
            button(users, "Delete account").doClick(0);
            assertEquals(before, preview.listUsers(null, null).size());
            script.confirmAnswer = true;
            button(users, "Delete account").doClick(0);
            assertEquals(before - 1, preview.listUsers(null, null).size());
            assertEquals(before - 1, table(users).getRowCount());
            assertTrue(preview.listUsers(null, null).stream().noneMatch(u -> u.id() == id));
        });
    }

    /** The preview service with one method that always fails. */
    private AdminService failing(String method, ServiceException error) {
        return (AdminService) Proxy.newProxyInstance(AdminService.class.getClassLoader(), new Class<?>[]{AdminService.class},
            (proxy, m, args) -> {
                if (m.getName().equals(method)) throw error;
                try {
                    return m.invoke(preview, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }
}
