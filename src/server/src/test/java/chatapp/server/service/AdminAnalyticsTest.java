package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.ActivityRow;
import chatapp.common.dto.admin.FriendCountRow;
import chatapp.common.dto.admin.Overview;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.AnalyticsDao;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Analytics (F18 to F21) on the sample data, plus a small hand-made world in 2033 (accounts x, y and a deleted z, with
 * sign-ins, app opens and messages) and a chain of friends "zfa" to "zfd" with one deleted friend "zfe".
 */
class AdminAnalyticsTest extends DbTestBase {

    private static final LocalDate Y2026 = LocalDate.of(2026, 1, 1);
    private static final LocalDate Y2033 = LocalDate.of(2033, 1, 1);
    private static final LocalDate Y2034 = LocalDate.of(2034, 1, 1);
    private static long x;
    private static long y;
    private static long zfa;
    private static long zfd;
    private static long zfe;

    private final AdminServiceImpl admin;

    AdminAnalyticsTest() throws IOException {
        EventHub hub = new EventHub();
        Session s = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
        s.signIn(1, Role.ADMIN);
        admin = new AdminServiceImpl(s, db, new AccountDao(), hub, 0);
    }

    @BeforeAll
    static void world() {
        db.tx(c -> {
            x = user(c, "zxx", "ACTIVE", "2033-01-01 00:30+07");
            y = user(c, "zyy", "ACTIVE", "2033-02-10 10:00+07");
            long z = user(c, "zzz", "DELETED", "2033-02-11 10:00+07");
            exec(c, "INSERT INTO login_history (user_id, logged_in_at) VALUES "
                    + "(" + x + ", '2033-03-15 10:00+07'), (" + x + ", '2033-03-16 10:00+07'), "
                    + "(" + x + ", '2033-12-31 23:30+07'), (" + x + ", '2034-01-01 00:00+07'), (" + z + ", '2033-05-05 10:00+07')");
            exec(c, "INSERT INTO app_open_event (user_id, opened_at) VALUES "
                    + "(" + x + ", '2033-03-15 09:00+07'), (" + x + ", '2033-03-20 09:00+07'), (" + x + ", '2033-11-02 09:00+07'), "
                    + "(" + y + ", '2033-03-16 09:00+07'), (" + z + ", '2033-03-17 09:00+07')");
            long priv = conversation(c, "PRIVATE", null, x);
            long g1 = conversation(c, "GROUP", "Zz G1", x);
            long g2 = conversation(c, "GROUP", "Zz G2", x);
            long g3 = conversation(c, "GROUP", "Zz G3", x);
            for (long conversation : new long[]{priv, g1, g2, g3}) {
                exec(c, "INSERT INTO conversation_member (conversation_id, user_id, member_role, joined_at) VALUES ("
                        + conversation + ", " + x + ", 'MEMBER', '2033-01-02 00:00+07'), (" + conversation + ", " + y
                        + ", 'MEMBER', '2033-01-02 00:00+07')");
            }
            exec(c, "INSERT INTO message (conversation_id, sender_id, content, sent_at) VALUES "
                    + "(" + priv + ", " + x + ", 'a', '2033-03-15 11:00+07'), (" + priv + ", " + x + ", 'b', '2033-03-15 12:00+07'), "
                    + "(" + priv + ", " + y + ", 'c', '2033-03-16 11:00+07'), "
                    + "(" + g1 + ", " + x + ", 'd', '2033-04-01 11:00+07'), "
                    + "(" + g2 + ", " + x + ", 'e', '2034-01-01 00:00:00+07'), "
                    + "(" + g3 + ", " + x + ", 'f', '2033-05-01 11:00+07')");
            zfa = user(c, "zfa", "ACTIVE", "2033-06-01 10:00+07");
            long zfb = user(c, "zfb", "ACTIVE", "2033-06-01 10:00+07");
            long zfc = user(c, "zfc", "ACTIVE", "2033-06-01 10:00+07");
            zfd = user(c, "zfd", "ACTIVE", "2033-06-01 10:00+07");
            zfe = user(c, "zfe", "DELETED", "2033-06-01 10:00+07");
            friends(c, zfa, zfb);
            friends(c, zfb, zfc);
            friends(c, zfc, zfd);
            friends(c, zfa, zfe);
            return null;
        });
    }

    private static long user(Connection c, String name, String status, String created) throws SQLException {
        return one(c, "INSERT INTO user_account (username, password_hash, full_name, gender, email, status, created_at, deleted_at) "
                + "VALUES ('" + name + "', 'pbkdf2$x', 'Name " + name + "', 'Other', '" + name + "@example.com', '" + status
                + "', '" + created + "', " + (status.equals("DELETED") ? "'" + created + "'::timestamptz + interval '1 day'" : "NULL")
                + ") RETURNING id");
    }

    private static long conversation(Connection c, String type, String name, long creator) throws SQLException {
        return one(c, "INSERT INTO conversation (type, group_name, creator_id, created_at) VALUES ('" + type + "', "
                + (name == null ? "NULL" : "'" + name + "'") + ", " + creator + ", '2033-01-02 00:00+07') RETURNING id");
    }

    private static void friends(Connection c, long a, long b) throws SQLException {
        exec(c, "INSERT INTO friendship (user_id1, user_id2, created_at) VALUES (" + Math.min(a, b) + ", " + Math.max(a, b)
                + ", '2033-06-02 10:00+07')");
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

    // ---- overview ----

    @Test
    void theSampleYearAgreesWithTheAccountHistoryLists() {
        Overview o = admin.analyticsOverview(2026);
        assertEquals(admin.newAccounts(null, Y2026, Y2026.plusYears(1)).size(), o.registrationsTotal());
        assertEquals(admin.signIns(null, Y2026, Y2026.plusYears(1)).size(), o.signInsTotal());
        assertEquals(722, o.signInsTotal());
        assertEquals(o.registrationsTotal(), java.util.Arrays.stream(o.registrations()).sum());
        assertEquals(o.signInsTotal(), java.util.Arrays.stream(o.signIns()).sum());
        assertEquals(12, o.activeUsers().length);
    }

    @Test
    void monthlyFiguresMatchAnIndependentCountPerMonth() {
        Overview o = admin.analyticsOverview(2026);
        for (int m = 1; m <= 12; m++) {
            String from = String.format("2026-%02d-01 00:00+07", m);
            String to = m == 12 ? "2027-01-01 00:00+07" : String.format("2026-%02d-01 00:00+07", m + 1);
            assertEquals(count("SELECT count(*) FROM message WHERE sent_at >= '" + from + "' AND sent_at < '" + to + "'"),
                    o.messages()[m - 1], "messages in month " + m);
            assertEquals(count("SELECT count(DISTINCT o.user_id) FROM app_open_event o JOIN user_account u ON u.id = o.user_id "
                    + "WHERE u.system_role = 'USER' AND o.opened_at >= '" + from + "' AND o.opened_at < '" + to + "'"),
                    o.activeUsers()[m - 1], "active users in month " + m);
        }
        assertEquals(count("SELECT count(DISTINCT user_id) FROM app_open_event WHERE opened_at >= '2026-01-01 00:00+07' "
                + "AND opened_at < '2027-01-01 00:00+07' AND user_id IN (SELECT id FROM user_account WHERE system_role = 'USER')"),
                o.activeUsersTotal());
        assertTrue(o.messagesTotal() > 0);
    }

    @Test
    void deletedAccountsCountInTheOverviewAndMonthsEndAtMidnightInTheReportingZone() {
        Overview o = admin.analyticsOverview(2033);
        // x in January (00:30 on the 1st is already 2033 in the reporting zone); y and the deleted z in February;
        // zfa to zfe, one of them deleted, in June
        assertArrayEquals(new int[]{1, 2, 0, 0, 0, 5, 0, 0, 0, 0, 0, 0}, o.registrations());
        assertEquals(8, o.registrationsTotal());
    }

    @Test
    void signInsOpensAndMessagesOfTheHandMadeYear() {
        Overview o = admin.analyticsOverview(2033);
        assertEquals(2, o.signIns()[2]);
        assertEquals(1, o.signIns()[4]); // the deleted account's sign-in still counts
        assertEquals(1, o.signIns()[11]); // 23:30 on 31 December is still 2033
        assertEquals(4, o.signInsTotal()); // 1 January 2034 00:00 is 2034
        assertEquals(3, o.activeUsers()[2]); // x twice in March counts once; y and deleted z
        assertEquals(1, o.activeUsers()[10]);
        assertEquals(3, o.activeUsersTotal()); // x, y, z each once for the year
        assertEquals(3, o.messages()[2]);
        assertEquals(1, o.messages()[3]);
        assertEquals(1, o.messages()[4]);
        assertEquals(5, o.messagesTotal());
        assertEquals(1, admin.analyticsOverview(2034).signIns()[0]);
        assertEquals(1, admin.analyticsOverview(2034).messages()[0]);
    }

    @Test
    void aYearOutsideTheRangeIsRefused() {
        assertThrows(ServiceException.class, () -> admin.analyticsOverview(1899));
        assertThrows(ServiceException.class, () -> admin.analyticsOverview(2201));
        assertEquals(0, admin.analyticsOverview(1950).registrationsTotal());
    }

    // ---- friends ----

    @Test
    void friendCountsFollowTheChainAndLeaveDeletedFriendsOut() {
        var rows = admin.friendCounts("zf");
        assertEquals(List.of("zfa", "zfb", "zfc", "zfd"), rows.stream().map(r -> r.person().username()).toList());
        assertEquals(List.of(1, 2, 2, 1), rows.stream().map(FriendCountRow::direct).toList());
        assertEquals(List.of(2, 3, 3, 2), rows.stream().map(FriendCountRow::network).toList());
        assertEquals(LocalDate.of(2033, 6, 1), rows.get(0).created());
        assertTrue(admin.friendCounts("zfe").isEmpty());
        assertTrue(admin.friendCounts("@ZFA").size() == 1);
    }

    @Test
    void everySampleUsersCountsMatchAnIndependentCalculation() {
        Map<Long, Set<Long>> adjacent = new HashMap<>();
        db.read(c -> {
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT f.user_id1, f.user_id2 FROM friendship f "
                    + "JOIN user_account a ON a.id = f.user_id1 JOIN user_account b ON b.id = f.user_id2 "
                    + "WHERE a.status <> 'DELETED' AND b.status <> 'DELETED' AND a.system_role = 'USER' AND b.system_role = 'USER'")) {
                while (rs.next()) {
                    adjacent.computeIfAbsent(rs.getLong(1), k -> new HashSet<>()).add(rs.getLong(2));
                    adjacent.computeIfAbsent(rs.getLong(2), k -> new HashSet<>()).add(rs.getLong(1));
                }
            }
            return null;
        });
        var rows = admin.friendCounts(null);
        assertFalse(rows.isEmpty());
        for (FriendCountRow r : rows) {
            long id = r.person().id();
            Set<Long> direct = adjacent.getOrDefault(id, Set.of());
            Set<Long> indirect = new HashSet<>();
            for (long f : direct) {
                for (long g : adjacent.getOrDefault(f, Set.of())) {
                    if (g != id && !direct.contains(g)) indirect.add(g);
                }
            }
            assertEquals(direct.size(), r.direct(), r.person().username());
            assertEquals(direct.size() + indirect.size(), r.network(), r.person().username());
        }
    }

    @Test
    void friendsOfFriendsNameTheSharedFriends() {
        var rows = admin.friendsOfFriends(zfa);
        assertEquals(1, rows.size());
        assertEquals("zfc", rows.get(0).person().username());
        assertEquals(List.of("Name zfb"), rows.get(0).through());
        var fromD = admin.friendsOfFriends(zfd);
        assertEquals(List.of("zfb"), fromD.stream().map(f -> f.person().username()).toList());
        assertEquals(List.of("Name zfc"), fromD.get(0).through());
    }

    @Test
    void friendsOfFriendsRefusesUnknownDeletedAndAdminAccounts() {
        for (long id : new long[]{999_999, zfe, 1}) {
            assertEquals(AdminAnalytics.NO_USER,
                    assertThrows(ServiceException.class, () -> admin.friendsOfFriends(id)).getMessage());
        }
    }

    // ---- activity ----

    @Test
    void activityCountsSignInsOpensPeopleAndGroupsInThePeriod() {
        var rows = admin.activity("zxx", Y2033, Y2034);
        assertEquals(1, rows.size());
        ActivityRow r = rows.get(0);
        assertEquals(x, r.person().id());
        assertEquals(LocalDate.of(2033, 1, 1), r.created());
        assertEquals(3, r.signIns());
        assertEquals(3, r.opens());
        assertEquals(1, r.people()); // only y, however many messages were sent
        assertEquals(2, r.groups()); // the group message of 2034 is outside
    }

    @Test
    void aPersonWhoOnlyReceivedStillShowsWhatTheyDid() {
        var rows = admin.activity("zyy", Y2033, Y2034);
        assertEquals(1, rows.size());
        assertEquals(0, rows.get(0).signIns());
        assertEquals(1, rows.get(0).opens());
        assertEquals(1, rows.get(0).people()); // y wrote back to x
        assertEquals(0, rows.get(0).groups());
    }

    @Test
    void activityOmitsDeletedAccountsAndPeopleWithNothingToShow() {
        assertTrue(admin.activity("zzz", Y2033, Y2034).isEmpty());
        assertTrue(admin.activity("zfa", Y2033, Y2034).isEmpty());
        assertEquals(List.of("zxx", "zyy"), admin.activity("z", Y2033, Y2034).stream()
                .map(r -> r.person().username()).filter(n -> n.startsWith("zx") || n.startsWith("zy")).toList());
        var next = admin.activity("zxx", Y2034, Y2034.plusYears(1));
        assertEquals(1, next.get(0).signIns());
        assertEquals(1, next.get(0).groups());
        assertEquals(0, next.get(0).people());
    }

    @Test
    void theSampleYearHasActiveUsers() {
        var rows = admin.activity(null, Y2026, Y2026.plusYears(1));
        assertTrue(rows.size() > 5);
        for (int i = 1; i < rows.size(); i++) {
            assertTrue(rows.get(i - 1).person().fullName().compareToIgnoreCase(rows.get(i).person().fullName()) <= 0);
        }
        assertEquals(admin.analyticsOverview(2026).signInsTotal(),
                rows.stream().mapToInt(ActivityRow::signIns).sum()
                        + count("SELECT count(*) FROM login_history l JOIN user_account u ON u.id = l.user_id "
                        + "WHERE u.status = 'DELETED' AND l.logged_in_at >= '2026-01-01 00:00+07' "
                        + "AND l.logged_in_at < '2027-01-01 00:00+07'"));
    }

    @Test
    void aBadPeriodIsRefused() {
        assertThrows(ServiceException.class, () -> admin.activity(null, Y2026, Y2026));
        assertThrows(ServiceException.class, () -> admin.activity(null, null, Y2034));
    }

    @Test
    void aListOverTheCapIsRefused() {
        var small = new AdminAnalytics(db, new AnalyticsDao(), 3);
        assertEquals(AdminHistory.TOO_MANY, assertThrows(ServiceException.class, () -> small.friendCounts(null)).getMessage());
        assertEquals(AdminHistory.TOO_MANY,
                assertThrows(ServiceException.class, () -> small.activity(null, Y2026, Y2026.plusYears(1))).getMessage());
        assertEquals(1, small.friendCounts("zfa").size());
    }
}
