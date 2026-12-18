package chatapp.admin.ui.moderation;

import chatapp.admin.ui.accounts.Prompts;
import chatapp.admin.ui.shared.*;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.LockEvent;
import chatapp.common.dto.admin.Person;
import chatapp.common.dto.admin.ReportDetail;
import chatapp.common.dto.admin.ReportRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.service.AdminService;
import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import static chatapp.admin.ui.accounts.Accounts.TIME;

/**
 * Spam Reports (F16): the reports of the chosen year, the same reports grouped by reported account, one report in
 * full with its Lock account button, and one account's reports and lock history. Everything comes from the
 * {@link AdminService}; the grouping and the status filter are done here.
 */
public final class Moderation extends Screen {
    static final String DELETED = "Deleted account";

    private final AdminService service;
    private final PeriodPicker period;
    private final Background background;
    private final Prompts prompts;
    private String reportQuery = "";
    private String reportStatus = "All statuses";
    private String notice = "";
    private int request; // answers to older requests are dropped

    public Moderation(AdminService service, PeriodPicker period, Background background, Prompts prompts) {
        this.service = service;
        this.period = period;
        this.background = background;
        this.prompts = prompts;
        reports(false);
    }

    /** Runs a call in the background and hands the answer on only if nothing newer was started meanwhile. */
    private <T> void load(Supplier<T> call, Consumer<T> ok, Consumer<ServiceException> failed) {
        int ticket = ++request;
        background.run(call, value -> {
            if (ticket == request) ok.accept(value);
        }, error -> {
            if (ticket == request) failed.accept(error);
        });
    }

    private static JLabel problem(String message) {
        JLabel label = Ui.muted(message);
        label.setForeground(Ui.RED);
        return label;
    }

    private LocalDate end() {
        return period.range().to().plusDays(1); // the service takes an exclusive end
    }

    // ---- the two lists ----

    private void reports(boolean byAccount) {
        JPanel page = page("Spam Reports");
        Ui.add(page, Ui.tabs(byAccount ? "By account" : "Reports", new String[]{"Reports", "By account"},
            label -> reports(label.equals("By account"))));
        JPanel filters = Ui.row();
        JTextField search = Ui.field("Search reported name, username or email", 22);
        search.setText(reportQuery);
        filters.add(Ui.search(search));
        var status = Ui.choice(new String[]{"All statuses", "Active", "Locked"});
        status.setSelectedItem(reportStatus);
        JPanel results = Ui.column();
        Runnable update = () -> {
            reportQuery = search.getText();
            reportStatus = (String) status.getSelectedItem();
            load(() -> service.listReports(reportQuery, period.range().from(), end()), rows -> {
                results.removeAll();
                if (byAccount) accountList(results, rows);
                else reportList(results, rows);
                results.revalidate();
                results.repaint();
            }, error -> {
                results.removeAll();
                Ui.add(results, problem(error.getMessage()));
                results.revalidate();
                results.repaint();
            });
        };
        filters.add(period.button(update));
        if (byAccount) filters.add(status);
        Ui.add(page, filters);
        showNotice(page);
        Ui.add(page, results);
        Ui.onText(search, update);
        status.addActionListener(e -> update.run());
        display(page);
        update.run();
    }

    private void reportList(JPanel results, List<ReportRow> rows) {
        reportTable(results, rows, r -> detail(r.id(), () -> reports(false)));
    }

    private void accountList(JPanel results, List<ReportRow> rows) {
        Map<Long, List<ReportRow>> grouped = new LinkedHashMap<>(); // rows are newest first, so is each group
        for (ReportRow r : rows) grouped.computeIfAbsent(r.reported().id(), k -> new ArrayList<>()).add(r);
        List<List<ReportRow>> visible = grouped.values().stream()
            .filter(g -> reportStatus.equals("All statuses") || reportStatus.equals(statusName(g.get(0).reportedStatus())))
            .toList();
        JTable table = Ui.table("Reported account", "Username", "Reports", "Last reported", "Prior locks", "Account status", "");
        table.getColumnModel().getColumn(6).setMaxWidth(40);
        Ui.temporalColumn(table, 3, TIME);
        Ui.add(results, Ui.scrollTable(table));
        Ui.rows(table, visible.stream().map(g -> new Object[]{name(g.get(0).reported()), handle(g.get(0).reported()),
            g.size(), g.get(0).at(), g.get(0).locks(), statusName(g.get(0).reportedStatus()), "›"}).toList());
        Ui.onRow(table, row -> account(visible.get(row).get(0).reported(), visible.get(row).get(0).reportedStatus()));
        Ui.add(results, Ui.muted(visible.size() + " reported accounts"));
    }

    private void reportTable(JPanel page, List<ReportRow> rows, Consumer<ReportRow> open) {
        JTable table = Ui.table("Reported at", "Reported username", "Reported email", "Reporter", "Reason", "Account status", "");
        table.getColumnModel().getColumn(4).setPreferredWidth(240);
        table.getColumnModel().getColumn(6).setMaxWidth(40);
        Ui.temporalColumn(table, 0, TIME);
        Ui.add(page, Ui.scrollTable(table));
        Ui.rows(table, rows.stream().map(r -> new Object[]{r.at(), handle(r.reported()), r.reportedEmail() == null ? "" : r.reportedEmail(),
            handle(r.reporter()), r.reason(), statusName(r.reportedStatus()), "›"}).toList());
        Ui.onRow(table, row -> open.accept(rows.get(row)));
        Ui.add(page, Ui.muted(rows.size() + " reports"));
    }

    // ---- one account ----

    /** {@code known} is the status the caller last saw; the page shows the one in the fresh answer once it comes. */
    private void account(Person who, AccountStatus known) {
        JPanel page = page(name(who));
        addBack(page, "Reported accounts", () -> reports(true));
        AccountStatus[] status = {known};
        JLabel subtitle = Ui.muted(handle(who) + "  ·  " + statusName(known));
        Ui.add(page, subtitle);
        showNotice(page);
        JPanel body = Ui.column();
        Runnable fetch = () -> load(() -> service.reportsAbout(who.id(), period.range().from(), end()), mine -> {
            if (!mine.isEmpty()) { // every row carries the account's status now, whatever the period
                status[0] = mine.get(0).reportedStatus();
                subtitle.setText(handle(who) + "  ·  " + statusName(status[0]));
            }
            load(() -> service.lockHistory(who.id(), period.range().from(), end()), locks -> {
                body.removeAll();
                Ui.add(body, Ui.label("Reports in selected year", 16, true));
                reportTable(body, mine, r -> detail(r.id(), () -> account(who, status[0])));
                Ui.add(body, Ui.label("Admin lock history", 16, true));
                lockTable(body, locks);
                body.revalidate();
                body.repaint();
            }, error -> showProblem(body, error));
        }, error -> showProblem(body, error));
        Ui.add(page, period.button(fetch));
        Ui.add(page, body);
        display(page);
        fetch.run();
    }

    private static void lockTable(JPanel body, List<LockEvent> locks) {
        JTable table = Ui.table("When", "Action", "Admin");
        Ui.temporalColumn(table, 0, TIME);
        Ui.add(body, Ui.scrollTable(table));
        Ui.rows(table, locks.stream().map(e -> new Object[]{e.at(),
            e.action().equals("LOCK") ? "Account locked" : "Account unlocked", name(e.admin())}).toList());
    }

    private static void showProblem(JPanel body, ServiceException error) {
        body.removeAll();
        Ui.add(body, problem(error.getMessage()));
        body.revalidate();
        body.repaint();
    }

    // ---- one report ----

    private void detail(long id, Runnable back) {
        load(() -> service.getReport(id), r -> showDetail(r, back), error -> {
            JPanel page = page("Spam Reports");
            addBack(page, "Spam Reports", back);
            Ui.add(page, problem(error.getMessage()));
            display(page);
        });
    }

    private void showDetail(ReportDetail r, Runnable back) {
        JPanel page = page("Report #" + r.id());
        addBack(page, "Spam Reports", back);
        JPanel card = Ui.card(new BorderLayout(0, 12)), body = Ui.column();
        Ui.add(body, Ui.label("Report details", 17, true));
        Ui.add(body, Ui.muted("Reported account: " + name(r.reported()) + " (" + handle(r.reported()) + ")  ·  "
            + statusName(r.reportedStatus())));
        Ui.add(body, Ui.muted("Reported by: " + name(r.reporter()) + " (" + handle(r.reporter()) + ")  ·  "
            + TIME.format(r.at())));
        Ui.add(body, Ui.label("Reason", 13, true));
        Ui.add(body, Ui.label(r.reason(), 14, false));
        JPanel message = Ui.card(new BorderLayout(0, 8));
        message.setBackground(Ui.SOFT);
        message.add(Ui.muted(r.encrypted() && r.message() != null ? "Reported message (encrypted; the reporter's copy)"
            : "Reported message"), BorderLayout.NORTH);
        message.add(Ui.label(messageText(r), 14, false));
        Ui.add(body, message);
        card.add(body);
        if (r.reportedStatus() == AccountStatus.ACTIVE) {
            JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            actions.setOpaque(false);
            actions.add(Ui.button("Lock account", Ui.RED, Color.WHITE, () -> {
                String who = name(r.reported()) + " (" + handle(r.reported()) + ")";
                if (prompts.confirm(this, "Lock account", who, "This user will lose access until the account is unlocked.")) {
                    load(() -> service.lockFromReport(r.id()), locked -> {
                        notice = "Account locked: " + handle(r.reported());
                        back.run();
                    }, error -> prompts.message(this, "Lock account", error.getMessage(), true));
                }
            }));
            card.add(actions, BorderLayout.SOUTH);
        }
        Ui.add(page, card);
        display(page);
    }

    private static String messageText(ReportDetail r) {
        if (r.message() != null) return r.message();
        return r.encrypted() ? "This message is encrypted and the report has no copy of it." : "—";
    }

    /** Shows the pending notice (such as "Account locked") on the page it was meant for, once. */
    private void showNotice(JPanel page) {
        if (!notice.isEmpty()) {
            Ui.add(page, Ui.label(notice, 14, true));
            notice = "";
        }
    }

    private void addBack(JPanel page, String label, Runnable action) {
        JButton back = Ui.button(label, action);
        back.setIcon(Ui.icon("back", 16));
        page.add(back, 0);
        page.add(Box.createVerticalStrut(8), 1);
    }

    // ---- wording ----

    static String name(Person person) {
        return person == null || person.deleted() || person.fullName() == null ? DELETED : person.fullName();
    }

    static String handle(Person person) {
        return person == null || person.deleted() || person.username() == null ? "—" : "@" + person.username();
    }

    static String statusName(AccountStatus status) {
        if (status == null) return "Deleted"; // the service sends no status for a deleted account
        return status == AccountStatus.ACTIVE ? "Active" : "Locked";
    }
}
