package chatapp.user.crypto;

import chatapp.common.ServiceException;
import chatapp.common.dto.user.Encryption.GroupKeys;
import chatapp.common.dto.user.Encryption.Identity;
import chatapp.common.dto.user.Encryption.MemberKey;
import chatapp.common.dto.user.Encryption.WrappedKey;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.dto.user.Views.Group;
import chatapp.common.dto.user.Views.Message;
import chatapp.common.dto.user.Views.SearchHit;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.UserService;

import javax.crypto.SecretKey;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Adds local encryption to the network client. Ordinary calls keep the same UserService contract. */
public final class EncryptingUserService implements AutoCloseable {
    private static final String UNREADABLE = "Encrypted message unavailable";
    private static final String NO_KEY = "The group key is unavailable. Ask a group admin to share it.";
    private static final int MAX_MESSAGE = 2_000;
    private static final int MAX_RESULTS = 200;
    private static final System.Logger LOG = System.getLogger(EncryptingUserService.class.getName());
    private static final Comparator<SearchHit> HIT_ORDER = Comparator
            .comparing((SearchHit hit) -> hit.message().sentAt())
            .thenComparingLong(hit -> hit.message().id());

    private final UserService remote;
    private final UserService proxy;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("group-key-sharing").factory());
    private volatile LocalIdentity local;

    private record LocalIdentity(String publicKey, PrivateKey privateKey) {}

    public EncryptingUserService(UserService remote) {
        this.remote = remote;
        this.proxy = (UserService) Proxy.newProxyInstance(UserService.class.getClassLoader(),
                new Class<?>[]{UserService.class}, this::invoke);
    }

    public UserService service() {
        return proxy;
    }

    private Object invoke(Object self, Method method, Object[] args) throws Throwable {
        if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
                case "equals" -> self == args[0];
                case "hashCode" -> System.identityHashCode(self);
                default -> "UserService (group encryption)";
            };
        }

        return switch (method.getName()) {
            case "signIn" -> signedIn(remote.signIn((String) args[0], (String) args[1]), (String) args[1]);
            case "register" -> signedIn((Account) callRemote(method, args), (String) args[6]);
            case "signOut" -> {
                local = null;
                remote.signOut();
                yield null;
            }
            case "changePassword" -> {
                changePassword((String) args[0], (String) args[1], (String) args[2]);
                yield null;
            }
            case "messages" -> messages((long) args[0]);
            case "send" -> send((long) args[0], (String) args[1]);
            case "search" -> search((long) args[0], (String) args[1]);
            case "searchAll" -> searchAll((String) args[0]);
            case "setEncrypted" -> setEncrypted((long) args[0], (boolean) args[1]);
            case "addMember" -> addMember((long) args[0], (String) args[1]);
            case "removeMember" -> removeMember((long) args[0], (long) args[1]);
            case "reportEncryptedSpam" -> {
                reportEncrypted((long) args[0], (long) args[1], (String) args[2]);
                yield null;
            }
            default -> callRemote(method, args);
        };
    }

    private Object callRemote(Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(remote, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private Account signedIn(Account account, String password) {
        local = null;
        char[] access = password.toCharArray();
        try {
            Identity stored = remote.encryptionIdentity();
            if (stored != null) {
                try {
                    local = open(stored, access);
                } catch (GeneralSecurityException e) {
                    // A reset or administrator password change can make the former key unreadable.
                }
            }
            if (local == null) {
                var keyPair = GroupCrypto.newIdentity();
                String publicKey = GroupCrypto.encodePublicKey(keyPair.getPublic());
                Identity fresh = seal(publicKey, keyPair.getPrivate(), access);
                try {
                    remote.saveEncryptionIdentity(stored == null ? null : stored.publicKey(), fresh);
                    local = new LocalIdentity(publicKey, keyPair.getPrivate());
                } catch (ServiceException e) {
                    Identity concurrent = remote.encryptionIdentity();
                    if (concurrent == null) throw e;
                    local = open(concurrent, access);
                }
            }
        } catch (GeneralSecurityException | ServiceException e) {
            LOG.log(System.Logger.Level.WARNING, "The local encryption identity could not be opened or saved.");
        } finally {
            Arrays.fill(access, '\0');
        }
        LocalIdentity ready = local;
        if (ready != null && !worker.isShutdown()) {
            worker.submit(() -> {
                try {
                    for (Group group : remote.groups("")) {
                        if (ready != local) return;
                        if (group.meAdmin() && group.encrypted()) repair(group.id(), ready);
                    }
                } catch (ServiceException e) {
                    LOG.log(System.Logger.Level.DEBUG, "Group key sharing was deferred.");
                }
            });
        }
        return account;
    }

    private static LocalIdentity open(Identity identity, char[] password) throws GeneralSecurityException {
        return new LocalIdentity(identity.publicKey(), GroupCrypto.open(
                new GroupCrypto.SealedPrivateKey(identity.encryptedPrivateKey(), identity.salt()), password));
    }

    private static Identity seal(String publicKey, PrivateKey privateKey, char[] password)
            throws GeneralSecurityException {
        var sealed = GroupCrypto.seal(privateKey, password);
        return new Identity(publicKey, sealed.ciphertext(), sealed.salt());
    }

    private void changePassword(String current, String password, String confirm) {
        remote.changePassword(current, password, confirm);
        LocalIdentity identity = local;
        if (identity == null) return;
        char[] access = password.toCharArray();
        try {
            remote.saveEncryptionIdentity(identity.publicKey(), seal(identity.publicKey(), identity.privateKey(), access));
        } catch (GeneralSecurityException | ServiceException e) {
            LOG.log(System.Logger.Level.WARNING, "The password changed but the encryption identity could not be resealed.");
        } finally {
            Arrays.fill(access, '\0');
        }
    }

    private List<Message> messages(long id) {
        List<Message> raw = remote.messages(id);
        if (raw.stream().noneMatch(message -> message.keyVersion() != null)) {
            return raw;
        }
        Map<Integer, SecretKey> keys = availableKeys(id);
        return raw.stream().map(message -> decode(message, keys)
                .orElseGet(() -> withText(message, UNREADABLE))).toList();
    }

    private Map<Integer, SecretKey> availableKeys(long id) {
        LocalIdentity identity = local;
        return identity == null ? Map.of() : availableKeys(remote.groupEncryption(id), identity);
    }

    private static Map<Integer, SecretKey> availableKeys(GroupKeys group, LocalIdentity identity) {
        Map<Integer, SecretKey> result = new HashMap<>();
        for (var share : group.ownShares()) {
            try {
                result.put(share.version(), GroupCrypto.unwrap(share.ciphertext(), identity.privateKey()));
            } catch (GeneralSecurityException e) {
                // A missing, stale or corrupted share makes messages for this version unavailable.
            }
        }
        return result;
    }

    private static SecretKey currentKey(GroupKeys group, LocalIdentity identity) {
        if (identity != null) {
            for (var share : group.ownShares()) {
                if (share.version() == group.version()) {
                    try {
                        return GroupCrypto.unwrap(share.ciphertext(), identity.privateKey());
                    } catch (GeneralSecurityException e) {
                        break;
                    }
                }
            }
        }
        throw new ServiceException(NO_KEY);
    }

    private static Optional<Message> decode(Message message, Map<Integer, SecretKey> keys) {
        if (message.keyVersion() == null) return Optional.of(message);
        SecretKey key = keys.get(message.keyVersion());
        if (key == null) return Optional.empty();
        try {
            return Optional.of(withText(message, GroupCrypto.decryptMessage(key, message.text())));
        } catch (GeneralSecurityException e) {
            return Optional.empty();
        }
    }

    private static Message withText(Message message, String text) {
        return new Message(message.id(), message.conversationId(), message.senderId(), message.senderName(),
                message.mine(), text, message.encrypted(), message.sentAt(), message.deliveredAt(),
                message.delivery(), message.reportedByMe(), message.keyVersion());
    }

    private Message send(long id, String text) {
        if (!remote.chat(id).encrypted()) return remote.send(id, text);
        if (text == null || text.isBlank()) throw new ServiceException("Type a message first.");
        String body = text.strip();
        if (body.codePointCount(0, body.length()) > MAX_MESSAGE) {
            throw new ServiceException("Messages can be at most " + MAX_MESSAGE + " characters.");
        }
        if (body.indexOf(0) >= 0) {
            throw new ServiceException("This message contains a character that can't be stored.");
        }
        GroupKeys group = remote.groupEncryption(id);
        SecretKey key = currentKey(group, local);
        try {
            Message encrypted = remote.sendEncrypted(id, group.version(), GroupCrypto.encryptMessage(key, body));
            return withText(encrypted, body);
        } catch (GeneralSecurityException e) {
            throw new ServiceException("Could not encrypt the message.");
        }
    }

    private List<SearchHit> search(long id, String query) {
        if (query == null || query.isBlank()) return List.of();
        Chat chat = remote.chat(id);
        if (!chat.group()) return remote.search(id, query);
        GroupKeys group = remote.groupEncryption(id);
        if (group.version() == 0) return remote.search(id, query);
        return localHits(chat, group, query, true).stream().sorted(HIT_ORDER.reversed()).limit(MAX_RESULTS)
                .toList().reversed(); // the newest 200, listed oldest first
    }

    private List<SearchHit> searchAll(String query) {
        if (query == null || query.isBlank()) return List.of();
        List<SearchHit> hits = new ArrayList<>(remote.searchAll(query));
        for (Chat chat : remote.chats("")) {
            if (!chat.group()) continue;
            GroupKeys group = remote.groupEncryption(chat.id());
            if (group.version() > 0) {
                hits.addAll(localHits(chat, group, query, chat.encrypted()));
            }
        }
        return hits.stream().sorted(HIT_ORDER.reversed()).limit(MAX_RESULTS).toList();
    }

    private List<SearchHit> localHits(Chat chat, GroupKeys group, String query, boolean includePlain) {
        LocalIdentity identity = local;
        Map<Integer, SecretKey> keys = identity == null ? Map.of() : availableKeys(group, identity);
        String needle = query.strip().toLowerCase(Locale.ROOT);
        return remote.messages(chat.id()).stream().filter(message -> includePlain || message.keyVersion() != null)
                .map(message -> decode(message, keys)).flatMap(Optional::stream)
                .filter(message -> message.text().toLowerCase(Locale.ROOT).contains(needle))
                .map(message -> new SearchHit(chat.id(), chat.title(), message)).toList();
    }

    private void reportEncrypted(long chat, long id, String reason) {
        Message encrypted = remote.messages(chat).stream().filter(message -> message.id() == id).findFirst()
                .orElseThrow(() -> new ServiceException("That message is no longer in this chat."));
        if (encrypted.keyVersion() == null) {
            throw new ServiceException("That message is not encrypted.");
        }
        Message decoded = decode(encrypted, availableKeys(chat)).orElseThrow(() -> new ServiceException(NO_KEY));
        remote.reportEncryptedSpam(chat, id, reason, decoded.text());
    }

    private Group setEncrypted(long id, boolean enabled) {
        if (!enabled) return remote.setEncrypted(id, false);
        GroupKeys group = remote.groupEncryption(id);
        if (!group.admin()) throw new ServiceException("Only group admins can change encryption.");
        if (group.encrypted()) return remote.group(id);
        return remote.enableGroupEncryption(id, group.version(), newShares(group.members()));
    }

    private Group addMember(long id, String username) {
        GroupKeys group = remote.groupEncryption(id);
        if (!group.encrypted()) return remote.addMember(id, username);
        MemberKey recipient = remote.inviteEncryptionKey(id, username);
        SecretKey key = currentKey(group, local);
        return remote.addEncryptedMember(id, username, group.version(), wrap(key, recipient));
    }

    private Group removeMember(long id, long user) {
        GroupKeys group = remote.groupEncryption(id);
        if (!group.encrypted()) return remote.removeMember(id, user);
        if (!group.admin()) throw new ServiceException("Only group admins can remove members.");
        if (remote.me().id() == user) throw new ServiceException("You can't remove yourself.");
        var remaining = group.members().stream().filter(member -> member.userId() != user).toList();
        return remote.removeEncryptedMember(id, user, group.version(), newShares(remaining));
    }

    private static List<WrappedKey> newShares(List<MemberKey> members) {
        try {
            SecretKey key = GroupCrypto.newGroupKey();
            return members.stream().map(member -> wrap(key, member)).toList();
        } catch (GeneralSecurityException e) {
            throw new ServiceException("Could not create a group key.");
        }
    }

    private static WrappedKey wrap(SecretKey key, MemberKey recipient) {
        if (recipient.publicKey() == null) {
            throw new ServiceException("A group member has no encryption key. Ask them to sign in first.");
        }
        try {
            return new WrappedKey(recipient.userId(), recipient.publicKey(),
                    GroupCrypto.wrap(key, GroupCrypto.decodePublicKey(recipient.publicKey())));
        } catch (GeneralSecurityException e) {
            throw new ServiceException("Could not share the group key.");
        }
    }

    /** Called on the network reader. Sharing uses a worker so it can call back through RPC. */
    public void onEvent(ServerEvent event) {
        switch (event.type()) {
            case ACCOUNT_LOCKED, ACCOUNT_DELETED, DISCONNECTED -> local = null;
            case GROUP -> {
                long id = event.targetId();
                LocalIdentity identity = local;
                if (identity != null && !worker.isShutdown()) {
                    worker.submit(() -> repair(id, identity));
                }
            }
            default -> { }
        }
    }

    private void repair(long id, LocalIdentity identity) {
        try {
            if (local != identity) return;
            GroupKeys group = remote.groupEncryption(id);
            if (!group.encrypted() || !group.admin() || group.missing().isEmpty()) return;
            SecretKey key = currentKey(group, identity);
            List<WrappedKey> shares = group.missing().stream().map(member -> wrap(key, member)).toList();
            if (local == identity) remote.shareGroupEncryption(id, group.version(), shares);
        } catch (ServiceException e) {
            LOG.log(System.Logger.Level.DEBUG, "Group key sharing was deferred.");
        }
    }

    @Override public void close() {
        local = null;
        worker.shutdownNow();
    }
}
