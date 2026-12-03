package chatapp.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;

/** SQL for {@code account_lock_log}. */
public final class LockLogDao {

    public void log(Connection c, long userId, long adminId, String action) throws SQLException {
        log(c, userId, adminId, action, null);
    }

    /** {@code reportId} is the spam report a lock was made from, or null. */
    public void log(Connection c, long userId, long adminId, String action, Long reportId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO account_lock_log (user_id, admin_id, action, spam_report_id) VALUES (?, ?, ?, ?)")) {
            ps.setLong(1, userId);
            ps.setLong(2, adminId);
            ps.setString(3, action); // LOCK or UNLOCK
            if (reportId == null) {
                ps.setNull(4, Types.BIGINT);
            } else {
                ps.setLong(4, reportId);
            }
            ps.executeUpdate();
        }
    }
}
