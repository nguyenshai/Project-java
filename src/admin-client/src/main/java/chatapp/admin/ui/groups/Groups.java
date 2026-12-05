package chatapp.admin.ui.groups;

import chatapp.admin.ui.shared.*;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.GroupDetail;
import chatapp.common.dto.admin.GroupEventRow;
import chatapp.common.dto.admin.GroupRow;
import chatapp.common.dto.admin.GroupMemberRow;
import chatapp.common.dto.admin.Person;
import chatapp.common.enums.GroupEventKind;
import chatapp.common.service.AdminService;
import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import static chatapp.admin.ui.accounts.Accounts.DATE;
import static chatapp.admin.ui.accounts.Accounts.TIME;

/**
 * Chat Groups (F15): the group list, a group's members and group admins, and its Activity and Monitoring pages.
 * Everything comes from the {@link AdminService}; the sentences, filters and counts are worked out here.
 */
public final class Groups extends Screen {
    static final String DELETED = "Deleted account";
    static final String[] KINDS = {"All events", "Message", "Member joined", "Member left", "Member removed",
        "Group renamed", "Role changed", "Group created", "Encryption on", "Encryption off"};

    private final AdminService service;
    private final PeriodPicker period;
    private final Background background;
    private int request; // answers to older requests are dropped

    public Groups(AdminService service, PeriodPicker period, Background background) {
        this.service = service;
        this.period = period;
        this.background = background;
        showList();
    }

    /** Runs a call in the background and hands the answer on only if nothing newer was started meanwhile. */
    private <T> void load(java.util.function.Supplier<T> call, Consumer<T> ok, Consumer<ServiceException> failed) {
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

    private void addBack(JPanel page, String label, Runnable action) {
        JButton back = Ui.button(label, action);
        back.setIcon(Ui.icon("back", 16));
        page.add(back, 0);
        page.add(Box.createVerticalStrut(8), 1);
    }

    // ---- the list ----

    private void showList() {
        JPanel page = page("Chat Groups");
        JTextField search = Ui.field("Search group name", 24);
        Ui.add(page, Ui.search(search));
        JTable table = Ui.table("Group name", "Created", "Members", "Group admins", "");
        table.getColumnModel().getColumn(4).setMaxWidth(40);
        Ui.temporalColumn(table, 1, DATE);
        Ui.add(page, Ui.scrollTable(table));
        JLabel total = Ui.muted("");
        Ui.add(page, total);
        List<GroupRow> visible = new ArrayList<>();
        Runnable update = () -> load(() -> service.listGroups(search.getText()), rows -> {
            visible.clear();
            visible.addAll(rows);
            Ui.rows(table, rows.stream().map(g -> new Object[]{g.name(), g.created(), g.members(), g.admins(), "›"}).toList());
            total.setForeground(Ui.MUTED);
            total.setText(rows.size() + " groups");
        }, error -> {
            visible.clear();
            Ui.rows(table, List.of());
            total.setForeground(Ui.RED);
            total.setText(error.getMessage());
        });
        Ui.onText(search, update);
        Ui.onRow(table, row -> open(visible.get(row).id(), "Members"));
        display(page);
        update.run();
    }

    private void open(long id, String tab) {
        load(() -> service.getGroup(id), detail -> group(detail, tab), error -> {
            JPanel page = page("Chat Groups");
            addBack(page, "Chat Groups", this::showList);
            Ui.add(page, problem(error.getMessage()));
            display(page);
        });
    }

    // ---- one group ----

    private void group(GroupDetail group, String tab) {
        JPanel page = page(group.name());
        addBack(page, "Chat Groups", this::showList);
        Ui.add(page, Ui.muted("Created " + DATE.format(group.created()) + "  ·  Created by " + name(group.creator())
            + (group.creator() == null || group.creator().deleted() ? "" : " (@" + group.creator().username() + ")")));
        Ui.add(page, Ui.tabs(tab, new String[]{"Members", "Group admins", "Activity", "Monitoring"}, t -> group(group, t)));
        switch (tab) {
            case "Activity" -> timeline(page, group);
            case "Monitoring" -> monitoring(page, group);
            default -> members(page, group, tab.equals("Group admins"));
        }
        display(page);
    }

    private void members(JPanel page, GroupDetail group, boolean adminsOnly) {
        JTable table = Ui.table("Full name", "Username", "Group role", "Joined");
        Ui.temporalColumn(table, 3, DATE);
        Ui.add(page, Ui.scrollTable(table));
        JLabel message = Ui.muted("");
        Ui.add(page, message);
        load(() -> service.groupMembers(group.id()), members -> Ui.rows(table, members.stream()
                .filter(m -> !adminsOnly || m.role().equals("ADMIN"))
                .map((GroupMemberRow m) -> new Object[]{name(m.person()), "@" + m.person().username(), roleName(m.role()),
                    m.joined()}).toList()),
            error -> {
                message.setForeground(Ui.RED);
                message.setText(error.getMessage());
            });
    }

    private void timeline(JPanel page, GroupDetail group) {
        JPanel bar = Ui.row();
        JTextField search = Ui.field("Search people or messages", 20);
        bar.add(Ui.search(search));
        var kinds = Ui.choice(KINDS);
        bar.add(kinds);
        JTable table = Ui.table("Timestamp", "Event type", "Details");
        table.setRowHeight(30);
        table.getColumnModel().getColumn(2).setPreferredWidth(520);
        Ui.temporalColumn(table, 0, TIME);
        JLabel message = Ui.muted("");
        List<GroupEventRow> events = new ArrayList<>();
        Runnable filter = () -> Ui.rows(table, events.stream()
            .filter(e -> (kinds.getSelectedIndex() == 0 || label(e.kind()).equals(kinds.getSelectedItem()))
                && Ui.matches(search.getText(), describe(e)))
            .map(e -> new Object[]{e.at(), label(e.kind()), describe(e)}).toList());
        Runnable fetch = () -> loadActivity(group, rows -> {
            events.clear();
            events.addAll(rows);
            message.setText("");
            filter.run();
        }, error -> {
            events.clear();
            filter.run();
            message.setForeground(Ui.RED);
            message.setText(error.getMessage());
        });
        bar.add(period.button(fetch));
        Ui.add(page, bar);
        Ui.add(page, Ui.muted("Activity timeline  ·  Read only"));
        Ui.add(page, message);
        Ui.add(page, Ui.scrollTable(table));
        Ui.onText(search, filter);
        kinds.addActionListener(e -> filter.run());
        fetch.run();
    }

    private void monitoring(JPanel page, GroupDetail group) {
        JPanel tools = Ui.row();
        var graph = Ui.choice(new String[]{"Activities", "Messages", "Members joined"});
        JPanel results = Ui.column();
        List<GroupEventRow> events = new ArrayList<>();
        Runnable draw = () -> {
            results.removeAll();
            var messages = events.stream().filter(e -> e.kind() == GroupEventKind.MESSAGE).toList();
            var joins = events.stream().filter(e -> e.kind() == GroupEventKind.MEMBER_ADDED).toList();
            Ui.add(results, Ui.metrics(new String[]{"Activities", "Messages", "Members joined"},
                new long[]{events.size(), messages.size(), joins.size()}));
            JPanel chart = Ui.column();
            Ui.add(chart, Ui.label("Monthly " + graph.getSelectedItem().toString().toLowerCase(Locale.ENGLISH), 17, true));
            var chosen = switch (graph.getSelectedIndex()) {
                case 1 -> messages;
                case 2 -> joins;
                default -> events;
            };
            Ui.add(chart, BarChart.forDates(period.year(), chosen.stream().map(e -> e.at().toLocalDate()).toList()));
            JPanel card = Ui.card(new BorderLayout());
            card.add(chart);
            Ui.add(results, card);
            results.revalidate();
            results.repaint();
        };
        Runnable fetch = () -> loadActivity(group, rows -> {
            events.clear();
            events.addAll(rows);
            draw.run();
        }, error -> {
            results.removeAll();
            Ui.add(results, problem(error.getMessage()));
            results.revalidate();
            results.repaint();
        });
        tools.add(period.button(fetch));
        tools.add(Ui.muted("Graph"));
        tools.add(graph);
        Ui.add(page, tools);
        Ui.add(page, results);
        graph.addActionListener(e -> draw.run());
        fetch.run();
    }

    private void loadActivity(GroupDetail group, Consumer<List<GroupEventRow>> ok, Consumer<ServiceException> failed) {
        var range = period.range();
        LocalDate end = range.to().plusDays(1); // the service takes an exclusive end
        load(() -> service.groupActivity(group.id(), range.from(), end), ok, failed);
    }

    // ---- wording ----

    static String name(Person person) {
        return person == null || person.deleted() || person.fullName() == null ? DELETED : person.fullName();
    }

    private static String roleName(String role) {
        return switch (role) {
            case "ADMIN" -> "Group admin";
            case "MEMBER" -> "Member";
            default -> role;
        };
    }

    static String label(GroupEventKind kind) {
        return switch (kind) {
            case MESSAGE -> "Message";
            case MEMBER_ADDED -> "Member joined";
            case MEMBER_LEFT -> "Member left";
            case MEMBER_REMOVED -> "Member removed";
            case RENAMED -> "Group renamed";
            case ROLE_CHANGED -> "Role changed";
            case CREATED -> "Group created";
            case ENCRYPTION_ON -> "Encryption on";
            case ENCRYPTION_OFF -> "Encryption off";
        };
    }

    /** The sentence shown in the Details column. A missing actor (an event the system wrote) reads as "Someone". */
    static String describe(GroupEventRow e) {
        String actor = e.actor() == null ? "Someone" : name(e.actor());
        String target = name(e.target());
        return switch (e.kind()) {
            case MESSAGE -> e.text() == null ? actor + " sent an encrypted message." : actor + ": " + e.text();
            case CREATED -> actor + " created the group.";
            case RENAMED -> actor + " renamed " + e.oldValue() + " to " + e.newValue() + ".";
            case MEMBER_ADDED -> e.actor() == null || e.target() == null || e.actor().id() == e.target().id()
                ? target + " joined the group." : actor + " added " + target + ".";
            case MEMBER_LEFT -> target + " left the group.";
            case MEMBER_REMOVED -> actor + " removed " + target + ".";
            case ROLE_CHANGED -> actor + " changed " + target + "'s role from " + roleName(String.valueOf(e.oldValue()))
                + " to " + roleName(String.valueOf(e.newValue())) + ".";
            case ENCRYPTION_ON -> actor + " turned encryption on.";
            case ENCRYPTION_OFF -> actor + " turned encryption off.";
        };
    }
}
