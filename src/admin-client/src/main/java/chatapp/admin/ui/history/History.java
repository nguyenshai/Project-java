package chatapp.admin.ui.history;

import chatapp.admin.ui.shared.*;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.SignInRow;
import chatapp.common.service.AdminService;
import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;
import static chatapp.admin.ui.accounts.Accounts.TIME;

/**
 * Account History (F14 sign-ins, F17 new registrations). The server filters by period and search text; the
 * statistics and charts are worked out here from the returned rows.
 */
public final class History extends Screen {
    static final String DELETED_NAME = "Deleted account";
    static final String DELETED_HANDLE = "—";
    private final AdminService service;
    private final PeriodPicker period;
    private final Background background;
    private final LocalDate today;
    private int request; // answers to older requests are dropped

    /** {@code today} limits the "quietest day" to days that have already happened. */
    public History(AdminService service, PeriodPicker period, Background background, LocalDate today) {
        this.service = service;
        this.period = period;
        this.background = background;
        this.today = today;
        showTab(false);
    }

    private void showTab(boolean registrations) {
        JPanel page = page("Account History");
        Ui.add(page, Ui.tabs(registrations ? "New Accounts" : "Sign-ins", new String[]{"Sign-ins", "New Accounts"},
            t -> showTab(t.equals("New Accounts"))));
        JPanel tools = Ui.row();
        JTextField search = Ui.field(registrations ? "Search name, username or email" : "Search name or username", 24);
        tools.add(Ui.search(search));
        JPanel results = Ui.column();
        Runnable update = () -> {
            int ticket = ++request;
            var range = period.range();
            String text = search.getText();
            LocalDate end = range.to().plusDays(1); // the service takes an exclusive end
            if (registrations) {
                background.run(() -> service.newAccounts(text, range.from(), end), rows -> {
                    if (ticket == request) registrations(results, rows);
                }, error -> {
                    if (ticket == request) problem(results, error);
                });
            } else {
                background.run(() -> service.signIns(text, range.from(), end), rows -> {
                    if (ticket == request) signIns(results, rows, range);
                }, error -> {
                    if (ticket == request) problem(results, error);
                });
            }
        };
        tools.add(period.button(update));
        Ui.add(page, tools);
        Ui.add(page, results);
        Ui.onText(search, update);
        display(page);
        update.run();
    }

    private static String handle(String username, boolean deleted) {
        return deleted || username == null ? DELETED_HANDLE : "@" + username;
    }

    private static String name(String fullName, boolean deleted) {
        return deleted || fullName == null ? DELETED_NAME : fullName;
    }

    private void problem(JPanel results, ServiceException error) {
        results.removeAll();
        JLabel message = Ui.muted(error.getMessage());
        message.setForeground(Ui.RED);
        Ui.add(results, message);
        results.revalidate();
        results.repaint();
    }

    private void registrations(JPanel results, List<NewAccountRow> rows) {
        results.removeAll();
        JTable table = Ui.table("Created", "Username", "Full name", "Email");
        JPanel split = new JPanel(new GridLayout(1, 2, 16, 0));
        split.setOpaque(false);
        split.add(Ui.scrollTable(table));
        Ui.rows(table, rows.stream().map(r -> new Object[]{r.created(), handle(r.username(), r.deleted()),
            name(r.fullName(), r.deleted()), r.email() == null ? "" : r.email()}).toList());
        Ui.temporalColumn(table, 0, TIME);
        JPanel chart = Ui.card(new BorderLayout(0, 12));
        chart.add(Ui.label("Monthly registrations", 17, true), BorderLayout.NORTH);
        chart.add(BarChart.forDates(period.year(), rows.stream().map(r -> r.created().toLocalDate()).toList()));
        split.add(chart);
        Ui.add(results, split);
        results.revalidate();
        results.repaint();
    }

    private void signIns(JPanel results, List<SignInRow> rows, PeriodPicker.Range range) {
        results.removeAll();
        JPanel split = new JPanel(new GridLayout(1, 2, 16, 0));
        split.setOpaque(false);
        JTable table = Ui.table("Timestamp", "Username", "Full name");
        split.add(Ui.scrollTable(table));
        Ui.rows(table, rows.stream().map(s -> new Object[]{s.at(), handle(s.username(), s.deleted()),
            name(s.fullName(), s.deleted())}).toList());
        Ui.temporalColumn(table, 0, TIME);
        JPanel chart = Ui.column();
        Ui.add(chart, Ui.label("Sign-in Activity", 17, true));
        var dates = rows.stream().map(s -> s.at().toLocalDate()).toList();
        var byDay = dates.stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        LocalDate peak = byDay.keySet().stream().max(Comparator.comparingLong((LocalDate d) -> byDay.get(d))
            .thenComparing(Comparator.naturalOrder())).orElse(null);
        LocalDate lastDay = range.to().isBefore(today) ? range.to() : today;
        LocalDate quiet = dates.isEmpty() || lastDay.isBefore(range.from()) ? null
            : range.from().datesUntil(lastDay.plusDays(1))
                .min(Comparator.comparingLong((LocalDate d) -> byDay.getOrDefault(d, 0L)).thenComparing(Comparator.reverseOrder()))
                .orElse(null);
        Ui.add(chart, Ui.metrics(new String[]{"Total sign-ins", "Unique users", dayLabel("Peak day", peak), dayLabel("Quietest day", quiet)},
            new long[]{rows.size(), rows.stream().map(SignInRow::userId).distinct().count(),
                peak == null ? 0 : byDay.get(peak), quiet == null ? 0 : byDay.getOrDefault(quiet, 0L)}));
        Ui.add(chart, Ui.label("Monthly sign-ins", 14, true));
        Ui.add(chart, BarChart.forDates(period.year(), dates));
        JPanel chartCard = Ui.card(new BorderLayout());
        chartCard.add(chart);
        split.add(chartCard);
        Ui.add(results, split);
        results.revalidate();
        results.repaint();
    }

    private static String dayLabel(String title, LocalDate date) {
        return date == null ? title : title + " · " + date.format(DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH));
    }
}
