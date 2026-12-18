package chatapp.admin.ui.history;

import chatapp.admin.ui.shared.Background;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.SignInRow;
import chatapp.common.service.AdminService;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Account History pages against a scripted service. */
class HistoryTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 5);

    /** The arguments of one call: query, from, toExclusive. */
    private record Asked(String method, String query, LocalDate from, LocalDate to) { }

    private final List<Asked> asked = new ArrayList<>();
    private BiFunction<String, String, Object> answer = (method, query) -> List.of();

    private AdminService service() {
        return (AdminService) Proxy.newProxyInstance(AdminService.class.getClassLoader(), new Class<?>[]{AdminService.class},
            (proxy, m, args) -> {
                if (!m.getName().equals("signIns") && !m.getName().equals("newAccounts")) {
                    throw new UnsupportedOperationException(m.getName());
                }
                asked.add(new Asked(m.getName(), (String) args[0], (LocalDate) args[1], (LocalDate) args[2]));
                Object result = answer.apply(m.getName(), (String) args[0]);
                if (result instanceof ServiceException e) throw e;
                return result;
            });
    }

    private History screen(int year, Background background) {
        return new History(service(), new PeriodPicker(year), background, TODAY);
    }

    private static SignInRow in(long user, String name, String at) {
        return new SignInRow(user, name, name + " Full", false, LocalDateTime.parse(at));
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

    private static JTextField search(Container root) {
        return all(root).stream().filter(c -> c instanceof JTextField && !(c instanceof JPasswordField))
            .map(JTextField.class::cast).findFirst().orElseThrow();
    }

    private static void click(Container root, String text) {
        all(root).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
            .filter(b -> text.equals(b.getText())).findFirst().orElseThrow().doClick(0);
    }

    private static void onEdt(Runnable body) throws Exception {
        SwingUtilities.invokeAndWait(body);
    }

    @Test
    void signInsShowRowsMasksAndStatisticsWorkedOutFromTheList() throws Exception {
        answer = (method, query) -> List.of(
            in(1, "alice", "2026-03-02T09:00"),
            new SignInRow(2, null, null, true, LocalDateTime.parse("2026-03-01T18:00")),
            in(1, "alice", "2026-03-01T10:00"),
            in(3, "carol", "2026-03-01T08:00"),
            in(1, "alice", "2026-01-15T08:00"));
        onEdt(() -> {
            History history = screen(2026, Background.INLINE);
            JTable table = table(history);
            assertEquals(5, table.getRowCount());
            assertEquals(LocalDateTime.parse("2026-03-02T09:00"), table.getValueAt(0, 0));
            assertEquals("@alice", table.getValueAt(0, 1));
            assertEquals("alice Full", table.getValueAt(0, 2));
            assertEquals("—", table.getValueAt(1, 1));
            assertEquals("Deleted account", table.getValueAt(1, 2));
            List<String> labels = labels(history);
            assertTrue(labels.contains("5"), "total sign-ins");
            assertTrue(labels.contains("3"), "unique users: alice, the deleted user, carol");
            assertTrue(labels.contains("Peak day · Mar 1"), labels.toString());
            assertTrue(labels.contains("Quietest day · Mar 5"), "the latest day with no sign-ins, up to today: " + labels);
        });
    }

    @Test
    void theServiceIsAskedForTheYearWithAnExclusiveEnd() throws Exception {
        onEdt(() -> {
            screen(2025, Background.INLINE);
            Asked first = asked.get(0);
            assertEquals("signIns", first.method());
            assertEquals(LocalDate.of(2025, 1, 1), first.from());
            assertEquals(LocalDate.of(2026, 1, 1), first.to());
            assertEquals("", first.query());
        });
    }

    @Test
    void typingInTheSearchBoxAsksTheServiceAgain() throws Exception {
        answer = (method, query) -> query.equals("ali") ? List.of(in(1, "alice", "2026-03-02T09:00")) : List.of(
            in(1, "alice", "2026-03-02T09:00"), in(3, "carol", "2026-03-01T08:00"));
        onEdt(() -> {
            History history = screen(2026, Background.INLINE);
            assertEquals(2, table(history).getRowCount());
            search(history).setText("ali");
            assertEquals("ali", asked.get(asked.size() - 1).query());
            assertEquals(1, table(history).getRowCount());
        });
    }

    @Test
    void theNewAccountsTabListsRegistrationsAndMasksDeletedOnes() throws Exception {
        answer = (method, query) -> method.equals("newAccounts") ? List.of(
            new NewAccountRow(1, "zoe", "Zoe Z", "zoe@mail.test", false, LocalDateTime.parse("2026-02-02T10:00")),
            new NewAccountRow(2, null, null, null, true, LocalDateTime.parse("2026-01-01T10:00"))) : List.of();
        onEdt(() -> {
            History history = screen(2026, Background.INLINE);
            click(history, "New Accounts");
            JTable table = table(history);
            assertEquals("Created", table.getColumnName(0));
            assertEquals("Username", table.getColumnName(1));
            assertEquals("Full name", table.getColumnName(2));
            assertEquals("Email", table.getColumnName(3));
            assertEquals("zoe@mail.test", table.getValueAt(0, 3));
            assertEquals(2, table.getRowCount());
            assertEquals("@zoe", table.getValueAt(0, 1));
            assertEquals("—", table.getValueAt(1, 1));
            assertEquals("Deleted account", table.getValueAt(1, 2));
            assertEquals("newAccounts", asked.get(asked.size() - 1).method());
            click(history, "Sign-ins");
            assertEquals("signIns", asked.get(asked.size() - 1).method());
        });
    }

    @Test
    void aServerMessageIsShownInPlaceOfTheResults() throws Exception {
        answer = (method, query) -> new ServiceException("Too many results. Choose a shorter period or search for a name.");
        onEdt(() -> assertTrue(labels(screen(2026, Background.INLINE))
            .contains("Too many results. Choose a shorter period or search for a name.")));
    }

    @Test
    void aSlowAnswerToAnOldRequestCannotOverwriteANewerOne() throws Exception {
        answer = (method, query) -> query.equals("new") ? List.of(in(9, "newest", "2026-03-02T09:00"))
            : List.of(in(1, "old1", "2026-03-02T09:00"), in(2, "old2", "2026-03-02T10:00"));
        List<Runnable> waiting = new ArrayList<>();
        Background manual = new Background() {
            @Override public <T> void run(java.util.function.Supplier<T> work,
                                          java.util.function.Consumer<T> ok, java.util.function.Consumer<ServiceException> err) {
                T result = work.get();
                waiting.add(() -> ok.accept(result));
            }
        };
        onEdt(() -> {
            History history = screen(2026, manual);         // request 1 (all)
            search(history).setText("new");                 // request 2
            assertEquals(2, waiting.size());
            waiting.get(1).run();                           // the newer answer arrives first
            assertEquals(1, table(history).getRowCount());
            waiting.get(0).run();                           // the older one arrives late: ignored
            assertEquals(1, table(history).getRowCount());
            assertEquals("@newest", table(history).getValueAt(0, 1));
        });
    }
}
