package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.LoginEvent;
import chatapp.common.dto.admin.UserDetail;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.net.Call;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.Wire;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.Session;
import chatapp.common.service.AdminService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Users (F13) on the real database. Tests create their own users (unique names) and never lock sample ones. */
class AdminUsersTest extends DbTestBase {

    private static final AtomicInteger COUNTER = new AtomicInteger();
    private final EventHub hub = new EventHub();
    private final AccountDao accounts = new AccountDao();
    private final AdminServiceImpl admin;

    AdminUsersTest() throws IOException {
        Session s = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
        s.signIn(1, Role.ADMIN); // the sample administrator
        admin = new AdminServiceImpl(s, db, accounts, hub, 0);
    }

    /** A form that passes every check, with a name no other test uses. */
    private static UserForm form(String tag) {
        String n = tag + COUNTER.incrementAndGet();
        return new UserForm("Test " + n, "t_" + n, n + "@example.com", "1 Test Street", LocalDate.of(2001, 2, 3),
                "Other", "password1");
    }

    private UserDetail created(String tag) {
        return admin.addUser(form(tag));
    }

    private static Map<String, String> errorsOf(Runnable call) {
        return assertThrows(ServiceException.class, call::run).fieldErrors();
    }

    /** A signed-in session for a user, so a kick can be observed. */
    private final class Online {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final AtomicBoolean closed = new AtomicBoolean();
        final Session session;

        Online(long userId) throws IOException {
            session = new Session(new ObjectOutputStream(bytes), () -> closed.set(true), hub);
            session.signIn(userId, Role.USER);
        }

        /** The types of the events this connection received. */
        List<ServerEvent.Type> events() throws Exception {
            var types = new java.util.ArrayList<ServerEvent.Type>();
            try (ObjectInputStream in = Wire.input(new ByteArrayInputStream(bytes.toByteArray()))) {
                while (true) {
                    types.add(((ServerEvent) in.readObject()).type());
                }
            } catch (java.io.EOFException end) {
                return types;
            }
        }
    }

    private long idOf(String username) {
        return admin.listUsers(username, null).stream().filter(u -> u.username().equals(username))
                .findFirst().orElseThrow().id();
    }

    // ---------------------------------------------------------------- list

    @Test
    void listFiltersByTextAndStatusAndNeverShowsAdministrators() {
        List<UserRow> all = admin.listUsers(null, null);
        assertTrue(all.stream().noneMatch(u -> u.username().equals("admin")));
        Set<String> names = all.stream().map(UserRow::username).collect(Collectors.toSet());
        assertTrue(names.containsAll(Set.of("mayachen", "linhng", "owentran", "ryanh")));
        assertTrue(admin.listUsers("MAYA", null).stream().anyMatch(u -> u.username().equals("mayachen")));
        assertTrue(admin.listUsers("@mayachen", null).stream().anyMatch(u -> u.username().equals("mayachen")));
        assertTrue(admin.listUsers("  Maya Chen ", null).stream().anyMatch(u -> u.username().equals("mayachen")));
        assertTrue(admin.listUsers("%", null).isEmpty(), "% is text, not a wildcard");
        assertTrue(admin.listUsers("_", null).stream().allMatch(u -> u.username().contains("_")
                || u.fullName().contains("_")));
        List<UserRow> locked = admin.listUsers(null, AccountStatus.LOCKED);
        assertTrue(locked.stream().map(UserRow::username).collect(Collectors.toSet())
                .containsAll(Set.of("linhng", "owentran", "ryanh")));
        assertTrue(locked.stream().allMatch(u -> u.status() == AccountStatus.LOCKED));
        assertTrue(admin.listUsers(null, AccountStatus.ACTIVE).stream().allMatch(u -> u.status() == AccountStatus.ACTIVE));
    }

    @Test
    void listIsNewestFirst() {
        List<UserRow> all = admin.listUsers(null, null);
        for (int i = 1; i < all.size(); i++) {
            assertFalse(all.get(i).created().isAfter(all.get(i - 1).created()));
        }
    }

    // ---------------------------------------------------------------- add and edit

    @Test
    void addCreatesAnActiveUserWithAHashedPassword() {
        UserDetail u = created("add");
        assertEquals(AccountStatus.ACTIVE, u.status());
        assertEquals(LocalDate.of(2001, 2, 3), u.birthDate());
        assertEquals("Other", u.gender());
        assertEquals(u, admin.getUser(u.id()));
        var stored = db.read(c -> accounts.findById(c, u.id())).orElseThrow();
        assertEquals(Role.USER, stored.role());
        assertTrue(PasswordHasher.matches("password1", stored.passwordHash()));
        assertTrue(stored.passwordHash().startsWith("pbkdf2$"));
        assertTrue(admin.listUsers(u.username(), AccountStatus.ACTIVE).stream().anyMatch(r -> r.id() == u.id()));
    }

    @Test
    void optionalFieldsMayBeEmpty() {
        UserForm f = form("opt");
        UserDetail u = admin.addUser(new UserForm(f.fullName(), f.username(), f.email(), "  ", null, "Male", "password1"));
        assertNull(u.address());
        assertNull(u.birthDate());
    }

    @Test
    void everyBadFieldIsReportedByName() {
        UserForm bad = new UserForm("  ", "a b", "not-an-email", "x".repeat(300), LocalDate.now().plusDays(1),
                "Not specified", "short");
        Map<String, String> errors = errorsOf(() -> admin.addUser(bad));
        assertEquals(Set.of("fullName", "username", "email", "address", "birthDate", "gender", "password"), errors.keySet());
        assertTrue(errors.get("password").contains("8"));
        assertEquals(Set.of("birthDate"), errorsOf(() -> admin.addUser(new UserForm("N", "t_old" + COUNTER.incrementAndGet(),
                "old@example.com", null, LocalDate.of(1899, 12, 31), "Male", "password1"))).keySet());
        assertThrows(ServiceException.class, () -> admin.addUser(null));
    }

    @Test
    void duplicateUsernameAndEmailAreRefusedIgnoringCase() {
        UserDetail first = created("dup");
        UserForm other = form("dup2");
        assertEquals(Set.of("username"), errorsOf(() -> admin.addUser(new UserForm(other.fullName(),
                "  " + first.username().toUpperCase() + " ", other.email(), null, null, "Male", "password1"))).keySet());
        assertEquals(Set.of("email"), errorsOf(() -> admin.addUser(new UserForm(other.fullName(), other.username(),
                first.email().toUpperCase(), null, null, "Male", "password1"))).keySet());
        assertEquals(Set.of("username", "email"), errorsOf(() -> admin.addUser(new UserForm(other.fullName(),
                "mayachen", "maya.chen@example.com", null, null, "Male", "password1"))).keySet());
        assertTrue(admin.listUsers(other.username(), null).isEmpty(), "nothing was inserted");
    }

    @Test
    void editChangesFieldsAndMayKeepItsOwnUsernameAndEmail() {
        UserDetail u = created("edit");
        UserForm f = new UserForm("New Name", u.username(), u.email(), null, null, "Female", null);
        UserDetail changed = admin.updateUser(u.id(), f);
        assertEquals("New Name", changed.fullName());
        assertEquals("Female", changed.gender());
        assertNull(changed.address());
        assertEquals(u.status(), changed.status());
        assertEquals(u.created(), changed.created());
        String newName = "t_renamed" + COUNTER.incrementAndGet();
        assertEquals(newName, admin.updateUser(u.id(), new UserForm("New Name", newName, u.email(), null, null,
                "Female", null)).username());
    }

    @Test
    void editRefusesAnotherUsersUsernameAndLeavesThePasswordAlone() {
        UserDetail a = created("ea");
        UserDetail b = created("eb");
        assertEquals(Set.of("username"), errorsOf(() -> admin.updateUser(b.id(), new UserForm(b.fullName(),
                a.username(), b.email(), null, null, "Male", "ignored-password"))).keySet());
        admin.updateUser(b.id(), new UserForm("Same", b.username(), b.email(), null, null, "Male", "ignored-password"));
        var stored = db.read(c -> accounts.findById(c, b.id())).orElseThrow();
        assertTrue(PasswordHasher.matches("password1", stored.passwordHash()));
        assertFalse(PasswordHasher.matches("ignored-password", stored.passwordHash()));
    }

    // ---------------------------------------------------------------- delete, lock, password

    @Test
    void softDeleteHidesTheUserFreesTheUsernameAndClosesTheirConnections() throws Exception {
        UserDetail u = created("del");
        Online online = new Online(u.id());
        admin.deleteUser(u.id());
        assertEquals(Code.RULE, assertThrows(ServiceException.class, () -> admin.getUser(u.id())).code());
        assertTrue(admin.listUsers(u.username(), null).isEmpty());
        var row = db.read(c -> {
            try (var ps = c.prepareStatement("SELECT status, deleted_at FROM user_account WHERE id = ?")) {
                ps.setLong(1, u.id());
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getString(1) + "/" + (rs.getTimestamp(2) != null);
                }
            }
        });
        assertEquals("DELETED/true", row);
        assertTrue(online.closed.get());
        assertFalse(hub.isOnline(u.id()));
        assertEquals(List.of(ServerEvent.Type.ACCOUNT_DELETED), online.events());
        // the username can be used again, and deleting twice is refused
        UserForm again = new UserForm("Back", u.username(), u.email(), null, null, "Male", "password1");
        assertEquals(u.username(), admin.addUser(again).username());
        assertThrows(ServiceException.class, () -> admin.deleteUser(u.id()));
    }

    @Test
    void lockLogsKicksAndUnlockLogsAgain() throws Exception {
        UserDetail u = created("lock");
        Online online = new Online(u.id());
        assertEquals(AccountStatus.LOCKED, admin.lockUser(u.id()).status());
        assertTrue(online.closed.get());
        assertEquals(List.of(ServerEvent.Type.ACCOUNT_LOCKED), online.events());
        assertEquals(List.of("LOCK/1"), lockLog(u.id()));
        assertTrue(admin.listUsers(u.username(), AccountStatus.LOCKED).stream().anyMatch(r -> r.id() == u.id()));
        assertThrows(ServiceException.class, () -> admin.lockUser(u.id())); // already locked
        assertEquals(List.of("LOCK/1"), lockLog(u.id())); // refusal wrote nothing
        assertEquals(AccountStatus.ACTIVE, admin.unlockUser(u.id()).status());
        assertEquals(List.of("LOCK/1", "UNLOCK/1"), lockLog(u.id()));
        assertThrows(ServiceException.class, () -> admin.unlockUser(u.id())); // not locked any more
    }

    private List<String> lockLog(long userId) {
        return db.read(c -> {
            try (var ps = c.prepareStatement(
                    "SELECT action, admin_id FROM account_lock_log WHERE user_id = ? ORDER BY id")) {
                ps.setLong(1, userId);
                var out = new java.util.ArrayList<String>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getString(1) + "/" + rs.getLong(2));
                    }
                }
                return out;
            }
        });
    }

    @Test
    void administratorsAndUnknownIdsCannotBeManaged() {
        for (long id : new long[]{1, 999_999}) {
            assertEquals(Code.RULE, assertThrows(ServiceException.class, () -> admin.getUser(id)).code());
            assertThrows(ServiceException.class, () -> admin.lockUser(id));
            assertThrows(ServiceException.class, () -> admin.deleteUser(id));
            assertThrows(ServiceException.class, () -> admin.setPassword(id, "password1"));
            assertThrows(ServiceException.class, () -> admin.friends(id));
            assertThrows(ServiceException.class, () -> admin.groupsOf(id));
            assertThrows(ServiceException.class, () -> admin.loginHistory(id, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1)));
        }
        assertEquals(AccountStatus.ACTIVE, db.read(c -> accounts.findById(c, 1)).map(a -> AccountStatus.ACTIVE).orElseThrow());
    }

    @Test
    void setPasswordChangesTheHashKeepsTheUserConnectedAndChecksLength() throws Exception {
        UserDetail u = created("pw");
        Online online = new Online(u.id());
        String before = db.read(c -> accounts.findById(c, u.id())).orElseThrow().passwordHash();
        assertEquals(Set.of("password"), errorsOf(() -> admin.setPassword(u.id(), "1234567")).keySet());
        assertEquals(Set.of("password"), errorsOf(() -> admin.setPassword(u.id(), null)).keySet());
        admin.setPassword(u.id(), "12345678");
        String after = db.read(c -> accounts.findById(c, u.id())).orElseThrow().passwordHash();
        assertNotEquals(before, after);
        assertTrue(PasswordHasher.matches("12345678", after));
        assertFalse(PasswordHasher.matches("password1", after));
        assertFalse(online.closed.get());
    }

    // ---------------------------------------------------------------- history, friends, groups

    @Test
    void loginHistoryIsInTheReportingZoneNewestFirstAndWithinThePeriod() {
        long maya = idOf("mayachen");
        List<LoginEvent> all = admin.loginHistory(maya, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 1));
        assertEquals(59, all.size());
        assertEquals(LocalDateTime.of(2026, 10, 1, 9, 15, 18), all.get(all.size() - 1).at()); // the earliest
        assertEquals(LocalDateTime.of(2026, 11, 18, 9, 19, 32), all.get(0).at());              // the latest
        List<LoginEvent> november = admin.loginHistory(maya, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1));
        assertEquals(21, november.size());
        for (int i = 0; i < november.size(); i++) {
            assertEquals(11, november.get(i).at().getMonthValue());
            if (i > 0) {
                assertFalse(november.get(i).at().isAfter(november.get(i - 1).at()));
            }
        }
        assertTrue(admin.loginHistory(maya, LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 1)).isEmpty());
        assertThrows(ServiceException.class, () -> admin.loginHistory(maya, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 1)));
        assertThrows(ServiceException.class, () -> admin.loginHistory(maya, null, LocalDate.of(2026, 5, 1)));
    }

    @Test
    void friendsAreListedByNameWithTheirStatus() {
        long maya = idOf("mayachen");
        List<FriendRow> friends = admin.friends(maya);
        assertEquals(7, friends.size());
        for (int i = 1; i < friends.size(); i++) {
            assertTrue(friends.get(i - 1).fullName().compareToIgnoreCase(friends.get(i).fullName()) <= 0);
        }
        assertTrue(friends.stream().noneMatch(f -> f.id() == maya));
        assertTrue(friends.stream().allMatch(f -> f.since() != null && f.status() != null));
        // friendship is stored once per pair: each friend sees maya back
        for (FriendRow f : friends) {
            assertTrue(admin.friends(f.id()).stream().anyMatch(x -> x.id() == maya), f.username());
        }
    }

    @Test
    void aDeletedFriendDisappearsFromTheList() {
        long maya = idOf("mayachen");
        FriendRow friend = admin.friends(maya).get(0);
        int before = admin.friends(maya).size();
        // use a throwaway friendship so the sample friend is not deleted
        UserDetail u = created("fr");
        db.tx(c -> {
            try (var ps = c.prepareStatement("INSERT INTO friendship (user_id1, user_id2) VALUES (?, ?)")) {
                ps.setLong(1, Math.min(maya, u.id()));
                ps.setLong(2, Math.max(maya, u.id()));
                ps.executeUpdate();
            }
            return null;
        });
        assertEquals(before + 1, admin.friends(maya).size());
        admin.deleteUser(u.id());
        assertEquals(before, admin.friends(maya).size());
        assertTrue(admin.friends(maya).stream().anyMatch(f -> f.id() == friend.id()));
    }

    @Test
    void groupsShowRoleAndCurrentMemberCount() {
        long maya = idOf("mayachen");
        List<UserGroupRow> groups = admin.groupsOf(maya);
        assertEquals(4, groups.size());
        assertTrue(groups.stream().allMatch(g -> g.members() >= 1 && Set.of("ADMIN", "MEMBER").contains(g.role())
                && g.created() != null && g.joined() != null));
        for (int i = 1; i < groups.size(); i++) {
            assertTrue(groups.get(i - 1).name().compareToIgnoreCase(groups.get(i).name()) <= 0);
        }
    }

    // ---------------------------------------------------------------- access

    @Test
    void aUserSessionIsRefusedEveryUsersMethod() throws IOException {
        Session user = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
        user.signIn(2, Role.USER);
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(AdminService.class, Role.ADMIN, s -> admin);
        Dispatcher dispatcher = new Dispatcher(registry);
        Object[][] calls = {
                {"listUsers", new Object[]{null, null}}, {"getUser", new Object[]{1L}},
                {"lockUser", new Object[]{3L}}, {"deleteUser", new Object[]{3L}},
                {"setPassword", new Object[]{3L, "password1"}}, {"friends", new Object[]{2L}}};
        for (Object[] c : calls) {
            var reply = dispatcher.handle(user, new Call(1, "AdminService", (String) c[0], (Object[]) c[1]));
            assertEquals(Code.FORBIDDEN, reply.error().code(), (String) c[0]);
        }
    }
}
