package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.SignInRow;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.dao.HistoryDao;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.Session;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Account History (F14, F17) on the sample data. Extra rows are placed in 2030 so the sample figures stay exact. */
class AdminHistoryTest extends DbTestBase {

    private static final LocalDate Y2026 = LocalDate.of(2026, 1, 1);
    private static final LocalDate Y2027 = LocalDate.of(2027, 1, 1);
    private static final AtomicInteger COUNTER = new AtomicInteger();
    private final EventHub hub = new EventHub();
    private final AdminServiceImpl admin;

    AdminHistoryTest() throws IOException {
        Session s = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
        s.signIn(1, Role.ADMIN);
        admin = new AdminServiceImpl(s, db, new AccountDao(), hub, 0);
    }

    /** Adds a user created at the given time (reporting zone) and returns its id. */
    private long user(String tag, String createdAt, String status) {
        String n = tag + COUNTER.incrementAndGet();
        return db.tx(c -> {
            try (var ps = c.prepareStatement("INSERT INTO user_account (username, password_hash, full_name, gender, email, "
                    + "created_at, status, deleted_at) VALUES (?, 'pbkdf2$x', ?, 'Other', ?, ?::timestamptz, ?, "
                    + "CASE WHEN ? = 'DELETED' THEN ?::timestamptz ELSE NULL END) RETURNING id")) {
                ps.setString(1, "h_" + n);
                ps.setString(2, "History " + n);
                ps.setString(3, n + "@example.com");
                ps.setString(4, createdAt + "+07");
                ps.setString(5, status);
                ps.setString(6, status);
                ps.setString(7, createdAt + "+07");
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private void signedIn(long userId, String at) {
        db.tx(c -> {
            try (var ps = c.prepareStatement("INSERT INTO login_history (user_id, logged_in_at) VALUES (?, ?::timestamptz)")) {
                ps.setLong(1, userId);
                ps.setString(2, at + "+07");
                ps.executeUpdate();
            }
            return null;
        });
    }

    // ---------------------------------------------------------------- sign-ins

    @Test
    void theSampleYearHasEverySignInNewestFirstAndNoneByAnAdministrator() {
        List<SignInRow> rows = admin.signIns(null, Y2026, Y2027);
        assertEquals(722, rows.size());
        assertEquals(LocalDateTime.of(2026, 11, 19, 11, 53, 54), rows.get(0).at());
        assertEquals(LocalDateTime.of(2026, 10, 1, 8, 12, 10), rows.get(rows.size() - 1).at());
        for (int i = 1; i < rows.size(); i++) {
            assertFalse(rows.get(i).at().isAfter(rows.get(i - 1).at()));
        }
        assertTrue(rows.stream().noneMatch(r -> "admin".equals(r.username())));
        // the sample has deleted users with sign-ins: they stay in the list, masked
        assertTrue(rows.stream().allMatch(r -> r.deleted() == (r.username() == null) && r.deleted() == (r.fullName() == null)));
        assertTrue(rows.stream().anyMatch(SignInRow::deleted));
        assertTrue(admin.signIns(null, LocalDate.of(2025, 1, 1), Y2026).isEmpty());
    }

    @Test
    void aMonthIsCutAtMidnightInTheReportingZone() {
        assertEquals(255, admin.signIns(null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1)).size());
        long u = user("edge", "2029-01-01 10:00:00", "ACTIVE");
        signedIn(u, "2030-05-31 23:59:59");
        signedIn(u, "2030-06-01 00:00:00");
        signedIn(u, "2030-06-30 23:59:59");
        signedIn(u, "2030-07-01 00:00:00");
        List<SignInRow> june = admin.signIns(null, LocalDate.of(2030, 6, 1), LocalDate.of(2030, 7, 1));
        assertEquals(List.of(LocalDateTime.of(2030, 6, 30, 23, 59, 59), LocalDateTime.of(2030, 6, 1, 0, 0, 0)),
                june.stream().map(SignInRow::at).toList());
    }

    @Test
    void searchMatchesNameOrUsernameIgnoringCaseAndAtSign() {
        assertEquals(59, admin.signIns("maya", Y2026, Y2027).size());
        assertEquals(59, admin.signIns("  @MAYACHEN ", Y2026, Y2027).size());
        assertEquals(59, admin.signIns("Maya Chen", Y2026, Y2027).size());
        assertTrue(admin.signIns("zz-nobody", Y2026, Y2027).isEmpty());
        assertTrue(admin.signIns("%", Y2026, Y2027).isEmpty(), "% is text, not a wildcard");
        assertEquals(722, admin.signIns("   ", Y2026, Y2027).size());
    }

    @Test
    void aDeletedUsersSignInsStayButAreMaskedAndNotSearchable() {
        long u = user("gone", "2028-01-01 09:00:00", "ACTIVE");
        signedIn(u, "2031-03-03 12:00:00");
        db.tx(c -> {
            try (var ps = c.prepareStatement("UPDATE user_account SET status = 'DELETED', deleted_at = created_at WHERE id = ?")) {
                ps.setLong(1, u);
                ps.executeUpdate();
            }
            return null;
        });
        List<SignInRow> rows = admin.signIns(null, LocalDate.of(2031, 1, 1), LocalDate.of(2032, 1, 1));
        assertEquals(1, rows.size());
        assertTrue(rows.get(0).deleted());
        assertNull(rows.get(0).username());
        assertNull(rows.get(0).fullName());
        assertEquals(u, rows.get(0).userId());
        assertTrue(admin.signIns("History", LocalDate.of(2031, 1, 1), LocalDate.of(2032, 1, 1)).isEmpty());
    }

    // ---------------------------------------------------------------- registrations

    @Test
    void registrationsOfTheSampleYear() {
        List<NewAccountRow> rows = admin.newAccounts(null, Y2026, Y2027);
        assertEquals(22, rows.size());
        assertEquals(LocalDateTime.of(2026, 11, 18, 8, 50, 0), rows.get(0).created());
        for (int i = 1; i < rows.size(); i++) {
            assertFalse(rows.get(i).created().isAfter(rows.get(i - 1).created()));
        }
        assertTrue(rows.stream().noneMatch(r -> "admin".equals(r.username())), "administrators do not register");
        assertEquals(2, admin.newAccounts(null, LocalDate.of(2025, 1, 1), Y2026).size());
        assertEquals(1, admin.newAccounts("mayachen", Y2026, Y2027).size());
        assertEquals(7, admin.newAccounts("an", Y2026, Y2027).size());
        assertEquals("maya.chen@example.com", admin.newAccounts("mayachen", Y2026, Y2027).get(0).email());
        // the email is searched too, for a name that is not in the username or the full name
        assertEquals(1, admin.newAccounts("maya.chen@example", Y2026, Y2027).size());
        assertEquals(1, admin.newAccounts("  MAYA.CHEN@EXAMPLE.COM ", Y2026, Y2027).size());
        assertEquals(21, admin.newAccounts("example.com", Y2026, Y2027).size()); // 22 less the deleted one
    }

    @Test
    void aDeletedRegistrationStaysCountedButMasked() {
        long u = user("reg", "2033-02-02 08:00:00", "DELETED");
        List<NewAccountRow> rows = admin.newAccounts(null, LocalDate.of(2033, 1, 1), LocalDate.of(2034, 1, 1));
        assertEquals(1, rows.size());
        assertTrue(rows.get(0).deleted());
        assertNull(rows.get(0).username());
        assertNull(rows.get(0).email());
        assertEquals(u, rows.get(0).userId());
        assertTrue(admin.newAccounts("History", LocalDate.of(2033, 1, 1), LocalDate.of(2034, 1, 1)).isEmpty());
        long live = user("reg", "2033-03-03 08:00:00", "LOCKED");
        assertEquals(2, admin.newAccounts(null, LocalDate.of(2033, 1, 1), LocalDate.of(2034, 1, 1)).size());
        assertEquals(live, admin.newAccounts("History", LocalDate.of(2033, 1, 1), LocalDate.of(2034, 1, 1)).get(0).userId());
    }

    // ---------------------------------------------------------------- limits

    @Test
    void aBadPeriodIsRefused() {
        assertThrows(ServiceException.class, () -> admin.signIns(null, null, Y2027));
        assertThrows(ServiceException.class, () -> admin.signIns(null, Y2026, null));
        assertThrows(ServiceException.class, () -> admin.signIns(null, Y2027, Y2026));
        assertThrows(ServiceException.class, () -> admin.signIns(null, Y2026, Y2026));
        assertThrows(ServiceException.class, () -> admin.newAccounts(null, Y2027, Y2026));
    }

    @Test
    void aListLongerThanTheCapIsRefusedWithAClearMessage() {
        AdminHistory small = new AdminHistory(db, new HistoryDao(), 5);
        ServiceException e = assertThrows(ServiceException.class, () -> small.signIns(null, Y2026, Y2027));
        assertEquals(AdminHistory.TOO_MANY, e.getMessage());
        assertEquals(AdminHistory.TOO_MANY, assertThrows(ServiceException.class,
                () -> small.newAccounts(null, Y2026, Y2027)).getMessage());
        // exactly at the cap is still allowed (22 registrations in the sample year, cap 22)
        assertEquals(22, new AdminHistory(db, new HistoryDao(), 22).newAccounts(null, Y2026, Y2027).size());
    }
}
