package chatapp.admin.ui.accounts;

import chatapp.admin.ui.shared.*;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.LoginEvent;
import chatapp.common.dto.admin.UserDetail;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.service.AdminService;
import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** The Users pages (F13). Every fact comes from the {@link AdminService}; calls run through {@link Background}. */
public final class Accounts extends Screen {
    public static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.ENGLISH);
    public static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MMM d, uuuu · HH:mm", Locale.ENGLISH);
    private static final String ALL = "All statuses";
    private final AdminService service;
    private final PeriodPicker period;
    private final Background background;
    private final Prompts prompts;
    private String query = "";
    private String statusFilter = ALL;
    private int listRequest; // answers to older list requests are dropped, so a slow reply cannot overwrite a newer one
    private int view; // bumped whenever the page changes; a reply meant for an older page is dropped

    public Accounts(AdminService service, PeriodPicker period, Background background, Prompts prompts) {
        this.service = service;
        this.period = period;
        this.background = background;
        this.prompts = prompts;
        directory();
    }

    /** What one detail page needs, fetched together so the page appears in one step. */
    private record Loaded(UserDetail user, List<LoginEvent> logins, List<FriendRow> friends, List<UserGroupRow> groups) { }

    private static String statusText(AccountStatus status) {
        return status == AccountStatus.LOCKED ? "Locked" : "Active";
    }

    private static String clean(String text) {
        return text == null || text.isBlank() ? "" : text;
    }

    /** Replaces the page with the reason a call failed and a way back. */
    private void fail(ServiceException error) {
        JPanel page = page("Users");
        JLabel message = Ui.muted(error.getMessage());
        message.setForeground(Ui.RED);
        Ui.add(page, message);
        Ui.add(page, Ui.button("Back to Users", this::directory));
        display(page);
    }

    /**
     * Runs a call whose answer replaces the page. Starting it, or leaving the page in any other way, makes every
     * earlier pending answer stale, so a slow reply cannot pull the admin back to a page they already left.
     */
    private <T> void load(Supplier<T> work, Consumer<T> onSuccess, Consumer<ServiceException> onError) {
        int ticket = ++view;
        background.run(work, result -> {
            if (ticket == view) onSuccess.accept(result);
        }, error -> {
            if (ticket == view) onError.accept(error);
        });
    }

    private void directory() {
        view++;
        JPanel page = page("Users");
        JLabel title = (JLabel) page.getComponent(0);
        page.remove(title);
        JPanel heading = new JPanel(new BorderLayout());
        heading.setOpaque(false);
        heading.add(title, BorderLayout.WEST);
        heading.add(Ui.button("Add user", Ui.BLUE, Color.WHITE, () -> form(null)), BorderLayout.EAST);
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        page.add(heading, 0);

        JPanel filters = Ui.row();
        JTextField search = Ui.field("Search name or username", 23);
        search.setText(query);
        filters.add(Ui.search(search));
        var status = Ui.choice(new String[]{ALL, "Active", "Locked"});
        status.setSelectedItem(statusFilter);
        filters.add(status);
        Ui.add(page, filters);

        JTable table = Ui.table("Full name", "Username", "Email", "Status", "Created", "");
        table.setRowHeight(55);
        table.getColumnModel().getColumn(0).setPreferredWidth(180);
        table.getColumnModel().getColumn(2).setPreferredWidth(210);
        table.getColumnModel().getColumn(5).setMaxWidth(40);
        JScrollPane scroll = Ui.scrollTable(table);
        Ui.add(page, scroll);
        JLabel total = Ui.muted("Loading…");
        Ui.add(page, total);
        List<UserRow> visible = new java.util.ArrayList<>();
        Runnable refresh = () -> {
            query = search.getText();
            statusFilter = (String) status.getSelectedItem();
            AccountStatus wanted = switch (statusFilter) {
                case "Active" -> AccountStatus.ACTIVE;
                case "Locked" -> AccountStatus.LOCKED;
                default -> null;
            };
            String text = query;
            int ticket = ++listRequest;
            background.run(() -> service.listUsers(text, wanted), rows -> {
                if (ticket != listRequest) return;
                visible.clear();
                visible.addAll(rows);
                Ui.rows(table, rows.stream().map(u -> new Object[]{u.fullName(), "@" + u.username(), u.email(),
                    statusText(u.status()), u.created().toLocalDate(), "›"}).toList());
                int height = Math.min(482, 38 + 55 * visible.size());
                scroll.setPreferredSize(new Dimension(0, Math.max(88, height)));
                scroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(88, height)));
                total.setText(visible.size() + " users");
            }, error -> {
                if (ticket != listRequest) return;
                total.setForeground(Ui.RED);
                total.setText(error.getMessage());
            });
        };
        Ui.onText(search, refresh);
        status.addActionListener(e -> refresh.run());
        Ui.onRow(table, i -> detail(visible.get(i).id(), "Profile"));
        display(page);
        refresh.run();
    }

    private void detail(long id, String tab) {
        var range = period.range();
        Supplier<Loaded> load = () -> {
            UserDetail user = service.getUser(id);
            return switch (tab) {
                case "Login History" -> new Loaded(user, service.loginHistory(id, range.from(), range.to().plusDays(1)), null, null);
                case "Friends & Groups" -> new Loaded(user, null, service.friends(id), service.groupsOf(id));
                default -> new Loaded(user, null, null, null);
            };
        };
        load(load, loaded -> showDetail(loaded, tab), this::fail);
    }

    private void showDetail(Loaded loaded, String tab) {
        UserDetail user = loaded.user();
        JPanel page = page(user.fullName());
        JButton back = Ui.button("Users", this::directory);
        back.setIcon(Ui.icon("back", 16));
        back.setAlignmentX(Component.LEFT_ALIGNMENT);
        page.add(back, 0);
        page.add(Box.createVerticalStrut(8), 1);
        Ui.add(page, Ui.muted("@" + user.username() + "  ·  " + statusText(user.status())));
        Ui.add(page, Ui.tabs(tab, new String[]{"Profile", "Login History", "Friends & Groups"}, t -> detail(user.id(), t)));
        switch (tab) {
            case "Login History" -> history(page, user, loaded.logins());
            case "Friends & Groups" -> relationships(page, loaded.friends(), loaded.groups());
            default -> profile(page, user);
        }
        display(page);
    }

    private void profile(JPanel page, UserDetail u) {
        JPanel card = Ui.card(new BorderLayout(0, 16));
        card.add(Ui.label("Account details", 18, true), BorderLayout.NORTH);
        JPanel fields = new JPanel(new GridLayout(2, 3, 14, 14));
        fields.setOpaque(false);
        fields.add(info("Full name", u.fullName()));
        fields.add(info("Username", u.username()));
        fields.add(info("Email", u.email()));
        fields.add(info("Date of birth", u.birthDate() == null ? "" : u.birthDate().toString()));
        fields.add(info("Gender", clean(u.gender())));
        fields.add(info("Address", clean(u.address())));
        card.add(fields);
        JPanel actions = Ui.row();
        boolean locked = u.status() == AccountStatus.LOCKED;
        actions.add(Ui.button("Edit user", Ui.BLUE, Color.WHITE, () -> form(u)));
        actions.add(Ui.button("Update password", () -> password(u)));
        String lock = locked ? "Unlock account" : "Lock account";
        actions.add(Ui.button(lock, () -> {
            String message = locked ? "Restore sign-in access?" : "This user will lose access until the account is unlocked.";
            if (confirm(lock, u, message)) {
                load(() -> locked ? service.unlockUser(u.id()) : service.lockUser(u.id()),
                    changed -> detail(u.id(), "Profile"), this::fail);
            }
        }));
        actions.add(Ui.button("Delete account", Ui.RED, Color.WHITE, () -> {
            if (confirm("Delete account", u, "Confirm that you want to delete this account.")) {
                load(() -> {
                    service.deleteUser(u.id());
                    return null;
                }, done -> directory(), this::fail);
            }
        }));
        card.add(actions, BorderLayout.SOUTH);
        Ui.add(page, card);
    }

    private boolean confirm(String title, UserDetail u, String body) {
        return prompts.confirm(this, title, u.fullName() + " (@" + u.username() + ")", body);
    }

    private JPanel info(String name, String value) {
        JPanel panel = Ui.column();
        panel.add(Ui.muted(name));
        panel.add(Ui.label(value.isBlank() ? "—" : value, 14, false));
        return panel;
    }

    private void history(JPanel page, UserDetail u, List<LoginEvent> events) {
        Ui.add(page, period.button(() -> detail(u.id(), "Login History")));
        JPanel split = new JPanel(new GridLayout(1, 2, 18, 0));
        split.setOpaque(false);
        JPanel history = Ui.card(new BorderLayout(0, 9));
        history.add(Ui.label("Sign-in history", 17, true), BorderLayout.NORTH);
        JTable table = Ui.table("Timestamp");
        history.add(Ui.scrollTable(table), BorderLayout.CENTER);
        Ui.rows(table, events.stream().map(e -> new Object[]{TIME.format(e.at())}).toList());
        split.add(history);
        JPanel activity = Ui.card(new BorderLayout(0, 9));
        activity.add(Ui.label("Sign-in Activity", 17, true), BorderLayout.NORTH);
        JPanel stats = Ui.row();
        stats.add(info("Total sign-ins", String.valueOf(events.size())));
        stats.add(info("Days with sign-ins", String.valueOf(events.stream().map(e -> e.at().toLocalDate()).distinct().count())));
        String last = events.stream().map(LoginEvent::at)
            .max(Comparator.naturalOrder()).map(TIME::format).orElse("—");
        stats.add(info("Last sign-in", last));
        JPanel chart = Ui.column();
        Ui.add(chart, stats);
        Ui.add(chart, Ui.label("Monthly sign-ins", 14, true));
        Ui.add(chart, BarChart.forDates(period.year(), events.stream().map(e -> e.at().toLocalDate()).toList()));
        activity.add(chart);
        split.add(activity);
        Ui.add(page, split);
    }

    private void relationships(JPanel page, List<FriendRow> friends, List<UserGroupRow> groups) {
        var groupRows = groups.stream().map(g -> new Object[]{g.name(), g.role().equals("ADMIN") ? "Group admin" : "Member",
            g.members(), g.created(), g.joined()}).toList();
        var friendRows = friends.stream().map(f -> new Object[]{f.fullName(), "@" + f.username(), f.email(),
            statusText(f.status()), f.since()}).toList();
        Ui.add(page, list("Chat Groups", "Find a group", new String[]{"All group roles", "Group admin", "Member"}, 1,
            new String[]{"Group name", "Group role", "Members", "Created", "Joined"}, groupRows));
        Ui.add(page, list("Friends", "Find a person by name or username", new String[]{"Account status", "Active", "Locked"}, 3,
            new String[]{"Full name", "Username", "Email", "Account status", "Friends since"}, friendRows));
    }

    private JPanel list(String title, String hint, String[] filters, int column, String[] headers, List<Object[]> records) {
        JPanel section = Ui.column();
        JPanel header = Ui.row();
        header.add(Ui.label(title, 17, true));
        JPanel body = Ui.column();
        JButton toggle = Ui.button("", () -> {});
        toggle.setIcon(Ui.icon("down", 15));
        toggle.addActionListener(e -> {
            body.setVisible(!body.isVisible());
            toggle.setIcon(Ui.icon(body.isVisible() ? "down" : "chevron", 15));
            section.revalidate();
        });
        toggle.getAccessibleContext().setAccessibleName("Show or hide " + title);
        header.add(toggle);
        Ui.add(section, header);
        JPanel toolbar = Ui.row();
        JTextField search = Ui.field(hint, 22);
        toolbar.add(Ui.search(search));
        var select = Ui.choice(filters);
        toolbar.add(select);
        Ui.add(body, toolbar);
        JTable table = Ui.table(headers);
        table.setRowHeight(36);
        Ui.add(body, Ui.scrollTable(table));
        Runnable update = () -> Ui.rows(table, records.stream().filter(r ->
            Ui.matches(search.getText(), String.valueOf(r[0]), String.valueOf(r[1]))
            && (select.getSelectedIndex() == 0 || select.getSelectedItem().equals(r[column]))).toList());
        Ui.onText(search, update);
        select.addActionListener(e -> update.run());
        update.run();
        section.add(body);
        return section;
    }

    /** Add (u is null) or edit. The server checks every field; its messages are shown under the form. */
    private void form(UserDetail u) {
        view++;
        boolean edit = u != null;
        JPanel page = page(edit ? "Edit user" : "Add user");
        JButton back = Ui.button("Users", this::directory);
        back.setIcon(Ui.icon("back", 16));
        page.add(back, 0);
        page.add(Box.createVerticalStrut(8), 1);
        JPanel card = Ui.card(new BorderLayout(0, 16));
        JPanel fields = new JPanel(new GridLayout(0, 2, 16, 10));
        fields.setOpaque(false);
        JTextField name = input(fields, "Full name", edit ? u.fullName() : "");
        JTextField username = input(fields, "Username", edit ? u.username() : "");
        JTextField email = input(fields, "Email", edit ? u.email() : "");
        JTextField address = input(fields, "Address (optional)", edit ? clean(u.address()) : "");
        JTextField birth = input(fields, "Date of birth (optional, YYYY-MM-DD)",
            edit && u.birthDate() != null ? u.birthDate().toString() : "");
        var gender = Ui.choice(new String[]{"Select", "Female", "Male", "Other"});
        if (edit && u.gender() != null) gender.setSelectedItem(u.gender());
        fields.add(labeled("Gender", gender));
        JPasswordField pass = new JPasswordField(), repeat = new JPasswordField();
        if (!edit) {
            fields.add(labeled("Password (at least 8 characters)", pass));
            fields.add(labeled("Confirm password", repeat));
        }
        card.add(fields);
        JPanel footer = Ui.column();
        JLabel error = Ui.muted("");
        error.setForeground(Ui.RED);
        error.putClientProperty("html.disable", null); // describe() joins the server's own messages with <br>
        footer.add(error);
        JPanel actions = Ui.row();
        actions.add(Ui.button("Cancel", () -> { if (edit) detail(u.id(), "Profile"); else directory(); }));
        JButton[] save = new JButton[1];
        save[0] = Ui.button(edit ? "Save changes" : "Add user", Ui.BLUE, Color.WHITE, () -> {
            LocalDate born = null;
            String date = birth.getText().trim();
            try {
                if (!date.isEmpty()) born = LocalDate.parse(date);
            } catch (DateTimeParseException e) {
                error.setText("Enter the birth date as YYYY-MM-DD.");
                return;
            }
            String password = new String(pass.getPassword());
            if (!edit && !password.equals(new String(repeat.getPassword()))) {
                error.setText("Enter matching passwords.");
                return;
            }
            UserForm sent = new UserForm(name.getText(), username.getText(), email.getText(), address.getText(), born,
                gender.getSelectedIndex() == 0 ? "" : (String) gender.getSelectedItem(), edit ? null : password);
            save[0].setEnabled(false);
            error.setText("Saving…");
            load(() -> edit ? service.updateUser(u.id(), sent) : service.addUser(sent),
                saved -> {
                    pass.setText("");
                    repeat.setText("");
                    detail(saved.id(), "Profile");
                }, failure -> {
                    error.setText(describe(failure));
                    save[0].setEnabled(true);
                });
        });
        actions.add(save[0]);
        footer.add(actions);
        card.add(footer, BorderLayout.SOUTH);
        Ui.add(page, card);
        display(page);
    }

    /** All the field messages of a failed form, one per line (a plain message when no field is named). */
    private static String describe(ServiceException failure) {
        if (failure.fieldErrors().isEmpty()) return failure.getMessage();
        return "<html>" + String.join("<br>", failure.fieldErrors().values()) + "</html>";
    }

    private JTextField input(JPanel grid, String label, String value) {
        JTextField field = Ui.field(label, 17);
        field.setText(value);
        grid.add(labeled(label, field));
        return field;
    }

    private JPanel labeled(String title, JComponent field) {
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.setOpaque(false);
        JLabel label = Ui.label(title, 13, true);
        label.setLabelFor(field);
        panel.add(label, BorderLayout.NORTH);
        panel.add(field);
        return panel;
    }

    private void password(UserDetail u) {
        String title = "Update password · " + u.fullName();
        String[] typed = prompts.newPassword(this, title);
        if (typed == null) return;
        if (!typed[0].equals(typed[1])) {
            prompts.message(this, title, "Enter matching passwords.", true);
            return;
        }
        background.run(() -> {
            service.setPassword(u.id(), typed[0]);
            return null;
        }, done -> prompts.message(this, title, "The password was updated.", false),
            failure -> prompts.message(this, title, failure.getMessage(), true));
    }
}
