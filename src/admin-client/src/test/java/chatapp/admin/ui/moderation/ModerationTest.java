package chatapp.admin.ui.moderation;

import chatapp.admin.ui.accounts.Prompts;
import chatapp.admin.ui.shared.Background;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.LockEvent;
import chatapp.common.dto.admin.Person;
import chatapp.common.dto.admin.ReportDetail;
import chatapp.common.dto.admin.ReportRow;
import chatapp.common.enums.AccountStatus;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Spam Reports pages against a scripted service. */
class ModerationTest {

    private static final Person ANN = new Person(1, "ann", "Ann Lee", false);
    private static final Person BOB = new Person(2, "bob", "Bob Ray", false);
    private static final Person CAL = new Person(3, "cal", "Cal Fox", false);
    private static final Person GONE = new Person(4, null, null, true);

    private record Asked(String method, Object[] args) { }

    private final List<Asked> asked = new ArrayList<>();
    private final List<String> messages = new ArrayList<>();
    private Map<String, Function<Object[], Object>> answers = Map.of();
    private boolean agree = true;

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

    private final Prompts prompts = new Prompts() {
        public boolean confirm(Component parent, String title, String who, String body) { return agree; }
        public String[] newPassword(Component parent, String title) { return null; }
        public void message(Component parent, String title, String text, boolean error) { messages.add(text); }
    };

    private Moderation screen() {
        return new Moderation(service(), new PeriodPicker(2026), Background.INLINE, prompts);
    }

    private static ReportRow row(long id, String at, Person reported, Person reporter, AccountStatus status, int locks) {
        String email = reported.deleted() ? null : reported.username() + "@mail.test";
        return new ReportRow(id, LocalDateTime.parse(at), reported, email, reporter, "Spam " + id, status, locks);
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

    private static void click(Container root, String text) {
        all(root).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
            .filter(b -> text.equals(b.getText())).findFirst().orElseThrow().doClick(0);
    }

    private static boolean hasButton(Container root, String text) {
        return all(root).stream().anyMatch(c -> c instanceof JButton b && text.equals(b.getText()));
    }

    private static void open(Container root) {
        JTable table = table(root);
        table.setRowSelectionInterval(0, 0);
        table.getActionMap().get("openRow").actionPerformed(null);
    }

    private void listAnswers() {
        answers = Map.of("listReports", a -> List.of(
            row(3, "2026-11-09T10:00", BOB, ANN, AccountStatus.LOCKED, 1),
            row(2, "2026-11-08T10:00", CAL, ANN, AccountStatus.ACTIVE, 0),
            row(1, "2026-11-07T10:00", BOB, CAL, AccountStatus.LOCKED, 1),
            row(0, "2026-11-06T10:00", GONE, ANN, null, 0)));
    }

    @Test
    void theReportsTabListsTheYearsReportsAndAsksForItsPeriod() throws Exception {
        listAnswers();
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            JTable table = table(screen);
            assertEquals(List.of("@bob", "@cal", "@bob", "—"), column(table, 1));
            assertEquals(List.of("bob@mail.test", "cal@mail.test", "bob@mail.test", ""), column(table, 2));
            assertEquals(List.of("@ann", "@ann", "@cal", "@ann"), column(table, 3));
            assertEquals(List.of("Locked", "Active", "Locked", "Deleted"), column(table, 5));
            assertTrue(labels(screen).contains("4 reports"));
            Object[] args = asked.get(0).args();
            assertEquals(LocalDate.of(2026, 1, 1), args[1]);
            assertEquals(LocalDate.of(2027, 1, 1), args[2]); // the end is exclusive
        });
    }

    @Test
    void theByAccountTabGroupsByReportedAccountAndFiltersByStatus() throws Exception {
        listAnswers();
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "By account");
            JTable table = table(screen);
            assertEquals(List.of("Bob Ray", "Cal Fox", "Deleted account"), column(table, 0));
            assertEquals(List.of("2", "1", "1"), column(table, 2)); // Bob has two reports
            assertEquals(List.of("1", "0", "0"), column(table, 4)); // prior locks
            @SuppressWarnings("unchecked") var status = (JComboBox<String>) all(screen).stream()
                .filter(JComboBox.class::isInstance).findFirst().orElseThrow();
            status.setSelectedItem("Locked");
            assertEquals(List.of("Bob Ray"), column(table(screen), 0));
            status.setSelectedItem("Active");
            assertEquals(List.of("Cal Fox"), column(table(screen), 0));
        });
    }

    @Test
    void typingInTheSearchFieldAsksTheServer() throws Exception {
        listAnswers();
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            JTextField search = all(screen).stream().filter(JTextField.class::isInstance).map(JTextField.class::cast)
                .findFirst().orElseThrow();
            search.setText("bob");
            assertEquals("bob", asked.get(asked.size() - 1).args()[0]);
        });
    }

    @Test
    void aProblemFromTheServerIsShownInPlaceOfTheList() throws Exception {
        answers = Map.of("listReports", a -> new ServiceException("Too many results. Choose a shorter period or search for a name."));
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            assertTrue(labels(screen).contains("Too many results. Choose a shorter period or search for a name."));
            assertFalse(all(screen).stream().anyMatch(c -> c instanceof JTable t && t.getRowCount() > 0));
        });
    }

    private void detailAnswers(ReportDetail detail) {
        answers = Map.of(
            "listReports", a -> List.of(row(7, "2026-11-09T10:00", BOB, ANN, detail.reportedStatus(), 0)),
            "getReport", a -> detail,
            "lockFromReport", a -> new ReportDetail(7, detail.at(), BOB, ANN, AccountStatus.LOCKED, "Spam", "hello", false));
    }

    private static ReportDetail detail(AccountStatus status, String message, boolean encrypted) {
        return new ReportDetail(7, LocalDateTime.parse("2026-11-09T10:00"), BOB, ANN, status, "Spam", message, encrypted);
    }

    @Test
    void lockingFromTheDetailPageCallsTheServerThenGoesBackWithANotice() throws Exception {
        detailAnswers(detail(AccountStatus.ACTIVE, "buy now", false));
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            open(screen);
            assertTrue(labels(screen).contains("buy now"));
            click(screen, "Lock account");
            assertTrue(asked.stream().anyMatch(a -> a.method().equals("lockFromReport") && a.args()[0].equals(7L)));
            assertTrue(labels(screen).contains("Account locked: @bob"));
            assertTrue(hasButton(screen, "Reports")); // back on the list
        });
    }

    @Test
    void decliningTheQuestionLocksNothing() throws Exception {
        detailAnswers(detail(AccountStatus.ACTIVE, "buy now", false));
        agree = false;
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            open(screen);
            click(screen, "Lock account");
            assertFalse(asked.stream().anyMatch(a -> a.method().equals("lockFromReport")));
        });
    }

    @Test
    void aLockedOrDeletedAccountHasNoLockButton() throws Exception {
        for (AccountStatus status : new AccountStatus[]{AccountStatus.LOCKED, null}) {
            detailAnswers(detail(status, "x", false));
            SwingUtilities.invokeAndWait(() -> {
                var screen = screen();
                open(screen);
                assertFalse(hasButton(screen, "Lock account"));
            });
        }
    }

    @Test
    void aRefusedLockIsReportedToTheAdministrator() throws Exception {
        detailAnswers(detail(AccountStatus.ACTIVE, "buy now", false));
        answers = new java.util.HashMap<>(answers);
        answers.put("lockFromReport", a -> new ServiceException("This account is already locked."));
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            open(screen);
            click(screen, "Lock account");
            assertEquals(List.of("This account is already locked."), messages);
            assertTrue(hasButton(screen, "Spam Reports")); // still on the detail page
        });
    }

    @Test
    void anEncryptedMessageShowsTheReportersCopyOrSaysThereIsNone() throws Exception {
        detailAnswers(detail(AccountStatus.LOCKED, "the copy", true));
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            open(screen);
            assertTrue(labels(screen).contains("the copy"));
            assertTrue(labels(screen).stream().anyMatch(t -> t.contains("the reporter's copy")));
        });
        detailAnswers(detail(AccountStatus.LOCKED, null, true));
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            open(screen);
            assertTrue(labels(screen).stream().anyMatch(t -> t.contains("encrypted and the report has no copy")));
        });
    }

    @Test
    void theAccountPageShowsItsReportsAndLockHistory() throws Exception {
        answers = Map.of(
            "listReports", a -> List.of(row(3, "2026-11-09T10:00", BOB, ANN, AccountStatus.LOCKED, 1),
                row(2, "2026-11-08T10:00", CAL, ANN, AccountStatus.ACTIVE, 0)),
            "reportsAbout", a -> List.of(row(3, "2026-11-09T10:00", BOB, ANN, AccountStatus.LOCKED, 1)),
            "lockHistory", a -> List.of(new LockEvent(LocalDateTime.parse("2026-11-10T09:00"), "UNLOCK", ANN),
                new LockEvent(LocalDateTime.parse("2026-11-09T11:00"), "LOCK", ANN)));
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "By account");
            open(screen);
            assertTrue(labels(screen).contains("Bob Ray"));
            var tables = all(screen).stream().filter(JTable.class::isInstance).map(JTable.class::cast).toList();
            assertEquals(1, tables.get(0).getRowCount()); // only Bob's report
            // asked the server for Bob's reports only, so the row cap counts his reports, not everyone's
            assertEquals(2L, asked.stream().filter(x -> x.method().equals("reportsAbout")).findFirst().orElseThrow().args()[0]);
            assertEquals(List.of("Account unlocked", "Account locked"), column(tables.get(1), 1));
            assertEquals(List.of("Ann Lee", "Ann Lee"), column(tables.get(1), 2));
            assertEquals(1L, asked.stream().filter(a -> a.method().equals("lockHistory")).count());
            assertEquals(2L, asked.stream().filter(a -> a.method().equals("lockHistory")).findFirst().orElseThrow()
                .args()[0].equals(2L) ? 2L : 0L); // asked about Bob (id 2)
        });
    }

    @Test
    void lockingFromTheAccountPageShowsTheNewStatusAndTheNotice() throws Exception {
        boolean[] locked = {false};
        answers = Map.of(
            "listReports", a -> List.of(row(7, "2026-11-09T10:00", BOB, ANN, AccountStatus.ACTIVE, 0)),
            "reportsAbout", a -> List.of(row(7, "2026-11-09T10:00", BOB, ANN,
                locked[0] ? AccountStatus.LOCKED : AccountStatus.ACTIVE, 0)),
            "lockHistory", a -> List.of(),
            "getReport", a -> detail(locked[0] ? AccountStatus.LOCKED : AccountStatus.ACTIVE, "buy now", false),
            "lockFromReport", a -> {
                locked[0] = true;
                return detail(AccountStatus.LOCKED, "buy now", false);
            });
        SwingUtilities.invokeAndWait(() -> {
            var screen = screen();
            click(screen, "By account");
            open(screen); // Bob's account page
            assertTrue(labels(screen).contains("@bob  ·  Active"));
            open(screen); // his report
            click(screen, "Lock account");
            assertTrue(hasButton(screen, "Reported accounts")); // back on the account page
            assertTrue(labels(screen).contains("@bob  ·  Locked"));
            assertTrue(labels(screen).contains("Account locked: @bob"));
            click(screen, "Reported accounts");
            assertFalse(labels(screen).contains("Account locked: @bob")); // shown once, where it belongs
        });
    }
}
