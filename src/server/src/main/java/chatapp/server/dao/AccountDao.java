package chatapp.server.dao;

import chatapp.server.model.Account;
import chatapp.server.model.Account.Status;
import chatapp.server.network.Role;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/** SQL for {@code user_account}. Every method takes the caller's connection, so callers choose the transaction. */
public final class AccountDao {

    private static final String COLUMNS = "id, username, password_hash, full_name, system_role, status";

    /** Case-insensitive, and never a deleted account (matches the unique index on lower(username)). */
    public Optional<Account> findByUsername(Connection c, String username) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT " + COLUMNS + " FROM user_account WHERE lower(username) = lower(?) AND status <> 'DELETED'")) {
            ps.setString(1, username);
            return one(ps);
        }
    }

    public Optional<Account> findById(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM user_account WHERE id = ?")) {
            ps.setLong(1, id);
            return one(ps);
        }
    }

    private static Optional<Account> one(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(new Account(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"),
                    rs.getString("full_name"), Role.valueOf(rs.getString("system_role")),
                    Status.valueOf(rs.getString("status"))));
        }
    }
}
