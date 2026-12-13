package chatapp.server.dao.user;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

public final class PasswordResetDao {
    public record Recipient(long id, String email, String username, String fullName) {}

    /** Locks the account until the reset finishes so another password write cannot interleave. */
    public Optional<Recipient> findActiveForUpdate(Connection c, String email) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT id, email, username, full_name FROM user_account
                WHERE lower(email) = lower(?) AND status = 'ACTIVE' AND system_role = 'USER'
                FOR UPDATE
                """)) {
            ps.setString(1, email);
            try (var rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new Recipient(rs.getLong("id"), rs.getString("email"),
                        rs.getString("username"), rs.getString("full_name"))) : Optional.empty();
            }
        }
    }
}
