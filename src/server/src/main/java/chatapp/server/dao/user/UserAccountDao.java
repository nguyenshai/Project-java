package chatapp.server.dao.user;

import chatapp.common.dto.user.Views;
import chatapp.server.dao.Times;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Optional;

/** SQL the User service needs about accounts and sign-ins. Every method takes the caller's connection. */
public final class UserAccountDao {

    /** The profile of one account that is not deleted; empty when there is none. */
    public Optional<Views.Account> findProfile(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id, username, full_name, email, address, birth_date, gender, "
                + "created_at FROM user_account WHERE id = ? AND status <> 'DELETED'")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new Views.Account(rs.getLong("id"), rs.getString("username"), rs.getString("full_name"),
                        rs.getString("email"), rs.getString("address"), rs.getObject("birth_date", LocalDate.class),
                        rs.getString("gender"), Times.dateTime(rs, "created_at")));
            }
        }
    }

    /** One successful sign-in (F14). */
    public void insertLogin(Connection c, long userId) throws SQLException {
        insertEvent(c, "INSERT INTO login_history (user_id) VALUES (?)", userId);
    }

    /** One opening of the app (F20, F21). */
    public void insertAppOpen(Connection c, long userId) throws SQLException {
        insertEvent(c, "INSERT INTO app_open_event (user_id) VALUES (?)", userId);
    }

    private static void insertEvent(Connection c, String sql, long userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.executeUpdate();
        }
    }
}
