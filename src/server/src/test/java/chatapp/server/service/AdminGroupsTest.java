package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.GroupEventRow;
import chatapp.common.dto.admin.GroupRow;
import chatapp.common.enums.GroupEventKind;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.dao.GroupDao;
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
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Chat Groups (F15) on the sample data. One extra group "Zz Mixed" lives in 2030, so the sample figures stay exact:
 * members: an active admin, an active member, one who left and one deleted account.
 */
class AdminGroupsTest extends DbTestBase {

    private static final LocalDate Y2026 = LocalDate.of(2026, 1, 1);
    private static final LocalDate Y2027 = LocalDate.of(2027, 1, 1);
    private static long mixed;
    private static long deletedUser;
    private static long activeAdmin;

    private final AdminServiceImpl admin;

    AdminGroupsTest() throws IOException {
        EventHub hub = new EventHub();
        Session s = new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
        s.signIn(1, Role.ADMIN);
        admin = new AdminServiceImpl(s, db, new AccountDao(), hub, 0);
    }

    @BeforeAll
    static void extraGroup() {
        db.tx(c -> {
            activeAdmin = user(c, "zzadmin", "ACTIVE");
            long member = user(c, "zzmember", "ACTIVE");
            long left = user(c, "zzleft", "ACTIVE");
            deletedUser = user(c, "zzgone", "DELETED");
            long group = one(c, "INSERT INTO conversation (type, group_name, creator_id, created_at) VALUES "
                    + "('GROUP', 'Zz Mixed', " + activeAdmin + ", '2030-03-01 07:00+07') RETURNING id");
            mixed = group;
            exec(c, "INSERT INTO conversation_member (conversation_id, user_id, member_role, joined_at, left_at) VALUES "
                    + "(" + group + ", " + activeAdmin + ", 'ADMIN', '2030-03-01 07:00+07', NULL), "
                    + "(" + group + ", " + member + ", 'MEMBER', '2030-03-01 07:30+07', NULL), "
                    + "(" + group + ", " + left + ", 'MEMBER', '2030-03-01 07:30+07', '2030-03-01 09:00+07'), "
                    + "(" + group + ", " + deletedUser + ", 'MEMBER', '2030-03-01 07:30+07', NULL)");
            exec(c, "INSERT INTO group_event (conversation_id, actor_id, target_user_id, type, created_at) VALUES "
                    + "(" + group + ", " + activeAdmin + ", " + deletedUser + ", 'MEMBER_ADDED', '2030-03-01 08:00+07')");
            exec(c, "INSERT INTO message (conversation_id, sender_id, content, sent_at) VALUES "
                    + "(" + group + ", " + deletedUser + ", 'from a gone user', '2030-03-01 08:00+07'), "
                    + "(" + group + ", " + activeAdmin + ", '" + "x".repeat(400) + "', '2030-03-01 23:59:59+07'), "
                    + "(" + group + ", " + activeAdmin + ", 'next day', '2030-03-02 00:00:00+07')");
            return null;
        });
    }

    private static long user(Connection c, String name, String status) throws SQLException {
        return one(c, "INSERT INTO user_account (username, password_hash, full_name, gender, email, status, deleted_at) "
                + "VALUES ('" + name + "', 'pbkdf2$x', 'Name " + name + "', 'Other', '" + name + "@example.com', '" + status
                + "', " + (status.equals("DELETED") ? "now()" : "NULL") + ") RETURNING id");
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

    private Map<String, GroupRow> sampleGroups() {
        return admin.listGroups(null).stream().filter(g -> !g.name().startsWith("Zz"))
            .collect(Collectors.toMap(GroupRow::name, g -> g));
    }

    private long sampleId(String name) {
        return sampleGroups().get(name).id();
    }

    private long count(String sql) {
        return db.read(c -> one(c, sql));
    }

    @Test
    void theListHasTheSevenSampleGroupsWithCurrentMemberAndAdminCounts() {
        var groups = sampleGroups();
        assertEquals(7, groups.size());
        int[][] expected = {{5, 1}, {4, 1}, {3, 1}, {6, 2}, {4, 2}, {3, 2}, {2, 1}};
        String[] names = {"Class Announcements", "Java Study Group", "Campus Events", "Project Team", "Weekend Football",
            "Design Club", "Roommates"};
        for (int i = 0; i < names.length; i++) {
            assertEquals(expected[i][0], groups.get(names[i]).members(), names[i]);
            assertEquals(expected[i][1], groups.get(names[i]).admins(), names[i]);
        }
    }

    @Test
    void theListIsNewestFirstAndTheNameFilterIgnoresCaseAndTreatsWildcardsAsText() {
        var all = admin.listGroups("");
        assertEquals("Zz Mixed", all.get(0).name());
        for (int i = 1; i < all.size(); i++) {
            assertFalse(all.get(i).created().isAfter(all.get(i - 1).created()));
        }
        assertEquals(List.of("Java Study Group"), admin.listGroups("  STUDY ").stream().map(GroupRow::name).toList());
        assertTrue(admin.listGroups("%").isEmpty());
        assertTrue(admin.listGroups("_").isEmpty());
    }

    @Test
    void leftAndDeletedMembersAreNotCounted() {
        GroupRow row = admin.listGroups("Zz Mixed").get(0);
        assertEquals(2, row.members());
        assertEquals(1, row.admins());
        var members = admin.groupMembers(mixed);
        assertEquals(List.of("zzadmin", "zzmember"), members.stream().map(m -> m.person().username()).toList());
        assertEquals("ADMIN", members.get(0).role());
        assertEquals(LocalDate.of(2030, 3, 1), members.get(0).joined());
    }

    @Test
    void groupDetailHasTheCreatorAndTheEncryptionFlag() {
        var project = admin.getGroup(sampleId("Project Team"));
        assertEquals("Project Team", project.name());
        assertFalse(project.encrypted());
        assertNotNull(project.creator().username());
        assertFalse(project.creator().deleted());
        assertTrue(admin.getGroup(sampleId("Java Study Group")).encrypted());
        assertTrue(admin.getGroup(sampleId("Design Club")).encrypted());
    }

    @Test
    void activityCountsMatchTheTablesAndItIsNewestFirst() {
        for (String name : List.of("Project Team", "Class Announcements", "Weekend Football")) {
            long id = sampleId(name);
            long expected = count("SELECT (SELECT count(*) FROM message WHERE conversation_id = " + id
                    + ") + (SELECT count(*) FROM group_event WHERE conversation_id = " + id + ")");
            var rows = admin.groupActivity(id, Y2026, Y2027);
            assertEquals(expected, rows.size(), name);
            for (int i = 1; i < rows.size(); i++) {
                assertFalse(rows.get(i).at().isAfter(rows.get(i - 1).at()), name);
            }
        }
        assertEquals(49, admin.groupActivity(sampleId("Project Team"), Y2026, Y2027).size());
    }

    @Test
    void encryptedMessagesCarryNoTextAndPlainOnesDo() {
        long study = sampleId("Java Study Group");
        long encrypted = count("SELECT count(*) FROM message WHERE conversation_id = " + study + " AND key_version IS NOT NULL");
        assertTrue(encrypted > 0);
        var rows = admin.groupActivity(study, Y2026, Y2027);
        var messages = rows.stream().filter(r -> r.kind() == GroupEventKind.MESSAGE).toList();
        assertEquals(encrypted, messages.stream().filter(r -> r.text() == null).count());
        assertTrue(messages.stream().allMatch(r -> r.actor() != null));
        var plain = admin.groupActivity(sampleId("Project Team"), Y2026, Y2027).stream()
            .filter(r -> r.kind() == GroupEventKind.MESSAGE).toList();
        assertEquals(39, plain.size());
        assertTrue(plain.stream().allMatch(r -> r.text() != null && !r.text().isBlank()));
    }

    @Test
    void renamesAndRoleChangesCarryTheirValues() {
        var rows = admin.groupActivity(sampleId("Project Team"), Y2026, Y2027);
        GroupEventRow rename = rows.stream().filter(r -> r.kind() == GroupEventKind.RENAMED).findFirst().orElseThrow();
        assertEquals("Java Project", rename.oldValue());
        assertEquals("Project Team", rename.newValue());
        assertNotNull(rename.actor());
        var roles = admin.groupActivity(sampleId("Weekend Football"), Y2026, Y2027).stream()
            .filter(r -> r.kind() == GroupEventKind.ROLE_CHANGED).toList();
        assertFalse(roles.isEmpty());
        assertEquals("MEMBER", roles.get(0).oldValue());
        assertEquals("ADMIN", roles.get(0).newValue());
        assertNotNull(roles.get(0).target());
    }

    @Test
    void aDeletedAccountIsMaskedEverywhere() {
        var rows = admin.groupActivity(mixed, LocalDate.of(2030, 3, 1), LocalDate.of(2030, 3, 2));
        var gone = rows.stream().filter(r -> r.kind() == GroupEventKind.MESSAGE && r.actor().deleted()).findFirst().orElseThrow();
        assertEquals(deletedUser, gone.actor().id());
        assertNull(gone.actor().username());
        assertNull(gone.actor().fullName());
        var added = rows.stream().filter(r -> r.kind() == GroupEventKind.MEMBER_ADDED).findFirst().orElseThrow();
        assertTrue(added.target().deleted());
        assertNull(added.target().fullName());
        assertEquals("zzadmin", added.actor().username());
    }

    @Test
    void theDayEndsAtMidnightInTheReportingZoneAndLongMessagesAreCut() {
        var day = admin.groupActivity(mixed, LocalDate.of(2030, 3, 1), LocalDate.of(2030, 3, 2));
        assertEquals(3, day.size());
        assertEquals(LocalDateTime.parse("2030-03-01T23:59:59"), day.get(0).at());
        assertEquals(GroupDao.MAX_TEXT + 1, day.get(0).text().length()); // 300 characters and "…"
        assertTrue(day.get(0).text().endsWith("…"));
        var next = admin.groupActivity(mixed, LocalDate.of(2030, 3, 2), LocalDate.of(2030, 3, 3));
        assertEquals(1, next.size());
        assertEquals("next day", next.get(0).text());
        assertTrue(admin.groupActivity(mixed, Y2026, Y2027).isEmpty());
    }

    @Test
    void anUnknownGroupAPrivateChatAndABadPeriodAreRefused() {
        long privateChat = count("SELECT id FROM conversation WHERE type = 'PRIVATE' ORDER BY id LIMIT 1");
        for (long id : new long[]{987_654_321L, privateChat}) {
            assertEquals(AdminGroups.NO_GROUP, assertThrows(ServiceException.class, () -> admin.getGroup(id)).getMessage());
            assertThrows(ServiceException.class, () -> admin.groupMembers(id));
            assertThrows(ServiceException.class, () -> admin.groupActivity(id, Y2026, Y2027));
        }
        assertThrows(ServiceException.class, () -> admin.groupActivity(mixed, Y2026, Y2026));
        assertThrows(ServiceException.class, () -> admin.groupActivity(mixed, null, Y2027));
    }

    @Test
    void aListLongerThanTheCapIsRefused() {
        var from = LocalDate.of(2030, 1, 1);
        var to = LocalDate.of(2031, 1, 1);
        assertEquals(4, new AdminGroups(db, new GroupDao(), 4).activity(mixed, from, to).size());
        var e = assertThrows(ServiceException.class, () -> new AdminGroups(db, new GroupDao(), 3).activity(mixed, from, to));
        assertEquals(AdminHistory.TOO_MANY, e.getMessage());
    }
}
