package chatapp.server.dao;

import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.LoginEvent;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.enums.AccountStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** What a user has done: sign-ins, friendships and group memberships (read only). */
public final class UserActivityDao {

    /** Sign-ins with {@code from <= time < toExclusive} (days in the reporting zone), newest first. */
    public List<LoginEvent> loginHistory(Connection c, long userId, LocalDate from, LocalDate toExclusive)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT logged_in_at FROM login_history "
                + "WHERE user_id = ? AND logged_in_at >= ? AND logged_in_at < ? ORDER BY logged_in_at DESC, id DESC")) {
            ps.setLong(1, userId);
            ps.setObject(2, Times.startOf(from));
            ps.setObject(3, Times.startOf(toExclusive));
            List<LoginEvent> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new LoginEvent(Times.dateTime(rs, "logged_in_at")));
                }
            }
            return out;
        }
    }

    /** Friends of the user (a friendship row stores the smaller id first), deleted accounts left out. */
    public List<FriendRow> friends(Connection c, long userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT u.id, u.full_name, u.username, u.email, u.status, f.created_at FROM friendship f "
                + "JOIN user_account u ON u.id = CASE WHEN f.user_id1 = ? THEN f.user_id2 ELSE f.user_id1 END "
                + "WHERE (f.user_id1 = ? OR f.user_id2 = ?) AND u.status <> 'DELETED' "
                + "ORDER BY lower(u.full_name), u.id")) {
            ps.setLong(1, userId);
            ps.setLong(2, userId);
            ps.setLong(3, userId);
            List<FriendRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new FriendRow(rs.getLong("id"), rs.getString("full_name"), rs.getString("username"),
                            rs.getString("email"), AccountStatus.valueOf(rs.getString("status")),
                            Times.date(rs, "created_at")));
                }
            }
            return out;
        }
    }

    /** Groups the user belongs to now, with the number of current members (deleted accounts not counted). */
    public List<UserGroupRow> groupsOf(Connection c, long userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT c.id, c.group_name, c.created_at, m.member_role, m.joined_at, "
                + "(SELECT count(*) FROM conversation_member x JOIN user_account a ON a.id = x.user_id "
                + "  WHERE x.conversation_id = c.id AND x.left_at IS NULL AND a.status <> 'DELETED') AS members "
                + "FROM conversation_member m JOIN conversation c ON c.id = m.conversation_id "
                + "WHERE m.user_id = ? AND m.left_at IS NULL AND c.type = 'GROUP' "
                + "ORDER BY lower(c.group_name), c.id")) {
            ps.setLong(1, userId);
            List<UserGroupRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new UserGroupRow(rs.getLong("id"), rs.getString("group_name"), rs.getString("member_role"),
                            rs.getInt("members"), Times.date(rs, "created_at"), Times.date(rs, "joined_at")));
                }
            }
            return out;
        }
    }
}
