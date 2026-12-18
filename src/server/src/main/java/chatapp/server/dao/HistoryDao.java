package chatapp.server.dao;

import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.SignInRow;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Account History queries (read only): all User sign-ins and registrations in a period. Deleted accounts are kept
 * in the lists but masked (null name), and a search never matches them.
 */
public final class HistoryDao {

    /** At most {@code limit} rows, newest first. Ask for {@code cap + 1} to find out whether a list is too long. */
    public List<SignInRow> signIns(Connection c, String query, LocalDate from, LocalDate toExclusive, int limit)
            throws SQLException {
        String like = Sql.contains(query);
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT l.user_id, u.username, u.full_name, u.status = 'DELETED' AS deleted, l.logged_in_at "
                + "FROM login_history l JOIN user_account u ON u.id = l.user_id "
                + "WHERE u.system_role = 'USER' AND l.logged_in_at >= ? AND l.logged_in_at < ? "
                + "AND (u.status <> 'DELETED' OR ?) "
                + "AND (lower(u.full_name) LIKE ? ESCAPE '\\' OR lower(u.username) LIKE ? ESCAPE '\\') "
                + "ORDER BY l.logged_in_at DESC, l.id DESC LIMIT ?")) {
            ps.setObject(1, Times.startOf(from));
            ps.setObject(2, Times.startOf(toExclusive));
            ps.setBoolean(3, Sql.matchesAll(like));
            ps.setString(4, like);
            ps.setString(5, like);
            ps.setInt(6, limit);
            List<SignInRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    boolean deleted = rs.getBoolean("deleted");
                    out.add(new SignInRow(rs.getLong("user_id"), deleted ? null : rs.getString("username"),
                            deleted ? null : rs.getString("full_name"), deleted, Times.dateTime(rs, "logged_in_at")));
                }
            }
            return out;
        }
    }

    public List<NewAccountRow> newAccounts(Connection c, String query, LocalDate from, LocalDate toExclusive, int limit)
            throws SQLException {
        String like = Sql.contains(query);
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, username, full_name, email, status = 'DELETED' AS deleted, created_at FROM user_account "
                + "WHERE system_role = 'USER' AND created_at >= ? AND created_at < ? "
                + "AND (status <> 'DELETED' OR ?) "
                + "AND (lower(full_name) LIKE ? ESCAPE '\\' OR lower(username) LIKE ? ESCAPE '\\' "
                + "OR lower(email) LIKE ? ESCAPE '\\') "
                + "ORDER BY created_at DESC, id DESC LIMIT ?")) {
            ps.setObject(1, Times.startOf(from));
            ps.setObject(2, Times.startOf(toExclusive));
            ps.setBoolean(3, Sql.matchesAll(like));
            ps.setString(4, like);
            ps.setString(5, like);
            ps.setString(6, like);
            ps.setInt(7, limit);
            List<NewAccountRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    boolean deleted = rs.getBoolean("deleted");
                    out.add(new NewAccountRow(rs.getLong("id"), deleted ? null : rs.getString("username"),
                            deleted ? null : rs.getString("full_name"), deleted ? null : rs.getString("email"), deleted,
                            Times.dateTime(rs, "created_at")));
                }
            }
            return out;
        }
    }
}
