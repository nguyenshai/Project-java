package chatapp.server.dao;

import chatapp.common.dto.admin.GroupDetail;
import chatapp.common.dto.admin.GroupEventRow;
import chatapp.common.dto.admin.GroupMemberRow;
import chatapp.common.dto.admin.GroupRow;
import chatapp.common.dto.admin.Person;
import chatapp.common.enums.GroupEventKind;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Chat group queries for the administrator (read only). A deleted account is always returned as a masked
 * {@link Person}, and the content of an encrypted message is never selected.
 */
public final class GroupDao {

    /** Longest message text sent to the administrator. */
    public static final int MAX_TEXT = 300;

    public List<GroupRow> list(Connection c, String query) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT g.id, g.group_name, g.created_at, "
                + "count(m.user_id) FILTER (WHERE m.left_at IS NULL AND u.status <> 'DELETED') AS members, "
                + "count(m.user_id) FILTER (WHERE m.left_at IS NULL AND u.status <> 'DELETED' AND m.member_role = 'ADMIN') AS admins "
                + "FROM conversation g "
                + "LEFT JOIN conversation_member m ON m.conversation_id = g.id "
                + "LEFT JOIN user_account u ON u.id = m.user_id "
                + "WHERE g.type = 'GROUP' AND lower(g.group_name) LIKE ? ESCAPE '\\' "
                + "GROUP BY g.id ORDER BY g.created_at DESC, g.id DESC")) {
            ps.setString(1, Sql.containsName(query));
            List<GroupRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new GroupRow(rs.getLong("id"), rs.getString("group_name"), Times.date(rs, "created_at"),
                            rs.getInt("members"), rs.getInt("admins")));
                }
            }
            return out;
        }
    }

    public Optional<GroupDetail> find(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT g.id, g.group_name, g.created_at, g.is_encrypted, u.id AS p_id, u.username AS p_user, "
                + "u.full_name AS p_name, u.status = 'DELETED' AS p_del "
                + "FROM conversation g JOIN user_account u ON u.id = g.creator_id "
                + "WHERE g.id = ? AND g.type = 'GROUP'")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new GroupDetail(rs.getLong("id"), rs.getString("group_name"),
                        Times.date(rs, "created_at"), person(rs, "p"), rs.getBoolean("is_encrypted")));
            }
        }
    }

    public List<GroupMemberRow> members(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT u.id AS p_id, u.username AS p_user, u.full_name AS p_name, false AS p_del, "
                + "m.member_role, m.joined_at FROM conversation_member m JOIN user_account u ON u.id = m.user_id "
                + "WHERE m.conversation_id = ? AND m.left_at IS NULL AND u.status <> 'DELETED' "
                + "ORDER BY lower(u.full_name), u.id")) {
            ps.setLong(1, id);
            List<GroupMemberRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new GroupMemberRow(person(rs, "p"), rs.getString("member_role"), Times.date(rs, "joined_at")));
                }
            }
            return out;
        }
    }

    /**
     * Group events and messages together, newest first, at most {@code limit} rows. Ask for {@code cap + 1} to find
     * out whether a list is too long.
     */
    public List<GroupEventRow> activity(Connection c, long id, LocalDate from, LocalDate toExclusive, int limit)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM ("
                + " SELECT e.created_at AS happened, e.type AS kind, e.id AS seq,"
                + "  a.id AS a_id, a.username AS a_user, a.full_name AS a_name, a.status = 'DELETED' AS a_del,"
                + "  t.id AS t_id, t.username AS t_user, t.full_name AS t_name, t.status = 'DELETED' AS t_del,"
                + "  e.old_value, e.new_value, NULL::text AS body"
                + " FROM group_event e LEFT JOIN user_account a ON a.id = e.actor_id"
                + " LEFT JOIN user_account t ON t.id = e.target_user_id"
                + " WHERE e.conversation_id = ? AND e.created_at >= ? AND e.created_at < ?"
                + " UNION ALL"
                + " SELECT m.sent_at, 'MESSAGE', m.id,"
                + "  a.id, a.username, a.full_name, a.status = 'DELETED',"
                + "  NULL::bigint, NULL::varchar, NULL::varchar, NULL::boolean,"
                + "  NULL::varchar, NULL::varchar, CASE WHEN m.key_version IS NULL THEN left(m.content, " + (MAX_TEXT + 1) + ") END"
                + " FROM message m JOIN user_account a ON a.id = m.sender_id"
                + " WHERE m.conversation_id = ? AND m.sent_at >= ? AND m.sent_at < ?"
                + ") x ORDER BY happened DESC, kind, seq DESC LIMIT ?")) {
            var start = Times.startOf(from);
            var end = Times.startOf(toExclusive);
            ps.setLong(1, id);
            ps.setObject(2, start);
            ps.setObject(3, end);
            ps.setLong(4, id);
            ps.setObject(5, start);
            ps.setObject(6, end);
            ps.setInt(7, limit);
            List<GroupEventRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new GroupEventRow(Times.dateTime(rs, "happened"), GroupEventKind.valueOf(rs.getString("kind")),
                            person(rs, "a"), person(rs, "t"), rs.getString("old_value"), rs.getString("new_value"),
                            shorten(rs.getString("body"))));
                }
            }
            return out;
        }
    }

    /** Keeps the first {@link #MAX_TEXT} characters and marks a longer text with "…". */
    private static String shorten(String text) {
        if (text == null || text.length() <= MAX_TEXT) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT;
        return text.substring(0, end) + "…";
    }

    /** The person in the columns {@code <p>_id, <p>_user, <p>_name, <p>_del}, or null when there is none. */
    private static Person person(ResultSet rs, String p) throws SQLException {
        long id = rs.getLong(p + "_id");
        if (rs.wasNull()) {
            return null;
        }
        boolean deleted = rs.getBoolean(p + "_del");
        return new Person(id, deleted ? null : rs.getString(p + "_user"), deleted ? null : rs.getString(p + "_name"), deleted);
    }
}
