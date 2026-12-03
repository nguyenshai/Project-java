package chatapp.admin.ui.analytics;

import chatapp.admin.ui.shared.BarChart;
import chatapp.admin.ui.shared.Background;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.ActivityRow;
import chatapp.common.dto.admin.FriendCountRow;
import chatapp.common.dto.admin.FriendOfFriendRow;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.Overview;
import chatapp.common.dto.admin.Person;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.service.AdminService;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Analytics pages against a scripted service. */
class AnalyticsTest {

    private static final Person ANN = new Person(1, "ann", "Ann Lee", false);
    private static final Person BOB = new Person(2, "bob", "Bob Ray", false);
    private static final Person CAL = new Person(3, "cal", "Cal Fox", false);
    private static final LocalDate DAY = LocalDate.of(2026, 3, 1);

    private record Asked(String method, Object[] args) { }

    private final List<Asked> asked = new ArrayList<>();
    private Map<String, Function<Object[], Object>> answers = Map.of();

    private AdminService service() {
        return (AdminService) Proxy.newProxyInstance(AdminService.class.getClassLoader(), new Class<?>[]{AdminService.class},
            (proxy, m, args) -> {
                asked.add(new Asked(m.getName(), args));
                var answer = answers.get(m.getName());
                if (answer == null) throw new UnsupportedOperationException(m.getName());
                Object result = answer.apply(args);
                if (result instanceof ServiceException e) throw e;
                return result;
            });
    }

    private Analytics screen() {
        return new Analytics(service(), new PeriodPicker(2026), Background.INLINE);
    }

    private static List<Component> all(Container root) {
        List<Component> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            out.add(c);
            if (c instanceof Container inner) out.addAll(all(inner));
        }
        return out;
    }

    private static List<String> labels(Container root) {
        return all(root).stream().filter(JLabel.class::isInstance).map(c -> ((JLabel) c).getText())
            .filter(java.util.Objects::nonNull).toList();
    }

    private static List<JTable> tables(Container root) {
        return all(root).stream().filter(JTable.class::isInstance).map(JTable.class::cast).toList();
    }

    private static List<String> column(JTable table, int column) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < table.getRowCount(); i++) out.add(String.valueOf(table.getValueAt(i, column)));
        return out;
    }

    private static void click(Container root, String text) {
        all(root).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
            .filter(b -> text.equals(b.getText())).findFirst().orElseThrow().doClick(0);
    }

    @SuppressWarnings("unchecked")
    private static JComboBox<String> combo(Container root, String accessibleName) {
        return (JComboBox<String>) all(root).stream().filter(JComboBox.class::isInstance)
            .filter(c -> accessibleName.equals(((JComboBox<?>) c).getAccessibleContext().getAccessibleName()))
            .findFirst().orElseThrow();
    }

    private static JTextField field(Container root, int index) {
        return all(root).stream().filter(JTextField.class::isInstance).map(JTextField.class::cast).toList().get(index);
    }

    private static Overview overview() {
        return new Overview(new int[]{1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, new int[]{0, 0, 5, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            new int[]{0, 0, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0}, new int[]{9, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, 3, 5, 3, 9);
    }

    private static JComponent chart(Container root) {
        return all(root).stream().filter(BarChart.class::isInstance).map(JComponent.class::cast).findFirst().orElseThrow();
    }

    @Test
    void theOverviewShowsTheYearsTotalsAndSwitchesTheGraphWithoutAskingAgain() throws Exception {
        answers = Map.of("analyticsOverview", a -> overview());
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            assertEquals(2026, asked.get(0).args()[0]);
            assertTrue(labels(screen).containsAll(List.of("Registrations", "Sign-ins", "Active users", "Messages sent",
                "3", "5", "9")));
            assertEquals("[1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]", chart(screen).getToolTipText());
            combo(screen, "Select graph").setSelectedItem("Active users");
            assertEquals("[0, 0, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0]", chart(screen).getToolTipText());
            assertEquals(1, asked.size());
        });
    }

    @Test
    void aProblemWithTheOverviewIsShown() throws Exception {
        answers = Map.of("analyticsOverview", a -> new ServiceException("Choose a year from 1900 to 2200."));
        SwingUtilities.invokeAndWait(() -> assertTrue(labels(screen()).contains("Choose a year from 1900 to 2200.")));
    }

    private void friendAnswers() {
        answers = Map.of(
            "analyticsOverview", a -> overview(), // the screen opens on the Overview tab
            "friendCounts", a -> List.of(new FriendCountRow(ANN, DAY, 2, 4), new FriendCountRow(BOB, DAY, 0, 0),
                new FriendCountRow(CAL, DAY, 5, 6)),
            "friends", a -> List.of(new FriendRow(2, "Bob Ray", "bob", "b@x.org", AccountStatus.ACTIVE, DAY)),
            "groupsOf", a -> List.of(new UserGroupRow(7, "Study", "ADMIN", 3, DAY, DAY)),
            "friendsOfFriends", a -> List.of(new FriendOfFriendRow(CAL, new ArrayList<>(List.of("Bob Ray")))));
    }

    @Test
    void friendCountsAreFilteredByTheComparisonOnTheClient() throws Exception {
        friendAnswers();
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "Friend Counts");
            JTable table = tables(screen).get(0);
            assertEquals(List.of("Ann Lee", "Bob Ray", "Cal Fox"), column(table, 0));
            assertEquals(List.of("4", "0", "6"), column(table, 4));
            int before = asked.size();
            combo(screen, "Compare direct friends").setSelectedItem(">");
            field(screen, 1).setText("1");
            assertEquals(List.of("Ann Lee", "Cal Fox"), column(tables(screen).get(0), 0));
            combo(screen, "Compare direct friends").setSelectedItem("<");
            assertEquals(List.of("Bob Ray"), column(tables(screen).get(0), 0));
            assertEquals(before, asked.size()); // the comparison never asks the server
            field(screen, 1).setText("-3");
            assertTrue(tables(screen).get(0).getRowCount() == 0);
        });
    }

    @Test
    void searchingFriendCountsAsksTheServer() throws Exception {
        friendAnswers();
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "Friend Counts");
            field(screen, 0).setText("ann");
            assertEquals("ann", asked.get(asked.size() - 1).args()[0]);
        });
    }

    @Test
    void theFriendPageShowsFriendsGroupsAndFriendsOfFriends() throws Exception {
        friendAnswers();
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "Friend Counts");
            JTable list = tables(screen).get(0);
            list.setRowSelectionInterval(0, 0);
            list.getActionMap().get("openRow").actionPerformed(null);
            var tables = tables(screen);
            assertEquals(3, tables.size());
            assertEquals(List.of("@bob"), column(tables.get(0), 1));
            assertEquals(List.of("Group admin"), column(tables.get(1), 1));
            assertEquals(List.of("@cal"), column(tables.get(2), 1));
            assertEquals(List.of("Bob Ray"), column(tables.get(2), 2));
            assertTrue(labels(screen).contains("Direct friends  1     Friends of friends  1     Total network  2"));
            click(screen, "Back to Friend Counts");
            assertEquals(3, tables(screen).get(0).getRowCount());
        });
    }

    @Test
    void activityListsTheYearsActivityAndFiltersByTheChosenCount() throws Exception {
        answers = Map.of(
            "activity", a -> List.of(new ActivityRow(ANN, DAY, 5, 2, 1, 0), new ActivityRow(BOB, DAY, 1, 9, 3, 2)),
            "analyticsOverview", a -> overview());
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "Activity");
            JTable table = tables(screen).get(0);
            assertEquals(List.of("Ann Lee", "Bob Ray"), column(table, 0));
            assertEquals(LocalDate.of(2026, 1, 1), asked.stream().filter(a -> a.method().equals("activity")).findFirst()
                .orElseThrow().args()[1]);
            assertEquals(LocalDate.of(2027, 1, 1), asked.stream().filter(a -> a.method().equals("activity")).findFirst()
                .orElseThrow().args()[2]);
            assertEquals("[0, 0, 5, 0, 0, 0, 0, 0, 0, 0, 0, 0]", chart(screen).getToolTipText());
            combo(screen, "Activity to compare").setSelectedItem("App opens");
            combo(screen, "Compare activity count").setSelectedItem(">");
            field(screen, 1).setText("5");
            assertEquals(List.of("Bob Ray"), column(tables(screen).get(0), 0));
            combo(screen, "Activity to compare").setSelectedItem("Groups chatted in");
            field(screen, 1).setText("0");
            combo(screen, "Compare activity count").setSelectedItem("=");
            assertEquals(List.of("Ann Lee"), column(tables(screen).get(0), 0));
        });
    }

    @Test
    void anActivityProblemIsShownAndTheListIsEmpty() throws Exception {
        answers = Map.of("activity", a -> new ServiceException("Too many results. Choose a shorter period or search for a name."),
            "analyticsOverview", a -> overview());
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "Activity");
            assertTrue(labels(screen).contains("Too many results. Choose a shorter period or search for a name."));
            assertEquals(0, tables(screen).get(0).getRowCount());
        });
    }
}
