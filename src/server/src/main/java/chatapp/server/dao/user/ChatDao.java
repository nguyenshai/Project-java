package chatapp.server.dao.user;

import chatapp.server.dao.Times;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * SQL for conversations and messages (F11a-g). Every method takes the caller's connection. A message is visible to a
 * person when they did not hide it and it is newer than the time they cleared their history.
 */
public final class ChatDao {

    /** Where I stand in a conversation. */
    public enum Standing { NONE, LEFT, ACTIVE }

    /**
     * One of my conversations with its other person (private chats) and its last visible message. {@code title} is
     * the group name, or the other person's name ("Deleted account" when that account is deleted).
     */
    public record ChatRow(long id, boolean group, String title, boolean encrypted, LocalDateTime createdAt,
                          Long otherId, String otherStatus, boolean youBlocked, boolean blockedYou,
                          Long lastSenderId, String lastSenderName, String lastText, Integer lastKeyVersion,
                          LocalDateTime lastSentAt) {
    }

    /** A message as stored; {@code senderName} is already "Deleted account" for a deleted sender. */
    public record MessageRow(long id, long conversationId, long senderId, String senderName, String text,
                             Integer keyVersion, LocalDateTime sentAt, LocalDateTime deliveredAt, boolean group,
                             boolean reportedByMe) {
    }

    public record HitRow(MessageRow message, String title) {
    }

    /** A waiting message that has just been delivered. */
    public record ContextLine(long senderId, String text) {}

    public record Delivered(long conversationId, long senderId) {
    }

    private static final String VISIBLE = "NOT EXISTS (SELECT 1 FROM hidden_message h WHERE h.user_id = me.user_id "
            + "AND h.message_id = m.id) AND (me.history_cleared_at IS NULL OR m.sent_at > me.history_cleared_at)";
    private static final String MESSAGE_COLUMNS = "m.id, m.conversation_id, m.sender_id, "
            + "CASE WHEN su.status = 'DELETED' THEN 'Deleted account' ELSE su.full_name END AS sender_name, "
            + "m.content, m.key_version, m.sent_at, m.delivered_at, (cv.type = 'GROUP') AS is_group, "
            + "EXISTS (SELECT 1 FROM spam_report s WHERE s.reporter_id = me.user_id AND s.message_id = m.id) AS reported";
    private static final String MESSAGE_FROM = " FROM message m JOIN conversation cv ON cv.id = m.conversation_id "
            + "JOIN user_account su ON su.id = m.sender_id "
            + "JOIN conversation_member me ON me.conversation_id = m.conversation_id AND me.user_id = ? ";
    private static final String TITLE = "CASE WHEN cv.type = 'GROUP' THEN cv.group_name "
            + "WHEN ou.status = 'DELETED' THEN 'Deleted account' ELSE ou.full_name END";
    private static final String OTHER = "LEFT JOIN conversation_member o ON o.conversation_id = cv.id AND cv.type = 'PRIVATE' "
            + "AND o.user_id <> me.user_id LEFT JOIN user_account ou ON ou.id = o.user_id ";
    private static final String MATCH = "lower(m.content) LIKE '%' || lower(?) || '%' ESCAPE '\\' ";

    // ------------------------------------------------------------------ membership and lists

    public Standing standing(Connection c, long chatId, long me) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT left_at IS NULL FROM conversation_member WHERE conversation_id = ? AND user_id = ?")) {
            ps.setLong(1, chatId);
            ps.setLong(2, me);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Standing.NONE;
                }
                return rs.getBoolean(1) ? Standing.ACTIVE : Standing.LEFT;
            }
        }
    }

    /**
     * My conversations that I am still in (or just {@code onlyChatId}), each with its last visible message: one query
     * for all of them. The caller sorts and filters.
     */
    public List<ChatRow> chats(Connection c, long me, Long onlyChatId) throws SQLException {
        String sql = "SELECT cv.id, (cv.type = 'GROUP') AS is_group, " + TITLE + " AS title, cv.is_encrypted, cv.created_at, "
                + "o.user_id AS other_id, ou.status AS other_status, "
                + "EXISTS (SELECT 1 FROM user_block b WHERE b.blocker_id = me.user_id AND b.blocked_user_id = o.user_id) AS you_blocked, "
                + "EXISTS (SELECT 1 FROM user_block b WHERE b.blocker_id = o.user_id AND b.blocked_user_id = me.user_id) AS blocked_you, "
                + "lm.sender_id AS last_sender_id, CASE WHEN lsu.status = 'DELETED' THEN 'Deleted account' ELSE lsu.full_name END "
                + "AS last_sender_name, lm.content AS last_text, lm.key_version AS last_key, lm.sent_at AS last_sent "
                + "FROM conversation_member me JOIN conversation cv ON cv.id = me.conversation_id " + OTHER
                + "LEFT JOIN LATERAL (SELECT m.sender_id, m.content, m.key_version, m.sent_at FROM message m "
                + "WHERE m.conversation_id = cv.id AND " + VISIBLE + " ORDER BY m.sent_at DESC, m.id DESC LIMIT 1) lm ON true "
                + "LEFT JOIN user_account lsu ON lsu.id = lm.sender_id "
                + "WHERE me.user_id = ? AND me.left_at IS NULL" + (onlyChatId == null ? "" : " AND cv.id = ?");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, me);
            if (onlyChatId != null) {
                ps.setLong(2, onlyChatId);
            }
            List<ChatRow> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new ChatRow(rs.getLong("id"), rs.getBoolean("is_group"), rs.getString("title"),
                            rs.getBoolean("is_encrypted"), Times.dateTime(rs, "created_at"), nullableLong(rs, "other_id"),
                            rs.getString("other_status"), rs.getBoolean("you_blocked"), rs.getBoolean("blocked_you"),
                            nullableLong(rs, "last_sender_id"), rs.getString("last_sender_name"), rs.getString("last_text"),
                            nullableInt(rs, "last_key"), Times.dateTime(rs, "last_sent")));
                }
            }
            return rows;
        }
    }

    // ------------------------------------------------------------------ messages

    /** The history I can see, oldest first. */
    /** The newest {@code limit} messages this person can see, oldest first. */
    public List<MessageRow> messages(Connection c, long me, long chatId, int limit) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + MESSAGE_COLUMNS + MESSAGE_FROM
                + "WHERE m.conversation_id = ? AND " + VISIBLE + " ORDER BY m.sent_at DESC, m.id DESC LIMIT ?")) {
            ps.setLong(1, me);
            ps.setLong(2, chatId);
            ps.setInt(3, limit);
            List<MessageRow> rows = messageRows(ps);
            Collections.reverse(rows);
            return rows;
        }
    }


    public Optional<MessageRow> visibleMessage(Connection c, long me, long messageId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + MESSAGE_COLUMNS + MESSAGE_FROM
                + "WHERE m.id = ? AND me.left_at IS NULL AND " + VISIBLE)) {
            ps.setLong(1, me);
            ps.setLong(2, messageId);
            return messageRows(ps).stream().findFirst();
        }
    }

    /** Bounded plain-text context. The current group flag is checked again in this query. */
    public List<ContextLine> recentPlain(Connection c, long me, long chatId, int limit) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT m.sender_id, m.content" + MESSAGE_FROM
                + "WHERE m.conversation_id = ? AND me.left_at IS NULL AND NOT cv.is_encrypted "
                + "AND m.key_version IS NULL AND " + VISIBLE + " ORDER BY m.sent_at DESC, m.id DESC LIMIT ?")) {
            ps.setLong(1, me);
            ps.setLong(2, chatId);
            ps.setInt(3, limit);
            List<ContextLine> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new ContextLine(rs.getLong("sender_id"), rs.getString("content")));
                }
            }
            return rows;
        }
    }

    /** One message by id, without the visibility rules (used for the message I have just stored). */
    public Optional<MessageRow> messageById(Connection c, long me, long messageId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + MESSAGE_COLUMNS + MESSAGE_FROM + "WHERE m.id = ?")) {
            ps.setLong(1, me);
            ps.setLong(2, messageId);
            return messageRows(ps).stream().findFirst();
        }
    }

    /**
     * Plain-text matches of the text, at most 200: in one conversation (oldest first) or, with a null
     * {@code chatId}, in all my active ones that are not encrypted (newest first).
     */
    public List<HitRow> search(Connection c, long me, Long chatId, String query) throws SQLException {
        String sql = "SELECT " + MESSAGE_COLUMNS + ", " + TITLE + " AS title" + MESSAGE_FROM + OTHER
                + "WHERE me.left_at IS NULL AND m.key_version IS NULL AND " + VISIBLE + " AND " + MATCH
                + (chatId == null ? "AND NOT cv.is_encrypted ORDER BY m.sent_at DESC, m.id DESC LIMIT 200"
                        : "AND m.conversation_id = ? ORDER BY m.sent_at DESC, m.id DESC LIMIT 200");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, me);
            ps.setString(2, SqlText.literal(query));
            if (chatId != null) {
                ps.setLong(3, chatId);
            }
            List<HitRow> hits = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    hits.add(new HitRow(messageRow(rs), rs.getString("title")));
                }
            }
            if (chatId != null) {
                Collections.reverse(hits); // the newest 200 were kept; one chat lists them oldest first
            }
            return hits;
        }
    }

    /** The ids among {@code ids} that are visible messages of this conversation for me. */
    public Set<Long> visibleIds(Connection c, long me, long chatId, Collection<Long> ids) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT m.id" + MESSAGE_FROM
                + "WHERE m.conversation_id = ? AND m.id = ANY (?) AND " + VISIBLE)) {
            ps.setLong(1, me);
            ps.setLong(2, chatId);
            ps.setArray(3, bigints(c, ids));
            Set<Long> found = new HashSet<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    found.add(rs.getLong(1));
                }
            }
            return found;
        }
    }

    /** Hides the messages from my history; hiding one twice changes nothing. */
    public void hide(Connection c, long me, Collection<Long> ids) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO hidden_message (user_id, message_id) "
                + "SELECT ?, x FROM unnest(?::bigint[]) AS x ON CONFLICT DO NOTHING")) {
            ps.setLong(1, me);
            ps.setArray(2, bigints(c, ids));
            ps.executeUpdate();
        }
    }

    public void clearHistory(Connection c, long me, long chatId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE conversation_member SET history_cleared_at = now() "
                + "WHERE conversation_id = ? AND user_id = ?")) {
            ps.setLong(1, chatId);
            ps.setLong(2, me);
            ps.executeUpdate();
        }
    }

    /** Stores a message; a private message that is delivered at once gets {@code delivered_at = sent_at}. */
    public long insertMessage(Connection c, long chatId, long senderId, String text, boolean deliveredNow, Integer keyVersion) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO message (conversation_id, sender_id, content, delivered_at, key_version) "
                + "VALUES (?, ?, ?, CASE WHEN ? THEN now() ELSE NULL END, ?) RETURNING id")) {
            ps.setLong(1, chatId);
            ps.setLong(2, senderId);
            ps.setString(3, text);
            ps.setBoolean(4, deliveredNow);
            ps.setObject(5, keyVersion);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public List<Long> activeMemberIds(Connection c, long chatId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT user_id FROM conversation_member WHERE conversation_id = ? AND left_at IS NULL")) {
            ps.setLong(1, chatId);
            List<Long> ids = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        }
    }

    // ------------------------------------------------------------------ private conversations

    /** Two calls for the same pair wait for each other until the first transaction ends. */
    public void lockPair(Connection c, long a, long b) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
            ps.setLong(1, (Math.min(a, b) << 32) ^ Math.max(a, b));
            ps.execute();
        }
    }

    public Optional<Long> findPrivate(Connection c, long a, long b) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT cv.id FROM conversation cv "
                + "JOIN conversation_member m1 ON m1.conversation_id = cv.id AND m1.user_id = ? "
                + "JOIN conversation_member m2 ON m2.conversation_id = cv.id AND m2.user_id = ? "
                + "WHERE cv.type = 'PRIVATE' ORDER BY cv.id LIMIT 1")) {
            ps.setLong(1, a);
            ps.setLong(2, b);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getLong(1)) : Optional.empty();
            }
        }
    }

    /** A new private conversation with both people as members. */
    public long insertPrivate(Connection c, long creator, long other) throws SQLException {
        long id;
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO conversation (type, creator_id) VALUES ('PRIVATE', ?) RETURNING id")) {
            ps.setLong(1, creator);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                id = rs.getLong(1);
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO conversation_member (conversation_id, user_id) VALUES (?, ?), (?, ?)")) {
            ps.setLong(1, id);
            ps.setLong(2, creator);
            ps.setLong(3, id);
            ps.setLong(4, other);
            ps.executeUpdate();
        }
        return id;
    }

    // ------------------------------------------------------------------ offline delivery

    /**
     * Marks as delivered every waiting message the other person sent me in my private conversations; returns which
     * conversation and sender each belonged to, so the senders can be told.
     */
    public List<Delivered> deliverWaiting(Connection c, long me) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE message m SET delivered_at = greatest(now(), m.sent_at) "
                + "FROM conversation cv WHERE cv.id = m.conversation_id AND cv.type = 'PRIVATE' "
                + "AND m.delivered_at IS NULL AND m.sender_id <> ? AND EXISTS (SELECT 1 FROM conversation_member x "
                + "WHERE x.conversation_id = m.conversation_id AND x.user_id = ?) RETURNING m.conversation_id, m.sender_id")) {
            ps.setLong(1, me);
            ps.setLong(2, me);
            List<Delivered> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Delivered d = new Delivered(rs.getLong(1), rs.getLong(2));
                    if (!rows.contains(d)) {
                        rows.add(d);
                    }
                }
            }
            return rows;
        }
    }

    // ------------------------------------------------------------------ helpers

    private static List<MessageRow> messageRows(PreparedStatement ps) throws SQLException {
        List<MessageRow> rows = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(messageRow(rs));
            }
        }
        return rows;
    }

    private static MessageRow messageRow(ResultSet rs) throws SQLException {
        return new MessageRow(rs.getLong("id"), rs.getLong("conversation_id"), rs.getLong("sender_id"),
                rs.getString("sender_name"), rs.getString("content"), nullableInt(rs, "key_version"),
                Times.dateTime(rs, "sent_at"), Times.dateTime(rs, "delivered_at"), rs.getBoolean("is_group"),
                rs.getBoolean("reported"));
    }

    private static Array bigints(Connection c, Collection<Long> ids) throws SQLException {
        return c.createArrayOf("bigint", ids.toArray());
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
