package chatapp.server.dao.user;

import chatapp.common.enums.GroupEventKind;
import chatapp.server.dao.Times;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Membership, group details and the administrator's activity history. */
public final class GroupDao {
    public record GroupRow(long id, String name, boolean encrypted, LocalDateTime createdAt,
                           String creatorName, boolean admin) {}
    public record MemberRow(long id, String name, String username, String status, boolean admin,
                            LocalDateTime joinedAt) {}

    public List<GroupRow> groups(Connection c, long user, Long group, String query) throws SQLException {
        String sql = """
                SELECT g.id, g.group_name, g.is_encrypted, g.created_at, mine.member_role,
                       CASE WHEN creator.status = 'DELETED' THEN 'Deleted account'
                            ELSE creator.full_name || ' (@' || creator.username || ')' END AS creator_name
                FROM conversation g
                JOIN conversation_member mine ON mine.conversation_id = g.id
                JOIN user_account creator ON creator.id = g.creator_id
                WHERE g.type = 'GROUP' AND mine.user_id = ? AND mine.left_at IS NULL
                """;
        sql += group == null ? " AND lower(g.group_name) LIKE '%' || lower(?) || '%' ESCAPE '\\'" : " AND g.id = ?";
        sql += " ORDER BY g.created_at DESC, g.id DESC";
        try (var ps = c.prepareStatement(sql)) {
            ps.setLong(1, user);
            if (group == null) {
                ps.setString(2, SqlText.escaped(query));
            } else {
                ps.setLong(2, group);
            }
            try (var rs = ps.executeQuery()) {
                List<GroupRow> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(new GroupRow(rs.getLong("id"), rs.getString("group_name"), rs.getBoolean("is_encrypted"),
                            Times.dateTime(rs, "created_at"), rs.getString("creator_name"),
                            rs.getString("member_role").equals("ADMIN")));
                }
                return rows;
            }
        }
    }

    public List<MemberRow> members(Connection c, long group) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT u.id, u.full_name, u.username, u.status, m.member_role, m.joined_at
                FROM conversation_member m JOIN user_account u ON u.id = m.user_id
                WHERE m.conversation_id = ? AND m.left_at IS NULL
                ORDER BY m.joined_at, u.id
                """)) {
            ps.setLong(1, group);
            try (var rs = ps.executeQuery()) {
                List<MemberRow> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(new MemberRow(rs.getLong("id"), rs.getString("full_name"), rs.getString("username"),
                            rs.getString("status"), rs.getString("member_role").equals("ADMIN"),
                            Times.dateTime(rs, "joined_at")));
                }
                return rows;
            }
        }
    }

    public void lock(Connection c, long group) throws SQLException {
        try (var ps = c.prepareStatement("SELECT id FROM conversation WHERE id = ? AND type = 'GROUP' FOR UPDATE")) {
            ps.setLong(1, group);
            ps.executeQuery().close();
        }
    }

    public long create(Connection c, long creator, String name) throws SQLException {
        try (var ps = c.prepareStatement("""
                INSERT INTO conversation (type, group_name, creator_id) VALUES ('GROUP', ?, ?) RETURNING id
                """)) {
            ps.setString(1, name);
            ps.setLong(2, creator);
            try (var rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void add(Connection c, long group, long member, boolean admin) throws SQLException {
        try (var ps = c.prepareStatement("""
                INSERT INTO conversation_member (conversation_id, user_id, member_role) VALUES (?, ?, ?)
                ON CONFLICT (conversation_id, user_id) DO UPDATE SET
                    member_role = excluded.member_role, joined_at = clock_timestamp(), left_at = NULL
                """)) {
            ps.setLong(1, group);
            ps.setLong(2, member);
            ps.setString(3, admin ? "ADMIN" : "MEMBER");
            ps.executeUpdate();
        }
    }

    public void rename(Connection c, long group, String name) throws SQLException {
        try (var ps = c.prepareStatement("UPDATE conversation SET group_name = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setLong(2, group);
            ps.executeUpdate();
        }
    }

    public void promote(Connection c, long group, long member) throws SQLException {
        try (var ps = c.prepareStatement("""
                UPDATE conversation_member SET member_role = 'ADMIN' WHERE conversation_id = ? AND user_id = ?
                """)) {
            ps.setLong(1, group);
            ps.setLong(2, member);
            ps.executeUpdate();
        }
    }

    public void remove(Connection c, long group, long member) throws SQLException {
        try (var ps = c.prepareStatement("""
                UPDATE conversation_member SET left_at = clock_timestamp() WHERE conversation_id = ? AND user_id = ?
                """)) {
            ps.setLong(1, group);
            ps.setLong(2, member);
            ps.executeUpdate();
        }
    }

    public void event(Connection c, long group, long actor, Long target, GroupEventKind kind,
                      String oldValue, String newValue) throws SQLException {
        try (var ps = c.prepareStatement("""
                INSERT INTO group_event (conversation_id, actor_id, target_user_id, type, old_value, new_value)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            ps.setLong(1, group);
            ps.setLong(2, actor);
            ps.setObject(3, target);
            ps.setString(4, kind.name());
            ps.setString(5, oldValue);
            ps.setString(6, newValue);
            ps.executeUpdate();
        }
    }
}
