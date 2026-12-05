package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.net.Call;
import chatapp.common.net.RpcClient;
import chatapp.common.service.AdminService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.Session;
import chatapp.server.network.TcpServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminServiceTest extends DbTestBase {

    private final EventHub hub = new EventHub();
    private final AccountDao accounts = new AccountDao();

    @BeforeAll
    static void extraAdmins() {
        String hash = PasswordHasher.hash("chatapp123");
        db.tx(c -> {
            add(c, "lockedadmin", hash, "LOCKED", null);
            add(c, "goneadmin", hash, "DELETED", "now()");
            return null;
        });
    }

    private static void add(java.sql.Connection c, String name, String hash, String status, String deletedAt)
            throws SQLException {
        try (var ps = c.prepareStatement("INSERT INTO user_account (username, password_hash, full_name, gender, email,"
                + " system_role, status, deleted_at) VALUES (?, ?, 'Extra Admin', 'Other', ?, 'ADMIN', ?, "
                + (deletedAt == null ? "NULL" : deletedAt) + ")")) {
            ps.setString(1, name);
            ps.setString(2, hash);
            ps.setString(3, name + "@example.com");
            ps.setString(4, status);
            ps.executeUpdate();
        }
    }

    private Session session() throws IOException {
        return new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
    }

    private AdminServiceImpl service(Session s) {
        return new AdminServiceImpl(s, db, accounts, hub, 0);
    }

    private static ServiceException refused(AdminServiceImpl service, String user, String password) {
        return assertThrows(ServiceException.class, () -> service.signIn(user, password));
    }

    @Test
    void adminSignsInAndTheSessionBecomesAnAdmin() throws IOException {
        Session s = session();
        AdminProfile p = service(s).signIn("admin", "chatapp123");
        assertEquals("admin", p.username());
        assertEquals("Admin", p.fullName());
        assertTrue(s.isSignedIn());
        assertEquals(Role.ADMIN, s.role());
        assertEquals(p.id(), s.accountId());
        assertTrue(hub.isOnline(p.id()));
    }

    @Test
    void usernameIsTrimmedAndCaseInsensitive() throws IOException {
        assertEquals("admin", service(session()).signIn("  ADMIN ", "chatapp123").username());
    }

    @Test
    void everyKindOfWrongSignInGetsTheSameAnswer() throws IOException {
        for (String[] attempt : new String[][]{
                {"admin", "wrong"}, {"nobody_here", "chatapp123"}, {"mayachen", "chatapp123"}, // a normal user
                {"goneadmin", "chatapp123"}, {"", "chatapp123"}, {null, "x"}, {"admin", null}}) {
            ServiceException e = refused(service(session()), attempt[0], attempt[1]); // new connection each time
            assertEquals(Code.RULE, e.code());
            assertEquals(AdminServiceImpl.WRONG, e.getMessage());
        }
    }

    @Test
    void lockedAdminIsToldSoOnlyAfterTheRightPassword() throws IOException {
        Session s = session();
        AdminServiceImpl svc = service(s);
        assertEquals(Code.ACCOUNT_LOCKED, refused(svc, "lockedadmin", "chatapp123").code());
        assertEquals(AdminServiceImpl.WRONG, refused(svc, "lockedadmin", "nope").getMessage());
        assertFalse(s.isSignedIn());
    }

    @Test
    void failedAttemptsLeaveTheSessionSignedOut() throws IOException {
        Session s = session();
        refused(service(s), "admin", "wrong");
        assertFalse(s.isSignedIn());
    }

    @Test
    void fiveWrongTriesAskTheServerToHangUpAndLaterTriesAreRefused() throws IOException {
        Session s = session();
        AdminServiceImpl svc = service(s);
        for (int i = 0; i < AdminServiceImpl.MAX_FAILURES; i++) {
            assertFalse(s.closeRequested());
            refused(svc, "admin", "wrong");
        }
        assertTrue(s.closeRequested());
        assertEquals(AdminServiceImpl.TOO_MANY, refused(svc, "admin", "chatapp123").getMessage());
        assertFalse(s.isSignedIn());
    }

    @Test
    void aNewConnectionFromTheSameAddressIsStillRefused() throws IOException {
        SignInGuard guard = new SignInGuard();
        Session first = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub, "10.0.0.7");
        AdminServiceImpl svc = new AdminServiceImpl(first, db, accounts, hub, guard, 0);
        for (int i = 0; i < AdminServiceImpl.MAX_FAILURES; i++) {
            refused(svc, "admin", "wrong");
        }
        Session again = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub, "10.0.0.7");
        AdminServiceImpl retry = new AdminServiceImpl(again, db, accounts, hub, guard, 0);
        assertEquals(AdminServiceImpl.TOO_MANY, refused(retry, "admin", "chatapp123").getMessage());
        assertFalse(again.isSignedIn());
        Session other = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub, "10.0.0.8");
        new AdminServiceImpl(other, db, accounts, hub, guard, 0).signIn("admin", "chatapp123"); // another address is fine
        assertTrue(other.isSignedIn());
    }

    @Test
    void aSuccessfulSignInResetsTheCount() throws IOException {
        Session s = session();
        AdminServiceImpl svc = service(s);
        for (int i = 0; i < AdminServiceImpl.MAX_FAILURES - 1; i++) {
            refused(svc, "admin", "wrong");
        }
        svc.signIn("admin", "chatapp123");
        svc.signOut();
        for (int i = 0; i < AdminServiceImpl.MAX_FAILURES - 1; i++) {
            refused(svc, "admin", "wrong");
        }
        assertFalse(s.closeRequested());
    }

    @Test
    void signOutEndsTheSession() throws IOException {
        Session s = session();
        AdminServiceImpl svc = service(s);
        long id = svc.signIn("admin", "chatapp123").id();
        svc.signOut();
        assertFalse(s.isSignedIn());
        assertFalse(hub.isOnline(id));
    }

    @Test
    void aUserSessionCannotCallAdminMethods() throws IOException {
        Session s = session();
        s.signIn(2, Role.USER);
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(AdminService.class, Role.ADMIN, x -> service(x));
        var reply = new Dispatcher(registry).handle(s, new Call(1, "AdminService", "signOut", new Object[0]));
        assertEquals(Code.FORBIDDEN, reply.error().code());
    }

    @Test
    void endToEndOverTheRealSocket() throws Exception {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(AdminService.class, Role.ADMIN, s -> new AdminServiceImpl(s, db, accounts, hub, 0));
        try (TcpServer server = new TcpServer(0, new Dispatcher(registry), hub)) {
            server.start();
            try (RpcClient client = new RpcClient("localhost", server.boundPort())) {
                AdminService admin = client.service(AdminService.class);
                assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, admin::signOut).code());
                assertEquals(AdminServiceImpl.WRONG,
                        assertThrows(ServiceException.class, () -> admin.signIn("admin", "x")).getMessage());
                assertEquals("admin", admin.signIn("admin", "chatapp123").username());
                // the Users DTOs (dates, enums, field errors) must pass the wire filter both ways
                var users = admin.listUsers("maya", null);
                assertEquals("mayachen", users.get(0).username());
                var detail = admin.getUser(users.get(0).id());
                assertEquals(java.time.LocalDate.of(2003, 6, 14), detail.birthDate());
                assertEquals(chatapp.common.enums.AccountStatus.ACTIVE, detail.status());
                assertEquals(java.util.Set.of("fullName", "username", "email", "gender", "password"),
                        assertThrows(ServiceException.class, () -> admin.addUser(new chatapp.common.dto.admin.UserForm(
                                "", "x", "bad", null, null, "?", "short"))).fieldErrors().keySet());
                assertFalse(admin.loginHistory(detail.id(), java.time.LocalDate.of(2026, 10, 1),
                        java.time.LocalDate.of(2026, 12, 1)).isEmpty());
                var year = java.time.LocalDate.of(2026, 1, 1);
                assertEquals(722, admin.signIns(null, year, year.plusYears(1)).size());
                assertEquals(22, admin.newAccounts(null, year, year.plusYears(1)).size());
                assertThrows(ServiceException.class, () -> admin.signIns(null, year, year));
                assertFalse(admin.friends(detail.id()).isEmpty());
                assertFalse(admin.groupsOf(detail.id()).isEmpty());
                var group = admin.listGroups("project").get(0);
                assertEquals(6, group.members());
                assertEquals("Project Team", admin.getGroup(group.id()).name());
                assertEquals(6, admin.groupMembers(group.id()).size());
                assertEquals(49, admin.groupActivity(group.id(), year, year.plusYears(1)).size());
                var reports = admin.listReports(null, year, year.plusYears(1));
                assertEquals(8, reports.size());
                assertEquals(reports.get(0).id(), admin.getReport(reports.get(0).id()).id());
                long linh = reports.stream().filter(r -> r.id() == 1003).findFirst().orElseThrow().reported().id();
                assertEquals("LOCK", admin.lockHistory(linh, year, year.plusYears(1)).get(0).action());
                assertThrows(ServiceException.class, () -> admin.getReport(999_999));
                assertEquals(722, admin.analyticsOverview(2026).signInsTotal());
                assertEquals(12, admin.analyticsOverview(2026).registrations().length);
                var counts = admin.friendCounts("maya");
                assertEquals("mayachen", counts.get(0).person().username());
                assertTrue(counts.get(0).network() >= counts.get(0).direct());
                assertTrue(admin.friendsOfFriends(counts.get(0).person().id()).stream()
                        .allMatch(f -> !f.through().isEmpty()));
                assertFalse(admin.activity("maya", year, year.plusYears(1)).isEmpty());
                admin.signOut();
                assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, admin::signOut).code());
            }
            try (RpcClient client = new RpcClient("localhost", server.boundPort())) {
                AdminService admin = client.service(AdminService.class);
                for (int i = 0; i < AdminServiceImpl.MAX_FAILURES; i++) {
                    assertThrows(ServiceException.class, () -> admin.signIn("admin", "x"));
                }
                for (int i = 0; i < 100 && client.isConnected(); i++) {
                    Thread.sleep(20);
                }
                assertFalse(client.isConnected()); // hung up after the fifth wrong try
            }
        }
    }
}
