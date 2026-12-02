package chatapp.admin.ui.preview;

import chatapp.admin.ui.preview.PreviewData.User;
import chatapp.common.ServiceException;
import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.LoginEvent;
import chatapp.common.dto.admin.NewAccountRow;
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
            .map(u -> new NewAccountRow(idOf(u.id()), u.username(), u.name(), false, u.created())).toList();
    }

    private static String text(String query) {
        return query == null ? "" : query.strip().toLowerCase(Locale.ROOT).replaceFirst("^@", "");
    }

    private static boolean matches(User u, String q) {
        return u.name().toLowerCase(Locale.ROOT).contains(q) || u.username().toLowerCase(Locale.ROOT).contains(q);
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
