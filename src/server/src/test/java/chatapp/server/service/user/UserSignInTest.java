package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.net.RpcClient;
import chatapp.common.service.AdminService;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.Session;
import chatapp.server.network.TcpServer;
import chatapp.server.service.AdminServiceImpl;
import chatapp.server.service.SignInGuard;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F02 on the real database: sign in, sign out and me. Sample users all have the password chatapp123. */
class UserSignInTest extends DbTestBase {

    private static final String WRONG = "Incorrect username or password.";
    private static final String LOCKED = "This account is locked by an administrator. Contact support to restore access.";
    private static final String TOO_MANY = "Too many wrong tries from this computer. Wait 15 minutes and try again.";
    private static final String PASSWORD = "chatapp123";

    private final EventHub hub = new EventHub();
    private final AccountDao accounts = new AccountDao();

    // ------------------------------------------------------------------ helpers

    private Session session(String address) throws IOException {
        return new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub, address);
    }

    private UserServiceImpl service(Session s, SignInGuard guard) {
        return new UserServiceImpl(s, db, accounts, hub, guard, 0);
    }

    private UserServiceImpl service(Session s) {
        return service(s, new SignInGuard());
    }

    private static ServiceException refused(UserService service, String user, String password) {
        return assertThrows(ServiceException.class, () -> service.signIn(user, password));
    }

    private long idOf(String username) {
        return db.read(c -> accounts.findByUsername(c, username)).orElseThrow().id();
    }

    private static int count(String table, long userId) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT count(*) FROM " + table + " WHERE user_id = ?")) {
                ps.setLong(1, userId);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    private static int logins(long id) {
        return count("login_history", id);
    }

    private static int opens(long id) {
        return count("app_open_event", id);
    }

    // ------------------------------------------------------------------ sign in

    @Test
    void mayaSignsInAndTheSessionBecomesAUser() throws IOException {
        long maya = idOf("mayachen");
        int logins = logins(maya), opens = opens(maya);
        Session s = session("local");
        Account a = service(s).signIn("mayachen", PASSWORD);

        assertEquals(maya, a.id());
        assertEquals("mayachen", a.username());
        assertEquals("Maya Chen", a.fullName());
        assertEquals("maya.chen@example.com", a.email());
        assertEquals("Female", a.gender());
        assertEquals(LocalDate.of(2003, 6, 14), a.birthDate());
        assertNotNull(a.address());
        assertNotNull(a.createdAt());
        assertTrue(s.isSignedIn());
        assertEquals(Role.USER, s.role());
        assertEquals(maya, s.accountId());
        assertTrue(hub.isOnline(maya));
        assertEquals(logins + 1, logins(maya));
        assertEquals(opens + 1, opens(maya));
    }

    @Test
    void signingInAgainOnTheSameConnectionLogsInButDoesNotReopenTheApp() throws IOException {
        long noah = idOf("noahp");
        int logins = logins(noah), opens = opens(noah);
        UserServiceImpl svc = service(session("local"));
        svc.signIn("noahp", PASSWORD);
        svc.signOut();
        svc.signIn("noahp", PASSWORD);
        assertEquals(logins + 2, logins(noah));
        assertEquals(opens + 1, opens(noah));

        service(session("local")).signIn("noahp", PASSWORD); // a new connection opens the app again
        assertEquals(logins + 3, logins(noah));
        assertEquals(opens + 2, opens(noah));
    }

    @Test
    void wrongPasswordAndUnknownUserGetTheSameAnswerAndWriteNothing() throws IOException {
        long maya = idOf("mayachen");
        int logins = logins(maya), opens = opens(maya);
        Session s = session("local");
        UserServiceImpl svc = service(s);
        ServiceException wrong = refused(svc, "mayachen", "not-the-password");
        ServiceException unknown = refused(svc, "nobody_here", PASSWORD);
        assertEquals(Code.RULE, wrong.code());
        assertEquals(WRONG, wrong.getMessage());
        assertEquals(wrong.getMessage(), unknown.getMessage());
        assertEquals(wrong.code(), unknown.code());
        assertTrue(wrong.fieldErrors().isEmpty());
        assertFalse(s.isSignedIn());
        assertEquals(logins, logins(maya));
        assertEquals(opens, opens(maya));
    }

    @Test
    void blankFieldsAreFieldErrorsAndAreNotWrongTries() throws IOException {
        SignInGuard guard = new SignInGuard();
        Session s = session("10.2.0.1");
        UserServiceImpl svc = service(s, guard);
        for (int i = 0; i < 2 * SignInGuard.MAX_FAILURES; i++) {
            ServiceException e = refused(svc, "  ", "");
            assertEquals(Code.RULE, e.code());
            assertEquals(Map.of("username", "Enter your username.", "password", "Enter your password."), e.fieldErrors());
        }
        assertEquals(Map.of("password", "Enter your password."), refused(svc, "mayachen", null).fieldErrors());
        assertEquals(Map.of("username", "Enter your username."), refused(svc, null, PASSWORD).fieldErrors());
        assertFalse(guard.blocked("10.2.0.1"));
        assertFalse(s.closeRequested());
    }

    @Test
    void lockedAdminAndDeletedAccountsAreHandledWithoutGivingAnythingAway() throws IOException {
        long linh = idOf("linhng");
        int logins = logins(linh), opens = opens(linh);
        SignInGuard guard = new SignInGuard();
        Session s = session("10.2.0.2");
        UserServiceImpl svc = service(s, guard);

        // locked: only the right password says so, and that is not a wrong try
        for (int i = 0; i < 2 * SignInGuard.MAX_FAILURES; i++) {
            ServiceException locked = refused(svc, "linhng", PASSWORD);
            assertEquals(Code.ACCOUNT_LOCKED, locked.code());
            assertEquals(LOCKED, locked.getMessage());
        }
        assertFalse(guard.blocked("10.2.0.2"));
        assertFalse(s.closeRequested());
        assertFalse(s.isSignedIn());
        assertEquals(logins, logins(linh));
        assertEquals(opens, opens(linh));

        // the admin account, a deleted account, and a wrong password on a locked account: the generic answer
        SignInGuard other = new SignInGuard();
        UserServiceImpl svc2 = service(session("10.2.0.3"), other);
        for (String[] attempt : new String[][]{{"admin", PASSWORD}, {"tomwu", PASSWORD}, {"linhng", "wrong-password"}}) {
            ServiceException e = refused(svc2, attempt[0], attempt[1]);
            assertEquals(Code.RULE, e.code(), attempt[0]);
            assertEquals(WRONG, e.getMessage(), attempt[0]);
        }
        assertFalse(other.blocked("10.2.0.3"), "three wrong tries are below the limit");
    }

    @Test
    void usernameIsTrimmedAndCaseInsensitive() throws IOException {
        Session s = session("local");
        Account a = service(s).signIn("  MayaChen ", PASSWORD);
        assertEquals("mayachen", a.username());
        assertTrue(s.isSignedIn());
    }

    @Test
    void veryLongInputGetsTheGenericAnswer() throws IOException {
        String huge = "x".repeat(10_000);
        Session s = session("local");
        ServiceException e = refused(service(s), huge, huge);
        assertEquals(Code.RULE, e.code());
        assertEquals(WRONG, e.getMessage());
        assertEquals(WRONG, refused(service(session("local")), "mayachen", huge).getMessage());
        assertFalse(s.isSignedIn());
    }

    // ------------------------------------------------------------------ the guard

    @Test
    void fiveWrongTriesBlockTheSixthEvenWithTheRightPassword() throws IOException {
        SignInGuard guard = new SignInGuard();
        Session s = session("10.3.0.1");
        UserServiceImpl svc = service(s, guard);
        for (int i = 0; i < SignInGuard.MAX_FAILURES; i++) {
            assertFalse(s.closeRequested());
            refused(svc, "mayachen", "wrong");
        }
        assertTrue(s.closeRequested());
        ServiceException e = refused(svc, "mayachen", PASSWORD);
        assertEquals(TOO_MANY, e.getMessage());
        assertFalse(s.isSignedIn());

        // a new connection from the same address is still refused, another address is fine
        Session again = session("10.3.0.1");
        assertEquals(TOO_MANY, refused(service(again, guard), "mayachen", PASSWORD).getMessage());
        assertTrue(again.closeRequested());
        Session other = session("10.3.0.2");
        service(other, guard).signIn("mayachen", PASSWORD);
        assertTrue(other.isSignedIn());
    }

    @Test
    void aRightPasswordBeforeTheLimitResetsTheCount() throws IOException {
        Session s = session("10.3.0.3");
        UserServiceImpl svc = service(s);
        for (int i = 0; i < SignInGuard.MAX_FAILURES - 1; i++) {
            refused(svc, "mayachen", "wrong");
        }
        svc.signIn("mayachen", PASSWORD);
        svc.signOut();
        for (int i = 0; i < SignInGuard.MAX_FAILURES - 1; i++) {
            refused(svc, "mayachen", "wrong");
        }
        assertFalse(s.closeRequested());
        assertEquals("mayachen", svc.signIn("mayachen", PASSWORD).username());
    }

    @Test
    void theGuardIsSharedWithTheAdminSignIn() throws IOException {
        SignInGuard guard = new SignInGuard();
        UserServiceImpl svc = service(session("10.3.0.4"), guard);
        for (int i = 0; i < SignInGuard.MAX_FAILURES; i++) {
            refused(svc, "mayachen", "wrong");
        }
        Session admin = session("10.3.0.4");
        assertThrows(ServiceException.class, () -> new AdminServiceImpl(admin, db, accounts, hub, guard).signIn("admin", PASSWORD));
        assertFalse(admin.isSignedIn());
    }

    // ------------------------------------------------------------------ sign out and me

    @Test
    void meReturnsTheProfileOnlyWhileSignedIn() throws IOException {
        Session s = session("local");
        UserServiceImpl svc = service(s);
        ServiceException before = assertThrows(ServiceException.class, svc::me);
        assertEquals(Code.NOT_SIGNED_IN, before.code());
        assertEquals("Please sign in first.", before.getMessage());

        Account signedIn = svc.signIn("mayachen", PASSWORD);
        assertEquals(signedIn, svc.me());

        svc.signOut();
        assertFalse(s.isSignedIn());
        assertFalse(hub.isOnline(signedIn.id()));
        assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, svc::me).code());
    }

    @Test
    void todayIsTodayInTheReportingZone() throws IOException {
        assertEquals(LocalDate.now(chatapp.server.dao.Times.ZONE), service(session("local")).today());
    }

    @Test
    void friendsAndChatRequireSignIn() throws IOException {
        UserServiceImpl svc = service(session("local"));
        assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, () -> svc.friends("")).code());
        assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, () -> svc.chats("")).code());
        assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, () -> svc.chat(1)).code());
    }

    // ------------------------------------------------------------------ registry and the real socket

    @Test
    void theRegistryAcceptsUserService() {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(UserService.class, Role.USER, s -> new UserServiceImpl(s, db, accounts, hub, new SignInGuard()));
    }

    @Test
    void endToEndOverTheRealSocket() throws Exception {
        SignInGuard guard = new SignInGuard();
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(UserService.class, Role.USER, s -> new UserServiceImpl(s, db, accounts, hub, guard, 0));
        registry.register(AdminService.class, Role.ADMIN, s -> new AdminServiceImpl(s, db, accounts, hub, guard));
        try (TcpServer server = new TcpServer(0, new Dispatcher(registry), hub)) {
            server.start();
            try (RpcClient client = new RpcClient("localhost", server.boundPort())) {
                UserService user = client.service(UserService.class);
                assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, user::me).code());

                Account a = user.signIn("mayachen", PASSWORD);
                assertEquals("mayachen", a.username());
                assertEquals(LocalDate.of(2003, 6, 14), a.birthDate());
                assertNotNull(a.createdAt());
                assertEquals(a, user.me());

                ServiceException locked = assertThrows(ServiceException.class, () -> user.signIn("linhng", PASSWORD));
                assertEquals(Code.ACCOUNT_LOCKED, locked.code()); // the code survives the wire
                assertEquals(LOCKED, locked.getMessage());

                assertEquals(Map.of("username", "Enter your username."),
                        assertThrows(ServiceException.class, () -> user.signIn("", PASSWORD)).fieldErrors());
                assertTrue(user.friends("").stream().anyMatch(friend -> friend.username().equals("noahp")));
                assertEquals(Code.FORBIDDEN, assertThrows(ServiceException.class, () -> user.chat(Long.MAX_VALUE)).code());
                assertEquals(LocalDate.now(chatapp.server.dao.Times.ZONE), user.today());

                user.signOut();
                assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, user::me).code());
            }
            try (RpcClient client = new RpcClient("localhost", server.boundPort())) {
                UserService user = client.service(UserService.class);
                assertEquals(WRONG, assertThrows(ServiceException.class, () -> user.signIn("admin", PASSWORD)).getMessage());
                AdminService admin = client.service(AdminService.class);
                assertEquals("admin", admin.signIn("admin", PASSWORD).username());
                assertEquals(Code.FORBIDDEN, assertThrows(ServiceException.class, user::me).code());
                assertEquals(Code.FORBIDDEN, assertThrows(ServiceException.class, () -> user.friends("")).code());
            }
        }
    }
}
