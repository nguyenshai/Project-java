package chatapp.server.dao;

import chatapp.common.dto.admin.UserDetail;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.server.model.Account;
import chatapp.server.model.Account.Status;
import chatapp.server.network.Role;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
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

    // ---- Users managed by the administrator: system_role USER, not deleted ----

    private static final String USER_COLUMNS =
            "id, full_name, username, email, address, birth_date, gender, status, created_at";

    /** Users whose name or username contains the text (any case), newest first. Null status means all. */
    public List<UserRow> listUsers(Connection c, String query, AccountStatus status) throws SQLException {
        String text = query == null ? "" : query.strip();
        if (text.startsWith("@")) {
            text = text.substring(1);
        }
        String like = "%" + text.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        try (PreparedStatement ps = c.prepareStatement("SELECT " + USER_COLUMNS + " FROM user_account "
                + "WHERE system_role = 'USER' AND status <> 'DELETED' AND (?::varchar IS NULL OR status = ?) "
                + "AND (lower(full_name) LIKE ? ESCAPE '\\' OR lower(username) LIKE ? ESCAPE '\\') "
                + "ORDER BY created_at DESC, id DESC")) {
            String s = status == null ? null : status.name();
            ps.setString(1, s);
            ps.setString(2, s);
            ps.setString(3, like);
            ps.setString(4, like);
            List<UserRow> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new UserRow(rs.getLong("id"), rs.getString("full_name"), rs.getString("username"),
                            rs.getString("email"), AccountStatus.valueOf(rs.getString("status")),
                            Times.dateTime(rs, "created_at")));
                }
            }
            return rows;
        }
    }

    public Optional<UserDetail> findUser(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + USER_COLUMNS + " FROM user_account "
                + "WHERE id = ? AND system_role = 'USER' AND status <> 'DELETED'")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                java.sql.Date birth = rs.getDate("birth_date");
                return Optional.of(new UserDetail(rs.getLong("id"), rs.getString("full_name"),
                        rs.getString("username"), rs.getString("email"), rs.getString("address"),
                        birth == null ? null : birth.toLocalDate(), rs.getString("gender"),
                        AccountStatus.valueOf(rs.getString("status")), Times.dateTime(rs, "created_at")));
            }
        }
    }

    /** True when another account (not deleted, not {@code exceptId}) already uses the username, ignoring case. */
    public boolean usernameTaken(Connection c, String username, long exceptId) throws SQLException {
        return exists(c, "lower(username) = lower(?)", username, exceptId);
    }

    public boolean emailTaken(Connection c, String email, long exceptId) throws SQLException {
        return exists(c, "lower(email) = lower(?)", email, exceptId);
    }

    private static boolean exists(Connection c, String condition, String value, long exceptId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM user_account WHERE " + condition + " AND status <> 'DELETED' AND id <> ?")) {
            ps.setString(1, value);
            ps.setLong(2, exceptId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Inserts an active User account and returns its id. */
    public long insertUser(Connection c, UserForm f, String passwordHash) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO user_account (username, password_hash, full_name, "
                + "address, birth_date, gender, email) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id")) {
            ps.setString(1, f.username());
            ps.setString(2, passwordHash);
            ps.setString(3, f.fullName());
            ps.setString(4, f.address());
            ps.setObject(5, f.birthDate());
            ps.setString(6, f.gender());
            ps.setString(7, f.email());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void updateUser(Connection c, long id, UserForm f) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE user_account SET username = ?, full_name = ?, "
                + "address = ?, birth_date = ?, gender = ?, email = ? WHERE id = ?")) {
            ps.setString(1, f.username());
            ps.setString(2, f.fullName());
            ps.setString(3, f.address());
            ps.setObject(4, f.birthDate());
            ps.setString(5, f.gender());
            ps.setString(6, f.email());
            ps.setLong(7, id);
            ps.executeUpdate();
        }
    }

    /** Moves a User account from one status to another; false when it was not in the {@code from} status. */
    public boolean changeStatus(Connection c, long id, AccountStatus from, AccountStatus to) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE user_account SET status = ? WHERE id = ? AND status = ? AND system_role = 'USER'")) {
            ps.setString(1, to.name());
            ps.setLong(2, id);
            ps.setString(3, from.name());
            return ps.executeUpdate() == 1;
        }
    }

    /** Soft delete. False when the account was already deleted or is not a User. */
    public boolean softDelete(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE user_account SET status = 'DELETED', "
                + "deleted_at = now() WHERE id = ? AND status <> 'DELETED' AND system_role = 'USER'")) {
            ps.setLong(1, id);
            return ps.executeUpdate() == 1;
        }
    }

    public void setPasswordHash(Connection c, long id, String hash) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE user_account SET password_hash = ? WHERE id = ?")) {
            ps.setString(1, hash);
            ps.setLong(2, id);
            ps.executeUpdate();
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
