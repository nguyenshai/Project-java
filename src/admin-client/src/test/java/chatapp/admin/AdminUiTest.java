package chatapp.admin;

import chatapp.admin.ui.AdminFrame;
import chatapp.admin.ui.moderation.Moderation;
import chatapp.admin.ui.shared.BarChart;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.admin.ui.preview.PreviewData;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.AdminProfile;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import java.awt.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AdminUiTest {
    @Test
    void mainNavigationAndAnalyticsExposeTheRequiredViews() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = AdminFrame.createContent();
            assertColumns(shell, "Full name", "Status", "Created");
            button(shell, "Account History").doClick();
            assertColumns(shell, "Timestamp", "Username", "Full name");
            button(shell, "New Accounts").doClick();
            assertColumns(shell, "Created", "Username", "Full name");
            button(shell, "Chat Groups").doClick();
            assertColumns(shell, "Group name", "Members", "Group admins");
            button(shell, "Spam Reports").doClick();
            assertColumns(shell, "Reported username", "Account status");
            button(shell, "Analytics").doClick();
            assertNotNull(button(shell, "Friend Counts"));
            button(shell, "Friend Counts").doClick();
            assertColumns(shell, "Direct friends", "Total network");
            button(shell, "Activity").doClick();
            assertColumns(shell, "Sign-ins", "App opens", "People chatted with", "Groups chatted in");
        });
    }

    @Test
    void friendCountDetailShowsAllRelationshipColumns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = AdminFrame.createContent();
            button(shell, "Analytics").doClick(0);
            button(shell, "Friend Counts").doClick(0);
            JTable table = components(shell).stream().filter(JTable.class::isInstance).map(JTable.class::cast)
                .findFirst().orElseThrow();
            int row = 0; // the list is sorted by name; open the first person who has friends
            while ((int) table.getValueAt(row, 3) == 0) row++;
            table.setRowSelectionInterval(row, row);
            table.getActionMap().get("openRow").actionPerformed(null);
            assertColumns(shell, "Full name", "Username", "Friends since");
            assertColumns(shell, "Group name", "Group role", "Joined");
            assertColumns(shell, "Full name", "Username", "Mutual friends");
        });
    }

    @Test
    void lockAndUnlockShareOneAccountStateAndHistory() {
        PreviewData data = new PreviewData();
        String userId = data.users.stream().filter(user -> !user.locked()).findFirst().orElseThrow().id();
        int historySize = data.locks.size();
        data.lock(userId, true);
        data.lock(userId, true);
        assertEquals("Locked", data.status(userId));
        assertEquals(historySize + 1, data.locks.size());
        data.lock(userId, false);
        assertEquals("Active", data.status(userId));
        assertEquals(historySize + 2, data.locks.size());
    }


    @Test
    void selectedYearFollowsAdminNavigationAndChartsKeepTwelveMonths() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = AdminFrame.createContent();
            button(shell, "Account History").doClick(0);
            selectYear(shell, 2026, 2025);
            assertNotNull(button(shell, "Period: 2025"));
            assertEquals(0, table(shell).getRowCount());
            assertTwelveMonths(shell);

            button(shell, "New Accounts").doClick(0);
            assertNotNull(button(shell, "Period: 2025"));
            assertEquals(0, table(shell).getRowCount());
            assertTwelveMonths(shell);
            button(shell, "Spam Reports").doClick(0);
            assertNotNull(button(shell, "Period: 2025"));
            assertEquals(0, table(shell).getRowCount());
            button(shell, "Analytics").doClick(0);
            assertNotNull(button(shell, "Period: 2025"));
            assertTwelveMonths(shell);
            button(shell, "Activity").doClick(0);
            assertNotNull(button(shell, "Period: 2025"));
            assertEquals(0, table(shell).getRowCount());
            assertTwelveMonths(shell);

            button(shell, "Chat Groups").doClick(0);
            openFirstRow(shell);
            button(shell, "Monitoring").doClick(0);
            assertNotNull(button(shell, "Period: 2025"));
            assertTwelveMonths(shell);
            selectYear(shell, 2025, 2026);
            var graphPicker = components(shell).stream().filter(JComboBox.class::isInstance).map(JComboBox.class::cast)
                .findFirst().orElseThrow();
            graphPicker.setSelectedItem("Members joined");
            assertEquals("[0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 9, 0]", chart(shell).getToolTipText());
            button(shell, "Users").doClick(0);
            openFirstRow(shell);
            button(shell, "Login History").doClick(0);
            assertNotNull(button(shell, "Period: 2026"));
            assertEquals(3, table(shell).getRowCount());
            assertEquals("[0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0]", chart(shell).getToolTipText());
        });
    }


    @Test
    void reopeningYearPickerDiscardsUnappliedText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = AdminFrame.createContent();
            button(shell, "Account History").doClick(0);
            JPopupMenu popup = button(shell, "Period: 2026").getComponentPopupMenu();
            JSpinner spinner = components(popup).stream().filter(JSpinner.class::isInstance).map(JSpinner.class::cast)
                .findFirst().orElseThrow();
            var field = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
            field.setText("2025");
            var opened = new PopupMenuEvent(popup);
            for (var listener : popup.getPopupMenuListeners()) listener.popupMenuWillBecomeVisible(opened);
            assertEquals("2026", field.getText());
        });
    }

    @Test
    void reportedAccountLockCountAndHistoryUseTheSameYear() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PreviewData data = new PreviewData();
            data.locks.add(new PreviewData.LockAction("ethanp", LocalDateTime.of(2025, 11, 1, 12, 0), true));
            var period = new PeriodPicker(2026);
            var screen = new Moderation(new chatapp.admin.ui.preview.PreviewAdminService(data), period,
                chatapp.admin.ui.shared.Background.INLINE, new chatapp.admin.ui.accounts.Prompts() {
                    public boolean confirm(Component parent, String title, String who, String body) { return false; }
                    public String[] newPassword(Component parent, String title) { return null; }
                    public void message(Component parent, String title, String text, boolean error) { }
                });
            button(screen, "By account").doClick(0);
            JTable accounts = table(screen);
            assertEquals("@ethanp", accounts.getValueAt(0, 1));
            assertEquals(1, accounts.getValueAt(0, 4));
            openFirstRow(screen);
            JTable actions = components(screen).stream().filter(JTable.class::isInstance).map(JTable.class::cast)
                .filter(t -> "Action".equals(t.getColumnName(1))).findFirst().orElseThrow();
            assertEquals(2, actions.getRowCount());
            selectYear(screen, 2026, 2025);
            assertEquals(0, table(screen).getRowCount());
            assertEquals(1, components(screen).stream().filter(JTable.class::isInstance).map(JTable.class::cast)
                .filter(t -> "Action".equals(t.getColumnName(1))).findFirst().orElseThrow().getRowCount());
        });
    }

    @Test
    void adminLoginRequiresBothFieldsBeforeCallingTheServer() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        JPanel[] login = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            login[0] = AdminFrame.createLogin((u, p) -> {
                asked.incrementAndGet();
                return new AdminProfile(1, u, "Admin");
            }, profile -> { });
            button(login[0], "Sign in").doClick(0);
            assertTrue(labelTexts(login[0]).contains("Enter your username and password."));
        });
        assertEquals(0, asked.get());
    }

    @Test
    void adminLoginPassesTheCredentialsAndHandsOverTheProfile() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        AtomicReference<AdminProfile> got = new AtomicReference<>();
        JPanel[] login = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            login[0] = AdminFrame.createLogin((u, p) -> {
                seen.set(u + "/" + p);
                return new AdminProfile(7, u, "Root Admin");
            }, got::set);
            fill(login[0], " admin ", "chatapp123");
            button(login[0], "Sign in").doClick(0);
        });
        waitUntil(() -> got.get() != null);
        assertEquals("admin/chatapp123", seen.get()); // the name is trimmed
        assertEquals("Root Admin", got.get().fullName());
    }

    @Test
    void adminLoginShowsTheServersMessageAndAllowsAnotherTry() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        JPanel[] login = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            login[0] = AdminFrame.createLogin((u, p) -> {
                asked.incrementAndGet();
                throw new ServiceException("Wrong username or password.");
            }, profile -> fail("must not sign in"));
            fill(login[0], "admin", "nope");
            button(login[0], "Sign in").doClick(0);
        });
        waitUntil(() -> onEdt(() -> labelTexts(login[0]).contains("Wrong username or password.")
            && button(login[0], "Sign in").isEnabled()));
        SwingUtilities.invokeAndWait(() -> {
            fill(login[0], "admin", "again");
            button(login[0], "Sign in").doClick(0);
        });
        waitUntil(() -> asked.get() == 2);
    }

    @Test
    void adminLoginExplainsAnUnexpectedFailureWithoutDetails() throws Exception {
        JPanel[] login = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            login[0] = AdminFrame.createLogin((u, p) -> {
                throw new IllegalStateException("internal detail");
            }, profile -> { });
            fill(login[0], "admin", "x");
            button(login[0], "Sign in").doClick(0);
        });
        waitUntil(() -> onEdt(() -> labelTexts(login[0]).contains("Something went wrong. Try again.")));
        assertFalse(onEdt(() -> labelTexts(login[0]).stream().anyMatch(t -> t.contains("internal"))));
    }

    @Test
    void workspaceShowsTheSignedInAdminsName() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = AdminFrame.createContent(() -> { }, "Root Admin");
            assertTrue(labelTexts(shell).stream().anyMatch(t -> t.trim().equals("Root Admin")));
        });
    }

    private static void fill(Container login, String user, String pass) {
        components(login).stream().filter(c -> c instanceof JTextField && !(c instanceof JPasswordField))
            .map(JTextField.class::cast).findFirst().orElseThrow().setText(user);
        components(login).stream().filter(JPasswordField.class::isInstance).map(JPasswordField.class::cast)
            .findFirst().orElseThrow().setText(pass);
    }

    private static List<String> labelTexts(Container root) {
        return components(root).stream().filter(JLabel.class::isInstance).map(c -> ((JLabel) c).getText())
            .filter(java.util.Objects::nonNull).toList(); // icon-only labels have no text
    }

    private static <T> T onEdt(java.util.function.Supplier<T> work) {
        Object[] box = new Object[1];
        try {
            SwingUtilities.invokeAndWait(() -> box[0] = work.get());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        @SuppressWarnings("unchecked") T result = (T) box[0];
        return result;
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 150 && !condition.getAsBoolean(); i++) {
            Thread.sleep(20);
        }
        assertTrue(condition.getAsBoolean(), "condition not reached in time");
    }

    private static JTable table(Container root) {
        return components(root).stream().filter(JTable.class::isInstance).map(JTable.class::cast)
            .findFirst().orElseThrow();
    }

    private static void openFirstRow(Container root) {
        JTable table = table(root);
        table.setRowSelectionInterval(0, 0);
        table.getActionMap().get("openRow").actionPerformed(null);
    }

    private static void selectYear(Container root, int current, int selected) {
        JPopupMenu picker = button(root, "Period: " + current).getComponentPopupMenu();
        assertNotNull(picker);
        components(picker).stream().filter(JSpinner.class::isInstance).map(JSpinner.class::cast)
            .findFirst().orElseThrow().setValue(selected);
        button(picker, "Apply").doClick(0);
    }

    private static JComponent chart(Container root) {
        return components(root).stream().filter(BarChart.class::isInstance)
            .map(JComponent.class::cast).findFirst().orElseThrow();
    }

    private static void assertTwelveMonths(Container root) {
        assertEquals("Monthly chart, January through December", chart(root).getAccessibleContext().getAccessibleName());
        assertEquals("[0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]", chart(root).getToolTipText());
    }

    private static JButton button(Container root, String label) {
        return components(root).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
            .filter(b -> label.equals(b.getText())).findFirst()
            .orElseThrow(() -> new AssertionError("Missing button: " + label));
    }

    private static void assertColumns(Container root, String... columns) {
        assertTrue(components(root).stream().filter(JTable.class::isInstance)
            .map(JTable.class::cast).anyMatch(table -> {
                List<String> headers = new ArrayList<>();
                for (int i = 0; i < table.getColumnCount(); i++) headers.add(table.getColumnName(i));
                return headers.containsAll(List.of(columns));
            }), "Missing columns: " + List.of(columns));
    }

    private static List<Component> components(Container root) {
        List<Component> result = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (!child.isVisible()) continue;
            result.add(child);
            if (child instanceof Container container) result.addAll(components(container));
        }
        return result;
    }
}
