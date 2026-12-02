package chatapp.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** SQL for {@code account_lock_log}. */
public final class LockLogDao {

    public void log(Connection c, long userId, long adminId, String action) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO account_lock_log (user_id, admin_id, action) VALUES (?, ?, ?)")) {
            ps.setLong(1, userId);
            ps.setLong(2, adminId);
            ps.setString(3, action); // LOCK or UNLOCK
            ps.executeUpdate();
        }
    }
}
