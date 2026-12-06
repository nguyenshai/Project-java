package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.net.RpcClient;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.AdminService;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.dao.Times;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.Session;
import chatapp.server.network.TcpServer;
import chatapp.server.service.AdminServiceImpl;
import chatapp.server.service.PasswordHasher;
import chatapp.server.service.SignInGuard;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F01 register, F03 profile and F05 password on the real database. Tests create their own users (unique names). */
class UserAccountTest extends DbTestBase {

    private static final String PASSWORD = "chatapp123";
    private static final AtomicInteger NEXT = new AtomicInteger();

    private final EventHub hub = new EventHub();
    private final AccountDao accounts = new AccountDao();

    // ------------------------------------------------------------------ helpers

    private static String unique() {
        return "t" + System.nanoTime() % 1_000_000_000L + "x" + NEXT.incrementAndGet();
    }

    private Session session(String address) throws IOException {
        return new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub, address);
    }

    private UserServiceImpl service(Session s, SignInGuard guard) {
        return new UserServiceImpl(s, db, accounts, hub, guard, 0);
    }

    private UserServiceImpl service() throws IOException {
        return service(session("local"), new SignInGuard());
    }

    /** Valid values for every register field, with the given ones replaced. */
    private static Map<String, String> form(String... overrides) {
        String name = unique();
        Map<String, String> f = new LinkedHashMap<>();
        f.put("username", name);
        f.put("fullName", "Test Person");
        f.put("email", name + "@example.com");
        f.put("address", "1 Test Street");
        f.put("birthDate", "2000-05-06");
        f.put("gender", "Female");
        f.put("password", "secret123");
        f.put("confirm", "secret123");
        for (int i = 0; i < overrides.length; i += 2) {
            f.put(overrides[i], overrides[i + 1]);
        }
        return f;
    }

    private static Account register(UserService svc, Map<String, String> f) {
        return svc.register(f.get("username"), f.get("fullName"), f.get("email"), f.get("address"), f.get("birthDate"),
                f.get("gender"), f.get("password"), f.get("confirm"));
    }

    /** The field errors of a register that must fail. */
    private static Map<String, String> refused(UserService svc, Map<String, String> f) {
        ServiceException e = assertThrows(ServiceException.class, () -> register(svc, f));
        assertEquals(Code.RULE, e.code());
        return e.fieldErrors();
    }

    private static Map<String, String> only(String field, String message) {
        return Map.of(field, message);
    }

    private static int count(String sql, Object... args) {
        return db.read(c -> {
            try (var ps = c.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) {
                    ps.setObject(i + 1, args[i]);
                }
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    private static int users() {
        return count("SELECT count(*) FROM user_account");
    }

    private static String stored(String column, long id) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT " + column + " FROM user_account WHERE id = ?")) {
                ps.setLong(1, id);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getString(1);
                }
            }
        });
    }

    // ------------------------------------------------------------------ register

    @Test
    void registerCreatesAnActiveUserSignsInAndLogsOnce() throws IOException {
        Map<String, String> f = form();
        Session s = session("local");
        UserServiceImpl svc = service(s, new SignInGuard());
        Account a = register(svc, f);

        assertEquals(f.get("username"), a.username());
        assertEquals("Test Person", a.fullName());
        assertEquals(f.get("email"), a.email());
        assertEquals("1 Test Street", a.address());
        assertEquals(LocalDate.of(2000, 5, 6), a.birthDate());
        assertEquals("Female", a.gender());
        assertNotNull(a.createdAt());
        assertTrue(s.isSignedIn());
        assertEquals(Role.USER, s.role());
        assertEquals(a.id(), s.accountId());
        assertEquals(a, svc.me());

        String hash = stored("password_hash", a.id());
        assertTrue(hash.startsWith("pbkdf2$"));
        assertFalse(hash.contains("secret123"));
        assertEquals("ACTIVE", stored("status", a.id()));
        assertEquals("USER", stored("system_role", a.id()));
        assertEquals(1, count("SELECT count(*) FROM login_history WHERE user_id = ?", a.id()));
        assertEquals(1, count("SELECT count(*) FROM app_open_event WHERE user_id = ?", a.id()));

        // the new person can sign in again, on a new connection
        UserServiceImpl again = service(session("local"), new SignInGuard());
        assertEquals(a.id(), again.signIn(f.get("username"), "secret123").id());
        assertEquals(2, count("SELECT count(*) FROM login_history WHERE user_id = ?", a.id()));
        assertEquals(2, count("SELECT count(*) FROM app_open_event WHERE user_id = ?", a.id()));
    }

    @Test
    void aSecondRegisterOnTheSameConnectionSwitchesAccountButDoesNotReopenTheApp() throws IOException {
        Session s = session("local");
        UserServiceImpl svc = service(s, new SignInGuard());
        Account first = register(svc, form());
        Account second = register(svc, form());
        assertEquals(second.id(), s.accountId());
        assertEquals(1, count("SELECT count(*) FROM login_history WHERE user_id = ?", second.id()));
        assertEquals(0, count("SELECT count(*) FROM app_open_event WHERE user_id = ?", second.id()));
        assertEquals(1, count("SELECT count(*) FROM app_open_event WHERE user_id = ?", first.id()));
    }

    @Test
    void everyWrongFieldIsReportedAtOnceAndNothingIsInserted() throws IOException {
        UserServiceImpl svc = service();
        int before = users();
        Map<String, String> errors = refused(svc, form("username", "a!", "fullName", "   ", "email", "nope",
                "address", "x".repeat(300), "birthDate", "not-a-date", "gender", "Robot", "password", "short"));
        assertEquals(Set.of("username", "fullName", "email", "address", "birthDate", "gender", "password"), errors.keySet());
        assertEquals("Use 3\u201330 letters, digits, dots or underscores.", errors.get("username"));
        assertEquals("Enter your full name.", errors.get("fullName"));
        assertEquals("Enter a valid email address.", errors.get("email"));
        assertEquals("Use at most 255 characters.", errors.get("address"));
        assertEquals("Enter a valid past date (YYYY-MM-DD).", errors.get("birthDate"));
        assertEquals("Choose a gender.", errors.get("gender"));
        assertEquals("Use at least 8 characters.", errors.get("password"));
        assertEquals(before, users());
    }

    @Test
    void eachRuleOnItsOwn() throws IOException {
        UserServiceImpl svc = service();
        int before = users();
        String usernameMsg = "Use 3\u201330 letters, digits, dots or underscores.";
        assertEquals(only("username", "Enter a username."), refused(svc, form("username", "  ")));
        assertEquals(only("username", usernameMsg), refused(svc, form("username", "ab")));
        assertEquals(only("username", usernameMsg), refused(svc, form("username", "has space")));
        assertEquals(only("username", usernameMsg), refused(svc, form("username", "a".repeat(31))));
        assertEquals(only("username", usernameMsg), refused(svc, form("username", "Nguy\u1EC5n")));
        assertEquals(only("username", "This username is already taken."), refused(svc, form("username", "MAYACHEN")));
        assertEquals(only("email", "This email is already in use."), refused(svc, form("email", "MAYA.CHEN@EXAMPLE.COM")));
        assertEquals(only("email", "Enter your email."), refused(svc, form("email", "")));
        assertEquals(only("email", "Enter a valid email address."), refused(svc, form("email", "a@b")));
        assertEquals(only("email", "Enter a valid email address."), refused(svc, form("email", "a b@c.com")));
        assertEquals(only("email", "Use at most 254 characters."), refused(svc, form("email", "a".repeat(250) + "@b.co")));
        assertEquals(only("gender", "Choose a gender."), refused(svc, form("gender", "Robot")));
        assertEquals(only("gender", "Choose a gender."), refused(svc, form("gender", null)));
        assertEquals(only("fullName", "Use at most 100 characters."), refused(svc, form("fullName", "n".repeat(101))));
        assertEquals(only("address", "Use at most 255 characters."), refused(svc, form("address", "a".repeat(256))));
        String badDate = "Enter a valid past date (YYYY-MM-DD).";
        assertEquals(only("birthDate", badDate), refused(svc, form("birthDate", LocalDate.now(Times.ZONE).plusDays(1).toString())));
        assertEquals(only("birthDate", badDate), refused(svc, form("birthDate", LocalDate.now(Times.ZONE).toString())));
        assertEquals(only("birthDate", badDate), refused(svc, form("birthDate", "1850-01-01")));
        assertEquals(only("birthDate", badDate), refused(svc, form("birthDate", "2001-02-30")));
        assertEquals(only("birthDate", badDate), refused(svc, form("birthDate", "06/05/2000")));
        assertEquals(only("password", "Use at least 8 characters."), refused(svc, form("password", "short", "confirm", "short")));
        assertEquals(only("password", "Use at most 128 characters."),
                refused(svc, form("password", "p".repeat(129), "confirm", "p".repeat(129))));
        assertEquals(only("confirm", "Passwords do not match."), refused(svc, form("confirm", "secret124")));
        assertEquals(only("confirm", "Passwords do not match."), refused(svc, form("confirm", null)));
        assertEquals(before, users(), "nothing was inserted by any of the failed tries");
    }

    @Test
    void theLimitsThemselvesAreAccepted() throws IOException {
        String longPassword = "p".repeat(128);
        Account a = register(service(), form("birthDate", "1900-01-01", "fullName", "\uD83D\uDE00".repeat(100),
                "address", "a".repeat(255), "password", longPassword, "confirm", longPassword));
        assertEquals(LocalDate.of(1900, 1, 1), a.birthDate());
        assertEquals(100, a.fullName().codePointCount(0, a.fullName().length()));
        assertEquals(255, a.address().length());
        assertNotNull(service().signIn(a.username(), longPassword));
    }

    @Test
    void optionalFieldsMayBeEmpty() throws IOException {
        Account a = register(service(), form("address", "   ", "birthDate", ""));
        assertNull(a.address());
        assertNull(a.birthDate());
        Account b = register(service(), form("address", null, "birthDate", null));
        assertNull(b.address());
        assertNull(b.birthDate());
    }

    @Test
    void textIsStoredExactlyAsTypedAfterTrim() throws IOException {
        String name = "Nguy\u1EC5n Th\u1ECB H\u1EA3i \uD83D\uDE00 <b>x</b>";
        String address = "<html><b>\u0110\u01B0\u1EDDng 1</b></html> & co, \uD83C\uDFE0";
        UserServiceImpl svc = service();
        Account a = register(svc, form("fullName", "  " + name + "  ", "address", " " + address + " "));
        assertEquals(name, a.fullName());
        assertEquals(address, a.address());
        assertEquals(a, svc.me());
        assertEquals(name, stored("full_name", a.id()));

        Account updated = svc.updateProfile(name + "!", a.email(), address + "!", "1999-12-31", "Other");
        assertEquals(name + "!", updated.fullName());
        assertEquals(address + "!", updated.address());
    }

    // ------------------------------------------------------------------ update profile

    @Test
    void updateProfileChangesTheFieldsButNeverTheUsername() throws IOException {
        Map<String, String> f = form();
        UserServiceImpl svc = service();
        Account a = register(svc, f);
        String newEmail = unique() + "@example.org";
        Account u = svc.updateProfile("New Name", newEmail, "", "1990-01-02", "Male");
        assertEquals(a.id(), u.id());
        assertEquals(f.get("username"), u.username());
        assertEquals("New Name", u.fullName());
        assertEquals(newEmail, u.email());
        assertNull(u.address());
        assertEquals(LocalDate.of(1990, 1, 2), u.birthDate());
        assertEquals("Male", u.gender());
        assertEquals(a.createdAt(), u.createdAt());
        assertEquals(u, svc.me());
        assertEquals(u, service().signIn(f.get("username"), "secret123"), "the same account signs in");
    }

    @Test
    void keepingMyOwnEmailIsAllowedEvenInAnotherCase() throws IOException {
        Map<String, String> f = form();
        UserServiceImpl svc = service();
        Account a = register(svc, f);
        assertEquals(a.email(), svc.updateProfile("Same Email", a.email(), "", "", "Female").email());
        String shouted = a.email().toUpperCase();
        assertEquals(shouted, svc.updateProfile("Same Email", shouted, "", "", "Female").email());
    }

    @Test
    void anotherAccountsEmailIsRefusedInAnyCase() throws IOException {
        UserServiceImpl svc = service();
        Account a = register(svc, form());
        for (String taken : new String[]{"maya.chen@example.com", "MAYA.CHEN@EXAMPLE.COM", "Maya.Chen@Example.com"}) {
            ServiceException e = assertThrows(ServiceException.class,
                    () -> svc.updateProfile("Name", taken, "", "", "Female"));
            assertEquals(only("email", "This email is already in use."), e.fieldErrors());
        }
        assertEquals(a, svc.me());
    }

    @Test
    void wrongFieldsChangeNothingAndAreAllReported() throws IOException {
        UserServiceImpl svc = service();
        Account a = register(svc, form());
        ServiceException e = assertThrows(ServiceException.class,
                () -> svc.updateProfile("Fine Name", "bad", "x".repeat(300), "2999-01-01", "Robot"));
        assertEquals(Set.of("email", "address", "birthDate", "gender"), e.fieldErrors().keySet());
        e = assertThrows(ServiceException.class, () -> svc.updateProfile("  ", a.email(), "", "", "Female"));
        assertEquals(only("fullName", "Enter your full name."), e.fieldErrors());
        assertEquals(a, svc.me());
        assertEquals("Test Person", stored("full_name", a.id()));
    }

    @Test
    void updateProfileNeedsASignedInUser() throws IOException {
        UserServiceImpl svc = service();
        ServiceException e = assertThrows(ServiceException.class,
                () -> svc.updateProfile("Name", "a@b.co", "", "", "Male"));
        assertEquals(Code.NOT_SIGNED_IN, e.code());
        Account a = register(svc, form());
        svc.signOut();
        assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class,
                () -> svc.updateProfile("Name", a.email(), "", "", "Male")).code());
    }

    // ------------------------------------------------------------------ change password

    @Test
    void changePasswordRules() throws IOException {
        UserServiceImpl svc = service();
        register(svc, form());
        assertEquals(only("current", "Enter your current password."), fields(svc, "", "newpass123", "newpass123"));
        assertEquals(only("current", "Enter your current password."), fields(svc, null, "newpass123", "newpass123"));
        assertEquals(only("current", "Current password is incorrect."), fields(svc, "wrong-one", "newpass123", "newpass123"));
        assertEquals(only("password", "Use at least 8 characters."), fields(svc, "secret123", "short", "short"));
        assertEquals(only("password", "Use at most 128 characters."), fields(svc, "secret123", "p".repeat(129), "p".repeat(129)));
        assertEquals(only("confirm", "Passwords do not match."), fields(svc, "secret123", "newpass123", "newpass124"));
        assertEquals(only("password", "Choose a password you haven't used here."), fields(svc, "secret123", "secret123", "secret123"));
        assertEquals(Set.of("current", "password"), fields(svc, "wrong-one", "x", "x").keySet(), "all at once");
    }

    private static Map<String, String> fields(UserService svc, String current, String password, String confirm) {
        ServiceException e = assertThrows(ServiceException.class, () -> svc.changePassword(current, password, confirm));
        assertEquals(Code.RULE, e.code());
        return e.fieldErrors();
    }

    @Test
    void aNewPasswordSignsInAndTheOldOneNoLonger() throws IOException {
        Map<String, String> f = form();
        UserServiceImpl svc = service();
        Account a = register(svc, f);
        String before = stored("password_hash", a.id());
        svc.changePassword("secret123", "brand-new-pass", "brand-new-pass");

        String after = stored("password_hash", a.id());
        assertTrue(after.startsWith("pbkdf2$"));
        assertFalse(after.equals(before));
        assertFalse(after.contains("brand-new-pass"));
        assertTrue(PasswordHasher.matches("brand-new-pass", after));

        assertEquals(a.id(), service().signIn(f.get("username"), "brand-new-pass").id());
        ServiceException e = assertThrows(ServiceException.class, () -> service().signIn(f.get("username"), "secret123"));
        assertEquals("Incorrect username or password.", e.getMessage());
    }

    @Test
    void changePasswordNeedsASignedInUser() throws IOException {
        UserServiceImpl svc = service();
        assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class,
                () -> svc.changePassword("secret123", "newpass123", "newpass123")).code());
    }

    @Test
    void wrongCurrentPasswordsCountLikeWrongSignIns() throws IOException {
        SignInGuard guard = new SignInGuard();
        Session s = session("10.4.0.1");
        UserServiceImpl svc = service(s, guard);
        Account a = register(svc, form());
        for (int i = 0; i < SignInGuard.MAX_FAILURES; i++) {
            assertFalse(s.closeRequested());
            fields(svc, "wrong-" + i, "newpass123", "newpass123");
        }
        assertTrue(s.closeRequested());
        ServiceException e = assertThrows(ServiceException.class,
                () -> svc.changePassword("secret123", "newpass123", "newpass123"));
        assertEquals("Too many wrong tries from this computer. Wait 15 minutes and try again.", e.getMessage());
        assertTrue(PasswordHasher.matches("secret123", stored("password_hash", a.id())), "nothing was changed");
    }

    // ------------------------------------------------------------------ the unique index decides a race

    @Test
    void aUniqueViolationBecomesTheFieldErrorNotAServerError() throws Exception {
        Account existing = register(service(), form());
        String hash = PasswordHasher.hash("secret123");

        SQLException sameUsername = violation(new UserForm("Dup", existing.username().toUpperCase(),
                unique() + "@example.com", null, null, "Male", null), hash);
        assertEquals(only("username", "This username is already taken."), AccountRules.conflict(sameUsername).fieldErrors());

        SQLException sameEmail = violation(new UserForm("Dup", unique(), existing.email().toUpperCase(),
                null, null, "Male", null), hash);
        ServiceException mapped = AccountRules.conflict(sameEmail);
        assertEquals(only("email", "This email is already in use."), mapped.fieldErrors());
        assertEquals(Code.RULE, mapped.code());

        ServiceException other = AccountRules.conflict(new SQLException("boom", "42000"));
        assertEquals(Code.SERVER, other.code());
        assertTrue(other.fieldErrors().isEmpty());
    }

    /** The SQLException of a real duplicate insert; the transaction is rolled back, so nothing stays. */
    private SQLException violation(UserForm duplicate, String hash) {
        SQLException[] caught = new SQLException[1];
        assertThrows(ServiceException.class, () -> db.tx(c -> {
            try {
                accounts.insertUser(c, duplicate, hash);
            } catch (SQLException e) {
                caught[0] = e;
            }
            throw new ServiceException("rolled back");
        }));
        assertNotNull(caught[0], "the database must refuse the duplicate");
        assertEquals("23505", caught[0].getSQLState());
        return caught[0];
    }

    // ------------------------------------------------------------------ over the wire

    @Test
    void registerAndAnAdminLockOverTheRealSocket() throws Exception {
        SignInGuard guard = new SignInGuard();
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(UserService.class, Role.USER, s -> new UserServiceImpl(s, db, accounts, hub, guard, 0));
        registry.register(AdminService.class, Role.ADMIN, s -> new AdminServiceImpl(s, db, accounts, hub, guard));
        try (TcpServer server = new TcpServer(0, new Dispatcher(registry), hub)) {
            server.start();
            Map<String, String> f = form();
            List<ServerEvent.Type> events = Collections.synchronizedList(new ArrayList<>());
            RpcClient userClient = new RpcClient("localhost", server.boundPort());
            try (userClient; RpcClient adminClient = new RpcClient("localhost", server.boundPort())) {
                userClient.onEvent(e -> events.add(e.type()));
                UserService user = userClient.service(UserService.class);

                // field errors keep their keys over the wire
                ServiceException bad = assertThrows(ServiceException.class,
                        () -> register(user, form("username", "a!", "gender", "Robot", "confirm", "nope")));
                assertEquals(Set.of("username", "gender", "confirm"), bad.fieldErrors().keySet());
                ServiceException taken = assertThrows(ServiceException.class, () -> register(user, form("email", "maya.chen@example.com")));
                assertEquals(only("email", "This email is already in use."), taken.fieldErrors());

                Account a = register(user, f);
                assertEquals(a, user.me());
                assertEquals("Edited", user.updateProfile("Edited", a.email(), "", "", "Male").fullName());
                user.changePassword("secret123", "wire-pass-123", "wire-pass-123");

                // an administrator locks the account; the open connection is told and closed
                AdminService admin = adminClient.service(AdminService.class);
                admin.signIn("admin", PASSWORD);
                admin.lockUser(a.id());

                assertTrue(waitFor(() -> events.contains(ServerEvent.Type.ACCOUNT_LOCKED)), "ACCOUNT_LOCKED event " + events);
                assertTrue(waitFor(() -> !userClient.isConnected()), "the server closes the connection after the event");
                ServiceException next = assertThrows(ServiceException.class, user::me);
                assertEquals(Code.CONNECTION, next.code());
                assertTrue(events.indexOf(ServerEvent.Type.ACCOUNT_LOCKED) >= 0);

                // and the locked account cannot come back in
                try (RpcClient again = new RpcClient("localhost", server.boundPort())) {
                    ServiceException locked = assertThrows(ServiceException.class,
                            () -> again.service(UserService.class).signIn(f.get("username"), "wire-pass-123"));
                    assertEquals(Code.ACCOUNT_LOCKED, locked.code());
                }
            }
        }
    }

    private static boolean waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + 2_000_000_000L;
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }
}
