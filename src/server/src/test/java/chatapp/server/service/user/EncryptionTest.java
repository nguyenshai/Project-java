package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Encryption.Identity;
import chatapp.common.dto.user.Encryption.MemberKey;
import chatapp.common.dto.user.Encryption.WrappedKey;
import chatapp.common.net.RpcClient;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.TcpServer;
import chatapp.server.service.SignInGuard;
import org.junit.jupiter.api.Test;

import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EncryptionTest extends DbTestBase {
    private static final String WRAPPED = Base64.getEncoder().encodeToString(new byte[256]);

    @Test
    void sharesArePrivateAndMembershipChangesRotateTheSendingKey() throws Exception {
        var accounts = new AccountDao();
        var hub = new EventHub();
        var guard = new SignInGuard();
        var registry = new ServiceRegistry();
        registry.register(UserService.class, Role.USER,
                session -> new UserServiceImpl(session, db, accounts, hub, guard, 0));

        try (var server = new TcpServer(0, new Dispatcher(registry), hub)) {
            server.start();
            try (var first = new RpcClient("localhost", server.boundPort());
                 var second = new RpcClient("localhost", server.boundPort());
                 var third = new RpcClient("localhost", server.boundPort())) {
                UserService maya = first.service(UserService.class);
                UserService noah = second.service(UserService.class);
                UserService ava = third.service(UserService.class);
                long mayaId = maya.signIn("mayachen", "chatapp123").id();
                long noahId = noah.signIn("noahp", "chatapp123").id();
                long avaId = ava.signIn("avab", "chatapp123").id();

                long id = maya.createGroup("Secure group", List.of("noahp")).id();
                assertEquals(Code.FORBIDDEN,
                        assertThrows(ServiceException.class, () -> ava.groupEncryption(id)).code());
                assertThrows(ServiceException.class, () -> noah.enableGroupEncryption(id, 0, List.of()));
                var initial = maya.groupEncryption(id);
                assertTrue(maya.enableGroupEncryption(id, initial.version(),
                        initial.members().stream().map(EncryptionTest::wrap).toList()).encrypted());
                assertEquals(1, noah.groupEncryption(id).ownShares().size());
                assertTrue(noah.groupEncryption(id).members().isEmpty());
                assertThrows(ServiceException.class, () -> maya.send(id, "Never persist plaintext"));
                assertThrows(ServiceException.class, () -> maya.suggest(id));

                String ciphertext = Base64.getEncoder().encodeToString(new byte[48]);
                var message = noah.sendEncrypted(id, 1, ciphertext);
                assertEquals(Integer.valueOf(1), message.keyVersion());
                assertEquals(ciphertext, maya.messages(id).getLast().text());
                maya.reportEncryptedSpam(id, message.id(), "Spam", "Decrypted quote");
                assertEquals("Decrypted quote", reportedContent(message.id()));

                MemberKey avaKey = maya.inviteEncryptionKey(id, "avab");
                maya.addEncryptedMember(id, "avab", 1, wrap(avaKey));
                assertEquals(1, ava.groupEncryption(id).ownShares().size());

                var noahIdentity = noah.encryptionIdentity();
                var newIdentity = newIdentity(noahIdentity);
                noah.saveEncryptionIdentity(noahIdentity.publicKey(), newIdentity);
                assertTrue(noah.groupEncryption(id).ownShares().isEmpty());
                assertThrows(ServiceException.class, () -> noah.sendEncrypted(id, 1, ciphertext));
                assertEquals(List.of(new MemberKey(noahId, newIdentity.publicKey())), maya.groupEncryption(id).missing());
                maya.shareGroupEncryption(id, 1, maya.groupEncryption(id).missing().stream()
                        .map(EncryptionTest::wrap).toList());
                assertEquals(1, noah.groupEncryption(id).ownShares().size());

                assertThrows(ServiceException.class, () -> maya.removeMember(id, noahId));
                var remaining = maya.groupEncryption(id).members().stream()
                        .filter(key -> key.userId() != noahId).map(EncryptionTest::wrap).toList();
                maya.removeEncryptedMember(id, noahId, 1, remaining);
                assertEquals(List.of(mayaId, avaId), maya.groupEncryption(id).members().stream()
                        .map(MemberKey::userId).toList());
                assertEquals(2, ava.groupEncryption(id).version());
                assertThrows(ServiceException.class, () -> maya.sendEncrypted(id, 1, ciphertext));
                assertThrows(ServiceException.class, () -> noah.sendEncrypted(id, 2, ciphertext));
                assertEquals(Code.FORBIDDEN,
                        assertThrows(ServiceException.class, () -> noah.groupEncryption(id)).code());
                assertEquals(Integer.valueOf(2), maya.sendEncrypted(id, 2, ciphertext).keyVersion());

                assertFalse(maya.setEncrypted(id, false).encrypted());
                assertNull(maya.send(id, "Now plain").keyVersion());
                assertThrows(ServiceException.class, () -> maya.sendEncrypted(id, 2, ciphertext));
            }
        }
    }

    private static WrappedKey wrap(MemberKey key) {
        return new WrappedKey(key.userId(), key.publicKey(), WRAPPED);
    }

    private static Identity newIdentity(Identity old) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String key = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPublic().getEncoded());
        return new Identity(key, old.encryptedPrivateKey(), old.salt());
    }

    private String reportedContent(long id) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT reported_content FROM spam_report WHERE message_id = ?")) {
                ps.setLong(1, id);
                try (var rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    return rs.getString(1);
                }
            }
        });
    }
}
