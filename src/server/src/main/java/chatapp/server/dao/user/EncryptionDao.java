package chatapp.server.dao.user;

import chatapp.common.dto.user.Encryption.Identity;
import chatapp.common.dto.user.Encryption.MemberKey;
import chatapp.common.dto.user.Encryption.VersionedKey;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Stores envelopes only. The server never holds a plaintext private or group key. */
public final class EncryptionDao {
    public boolean lockAccount(Connection c, long user) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT id FROM user_account WHERE id = ? AND status = 'ACTIVE' AND system_role = 'USER' FOR UPDATE
                """)) {
            ps.setLong(1, user);
            try (var rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public Identity identity(Connection c, long user) throws SQLException {
        try (var ps = c.prepareStatement(
                "SELECT public_key, encrypted_private_key, key_salt FROM user_key WHERE user_id = ?")) {
            ps.setLong(1, user);
            try (var rs = ps.executeQuery()) {
                return rs.next() ? new Identity(rs.getString(1), rs.getString(2), rs.getString(3)) : null;
            }
        }
    }

    public String publicKey(Connection c, long user, boolean lock) throws SQLException {
        String sql = "SELECT public_key FROM user_key WHERE user_id = ?" + (lock ? " FOR SHARE" : "");
        try (var ps = c.prepareStatement(sql)) {
            ps.setLong(1, user);
            try (var rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public void saveIdentity(Connection c, long user, Identity key) throws SQLException {
        try (var ps = c.prepareStatement("""
                INSERT INTO user_key (user_id, public_key, encrypted_private_key, key_salt) VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET public_key = excluded.public_key,
                    encrypted_private_key = excluded.encrypted_private_key, key_salt = excluded.key_salt
                """)) {
            ps.setLong(1, user);
            ps.setString(2, key.publicKey());
            ps.setString(3, key.encryptedPrivateKey());
            ps.setString(4, key.salt());
            ps.executeUpdate();
        }
    }

    public void clearShares(Connection c, long user) throws SQLException {
        try (var ps = c.prepareStatement("DELETE FROM group_key_share WHERE user_id = ?")) {
            ps.setLong(1, user);
            ps.executeUpdate();
        }
    }

    public int version(Connection c, long group) throws SQLException {
        try (var ps = c.prepareStatement("SELECT coalesce(max(key_version), 0) FROM group_key WHERE conversation_id = ?")) {
            ps.setLong(1, group);
            try (var rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    public List<MemberKey> members(Connection c, long group) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT m.user_id, k.public_key
                FROM conversation_member m JOIN user_account u ON u.id = m.user_id
                LEFT JOIN user_key k ON k.user_id = m.user_id
                WHERE m.conversation_id = ? AND m.left_at IS NULL AND u.status <> 'DELETED'
                ORDER BY m.user_id
                """)) {
            ps.setLong(1, group);
            try (var rs = ps.executeQuery()) {
                List<MemberKey> rows = new ArrayList<>();
                while (rs.next()) rows.add(new MemberKey(rs.getLong(1), rs.getString(2)));
                return rows;
            }
        }
    }

    public List<Long> adminsOfEncryptedGroups(Connection c, long user, long group) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT member.user_id
                FROM conversation_member member JOIN conversation c ON c.id = member.conversation_id
                JOIN conversation_member mine ON mine.conversation_id = c.id
                WHERE c.id = ? AND mine.user_id = ? AND mine.left_at IS NULL AND c.is_encrypted
                    AND member.left_at IS NULL AND member.member_role = 'ADMIN'
                """)) {
            ps.setLong(1, group);
            ps.setLong(2, user);
            try (var rs = ps.executeQuery()) {
                List<Long> rows = new ArrayList<>();
                while (rs.next()) rows.add(rs.getLong(1));
                return rows;
            }
        }
    }

    public List<Long> encryptedGroups(Connection c, long user) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT m.conversation_id FROM conversation_member m JOIN conversation c ON c.id = m.conversation_id
                WHERE m.user_id = ? AND m.left_at IS NULL AND c.is_encrypted
                """)) {
            ps.setLong(1, user);
            try (var rs = ps.executeQuery()) {
                List<Long> rows = new ArrayList<>();
                while (rs.next()) rows.add(rs.getLong(1));
                return rows;
            }
        }
    }

    public List<VersionedKey> ownShares(Connection c, long group, long user) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT s.key_version, s.wrapped_key
                FROM group_key_share s JOIN conversation_member m
                  ON m.conversation_id = s.conversation_id AND m.user_id = s.user_id
                WHERE s.conversation_id = ? AND s.user_id = ? AND m.left_at IS NULL
                ORDER BY s.key_version
                """)) {
            ps.setLong(1, group);
            ps.setLong(2, user);
            try (var rs = ps.executeQuery()) {
                List<VersionedKey> rows = new ArrayList<>();
                while (rs.next()) rows.add(new VersionedKey(rs.getInt(1), rs.getString(2)));
                return rows;
            }
        }
    }

    public List<Long> sharedWith(Connection c, long group, int version) throws SQLException {
        try (var ps = c.prepareStatement(
                "SELECT user_id FROM group_key_share WHERE conversation_id = ? AND key_version = ?")) {
            ps.setLong(1, group);
            ps.setInt(2, version);
            try (var rs = ps.executeQuery()) {
                List<Long> rows = new ArrayList<>();
                while (rs.next()) rows.add(rs.getLong(1));
                return rows;
            }
        }
    }

    public void createVersion(Connection c, long group, int version, long user) throws SQLException {
        try (var ps = c.prepareStatement(
                "INSERT INTO group_key (conversation_id, key_version, created_by_id) VALUES (?, ?, ?)")) {
            ps.setLong(1, group);
            ps.setInt(2, version);
            ps.setLong(3, user);
            ps.executeUpdate();
        }
    }

    public void share(Connection c, long group, int version, long user, String ciphertext) throws SQLException {
        try (var ps = c.prepareStatement("""
                INSERT INTO group_key_share (conversation_id, key_version, user_id, wrapped_key) VALUES (?, ?, ?, ?)
                ON CONFLICT (conversation_id, key_version, user_id) DO NOTHING
                """)) {
            ps.setLong(1, group);
            ps.setInt(2, version);
            ps.setLong(3, user);
            ps.setString(4, ciphertext);
            ps.executeUpdate();
        }
    }

    public void setEncrypted(Connection c, long group, boolean encrypted) throws SQLException {
        try (var ps = c.prepareStatement("UPDATE conversation SET is_encrypted = ? WHERE id = ?")) {
            ps.setBoolean(1, encrypted);
            ps.setLong(2, group);
            ps.executeUpdate();
        }
    }
}
