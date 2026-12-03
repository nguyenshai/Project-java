package chatapp.server.dao;

import chatapp.common.dto.admin.ActivityRow;
import chatapp.common.dto.admin.FriendCountRow;
import chatapp.common.dto.admin.FriendOfFriendRow;
import chatapp.common.dto.admin.Overview;
import chatapp.common.dto.admin.Person;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Analytics queries (read only). Only User accounts count; months and days are cut at midnight in the reporting zone.
 * The overview counts deleted accounts too (what happened, happened); the two lists show existing accounts only.
 */
public final class AnalyticsDao {

    private static final String MONTH = "extract(month FROM %s AT TIME ZONE '" + Times.ZONE.getId() + "')::int";

    // ---- overview ----

    public Overview overview(Connection c, int year) throws SQLException {
        var from = Times.startOf(LocalDate.of(year, 1, 1));
        var to = Times.startOf(LocalDate.of(year + 1, 1, 1));
        int[] registrations = monthly(c, "SELECT " + MONTH.formatted("u.created_at") + " AS m, count(*) AS n FROM user_account u "
                + "WHERE u.system_role = 'USER' AND u.created_at >= ? AND u.created_at < ? GROUP BY m", from, to);
        int[] signIns = monthly(c, "SELECT " + MONTH.formatted("l.logged_in_at") + " AS m, count(*) AS n FROM login_history l "
                + "JOIN user_account u ON u.id = l.user_id WHERE u.system_role = 'USER' "
                + "AND l.logged_in_at >= ? AND l.logged_in_at < ? GROUP BY m", from, to);
        int[] active = monthly(c, "SELECT " + MONTH.formatted("o.opened_at") + " AS m, count(DISTINCT o.user_id) AS n "
                + "FROM app_open_event o JOIN user_account u ON u.id = o.user_id WHERE u.system_role = 'USER' "
                + "AND o.opened_at >= ? AND o.opened_at < ? GROUP BY m", from, to);
        int[] messages = monthly(c, "SELECT " + MONTH.formatted("m.sent_at") + " AS m, count(*) AS n FROM message m "
                + "WHERE m.sent_at >= ? AND m.sent_at < ? GROUP BY m", from, to);
        int activeTotal;
        try (PreparedStatement ps = c.prepareStatement("SELECT count(DISTINCT o.user_id) FROM app_open_event o "
                + "JOIN user_account u ON u.id = o.user_id WHERE u.system_role = 'USER' AND o.opened_at >= ? AND o.opened_at < ?")) {
            ps.setObject(1, from);
            ps.setObject(2, to);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                activeTotal = rs.getInt(1);
            }
        }
        return new Overview(registrations, signIns, active, messages, sum(registrations), sum(signIns), activeTotal,
                sum(messages));
    }

    private static int[] monthly(Connection c, String sql, Object from, Object to) throws SQLException {
        int[] out = new int[12];
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, from);
            ps.setObject(2, to);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out[rs.getInt("m") - 1] = rs.getInt("n");
                }
            }
        }
        return out;
    }

    private static int sum(int[] values) {
        int total = 0;
        for (int v : values) {
            total += v;
        }
        return total;
    }

    // ---- friends ----

    /** An existing User: who they are and which other existing Users are their friends. */
    private record Network(Map<Long, Person> people, Map<Long, LocalDate> created, Map<Long, Set<Long>> friends,
                           Set<Long> hits) { }

    /** All existing Users and the friendships between them; {@code hits} are the ones matching the search. */
    private Network network(Connection c, String query) throws SQLException {
        String like = Sql.contains(query);
        Map<Long, Person> people = new TreeMap<>();
        Map<Long, LocalDate> created = new HashMap<>();
        Set<Long> hits = new HashSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id, username, full_name, created_at, "
                + "(lower(full_name) LIKE ? ESCAPE '\\' OR lower(username) LIKE ? ESCAPE '\\') AS hit FROM user_account "
                + "WHERE system_role = 'USER' AND status <> 'DELETED'")) {
            ps.setString(1, like);
            ps.setString(2, like);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long id = rs.getLong("id");
                    people.put(id, new Person(id, rs.getString("username"), rs.getString("full_name"), false));
                    created.put(id, Times.date(rs, "created_at"));
                    if (rs.getBoolean("hit")) {
                        hits.add(id);
                    }
                }
            }
        }
        Map<Long, Set<Long>> friends = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT user_id1, user_id2 FROM friendship");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                long a = rs.getLong(1), b = rs.getLong(2);
                if (people.containsKey(a) && people.containsKey(b)) {
                    friends.computeIfAbsent(a, k -> new HashSet<>()).add(b);
                    friends.computeIfAbsent(b, k -> new HashSet<>()).add(a);
                }
            }
        }
        return new Network(people, created, friends, hits);
    }

    /** friend of friend -> the direct friends they share with {@code id}. */
    private static Map<Long, Set<Long>> through(Network n, long id) {
        Set<Long> direct = n.friends().getOrDefault(id, Set.of());
        Map<Long, Set<Long>> out = new HashMap<>();
        for (long friend : direct) {
            for (long other : n.friends().getOrDefault(friend, Set.of())) {
                if (other != id && !direct.contains(other)) {
                    out.computeIfAbsent(other, k -> new TreeSet<>()).add(friend);
                }
            }
        }
        return out;
    }

    public List<FriendCountRow> friendCounts(Connection c, String query) throws SQLException {
        Network n = network(c, query);
        List<FriendCountRow> out = new ArrayList<>();
        for (long id : n.hits()) {
            int direct = n.friends().getOrDefault(id, Set.of()).size();
            out.add(new FriendCountRow(n.people().get(id), n.created().get(id), direct, direct + through(n, id).size()));
        }
        out.sort(java.util.Comparator.comparing((FriendCountRow r) -> r.person().fullName().toLowerCase(java.util.Locale.ROOT))
                .thenComparingLong(r -> r.person().id()));
        return out;
    }

    /** Empty when the user does not exist (the service checks that first). */
    public List<FriendOfFriendRow> friendsOfFriends(Connection c, long id) throws SQLException {
        Network n = network(c, null);
        List<FriendOfFriendRow> out = new ArrayList<>();
        through(n, id).forEach((other, via) -> out.add(new FriendOfFriendRow(n.people().get(other),
                via.stream().map(f -> n.people().get(f).fullName()).sorted(String.CASE_INSENSITIVE_ORDER)
                        .collect(java.util.stream.Collectors.toCollection(ArrayList::new)))));
        out.sort(java.util.Comparator.comparing((FriendOfFriendRow r) -> r.person().fullName().toLowerCase(java.util.Locale.ROOT))
                .thenComparingLong(r -> r.person().id()));
        return out;
    }

    public boolean userExists(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM user_account WHERE id = ? AND system_role = 'USER' AND status <> 'DELETED'")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    // ---- activity ----

    /** Existing Users with at least one sign-in, app open, private recipient or group message in the period. */
    public List<ActivityRow> activity(Connection c, String query, LocalDate from, LocalDate toExclusive)
            throws SQLException {
        String like = Sql.contains(query);
        String sent = "m.sender_id = u.id AND m.sent_at >= ? AND m.sent_at < ?";
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM ("
                + " SELECT u.id, u.username, u.full_name, u.created_at,"
                + "  (SELECT count(*) FROM login_history l WHERE l.user_id = u.id AND l.logged_in_at >= ? AND l.logged_in_at < ?) AS sign_ins,"
                + "  (SELECT count(*) FROM app_open_event o WHERE o.user_id = u.id AND o.opened_at >= ? AND o.opened_at < ?) AS opens,"
                + "  (SELECT count(DISTINCT other.user_id) FROM message m"
                + "    JOIN conversation cv ON cv.id = m.conversation_id AND cv.type = 'PRIVATE'"
                + "    JOIN conversation_member other ON other.conversation_id = cv.id AND other.user_id <> u.id"
                + "    WHERE " + sent + ") AS people,"
                + "  (SELECT count(DISTINCT m.conversation_id) FROM message m"
                + "    JOIN conversation cv ON cv.id = m.conversation_id AND cv.type = 'GROUP'"
                + "    WHERE " + sent + ") AS groups"
                + " FROM user_account u WHERE u.system_role = 'USER' AND u.status <> 'DELETED'"
                + "  AND (lower(u.full_name) LIKE ? ESCAPE '\\' OR lower(u.username) LIKE ? ESCAPE '\\')"
                + ") x WHERE sign_ins + opens + people + groups > 0 ORDER BY lower(full_name), id")) {
            var start = Times.startOf(from);
            var end = Times.startOf(toExclusive);
            int i = 1;
            for (int pair = 0; pair < 4; pair++) {
                ps.setObject(i++, start);
                ps.setObject(i++, end);
            }
            ps.setString(i++, like);
            ps.setString(i, like);
            List<ActivityRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new ActivityRow(new Person(rs.getLong("id"), rs.getString("username"), rs.getString("full_name"),
                            false), Times.date(rs, "created_at"), rs.getInt("sign_ins"), rs.getInt("opens"),
                            rs.getInt("people"), rs.getInt("groups")));
                }
            }
            return out;
        }
    }
}
