package chatapp.server.dao;

import chatapp.common.dto.admin.LockEvent;
import chatapp.common.dto.admin.ReportDetail;
import chatapp.common.dto.admin.ReportRow;
import chatapp.common.enums.AccountStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Spam report queries for the administrator (read only). Deleted accounts are masked, and the content of an
 * encrypted message is never selected: only the reporter's own copy is returned for it.
 */
public final class ReportDao {

    private static final String PEOPLE = "r.id, r.created_at, r.reason, "
            + "ru.id AS d_id, ru.username AS d_user, ru.full_name AS d_name, ru.email AS d_email, ru.status = 'DELETED' AS d_del, ru.status AS d_status, "
            + "rp.id AS p_id, rp.username AS p_user, rp.full_name AS p_name, rp.status = 'DELETED' AS p_del ";
    private static final String JOINS = "FROM spam_report r JOIN user_account ru ON ru.id = r.reported_user_id "
            + "JOIN user_account rp ON rp.id = r.reporter_id ";

    /** At most {@code limit} rows, newest first. Ask for {@code cap + 1} to find out whether a list is too long. */
    public List<ReportRow> list(Connection c, String query, LocalDate from, LocalDate toExclusive, int limit)
            throws SQLException {
        return list(c, query, null, from, toExclusive, limit);
    }

    /** The reports about one account (deleted or not), at most {@code limit} rows, newest first. */
    public List<ReportRow> about(Connection c, long userId, LocalDate from, LocalDate toExclusive, int limit)
            throws SQLException {
        return list(c, null, userId, from, toExclusive, limit);
    }

    private List<ReportRow> list(Connection c, String query, Long userId, LocalDate from, LocalDate toExclusive,
            int limit) throws SQLException {
        String like = Sql.contains(query);
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT " + PEOPLE + ", (SELECT count(*) FROM account_lock_log l WHERE l.user_id = r.reported_user_id "
                + "AND l.action = 'LOCK' AND l.created_at >= ? AND l.created_at < ?) AS locks " + JOINS
                + "WHERE r.created_at >= ? AND r.created_at < ? AND (ru.status <> 'DELETED' OR ?) "
                + "AND (lower(ru.full_name) LIKE ? ESCAPE '\\' OR lower(ru.username) LIKE ? ESCAPE '\\' "
                + "OR lower(ru.email) LIKE ? ESCAPE '\\') "
                + (userId == null ? "" : "AND r.reported_user_id = ? ")
                + "ORDER BY r.created_at DESC, r.id DESC LIMIT ?")) {
            var start = Times.startOf(from);
            var end = Times.startOf(toExclusive);
            ps.setObject(1, start);
            ps.setObject(2, end);
            ps.setObject(3, start);
            ps.setObject(4, end);
            ps.setBoolean(5, Sql.matchesAll(like));
            ps.setString(6, like);
            ps.setString(7, like);
            ps.setString(8, like);
            int next = 9;
            if (userId != null) {
                ps.setLong(next++, userId);
            }
            ps.setInt(next, limit);
            List<ReportRow> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new ReportRow(rs.getLong("id"), Times.dateTime(rs, "created_at"), GroupDao.person(rs, "d"),
                            rs.getBoolean("d_del") ? null : rs.getString("d_email"), GroupDao.person(rs, "p"),
                            rs.getString("reason"), status(rs), rs.getInt("locks")));
                }
            }
            return out;
        }
    }

    /** The reported account's status; null when it is deleted. */
    private static AccountStatus status(ResultSet rs) throws SQLException {
        String status = rs.getString("d_status");
        return status.equals("DELETED") ? null : AccountStatus.valueOf(status);
    }

    public Optional<ReportDetail> find(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT " + PEOPLE + ", m.key_version IS NOT NULL AS encrypted, "
                + "CASE WHEN m.key_version IS NULL THEN left(m.content, " + (GroupDao.MAX_TEXT + 1) + ") "
                + "ELSE left(r.reported_content, " + (GroupDao.MAX_TEXT + 1) + ") END AS body "
                + JOINS + "JOIN message m ON m.id = r.message_id WHERE r.id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ReportDetail(rs.getLong("id"), Times.dateTime(rs, "created_at"),
                        GroupDao.person(rs, "d"), GroupDao.person(rs, "p"), status(rs),
                        rs.getString("reason"), GroupDao.shorten(rs.getString("body")), rs.getBoolean("encrypted")));
            }
        }
    }

    public List<LockEvent> lockHistory(Connection c, long userId, LocalDate from, LocalDate toExclusive)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT l.created_at, l.action, a.id AS a_id, a.username AS a_user, a.full_name AS a_name, "
                + "a.status = 'DELETED' AS a_del FROM account_lock_log l LEFT JOIN user_account a ON a.id = l.admin_id "
                + "WHERE l.user_id = ? AND l.created_at >= ? AND l.created_at < ? ORDER BY l.created_at DESC, l.id DESC")) {
            ps.setLong(1, userId);
            ps.setObject(2, Times.startOf(from));
            ps.setObject(3, Times.startOf(toExclusive));
            List<LockEvent> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new LockEvent(Times.dateTime(rs, "created_at"), rs.getString("action"),
                            GroupDao.person(rs, "a")));
                }
            }
            return out;
        }
    }
}
