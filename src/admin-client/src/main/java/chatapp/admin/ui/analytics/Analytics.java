package chatapp.admin.ui.analytics;

import chatapp.admin.ui.shared.BarChart;
import chatapp.admin.ui.shared.Background;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.admin.ui.shared.Screen;
import chatapp.admin.ui.shared.Ui;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.ActivityRow;
import chatapp.common.dto.admin.FriendCountRow;
import chatapp.common.dto.admin.FriendOfFriendRow;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.Overview;
import chatapp.common.dto.admin.Person;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.service.AdminService;

import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.function.Supplier;

import static chatapp.admin.ui.accounts.Accounts.DATE;

/**
 * Analytics (F18 to F21): the yearly overview with monthly charts, friend counts with a detail page, and user
 * activity. The figures come from the {@link AdminService}; the {@code = < >} filters are applied here.
 */
public final class Analytics extends Screen {
    private static final String[] TABS = {"Overview", "Friend Counts", "Activity"};
    private static final String[] METRICS = {"Registrations", "Sign-ins", "Active users", "Messages sent"};

    private final AdminService service;
    private final PeriodPicker period;
    private final Background background;
    private String tab = TABS[0];
    private String metric = METRICS[0];
    private int request; // answers to older requests are dropped

    public Analytics(AdminService service, PeriodPicker period, Background background) {
        this.service = service;
        this.period = period;
        this.background = background;
        refresh();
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

    private static void show(JPanel area, JComponent content) {
        area.removeAll();
        Ui.add(area, content);
        area.revalidate();
        area.repaint();
    }

    private JPanel tabs(JPanel page) {
        JPanel bar = Ui.tabs(tab, TABS, selected -> {
            tab = selected;
            refresh();
        });
        Ui.add(page, bar);
        return bar;
    }

    private void refresh() {
        JPanel page = page("Analytics");
        tabs(page);
        switch (tab) {
            case "Friend Counts" -> friendCounts(page);
            case "Activity" -> activity(page);
            default -> overview(page);
        }
        display(page);
    }

    // ---- overview (F18, F21) ----

    private void overview(JPanel page) {
        JPanel filters = Ui.row();
        filters.add(period.button(this::refresh));
        Ui.add(page, filters);
        JPanel results = Ui.column();
        Ui.add(page, results);
        load(() -> service.analyticsOverview(period.year()), o -> show(results, overviewBody(o)),
            error -> show(results, problem(error.getMessage())));
    }

    private JPanel overviewBody(Overview o) {
        JPanel body = Ui.column();
        int[] totals = {o.registrationsTotal(), o.signInsTotal(), o.activeUsersTotal(), o.messagesTotal()};
        JPanel summaries = new JPanel(new GridLayout(1, 4, 12, 0));
        summaries.setOpaque(false);
        for (int i = 0; i < METRICS.length; i++) {
            JPanel card = Ui.card(new BorderLayout(0, 6));
            card.add(Ui.muted(METRICS[i]), BorderLayout.NORTH);
            card.add(Ui.label(Integer.toString(totals[i]), 22, true));
            summaries.add(card);
        }
        Ui.add(body, summaries);
        JPanel chart = Ui.card(new BorderLayout(0, 12));
        JPanel header = Ui.row();
        header.add(Ui.label("Monthly overview", 16, true));
        JComboBox<String> picker = Ui.choice(METRICS);
        picker.setSelectedItem(metric);
        picker.getAccessibleContext().setAccessibleName("Select graph");
        header.add(Ui.muted("Graph"));
        header.add(picker);
        chart.add(header, BorderLayout.NORTH);
        BarChart graph = new BarChart(series(o, metric));
        chart.add(graph);
        JLabel note = Ui.muted(chartNote(metric));
        chart.add(note, BorderLayout.SOUTH);
        picker.addActionListener(e -> {
            metric = (String) picker.getSelectedItem();
            graph.setSeries(series(o, metric));
            note.setText(chartNote(metric));
        });
        Ui.add(body, chart);
        return body;
    }

    private static int[] series(Overview o, String label) {
        return switch (label) {
            case "Registrations" -> o.registrations();
            case "Sign-ins" -> o.signIns();
            case "Active users" -> o.activeUsers();
            case "Messages sent" -> o.messages();
            default -> throw new IllegalArgumentException(label);
        };
    }

    private static String chartNote(String selected) {
        return selected.equals("Active users") ? "Distinct accounts that opened the app, counted once per month." : "";
    }

    // ---- friend counts (F19) ----

    private void friendCounts(JPanel page) {
        JPanel filters = Ui.row();
        JTextField search = Ui.field("Find a person", 19);
        filters.add(Ui.search(search));
        filters.add(Ui.label("Direct friends", 13, true));
        JComboBox<String> comparison = Ui.choice(new String[]{"=", ">", "<"});
        comparison.getAccessibleContext().setAccessibleName("Compare direct friends");
        filters.add(comparison);
        JTextField count = Ui.field("Any count", 7);
        filters.add(count);
        Ui.add(page, filters);

        JTable table = Ui.table("Full name", "Username", "Created", "Direct friends", "Total network", "");
        Ui.temporalColumn(table, 2, DATE);
        JLabel message = Ui.muted("");
        List<FriendCountRow> loaded = new ArrayList<>();
        List<FriendCountRow> shown = new ArrayList<>();
        Runnable filter = () -> {
            IntPredicate matches = numberFilter(count, (String) comparison.getSelectedItem());
            shown.clear();
            loaded.stream().filter(r -> matches.test(r.direct())).forEach(shown::add);
            Ui.rows(table, shown.stream().map(r -> new Object[]{r.person().fullName(), "@" + r.person().username(),
                r.created(), r.direct(), r.network(), "›"}).toList());
        };
        Runnable fetch = () -> load(() -> service.friendCounts(search.getText()), rows -> {
            loaded.clear();
            loaded.addAll(rows);
            message.setText("");
            filter.run();
        }, error -> {
            loaded.clear();
            filter.run();
            message.setForeground(Ui.RED);
            message.setText(error.getMessage());
        });
        Ui.onRow(table, row -> friendDetail(shown.get(row).person()));
        Ui.onText(search, fetch);
        Ui.onText(count, filter);
        comparison.addActionListener(e -> filter.run());
        Ui.add(page, message);
        Ui.add(page, Ui.scrollTable(table));
        fetch.run();
    }

    private void friendDetail(Person person) {
        JPanel page = page("Analytics");
        tabs(page);
        JPanel heading = Ui.row();
        heading.add(Ui.button("Back to Friend Counts", this::refresh));
        heading.add(Ui.label(person.fullName(), 20, true));
        heading.add(Ui.muted("@" + person.username()));
        Ui.add(page, heading);
        JPanel body = Ui.column();
        Ui.add(page, body);
        display(page);
        load(() -> service.friends(person.id()), friends -> load(() -> service.groupsOf(person.id()),
            groups -> load(() -> service.friendsOfFriends(person.id()), indirect -> {
                body.removeAll();
                friendSections(body, friends, groups, indirect);
                body.revalidate();
                body.repaint();
            }, error -> show(body, problem(error.getMessage()))),
            error -> show(body, problem(error.getMessage()))), error -> show(body, problem(error.getMessage())));
    }

    private void friendSections(JPanel body, List<FriendRow> friends, List<UserGroupRow> groups,
                                List<FriendOfFriendRow> indirect) {
        Ui.add(body, Ui.label("Direct friends  " + friends.size() + "     Friends of friends  " + indirect.size()
            + "     Total network  " + (friends.size() + indirect.size()), 14, true));
        section(body, "Friends", new String[]{"Full name", "Username", "Friends since"}, friends.stream()
            .map(f -> new Object[]{f.fullName(), "@" + f.username(), f.since()}).toList());
        section(body, "Groups", new String[]{"Group name", "Group role", "Joined"}, groups.stream()
            .map(g -> new Object[]{g.name(), g.role().equals("ADMIN") ? "Group admin" : "Member", g.joined()}).toList());
        section(body, "Friends of Friends", new String[]{"Full name", "Username", "Mutual friends"}, indirect.stream()
            .map(r -> new Object[]{r.person().fullName(), "@" + r.person().username(), String.join(", ", r.through())})
            .toList());
    }

    private void section(JPanel page, String title, String[] columns, List<Object[]> rows) {
        JPanel section = Ui.column();
        JPanel heading = Ui.row();
        heading.add(Ui.label(title, 16, true));
        JTable table = Ui.table(columns);
        Ui.rows(table, rows);
        for (int i = 0; i < columns.length; i++) {
            if (!rows.isEmpty() && rows.get(0)[i] instanceof LocalDate) Ui.temporalColumn(table, i, DATE);
        }
        JComponent content = rows.isEmpty() ? Ui.muted("No records") : Ui.scrollTable(table);
        JButton toggle = Ui.button("", () -> {});
        toggle.setIcon(Ui.icon("down", 16));
        toggle.getAccessibleContext().setAccessibleName("Hide " + title);
        toggle.addActionListener(e -> {
            boolean visible = !content.isVisible();
            content.setVisible(visible);
            toggle.setIcon(Ui.icon(visible ? "down" : "chevron", 16));
            toggle.getAccessibleContext().setAccessibleName((visible ? "Hide " : "Show ") + title);
            section.revalidate();
        });
        heading.add(toggle);
        Ui.add(section, heading);
        Ui.add(section, content);
        Ui.add(page, section);
    }

    // ---- activity (F20) ----

    private void activity(JPanel page) {
        JPanel filters = Ui.row();
        JTextField search = Ui.field("Find a person", 15);
        filters.add(Ui.search(search));
        String[] metrics = {"Sign-ins", "App opens", "People chatted with", "Groups chatted in"};
        JComboBox<String> metricFilter = Ui.choice(metrics);
        metricFilter.getAccessibleContext().setAccessibleName("Activity to compare");
        filters.add(metricFilter);
        JComboBox<String> comparison = Ui.choice(new String[]{"=", ">", "<"});
        comparison.getAccessibleContext().setAccessibleName("Compare activity count");
        filters.add(comparison);
        JTextField count = Ui.field("Any count", 7);
        filters.add(count);
        JTable table = Ui.table("Full name", "Username", "Created", metrics[0], metrics[1], metrics[2], metrics[3]);
        table.setRowHeight(36);
        table.getColumnModel().getColumn(5).setPreferredWidth(152);
        table.getColumnModel().getColumn(6).setPreferredWidth(148);
        Ui.temporalColumn(table, 2, DATE);
        BarChart graph = new BarChart(new int[12]);
        JLabel message = Ui.muted("");
        List<ActivityRow> loaded = new ArrayList<>();
        Runnable filter = () -> {
            IntPredicate matches = numberFilter(count, (String) comparison.getSelectedItem());
            Ui.rows(table, loaded.stream().filter(r -> matches.test(value(r, metricFilter.getSelectedIndex())))
                .map(r -> new Object[]{r.person().fullName(), "@" + r.person().username(), r.created(), r.signIns(),
                    r.opens(), r.people(), r.groups()}).toList());
        };
        Runnable fetch = () -> load(() -> service.activity(search.getText(), period.range().from(),
            period.range().to().plusDays(1)), rows -> {
            loaded.clear();
            loaded.addAll(rows);
            message.setText("");
            filter.run();
            load(() -> service.analyticsOverview(period.year()), o -> graph.setSeries(o.signIns()),
                error -> graph.setSeries(new int[12]));
        }, error -> {
            loaded.clear();
            filter.run();
            graph.setSeries(new int[12]);
            message.setForeground(Ui.RED);
            message.setText(error.getMessage());
        });
        filters.add(period.button(fetch), 1);
        Ui.add(page, filters);
        Ui.onText(search, fetch);
        Ui.onText(count, filter);
        metricFilter.addActionListener(e -> filter.run());
        comparison.addActionListener(e -> filter.run());
        Ui.add(page, message);
        Ui.add(page, Ui.scrollTable(table));
        JPanel chart = Ui.card(new BorderLayout(0, 12));
        JPanel header = Ui.row();
        header.add(Ui.label("Monthly sign-ins", 16, true));
        chart.add(header, BorderLayout.NORTH);
        chart.add(graph);
        chart.add(Ui.muted("Sign-in events per month."), BorderLayout.SOUTH);
        Ui.add(page, chart);
        fetch.run();
    }

    private static int value(ActivityRow r, int metric) {
        return switch (metric) {
            case 0 -> r.signIns();
            case 1 -> r.opens();
            case 2 -> r.people();
            default -> r.groups();
        };
    }

    private IntPredicate numberFilter(JTextField field, String comparison) {
        String value = field.getText().strip();
        if (value.isEmpty()) {
            field.setToolTipText(null);
            return count -> true;
        }
        try {
            int target = Integer.parseInt(value);
            if (target < 0) throw new NumberFormatException();
            field.setToolTipText(null);
            return switch (comparison) {
                case ">" -> count -> count > target;
                case "<" -> count -> count < target;
                default -> count -> count == target;
            };
        } catch (NumberFormatException e) {
            field.setToolTipText("Enter a whole number of zero or more.");
            return count -> false;
        }
    }
}
