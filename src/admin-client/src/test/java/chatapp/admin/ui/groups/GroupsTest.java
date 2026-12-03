package chatapp.admin.ui.groups;

import chatapp.admin.ui.shared.Background;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.GroupDetail;
import chatapp.common.dto.admin.GroupEventRow;
import chatapp.common.dto.admin.GroupMemberRow;
import chatapp.common.dto.admin.GroupRow;
import chatapp.common.dto.admin.Person;
import chatapp.common.enums.GroupEventKind;
import chatapp.common.service.AdminService;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static chatapp.common.enums.GroupEventKind.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Chat Groups pages against a scripted service. */
class GroupsTest {

    private static final Person ANN = new Person(1, "ann", "Ann Lee", false);
    private static final Person BOB = new Person(2, "bob", "Bob Ray", false);
    private static final Person GONE = new Person(3, null, null, true);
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

    private static GroupEventRow event(GroupEventKind kind, String at, Person actor, Person target, String text) {
        return new GroupEventRow(LocalDateTime.parse(at), kind, actor, target, null, null, text);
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

    private static JTable table(Container root) {
        return all(root).stream().filter(JTable.class::isInstance).map(JTable.class::cast).findFirst().orElseThrow();
    }

    private static List<String> column(JTable table, int column) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < table.getRowCount(); i++) out.add(String.valueOf(table.getValueAt(i, column)));
        return out;
    }

    private static JTextField search(Container root) {
        return all(root).stream().filter(JTextField.class::isInstance).map(JTextField.class::cast).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static JComboBox<String> combo(Container root) {
        return (JComboBox<String>) all(root).stream().filter(JComboBox.class::isInstance).findFirst().orElseThrow();
    }

    private static void click(Container root, String text) {
        all(root).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
            .filter(b -> text.equals(b.getText())).findFirst().orElseThrow().doClick(0);
    }

    /** Opens the first group of the list, the way the Enter key does. */
    private static void open(Groups groups) {
        JTable table = table(groups);
        table.setRowSelectionInterval(0, 0);
        table.getActionMap().get("openRow").actionPerformed(null);
    }

    private static void onEdt(Runnable body) throws Exception {
        SwingUtilities.invokeAndWait(body);
    }

    private Groups screen(Background background) {
        return new Groups(service(), new PeriodPicker(2026), background);
    }

    private void groupAnswers(List<GroupEventRow> events) {
        answers = Map.of(
            "listGroups", a -> List.of(new GroupRow(7, "Study", DAY, 2, 1), new GroupRow(8, "Football", DAY, 4, 2)),
            "getGroup", a -> new GroupDetail(7, "Study", DAY, ANN, false),
            "groupMembers", a -> List.of(new GroupMemberRow(ANN, "ADMIN", DAY), new GroupMemberRow(BOB, "MEMBER", DAY)),
            "groupActivity", a -> events);
    }

    @Test
    void theListShowsGroupsAndTheSearchBoxAsksTheServer() throws Exception {
        answers = Map.of("listGroups", a -> ((String) a[0]).equals("foot")
            ? List.of(new GroupRow(8, "Football", DAY, 4, 2))
            : List.of(new GroupRow(7, "Study", DAY, 2, 1), new GroupRow(8, "Football", DAY, 4, 2)));
        onEdt(() -> {
            Groups groups = screen(Background.INLINE);
            JTable table = table(groups);
            assertEquals(List.of("Group name", "Created", "Members", "Group admins", ""),
                java.util.stream.IntStream.range(0, 5).mapToObj(table::getColumnName).toList());
            assertEquals(2, table.getRowCount());
            assertEquals(4, table.getValueAt(1, 2));
            assertTrue(labels(groups).contains("2 groups"));
            search(groups).setText("foot");
            assertEquals("foot", asked.get(asked.size() - 1).args()[0]);
            assertEquals(1, table(groups).getRowCount());
            assertTrue(labels(groups).contains("1 groups"));
        });
    }

    @Test
    void openingAGroupShowsMembersAndTheGroupAdminsTabKeepsOnlyAdmins() throws Exception {
        groupAnswers(List.of());
        onEdt(() -> {
            Groups groups = screen(Background.INLINE);

            open(groups);
            assertTrue(labels(groups).stream().anyMatch(t -> t.startsWith("Created Mar 1, 2026") && t.contains("Ann Lee (@ann)")),
                labels(groups).toString());
            JTable members = table(groups);
            assertEquals(List.of("Full name", "Username", "Group role", "Joined"),
                java.util.stream.IntStream.range(0, 4).mapToObj(members::getColumnName).toList());
            assertEquals(List.of("Ann Lee", "Bob Ray"), column(members, 0));
            assertEquals(List.of("Group admin", "Member"), column(members, 2));
            assertEquals(List.of("@ann", "@bob"), column(members, 1));
            click(groups, "Group admins");
            assertEquals(List.of("Ann Lee"), column(table(groups), 0));
        });
    }

    @Test
    void anUnknownGroupShowsTheServerMessageWithAWayBack() throws Exception {
        groupAnswers(List.of());
        answers = new java.util.HashMap<>(answers);
        answers.put("getGroup", a -> new ServiceException("This group does not exist any more."));
        onEdt(() -> {
            Groups groups = screen(Background.INLINE);
            open(groups);
            assertTrue(labels(groups).contains("This group does not exist any more."));
            click(groups, "Chat Groups");
            assertEquals(2, table(groups).getRowCount());
        });
    }

    private Groups openActivity(List<GroupEventRow> events) {
        groupAnswers(events);
        Groups groups = screen(Background.INLINE);
            open(groups);
        click(groups, "Activity");
        return groups;
    }

    @Test
    void activityShowsASentencePerEventAndFiltersByKindAndText() throws Exception {
        onEdt(() -> {
            Groups groups = openActivity(List.of(
                event(MESSAGE, "2026-03-01T12:00", ANN, null, "see you at 5"),
                event(MESSAGE, "2026-03-01T11:00", BOB, null, null),
                event(MEMBER_ADDED, "2026-03-01T10:00", ANN, GONE, null),
                event(ENCRYPTION_ON, "2026-03-01T09:00", ANN, null, null),
                event(CREATED, "2026-03-01T08:00", ANN, null, null)));
            JTable table = table(groups);
            assertEquals(List.of("Ann Lee: see you at 5", "Bob Ray sent an encrypted message."),
                column(table, 2).subList(0, 2));
            assertEquals("Ann Lee added Deleted account.", column(table, 2).get(2));
            assertEquals("Ann Lee turned encryption on.", column(table, 2).get(3));
            assertEquals("Ann Lee created the group.", column(table, 2).get(4));
            assertEquals(List.of("Message", "Message", "Member joined", "Encryption on", "Group created"), column(table, 1));
            JComboBox<String> kinds = combo(groups);
            assertEquals(10, kinds.getItemCount());
            kinds.setSelectedItem("Message");
            assertEquals(2, table(groups).getRowCount());
            kinds.setSelectedItem("Group created");
            assertEquals(1, table(groups).getRowCount());
            kinds.setSelectedIndex(0);
            search(groups).setText("encrypted");
            assertEquals(1, table(groups).getRowCount());
            assertEquals("groupActivity", asked.get(asked.size() - 1).method());
            assertEquals(1, asked.stream().filter(a -> a.method().equals("groupActivity")).count(),
                "filters work on the loaded list and do not call the server");
        });
    }

    @Test
    void activityAsksForTheYearWithAnExclusiveEnd() throws Exception {
        onEdt(() -> {
            openActivity(List.of());
            Asked a = asked.stream().filter(x -> x.method().equals("groupActivity")).findFirst().orElseThrow();
            assertEquals(7L, a.args()[0]);
            assertEquals(LocalDate.of(2026, 1, 1), a.args()[1]);
            assertEquals(LocalDate.of(2027, 1, 1), a.args()[2]);
        });
    }

    @Test
    void monitoringCountsActivitiesMessagesAndNewMembers() throws Exception {
        onEdt(() -> {
            Groups groups = openActivity(List.of(
                event(MESSAGE, "2026-03-01T12:00", ANN, null, "hi"),
                event(MESSAGE, "2026-03-02T12:00", BOB, null, null),
                event(MEMBER_ADDED, "2026-03-03T10:00", ANN, BOB, null),
                event(MEMBER_LEFT, "2026-03-04T10:00", BOB, BOB, null)));
            click(groups, "Monitoring");
            List<String> labels = labels(groups);
            assertTrue(labels.containsAll(List.of("4", "2", "1")), labels.toString());
            assertTrue(labels.contains("Monthly activities"));
            combo(groups).setSelectedItem("Members joined");
            assertTrue(labels(groups).contains("Monthly members joined"));
        });
    }

    @Test
    void aServerMessageReplacesTheMonitoringResults() throws Exception {
        groupAnswers(List.of());
        answers = new java.util.HashMap<>(answers);
        answers.put("groupActivity", a -> new ServiceException("Too many results. Choose a shorter period or search for a name."));
        onEdt(() -> {
            Groups groups = screen(Background.INLINE);
            open(groups);
            click(groups, "Monitoring");
            assertTrue(labels(groups).contains("Too many results. Choose a shorter period or search for a name."));
        });
    }

    @Test
    void everyKindReadsAsAnEnglishSentence() {
        Person none = null;
        assertEquals("Ann Lee renamed Old to New.", Groups.describe(
            new GroupEventRow(DAY.atStartOfDay(), RENAMED, ANN, null, "Old", "New", null)));
        assertEquals("Bob Ray joined the group.", Groups.describe(event(MEMBER_ADDED, "2026-03-01T10:00", BOB, BOB, null)));
        assertEquals("Bob Ray joined the group.", Groups.describe(event(MEMBER_ADDED, "2026-03-01T10:00", none, BOB, null)));
        assertEquals("Ann Lee added Bob Ray.", Groups.describe(event(MEMBER_ADDED, "2026-03-01T10:00", ANN, BOB, null)));
        assertEquals("Bob Ray left the group.", Groups.describe(event(MEMBER_LEFT, "2026-03-01T10:00", BOB, BOB, null)));
        assertEquals("Ann Lee removed Bob Ray.", Groups.describe(event(MEMBER_REMOVED, "2026-03-01T10:00", ANN, BOB, null)));
        assertEquals("Ann Lee changed Bob Ray's role from Member to Group admin.", Groups.describe(
            new GroupEventRow(DAY.atStartOfDay(), ROLE_CHANGED, ANN, BOB, "MEMBER", "ADMIN", null)));
        assertEquals("Ann Lee turned encryption off.", Groups.describe(event(ENCRYPTION_OFF, "2026-03-01T10:00", ANN, null, null)));
        assertEquals("Someone created the group.", Groups.describe(event(CREATED, "2026-03-01T10:00", none, null, null)));
        assertEquals("Deleted account: hello", Groups.describe(event(MESSAGE, "2026-03-01T10:00", GONE, null, "hello")));
    }

    @Test
    void aSlowAnswerToAnOldSearchCannotOverwriteANewerOne() throws Exception {
        answers = Map.of("listGroups", a -> ((String) a[0]).equals("new")
            ? List.of(new GroupRow(9, "Newest", DAY, 1, 1))
            : List.of(new GroupRow(1, "Old1", DAY, 1, 1), new GroupRow(2, "Old2", DAY, 1, 1)));
        List<Runnable> waiting = new ArrayList<>();
        Background manual = new Background() {
            @Override public <T> void run(java.util.function.Supplier<T> work,
                                          java.util.function.Consumer<T> ok, java.util.function.Consumer<ServiceException> err) {
                T result = work.get();
                waiting.add(() -> ok.accept(result));
            }
        };
        onEdt(() -> {
            Groups groups = screen(manual);
            search(groups).setText("new");
            waiting.get(1).run();
            waiting.get(0).run(); // the older answer arrives late
            assertEquals(List.of("Newest"), column(table(groups), 0));
        });
    }
}
