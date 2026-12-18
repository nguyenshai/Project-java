package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.ReportRow;
import chatapp.common.enums.AccountStatus;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.Session;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Spam Reports (F16) on the sample data (8 reports, 1001 to 1008, in 2026). One extra report lives in 2031: its
 * reported account is deleted.
 */
class AdminReportsTest extends DbTestBase {

    private static final LocalDate Y2026 = LocalDate.of(2026, 1, 1);
    private static final LocalDate Y2027 = LocalDate.of(2027, 1, 1);
    private static final LocalDate Y2031 = LocalDate.of(2031, 1, 1);
    private static final LocalDate Y2032 = LocalDate.of(2032, 1, 1);
    private static long extraReport;
    private static long goneUser;

    private final AdminServiceImpl admin;

    AdminReportsTest() throws IOException {
        EventHub hub = new EventHub();
        Session s = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
        s.signIn(1, Role.ADMIN);
        admin = new AdminServiceImpl(s, db, new AccountDao(), hub, 0);
    }

    @BeforeAll
    static void extraReport() {
        db.tx(c -> {
            long reporter = one(c, user("zzreporter", "ACTIVE"));
            goneUser = one(c, user("zzgone2", "DELETED"));
            long group = one(c, "INSERT INTO conversation (type, group_name, creator_id, created_at) VALUES "
                    + "('GROUP', 'Zz Reports', " + reporter + ", '2031-01-02 07:00+07') RETURNING id");
            exec(c, "INSERT INTO conversation_member (conversation_id, user_id, member_role, joined_at) VALUES ("
                    + group + ", " + reporter + ", 'ADMIN', '2031-01-02 07:00+07'), (" + group + ", " + goneUser
                    + ", 'MEMBER', '2031-01-02 07:00+07')");
            long message = one(c, "INSERT INTO message (conversation_id, sender_id, content, sent_at) VALUES ("
                    + group + ", " + goneUser + ", 'buy now', '2031-01-03 08:00+07') RETURNING id");
            extraReport = one(c, "INSERT INTO spam_report (reporter_id, reported_user_id, message_id, reason, created_at) "
                    + "VALUES (" + reporter + ", " + goneUser + ", " + message + ", 'Other', '2031-01-04 09:00+07') RETURNING id");
            return null;
        });
    }

    private static String user(String name, String status) {
        return "INSERT INTO user_account (username, password_hash, full_name, gender, email, status, deleted_at) "
                + "VALUES ('" + name + "', 'pbkdf2$x', 'Name " + name + "', 'Other', '" + name + "@example.com', '" + status
                + "', " + (status.equals("DELETED") ? "now()" : "NULL") + ") RETURNING id";
    }

    private static long one(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement(); var rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void exec(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    private long count(String sql) {
        return db.read(c -> one(c, sql));
    }

    private List<ReportRow> sample() {
        return admin.listReports(null, Y2026, Y2027);
    }

    @Test
    void theSampleYearHasEightReportsNewestFirst() {
        var rows = sample();
        assertEquals(8, rows.size());
        assertEquals(1007, rows.get(0).id());
        assertEquals(LocalDateTime.parse("2026-11-11T20:30:00"), rows.get(0).at());
        assertEquals(1001, rows.get(7).id());
        for (int i = 1; i < rows.size(); i++) {
            assertFalse(rows.get(i).at().isAfter(rows.get(i - 1).at()));
        }
        assertTrue(admin.listReports(null, Y2027, LocalDate.of(2028, 1, 1)).isEmpty());
    }

    @Test
    void rowsCarryPeopleReasonStatusAndLocksInThePeriod() {
        ReportRow row = sample().stream().filter(r -> r.id() == 1003).findFirst().orElseThrow();
        assertEquals("linhng", row.reported().username());
        assertEquals("isabelc", row.reporter().username());
        assertEquals("Unwanted promotions or ads", row.reason());
        assertEquals(AccountStatus.LOCKED, row.reportedStatus());
        assertEquals(1, row.locks());
        assertEquals(0, admin.listReports("linh", Y2026, LocalDate.of(2026, 10, 1)).size());
        // ethanp was locked once and unlocked again: two reports, one lock, active now
        var ethan = sample().stream().filter(r -> "ethanp".equals(r.reported().username())).toList();
        assertEquals(2, ethan.size());
        assertEquals(AccountStatus.ACTIVE, ethan.get(0).reportedStatus());
        assertEquals(1, ethan.get(0).locks());
    }

    @Test
    void searchMatchesTheReportedUsernameFullNameOrEmailOnly() {
        assertEquals(List.of(1003L), admin.listReports("linh", Y2026, Y2027).stream().map(ReportRow::id).toList());
        assertEquals(List.of(1003L), admin.listReports("@LINHNG", Y2026, Y2027).stream().map(ReportRow::id).toList());
        assertEquals(2, admin.listReports("ethan park", Y2026, Y2027).size());
        assertTrue(admin.listReports("isabelc", Y2026, Y2027).isEmpty()); // a reporter's name does not match
        assertTrue(admin.listReports("isabel.cruz", Y2026, Y2027).isEmpty()); // nor a reporter's email
        assertEquals(List.of(1003L), admin.listReports("LINH.NGUYEN@example", Y2026, Y2027).stream().map(ReportRow::id).toList());
        assertEquals("linh.nguyen@example.com", admin.listReports("linh", Y2026, Y2027).get(0).reportedEmail());
    }

    @Test
    void reportsAboutListsOneAccountsReportsIncludingADeletedOne() {
        long ethan = sample().stream().filter(r -> "ethanp".equals(r.reported().username())).findFirst().orElseThrow()
                .reported().id();
        var rows = admin.reportsAbout(ethan, Y2026, Y2027);
        assertEquals(sample().stream().filter(r -> r.reported().id() == ethan).map(ReportRow::id).toList(),
                rows.stream().map(ReportRow::id).toList());
        assertEquals(List.of(extraReport), admin.reportsAbout(goneUser, Y2031, Y2032).stream().map(ReportRow::id).toList());
        assertTrue(admin.reportsAbout(ethan, Y2027, LocalDate.of(2028, 1, 1)).isEmpty());
        assertThrows(ServiceException.class, () -> admin.reportsAbout(ethan, Y2027, Y2026));
    }

    @Test
    void theMessageIsPlainTextOrTheReportersCopyForAnEncryptedOne() {
        for (ReportRow row : sample()) {
            var detail = admin.getReport(row.id());
            boolean isEncrypted = count("SELECT count(*) FROM spam_report r JOIN message m ON m.id = r.message_id "
                    + "WHERE r.id = " + row.id() + " AND m.key_version IS NOT NULL") == 1;
            assertEquals(isEncrypted, detail.encrypted());
            String expected = db.read(c -> {
                try (var st = c.createStatement(); var rs = st.executeQuery("SELECT CASE WHEN m.key_version IS NULL "
                        + "THEN m.content ELSE r.reported_content END FROM spam_report r JOIN message m ON m.id = r.message_id "
                        + "WHERE r.id = " + row.id())) {
                    rs.next();
                    return rs.getString(1);
                }
            });
            assertEquals(expected, detail.message());
        }
    }

    @Test
    void anUnknownReportIsRefused() {
        assertEquals(AdminReports.NO_REPORT, assertThrows(ServiceException.class, () -> admin.getReport(999_999)).getMessage());
        assertEquals(AdminReports.NO_REPORT,
                assertThrows(ServiceException.class, () -> admin.lockFromReport(999_999)).getMessage());
    }

    @Test
    void aBadPeriodIsRefused() {
        assertThrows(ServiceException.class, () -> admin.listReports(null, Y2026, Y2026));
        assertThrows(ServiceException.class, () -> admin.listReports(null, null, Y2027));
        assertThrows(ServiceException.class, () -> admin.lockHistory(8, Y2027, Y2026));
    }

    @Test
    void aListOverTheCapIsRefused() throws IOException {
        EventHub hub = new EventHub();
        Session s = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
        s.signIn(1, Role.ADMIN);
        var users = new AdminUsers(s, db, new AccountDao(), hub);
        var small = new AdminReports(db, new chatapp.server.dao.ReportDao(), users, 3);
        assertEquals(AdminHistory.TOO_MANY,
                assertThrows(ServiceException.class, () -> small.list(null, Y2026, Y2027)).getMessage());
        assertEquals(3, small.list(null, LocalDate.of(2026, 11, 8), LocalDate.of(2026, 11, 9)).size());
    }

    @Test
    void lockingFromAReportLocksTheAccountAndRemembersTheReport() {
        // report 1008 is about analopez (id 10), who is active and has no lock yet
        assertEquals(AccountStatus.ACTIVE, admin.getReport(1008).reportedStatus());
        var detail = admin.lockFromReport(1008);
        assertEquals(AccountStatus.LOCKED, detail.reportedStatus());
        assertEquals(1, count("SELECT count(*) FROM account_lock_log WHERE spam_report_id = 1008 "
                + "AND action = 'LOCK' AND user_id = 10 AND admin_id = 1"));
        assertEquals("LOCKED", db.read(c -> {
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT status FROM user_account WHERE id = 10")) {
                rs.next();
                return rs.getString(1);
            }
        }));
        // locking again is refused and writes nothing
        assertEquals("This account is already locked.",
                assertThrows(ServiceException.class, () -> admin.lockFromReport(1008)).getMessage());
        assertEquals(1, count("SELECT count(*) FROM account_lock_log WHERE spam_report_id = 1008"));
    }

    @Test
    void lockHistoryListsLocksAndUnlocksNewestFirstInThePeriod() {
        var events = admin.lockHistory(11, Y2026, Y2027);
        assertTrue(events.size() >= 2);
        assertTrue(events.stream().anyMatch(e -> e.action().equals("LOCK") && e.admin().username().equals("admin")));
        for (int i = 1; i < events.size(); i++) {
            assertFalse(events.get(i).at().isAfter(events.get(i - 1).at()));
        }
        assertTrue(admin.lockHistory(11, Y2027, LocalDate.of(2028, 1, 1)).isEmpty());
    }

    @Test
    void aDeletedReportedAccountIsMaskedHasNoStatusAndCannotBeLocked() {
        var rows = admin.listReports(null, Y2031, Y2032);
        assertEquals(1, rows.size());
        ReportRow row = rows.get(0);
        assertEquals(extraReport, row.id());
        assertEquals(goneUser, row.reported().id());
        assertTrue(row.reported().deleted());
        assertNull(row.reported().username());
        assertNull(row.reported().fullName());
        assertNull(row.reportedStatus());
        assertEquals("zzreporter", row.reporter().username());
        assertTrue(admin.listReports("zzgone2", Y2031, Y2032).isEmpty()); // a search never finds a deleted account
        var detail = admin.getReport(extraReport);
        assertNull(detail.reportedStatus());
        assertEquals("buy now", detail.message());
        assertThrows(ServiceException.class, () -> admin.lockFromReport(extraReport));
    }
}
