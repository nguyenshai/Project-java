package chatapp.server.dao.user;

import chatapp.common.dto.user.Views.Relation;
import chatapp.server.dao.Times;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * SQL for friends, friend requests and blocks (F06-F09, F19). Every method takes the caller's connection, so the
 * service decides the transaction. Deleted accounts never come back from a list; locked accounts do.
 */
public final class FriendDao {

    /** Someone else, as the database knows them; the service adds {@code online}. */
    public record PersonRow(long id, String fullName, String username, boolean locked, Relation relation,
                            LocalDateTime since) {
    }

    /** A pending request with the person on the other side (the sender, or for "sent" the receiver). */
    public record RequestRow(long id, PersonRow person, LocalDateTime sentAt) {
    }

    /** A pending request. */
    public record Pending(long id, long senderId, long receiverId) {
    }

    /** An account that exists (not deleted) and is a User. */
    public record Target(long id, boolean locked) {
    }

    private static final String MATCH = "(lower(u.full_name) LIKE '%' || lower(?) || '%' ESCAPE '\\' "
            + "OR lower(u.username) LIKE '%' || lower(?) || '%' ESCAPE '\\')";
    private static final String ORDER = "lower(u.full_name), lower(u.username), u.id";

    // ------------------------------------------------------------------ lists

    /** My friends whose name or username contains the text (a leading "@" is ignored), by name. */
    public List<PersonRow> friends(Connection c, long me, String query) throws SQLException {
        String text = SqlText.escaped(query);
        try (PreparedStatement ps = c.prepareStatement("SELECT u.id, u.full_name, u.username, u.status, f.created_at "
                + "FROM friendship f JOIN user_account u ON u.id = CASE WHEN f.user_id1 = ? THEN f.user_id2 ELSE f.user_id1 END "
                + "WHERE (f.user_id1 = ? OR f.user_id2 = ?) AND u.status <> 'DELETED' AND " + MATCH + " ORDER BY " + ORDER)) {
            ps.setLong(1, me);
            ps.setLong(2, me);
            ps.setLong(3, me);
            ps.setString(4, text);
            ps.setString(5, text);
            List<PersonRow> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(person(rs, Relation.FRIEND, Times.dateTime(rs, "created_at")));
                }
            }
            return rows;
        }
    }

    /** Requests sent to me and still pending, newest first; the person is the sender. */
    public List<RequestRow> requests(Connection c, long me, String query) throws SQLException {
        String text = SqlText.escaped(query);
        try (PreparedStatement ps = c.prepareStatement("SELECT r.id AS request_id, r.created_at, u.id, u.full_name, "
                + "u.username, u.status FROM friend_request r JOIN user_account u ON u.id = r.sender_id "
                + "WHERE r.receiver_id = ? AND r.status = 'PENDING' AND u.status <> 'DELETED' AND " + MATCH
                + " ORDER BY r.created_at DESC, r.id DESC")) {
            ps.setLong(1, me);
            ps.setString(2, text);
            ps.setString(3, text);
            return requestRows(ps, Relation.REQUEST_RECEIVED);
        }
    }

    /** Requests I sent and still pending, newest first; the person is the receiver. */
    public List<RequestRow> sent(Connection c, long me) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT r.id AS request_id, r.created_at, u.id, u.full_name, "
                + "u.username, u.status FROM friend_request r JOIN user_account u ON u.id = r.receiver_id "
                + "WHERE r.sender_id = ? AND r.status = 'PENDING' AND u.status <> 'DELETED' "
                + "ORDER BY r.created_at DESC, r.id DESC")) {
            ps.setLong(1, me);
            return requestRows(ps, Relation.REQUEST_SENT);
        }
    }

    /**
     * Users matching the text, at most 50: never me, never someone who blocked me. Each comes with my relation to them:
     * blocked by me, friend, request sent or received, or none.
     */
    public List<PersonRow> findPeople(Connection c, long me, String query) throws SQLException {
        String text = SqlText.escaped(query);
        try (PreparedStatement ps = c.prepareStatement("SELECT u.id, u.full_name, u.username, u.status, "
                + "fs.created_at AS friend_since, rq.sender_id AS request_sender, rq.created_at AS request_at, "
                + "(b.blocker_id IS NOT NULL) AS blocked_by_me FROM user_account u "
                + "LEFT JOIN friendship fs ON fs.user_id1 = least(u.id, ?) AND fs.user_id2 = greatest(u.id, ?) "
                + "LEFT JOIN friend_request rq ON rq.status = 'PENDING' AND "
                + "((rq.sender_id = u.id AND rq.receiver_id = ?) OR (rq.sender_id = ? AND rq.receiver_id = u.id)) "
                + "LEFT JOIN user_block b ON b.blocker_id = ? AND b.blocked_user_id = u.id "
                + "WHERE u.id <> ? AND u.status <> 'DELETED' AND u.system_role = 'USER' "
                + "AND NOT EXISTS (SELECT 1 FROM user_block x WHERE x.blocker_id = u.id AND x.blocked_user_id = ?) "
                + "AND " + MATCH + " ORDER BY " + ORDER + " LIMIT 50")) {
            for (int i = 1; i <= 7; i++) {
                ps.setLong(i, me);
            }
            ps.setString(8, text);
            ps.setString(9, text);
            List<PersonRow> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getBoolean("blocked_by_me")) {
                        rows.add(person(rs, Relation.BLOCKED, null));
                    } else if (rs.getTimestamp("friend_since") != null) {
                        rows.add(person(rs, Relation.FRIEND, Times.dateTime(rs, "friend_since")));
                    } else if (rs.getObject("request_sender") != null) {
                        Relation relation = rs.getLong("request_sender") == me ? Relation.REQUEST_SENT : Relation.REQUEST_RECEIVED;
                        rows.add(person(rs, relation, Times.dateTime(rs, "request_at")));
                    } else {
                        rows.add(person(rs, Relation.NONE, null));
                    }
                }
            }
            return rows;
        }
    }

    /** The ids of my friends whose accounts are active: the people who must hear that my presence changed. */
    public List<Long> activeFriendIds(Connection c, long me) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT u.id FROM friendship f "
                + "JOIN user_account u ON u.id = CASE WHEN f.user_id1 = ? THEN f.user_id2 ELSE f.user_id1 END "
                + "WHERE (f.user_id1 = ? OR f.user_id2 = ?) AND u.status = 'ACTIVE'")) {
            ps.setLong(1, me);
            ps.setLong(2, me);
            ps.setLong(3, me);
            List<Long> ids = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        }
    }

    // ------------------------------------------------------------------ single facts

    public Optional<Target> findTarget(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, status FROM user_account WHERE id = ? AND status <> 'DELETED' AND system_role = 'USER'")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new Target(rs.getLong("id"), "LOCKED".equals(rs.getString("status"))))
                        : Optional.empty();
            }
        }
    }

    public boolean isBlocked(Connection c, long blocker, long blocked) throws SQLException {
        return exists(c, "SELECT 1 FROM user_block WHERE blocker_id = ? AND blocked_user_id = ?", blocker, blocked);
    }

    public boolean areFriends(Connection c, long a, long b) throws SQLException {
        return exists(c, "SELECT 1 FROM friendship WHERE user_id1 = least(?::bigint, ?::bigint) "
                + "AND user_id2 = greatest(?::bigint, ?::bigint)", a, b, a, b);
    }

    /** The pending request between two people, in either direction (locked, so two answers cannot cross). */
    public Optional<Pending> pendingBetween(Connection c, long a, long b) throws SQLException {
        return pending(c, "WHERE status = 'PENDING' AND ((sender_id = ? AND receiver_id = ?) "
                + "OR (sender_id = ? AND receiver_id = ?)) FOR UPDATE", a, b, b, a);
    }

    public Optional<Pending> pendingById(Connection c, long requestId) throws SQLException {
        return pending(c, "WHERE id = ? AND status = 'PENDING' FOR UPDATE", requestId);
    }

    // ------------------------------------------------------------------ writes

    /** Inserts a PENDING request; a second open request for the pair fails with SQL state 23505. */
    public long insertRequest(Connection c, long sender, long receiver) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO friend_request (sender_id, receiver_id) VALUES (?, ?) RETURNING id")) {
            ps.setLong(1, sender);
            ps.setLong(2, receiver);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** ACCEPTED or DECLINED; false when the request was not pending any more. */
    public boolean respond(Connection c, long requestId, String status) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE friend_request SET status = ?, "
                + "responded_at = greatest(now(), created_at) WHERE id = ? AND status = 'PENDING'")) {
            ps.setString(1, status);
            ps.setLong(2, requestId);
            return ps.executeUpdate() == 1;
        }
    }

    /** Declines every pending request between the two people, in either direction. */
    public int declinePendingBetween(Connection c, long a, long b) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE friend_request SET status = 'DECLINED', "
                + "responded_at = greatest(now(), created_at) WHERE status = 'PENDING' AND "
                + "((sender_id = ? AND receiver_id = ?) OR (sender_id = ? AND receiver_id = ?))")) {
            ps.setLong(1, a);
            ps.setLong(2, b);
            ps.setLong(3, b);
            ps.setLong(4, a);
            return ps.executeUpdate();
        }
    }

    /** One row per pair, the smaller id first; nothing happens if they are already friends. */
    public void insertFriendship(Connection c, long a, long b) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO friendship (user_id1, user_id2) "
                + "VALUES (least(?::bigint, ?::bigint), greatest(?::bigint, ?::bigint)) ON CONFLICT DO NOTHING")) {
            ps.setLong(1, a);
            ps.setLong(2, b);
            ps.setLong(3, a);
            ps.setLong(4, b);
            ps.executeUpdate();
        }
    }

    public boolean deleteFriendship(Connection c, long a, long b) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM friendship WHERE user_id1 = least(?::bigint, ?::bigint) "
                + "AND user_id2 = greatest(?::bigint, ?::bigint)")) {
            ps.setLong(1, a);
            ps.setLong(2, b);
            ps.setLong(3, a);
            ps.setLong(4, b);
            return ps.executeUpdate() == 1;
        }
    }

    /** A second block of the same person fails with SQL state 23505. */
    public void insertBlock(Connection c, long blocker, long blocked) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO user_block (blocker_id, blocked_user_id) VALUES (?, ?)")) {
            ps.setLong(1, blocker);
            ps.setLong(2, blocked);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static List<RequestRow> requestRows(PreparedStatement ps, Relation relation) throws SQLException {
        List<RequestRow> rows = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                LocalDateTime at = Times.dateTime(rs, "created_at");
                rows.add(new RequestRow(rs.getLong("request_id"), person(rs, relation, at), at));
            }
        }
        return rows;
    }

    private static PersonRow person(ResultSet rs, Relation relation, LocalDateTime since) throws SQLException {
        return new PersonRow(rs.getLong("id"), rs.getString("full_name"), rs.getString("username"),
                "LOCKED".equals(rs.getString("status")), relation, since);
    }

    private static boolean exists(Connection c, String sql, long... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setLong(i + 1, args[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static Optional<Pending> pending(Connection c, String where, long... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id, sender_id, receiver_id FROM friend_request " + where)) {
            for (int i = 0; i < args.length; i++) {
                ps.setLong(i + 1, args[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new Pending(rs.getLong("id"), rs.getLong("sender_id"), rs.getLong("receiver_id")))
                        : Optional.empty();
            }
        }
    }
}
