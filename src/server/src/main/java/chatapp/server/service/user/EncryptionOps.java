package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Encryption.GroupKeys;
import chatapp.common.dto.user.Encryption.Identity;
import chatapp.common.dto.user.Encryption.MemberKey;
import chatapp.common.dto.user.Encryption.WrappedKey;
import chatapp.common.net.ServerEvent;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.EncryptionDao;
import chatapp.server.dao.user.GroupDao.GroupRow;
import chatapp.server.network.EventHub;
import chatapp.server.network.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

final class EncryptionOps {
    private static final Logger LOG = LoggerFactory.getLogger(EncryptionOps.class);
    static final String STALE = "The group keys changed. Refresh the group and try again.";
    static final String MISSING = "A group member has no encryption key. Ask them to sign in first.";
    private static final int WRAPPED_BYTES = 256;
    private final Db db;
    private final Session session;
    private final EventHub hub;
    final EncryptionDao dao = new EncryptionDao();

    EncryptionOps(Db db, Session session, EventHub hub) {
        this.db = db;
        this.session = session;
        this.hub = hub;
    }

    Identity identity() {
        long user = AccountOps.requireUser(session);
        return db.read(c -> dao.identity(c, user));
    }

    void saveIdentity(String previous, Identity identity) {
        long user = AccountOps.requireUser(session);
        validateIdentity(identity);
        var affected = db.tx(c -> {
            if (!dao.lockAccount(c, user)) {
                throw new ServiceException(Code.FORBIDDEN, "This account is not active.");
            }
            String current = dao.publicKey(c, user, false);
            if (!Objects.equals(previous, current)) {
                throw new ServiceException("Your encryption key changed. Sign out and sign in again.");
            }
            dao.saveIdentity(c, user, identity);
            if (current != null && !current.equals(identity.publicKey())) {
                dao.clearShares(c, user);
            }
            return dao.encryptedGroups(c, user);
        });
        for (long id : affected) {
            try {
                var admins = db.read(c -> dao.adminsOfEncryptedGroups(c, user, id));
                hub.publish(admins, new ServerEvent(ServerEvent.Type.GROUP, id));
            } catch (RuntimeException e) {
                LOG.warn("Could not publish a key change: {}", e.getClass().getSimpleName());
            }
        }
    }

    private static void validateIdentity(Identity identity) {
        if (identity == null) {
            throw new ServiceException("Invalid encryption identity.");
        }
        try {
            byte[] key = envelope(identity.publicKey(), 256, 512);
            var publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(key));
            if (!(publicKey instanceof RSAPublicKey rsa) || rsa.getModulus().bitLength() != 2048) {
                throw new GeneralSecurityException();
            }
            envelope(identity.encryptedPrivateKey(), 256, 4_096);
            envelope(identity.salt(), 16, 16);
        } catch (GeneralSecurityException | ServiceException e) {
            throw new ServiceException("Invalid encryption identity.");
        }
    }

    GroupKeys state(Connection c, long me, GroupRow row) throws SQLException {
        int version = dao.version(c, row.id());
        List<MemberKey> members = row.admin() ? dao.members(c, row.id()) : List.of();
        List<MemberKey> missing = List.of();
        if (row.admin() && row.encrypted()) {
            var shared = new HashSet<>(dao.sharedWith(c, row.id(), version));
            missing = members.stream().filter(member -> !shared.contains(member.userId())
                    && member.publicKey() != null).toList();
        }
        return new GroupKeys(version, row.encrypted(), row.admin(), members, missing,
                dao.ownShares(c, row.id(), me));
    }

    void requireVersion(Connection c, long group, int expected) throws SQLException {
        if (dao.version(c, group) != expected) {
            throw new ServiceException(STALE);
        }
    }

    void rotate(Connection c, long group, long admin, int version, Long removed, List<WrappedKey> shares)
            throws SQLException {
        var members = dao.members(c, group).stream()
                .filter(member -> !Objects.equals(member.userId(), removed)).toList();
        if (shares == null || shares.size() != members.size() || members.isEmpty()) {
            throw new ServiceException(STALE);
        }
        var expected = new HashSet<Long>();
        for (MemberKey member : members) {
            if (member.publicKey() == null) {
                throw new ServiceException(MISSING);
            }
            expected.add(member.userId());
        }
        dao.createVersion(c, group, version, admin);
        for (WrappedKey share : shares) {
            if (share == null || !expected.remove(share.userId())) {
                throw new ServiceException(STALE);
            }
            storeShare(c, group, version, share.userId(), share);
        }
    }

    void storeShare(Connection c, long group, int version, long recipient, WrappedKey share) throws SQLException {
        String key = dao.publicKey(c, recipient, true);
        if (key == null) {
            throw new ServiceException(MISSING);
        }
        if (share == null || share.userId() != recipient || !key.equals(share.publicKey())) {
            throw new ServiceException(STALE);
        }
        envelope(share.ciphertext(), WRAPPED_BYTES, WRAPPED_BYTES);
        dao.share(c, group, version, recipient, share.ciphertext());
    }

    static byte[] envelope(String value, int minBytes, int maxBytes) {
        if (value == null || value.length() > ((maxBytes + 2) / 3) * 4) {
            throw new ServiceException("Invalid encrypted data.");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            throw new ServiceException("Invalid encrypted data.");
        }
        if (bytes.length < minBytes || bytes.length > maxBytes) {
            throw new ServiceException("Invalid encrypted data.");
        }
        return bytes;
    }
}
