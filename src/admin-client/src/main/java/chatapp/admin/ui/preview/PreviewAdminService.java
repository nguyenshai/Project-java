package chatapp.admin.ui.preview;

import chatapp.admin.ui.preview.PreviewData.User;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.ActivityRow;
import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.dto.admin.FriendCountRow;
import chatapp.common.dto.admin.FriendOfFriendRow;
import chatapp.common.dto.admin.Overview;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.GroupDetail;
import chatapp.common.dto.admin.GroupEventRow;
import chatapp.common.dto.admin.GroupMemberRow;
import chatapp.common.dto.admin.GroupRow;
import chatapp.common.dto.admin.Person;
import chatapp.common.enums.GroupEventKind;
import chatapp.common.dto.admin.LoginEvent;
import chatapp.common.dto.admin.LockEvent;
import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.ReportDetail;
import chatapp.common.dto.admin.ReportRow;
import chatapp.common.dto.admin.SignInRow;
import chatapp.common.dto.admin.UserDetail;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.service.AdminService;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * An {@link AdminService} on the in-memory {@link PreviewData}: lets the screens and their tests run without a
 * server. It follows the real rules only roughly (the server is the authority); screens must not depend on more.
 * The preview keys people by username, so each gets a stable numeric id here.
 */
public final class PreviewAdminService implements AdminService {

    private final PreviewData data;
    private final Map<String, Long> ids = new HashMap<>();
    private final Map<Long, String> names = new HashMap<>();
    private final Map<Long, String> passwords = new HashMap<>();
    private long next = 1;

    public PreviewAdminService(PreviewData data) {
        this.data = data;
        data.users.forEach(u -> idOf(u.id()));
    }

    /** The last password set through {@link #setPassword}, so tests can see that it was really saved. */
    public String lastPassword(long id) {
        return passwords.get(id);
    }

    private long idOf(String key) {
        return ids.computeIfAbsent(key, k -> {
            long id = next++;
            names.put(id, k);
            return id;
        });
    }

    private User find(long id) {
        User u = data.user(names.get(id));
        if (u == null) throw new ServiceException("This user does not exist any more.");
        return u;
    }

    private static AccountStatus status(User u) {
        return u.locked() ? AccountStatus.LOCKED : AccountStatus.ACTIVE;
    }

    private UserDetail detail(User u) {
        String birth = u.birth();
        return new UserDetail(idOf(u.id()), u.name(), u.username(), u.email(), u.address().isBlank() ? null : u.address(),
            birth.isBlank() ? null : LocalDate.parse(birth), u.gender(), status(u), u.created());
    }

    @Override public AdminProfile signIn(String username, String password) {
        return new AdminProfile(0, "admin", PreviewData.ADMIN_NAME);
    }

    @Override public void signOut() { }

    @Override public List<UserRow> listUsers(String query, AccountStatus status) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT).replaceFirst("^@", "");
        return data.users.stream()
            .filter(u -> u.name().toLowerCase(Locale.ROOT).contains(q) || u.username().toLowerCase(Locale.ROOT).contains(q))
            .filter(u -> status == null || status(u) == status)
            .sorted(Comparator.comparing(User::created).reversed())
            .map(u -> new UserRow(idOf(u.id()), u.name(), u.username(), u.email(), status(u), u.created())).toList();
    }

    @Override public UserDetail getUser(long id) { return detail(find(id)); }

    @Override public UserDetail addUser(UserForm form) {
        check(form, true, null);
        User u = new User(form.username(), form.fullName(), form.username(), form.email(),
            form.address() == null ? "" : form.address(), form.birthDate() == null ? "" : form.birthDate().toString(),
            form.gender(), PreviewData.NOW, false);
        data.save(u);
        return detail(u);
    }

    @Override public UserDetail updateUser(long id, UserForm form) {
        User old = find(id);
        check(form, false, old);
        User u = new User(old.id(), form.fullName(), form.username(), form.email(),
            form.address() == null ? "" : form.address(), form.birthDate() == null ? "" : form.birthDate().toString(),
            form.gender(), old.created(), old.locked());
        data.save(u);
        return detail(u);
    }

    private void check(UserForm f, boolean adding, User self) {
        Map<String, String> errors = new java.util.LinkedHashMap<>();
        if (f.fullName() == null || f.fullName().isBlank()) errors.put("fullName", "Enter a full name.");
        if (f.username() == null || !f.username().matches("[A-Za-z0-9._]{3,30}")) errors.put("username", "Enter a valid username.");
        if (f.email() == null || !f.email().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) errors.put("email", "Enter a valid email address.");
        if (f.gender() == null || !List.of("Male", "Female", "Other").contains(f.gender())) errors.put("gender", "Choose Male, Female or Other.");
        if (adding && (f.password() == null || f.password().length() < 8)) errors.put("password", "The password needs at least 8 characters.");
        for (User other : data.users) {
            if (other == self) continue;
            if (f.username() != null && other.username().equalsIgnoreCase(f.username())) errors.putIfAbsent("username", "This username is already in use.");
            if (f.email() != null && other.email().equalsIgnoreCase(f.email())) errors.putIfAbsent("email", "This email is already in use.");
        }
        if (!errors.isEmpty()) throw new ServiceException(errors);
    }

    @Override public void deleteUser(long id) {
        User u = find(id);
        data.users.removeIf(item -> item.id().equals(u.id()));
    }

    @Override public UserDetail lockUser(long id) {
        User u = find(id);
        if (u.locked()) throw new ServiceException("This account is already locked.");
        data.lock(u.id(), true);
        return detail(find(id));
    }

    @Override public UserDetail unlockUser(long id) {
        User u = find(id);
        if (!u.locked()) throw new ServiceException("This account is not locked.");
        data.lock(u.id(), false);
        return detail(find(id));
    }

    @Override public void setPassword(long id, String newPassword) {
        find(id);
        if (newPassword == null || newPassword.length() < 8) {
            throw new ServiceException("password", "The password needs at least 8 characters.");
        }
        passwords.put(id, newPassword);
    }

    @Override public List<LoginEvent> loginHistory(long id, LocalDate from, LocalDate toExclusive) {
        User u = find(id);
        return data.signIns.stream().filter(s -> s.userId().equals(u.id()) && !s.at().toLocalDate().isBefore(from)
                && s.at().toLocalDate().isBefore(toExclusive))
            .sorted(Comparator.comparing(PreviewData.SignIn::at).reversed()).map(s -> new LoginEvent(s.at())).toList();
    }

    @Override public List<SignInRow> signIns(String query, LocalDate from, LocalDate toExclusive) {
        String q = text(query);
        return data.signIns.stream()
            .filter(s -> !s.at().toLocalDate().isBefore(from) && s.at().toLocalDate().isBefore(toExclusive))
            .filter(s -> q.isEmpty() || (data.user(s.userId()) != null && matches(data.user(s.userId()), q)))
            .sorted(Comparator.comparing(PreviewData.SignIn::at).reversed())
            .map(s -> {
                User u = data.user(s.userId());
                return new SignInRow(idOf(s.userId()), u == null ? null : u.username(), u == null ? null : u.name(),
                    u == null, s.at());
            }).toList();
    }

    @Override public List<NewAccountRow> newAccounts(String query, LocalDate from, LocalDate toExclusive) {
        String q = text(query);
        return data.users.stream()
            .filter(u -> !u.created().toLocalDate().isBefore(from) && u.created().toLocalDate().isBefore(toExclusive))
            .filter(u -> q.isEmpty() || matches(u, q))
            .sorted(Comparator.comparing(User::created).reversed())
            .map(u -> new NewAccountRow(idOf(u.id()), u.username(), u.name(), u.email(), false, u.created())).toList();
    }

    private static String text(String query) {
        return query == null ? "" : query.strip().toLowerCase(Locale.ROOT).replaceFirst("^@", "");
    }

    private static boolean matches(User u, String q) {
        return u.name().toLowerCase(Locale.ROOT).contains(q) || u.username().toLowerCase(Locale.ROOT).contains(q)
            || u.email().toLowerCase(Locale.ROOT).contains(q);
    }

    // ---- Chat Groups: the preview events only hold their sentence, so the people are found again by name ----

    private Person person(String key) {
        User u = data.user(key);
        return u == null ? new Person(idOf(key), null, null, true) : new Person(idOf(key), u.username(), u.name(), false);
    }

    /** The user whose full name the text starts with at the given position (the longest such name). */
    private Person personAt(String text, int from) {
        return data.users.stream().filter(u -> text.startsWith(u.name(), from))
            .max(Comparator.comparingInt(u -> u.name().length())).map(u -> person(u.id())).orElse(null);
    }

    private GroupEventRow row(PreviewData.Event e) {
        String d = e.detail();
        Person first = personAt(d, 0);
        return switch (e.type()) {
            case "Message" -> new GroupEventRow(e.at(), GroupEventKind.MESSAGE, first, null, null, null,
                first != null && d.startsWith(": ", first.fullName().length()) ? d.substring(first.fullName().length() + 2) : null);
            case "Member joined" -> new GroupEventRow(e.at(), GroupEventKind.MEMBER_ADDED, first, first, null, null, null);
            case "Member left" -> new GroupEventRow(e.at(), GroupEventKind.MEMBER_LEFT, first, first, null, null, null);
            case "Member removed" -> new GroupEventRow(e.at(), GroupEventKind.MEMBER_REMOVED, first,
                personAt(d, d.indexOf(" removed ") + " removed ".length()), null, null, null);
            case "Group renamed" -> {
                String[] names = d.substring(d.indexOf(" renamed ") + " renamed ".length(), d.length() - 1).split(" to ", 2);
                yield new GroupEventRow(e.at(), GroupEventKind.RENAMED, first, null, names[0], names[1], null);
            }
            default -> new GroupEventRow(e.at(), GroupEventKind.ROLE_CHANGED, first, null, "MEMBER", "ADMIN", null);
        };
    }

    private PreviewData.Group findGroup(long id) {
        return data.groups.stream().filter(g -> g.id() == id).findFirst()
            .orElseThrow(() -> new ServiceException("This group does not exist any more."));
    }

    @Override public List<GroupRow> listGroups(String query) {
        String q = text(query);
        return data.groups.stream().filter(g -> g.name().toLowerCase(Locale.ROOT).contains(q))
            .sorted(Comparator.comparing(PreviewData.Group::created).reversed())
            .map(g -> new GroupRow(g.id(), g.name(), g.created(), (int) current(g).count(),
                (int) current(g).filter(m -> m.role().equals("Group admin")).count())).toList();
    }

    private java.util.stream.Stream<PreviewData.Member> current(PreviewData.Group g) {
        return g.members().stream().filter(m -> data.user(m.userId()) != null);
    }

    @Override public GroupDetail getGroup(long id) {
        PreviewData.Group g = findGroup(id);
        return new GroupDetail(g.id(), g.name(), g.created(), person(g.creatorId()), false);
    }

    @Override public List<GroupMemberRow> groupMembers(long id) {
        return current(findGroup(id)).map(m -> new GroupMemberRow(person(m.userId()),
            m.role().equals("Group admin") ? "ADMIN" : "MEMBER", m.joined())).toList();
    }

    @Override public List<GroupEventRow> groupActivity(long id, LocalDate from, LocalDate toExclusive) {
        findGroup(id);
        return data.events.stream().filter(e -> e.groupId() == id && !e.at().toLocalDate().isBefore(from)
                && e.at().toLocalDate().isBefore(toExclusive))
            .sorted(Comparator.comparing(PreviewData.Event::at).reversed()).map(this::row).toList();
    }

    // ---- Spam Reports ----

    private static boolean inPeriod(java.time.LocalDateTime at, LocalDate from, LocalDate toExclusive) {
        return !at.toLocalDate().isBefore(from) && at.toLocalDate().isBefore(toExclusive);
    }

    private PreviewData.Report findReport(long id) {
        return data.reports.stream().filter(r -> r.number() == id).findFirst()
            .orElseThrow(() -> new ServiceException("This report does not exist any more."));
    }

    private String reportedEmail(String key) {
        User u = data.user(key);
        return u == null ? null : u.email();
    }

    private AccountStatus reportedStatus(String key) {
        User u = data.user(key);
        return u == null ? null : status(u);
    }

    @Override public List<ReportRow> listReports(String query, LocalDate from, LocalDate toExclusive) {
        String q = text(query);
        return data.reports.stream().filter(r -> inPeriod(r.at(), from, toExclusive))
            .filter(r -> q.isEmpty() || (data.user(r.reported()) != null && matches(data.user(r.reported()), q)))
            .sorted(Comparator.comparing(PreviewData.Report::at).reversed())
            .map(r -> new ReportRow(r.number(), r.at(), person(r.reported()), reportedEmail(r.reported()), person(r.reporter()), r.reason(),
                reportedStatus(r.reported()), (int) data.locks.stream().filter(e -> e.userId().equals(r.reported())
                    && e.locked() && inPeriod(e.at(), from, toExclusive)).count())).toList();
    }

    @Override public List<ReportRow> reportsAbout(long userId, LocalDate from, LocalDate toExclusive) {
        return listReports(null, from, toExclusive).stream().filter(r -> r.reported().id() == userId).toList();
    }

    private ReportDetail detail(PreviewData.Report r) {
        return new ReportDetail(r.number(), r.at(), person(r.reported()), person(r.reporter()),
            reportedStatus(r.reported()), r.reason(), r.message(), false);
    }

    @Override public ReportDetail getReport(long id) { return detail(findReport(id)); }

    @Override public ReportDetail lockFromReport(long id) {
        PreviewData.Report r = findReport(id);
        User u = data.user(r.reported());
        if (u == null) throw new ServiceException("This user does not exist any more.");
        if (u.locked()) throw new ServiceException("This account is already locked.");
        data.lock(u.id(), true);
        return detail(r);
    }

    @Override public List<LockEvent> lockHistory(long userId, LocalDate from, LocalDate toExclusive) {
        String key = names.get(userId);
        Person admin = new Person(0, "admin", PreviewData.ADMIN_NAME, false);
        return data.locks.stream().filter(e -> e.userId().equals(key) && inPeriod(e.at(), from, toExclusive))
            .sorted(Comparator.comparing(PreviewData.LockAction::at).reversed())
            .map(e -> new LockEvent(e.at(), e.locked() ? "LOCK" : "UNLOCK", admin)).toList();
    }

    // ---- Analytics ----

    private static int[] perMonth(int year, java.util.stream.Stream<LocalDate> days) {
        int[] counts = new int[12];
        days.filter(d -> d.getYear() == year).forEach(d -> counts[d.getMonthValue() - 1]++);
        return counts;
    }

    private static int total(int[] values) {
        return java.util.Arrays.stream(values).sum();
    }

    @Override public Overview analyticsOverview(int year) {
        int[] registrations = perMonth(year, data.users.stream().map(u -> u.created().toLocalDate()));
        int[] signIns = perMonth(year, data.signIns.stream().map(s -> s.at().toLocalDate()));
        int[] messages = perMonth(year, data.messages.stream().map(m -> m.at().toLocalDate()));
        int[] active = new int[12];
        for (int month = 1; month <= 12; month++) {
            int m = month;
            active[m - 1] = (int) data.appOpens.stream().filter(o -> o.date().getYear() == year
                && o.date().getMonthValue() == m).map(PreviewData.AppOpen::userId).distinct().count();
        }
        int activeTotal = (int) data.appOpens.stream().filter(o -> o.date().getYear() == year)
            .map(PreviewData.AppOpen::userId).distinct().count();
        return new Overview(registrations, signIns, active, messages, total(registrations), total(signIns), activeTotal,
            total(messages));
    }

    @Override public List<FriendCountRow> friendCounts(String query) {
        String q = text(query);
        return data.users.stream().filter(u -> matches(u, q))
            .sorted(Comparator.comparing((User u) -> u.name().toLowerCase(Locale.ROOT)))
            .map(u -> {
                int direct = data.friendships(u.id()).size();
                return new FriendCountRow(person(u.id()), u.created().toLocalDate(), direct,
                    direct + data.mutualFriends(u.id()).size());
            }).toList();
    }

    @Override public List<FriendOfFriendRow> friendsOfFriends(long id) {
        User u = find(id);
        return data.mutualFriends(u.id()).entrySet().stream()
            .map(e -> new FriendOfFriendRow(person(e.getKey()), e.getValue().stream().map(data::name).sorted()
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new))))
            .sorted(Comparator.comparing((FriendOfFriendRow r) -> r.person().fullName().toLowerCase(Locale.ROOT))).toList();
    }

    @Override public List<ActivityRow> activity(String query, LocalDate from, LocalDate toExclusive) {
        String q = text(query);
        var range = new chatapp.admin.ui.shared.PeriodPicker.Range(from, toExclusive.minusDays(1));
        return data.users.stream().filter(u -> matches(u, q))
            .sorted(Comparator.comparing((User u) -> u.name().toLowerCase(Locale.ROOT)))
            .map(u -> Map.entry(u, data.activity(u.id(), range)))
            .filter(e -> e.getValue().signIns() + e.getValue().opens() + e.getValue().people() + e.getValue().groups() > 0)
            .map(e -> new ActivityRow(person(e.getKey().id()), e.getKey().created().toLocalDate(), e.getValue().signIns(),
                e.getValue().opens(), e.getValue().people(), e.getValue().groups())).toList();
    }

    @Override public List<FriendRow> friends(long id) {
        User u = find(id);
        List<FriendRow> rows = new ArrayList<>();
        for (PreviewData.Friend f : data.friendships(u.id())) {
            User p = data.user(f.other(u.id()));
            rows.add(new FriendRow(idOf(p.id()), p.name(), p.username(), p.email(), status(p), f.since()));
        }
        rows.sort(Comparator.comparing(r -> r.fullName().toLowerCase(Locale.ROOT)));
        return rows;
    }

    @Override public List<UserGroupRow> groupsOf(long id) {
        User u = find(id);
        List<UserGroupRow> rows = new ArrayList<>();
        for (PreviewData.Group g : data.groups) {
            g.members().stream().filter(m -> m.userId().equals(u.id())).findFirst().ifPresent(m ->
                rows.add(new UserGroupRow(g.id(), g.name(), m.role().equals("Group admin") ? "ADMIN" : "MEMBER",
                    (int) g.members().stream().filter(x -> data.user(x.userId()) != null).count(), g.created(), m.joined())));
        }
        rows.sort(Comparator.comparing(r -> r.name().toLowerCase(Locale.ROOT)));
        return rows;
    }
}
