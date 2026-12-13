package chatapp.server.dao.user;

import java.sql.Connection;
import java.sql.SQLException;

public final class SpamDao {
    public boolean add(Connection c, long reporter, long sender, long message, String reason,
                       String reportedContent) throws SQLException {
        try (var ps = c.prepareStatement("""
                INSERT INTO spam_report (reporter_id, reported_user_id, message_id, reason, reported_content)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (reporter_id, message_id) DO NOTHING
                """)) {
            ps.setLong(1, reporter);
            ps.setLong(2, sender);
            ps.setLong(3, message);
            ps.setString(4, reason);
            ps.setString(5, reportedContent);
            return ps.executeUpdate() == 1;
        }
    }
}
