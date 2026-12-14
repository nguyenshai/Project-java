package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.dto.user.Encryption.GroupKeys;
import chatapp.common.dto.user.Encryption.Identity;
import chatapp.common.dto.user.Encryption.MemberKey;
import chatapp.common.dto.user.Encryption.WrappedKey;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.dto.user.Views.Group;
import chatapp.common.dto.user.Views.Message;
import chatapp.common.dto.user.Views.Person;
import chatapp.common.dto.user.Views.Request;
import chatapp.common.dto.user.Views.SearchHit;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import chatapp.server.dao.Times;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.Session;
import chatapp.server.service.SignInGuard;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * The User service for one connection. A thin facade: the rules live in the helper classes of this package
 * and execute their database work within the matching operation.
 */
public final class UserServiceImpl implements UserService {

    private static final long FAILURE_DELAY_MS = 300;

    private final Session session;
    private final AccountOps account;
    private final FriendOps friends;
    private final ChatOps chat;
    private final GroupOps groups;
    private final EncryptionOps encryption;
    private final PasswordReset passwordReset;
    private final ChatExtras chatExtras;
    private static final Assistant UNCONFIGURED_ASSISTANT = new LlmAssistant(null);

    /** {@code guard} is shared by every connection, so wrong tries are counted per IP address, not per connection. */
    public UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard) {
        this(session, db, accounts, hub, guard, FAILURE_DELAY_MS);
    }

    /** Configured integrations and rate limits are shared across the server's connections. */
    public static Function<Session, UserServiceImpl> factory(Db db, AccountDao accounts, EventHub hub,
                                                             SignInGuard guard) {
        UserSettings settings = UserSettings.load();
        PasswordReset reset = new PasswordReset(db, accounts, settings.mailer(), Clock.systemUTC());
        Assistant assistant = settings.assistant();
        hub.onDisconnect(new FriendOps(null, db, hub)::presenceChanged); // a closed app never calls signOut
        return session -> new UserServiceImpl(session, db, accounts, hub, guard, FAILURE_DELAY_MS, reset, assistant);
    }

    /** For tests: no delay after a wrong try. */
    UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard, long failureDelayMs) {
        this(session, db, accounts, hub, guard, failureDelayMs,
                new PasswordReset(db, accounts, new SmtpMailer(null), Clock.systemUTC()), UNCONFIGURED_ASSISTANT);
    }

    UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard,
                            long failureDelayMs, PasswordReset passwordReset, Assistant assistant) {
        this.passwordReset = passwordReset;
        this.session = session;
        this.account = new AccountOps(session, db, accounts, guard, failureDelayMs);
        this.friends = new FriendOps(session, db, hub);
        this.chat = new ChatOps(session, db, hub);
        this.chatExtras = new ChatExtras(session, db, chat, assistant);
        this.encryption = new EncryptionOps(db, session, hub);
        this.groups = new GroupOps(session, db, hub, accounts, encryption);
    }

    // ---- Account (F02): the rules live in AccountOps ----

    @Override
    public Account signIn(String username, String password) {
        Account signedIn = account.signIn(username, password);
        chat.deliverWaiting(signedIn.id());
        friends.presenceChanged(signedIn.id());
        return signedIn;
    }

    @Override
    public void signOut() {
        boolean wasUser = session.isSignedIn() && session.role() == Role.USER;
        long id = session.accountId();
        account.signOut();
        if (wasUser) {
            friends.presenceChanged(id);
        }
    }

    @Override
    public Account me() {
        return account.me();
    }

    @Override
    public Account register(String username, String fullName, String email, String address,
                            String birthDate, String gender, String password, String confirm) {
        Account created = account.register(username, fullName, email, address, birthDate, gender, password, confirm);
        friends.presenceChanged(created.id());
        return created;
    }

    @Override
    public Account updateProfile(String fullName, String email, String address, String birthDate, String gender) {
        return account.updateProfile(fullName, email, address, birthDate, gender);
    }

    @Override
    public void changePassword(String current, String password, String confirm) {
        account.changePassword(current, password, confirm);
    }

    // ---- Friends (F06-F09): the rules live in FriendOps ----

    @Override public List<Person> friends(String query) { return friends.friends(query); }
    @Override public List<Person> online(String query) { return friends.online(query); }
    @Override public List<Request> requests(String query) { return friends.requests(query); }
    @Override public List<Request> sent() { return friends.sent(); }
    @Override public List<Person> findPeople(String query) { return friends.findPeople(query); }
    @Override public void accept(long requestId) { friends.accept(requestId); }
    @Override public void acceptFrom(long personId) { friends.acceptFrom(personId); }
    @Override public void decline(long requestId) { friends.decline(requestId); }
    @Override public void unfriend(long personId) { friends.unfriend(personId); }
    @Override public void block(long personId) { friends.block(personId); }
    @Override public void sendRequest(long personId) { friends.sendRequest(personId); }

    // ---- Chat (F11a-g): the rules live in ChatOps ----

    @Override public List<Chat> chats(String query) { return chat.chats(query); }
    @Override public Chat chat(long chatId) { return chat.chat(chatId); }
    @Override public Chat chatWith(long personId) { return chat.chatWith(personId); }
    @Override public List<Message> messages(long chatId) { return chat.messages(chatId); }
    @Override public Message send(long chatId, String text) { return chat.send(chatId, text); }
    @Override public void delete(long chatId, Collection<Long> messageIds) { chat.delete(chatId, messageIds); }
    @Override public void clearHistory(long chatId) { chat.clearHistory(chatId); }
    @Override public List<SearchHit> search(long chatId, String query) { return chat.search(chatId, query); }
    @Override public List<SearchHit> searchAll(String query) { return chat.searchAll(query); }

    @Override
    public LocalDate today() {
        return LocalDate.now(Times.ZONE);
    }

    @Override public String resetPassword(String email) { return passwordReset.reset(email); }

    // ---- Chat assistant and moderation (F10, F11h) ----

    @Override public List<String> suggest(long chatId) { return chatExtras.suggest(chatId); }
    @Override public String improve(long chatId, String draft, String tone) { return chatExtras.improve(chatId, draft, tone); }
    @Override public void reportSpam(long messageId, String reason) { chatExtras.report(messageId, reason); }

    // ---- Groups (F12) ----

    @Override public List<Group> groups(String query) { return groups.groups(query); }
    @Override public Group group(long groupId) { return groups.group(groupId); }
    @Override public Group createGroup(String name, Collection<String> usernames) { return groups.create(name, usernames); }
    @Override public Group rename(long groupId, String name) { return groups.rename(groupId, name); }
    @Override public Group addMember(long groupId, String username) { return groups.add(groupId, username, null, null); }
    @Override public Group makeAdmin(long groupId, long userId) { return groups.promote(groupId, userId); }
    @Override public Group removeMember(long groupId, long userId) { return groups.remove(groupId, userId, null, null); }
    @Override public Group setEncrypted(long groupId, boolean encrypted) {
        if (encrypted) {
            throw new ServiceException("Enable encryption with wrapped keys for the group members.");
        }
        return groups.disableEncryption(groupId);
    }

    @Override public Identity encryptionIdentity() { return encryption.identity(); }
    @Override public void saveEncryptionIdentity(String previousPublicKey, Identity identity) {
        encryption.saveIdentity(previousPublicKey, identity);
    }
    @Override public GroupKeys groupEncryption(long groupId) { return groups.encryption(groupId); }
    @Override public MemberKey inviteEncryptionKey(long groupId, String username) {
        return groups.inviteKey(groupId, username);
    }

    @Override public Group enableGroupEncryption(long groupId, int version, List<WrappedKey> shares) {
        return groups.enableEncryption(groupId, version, shares);
    }
    @Override public Group addEncryptedMember(long groupId, String username, int version, WrappedKey share) {
        return groups.add(groupId, username, version, share);
    }
    @Override public Group removeEncryptedMember(long groupId, long userId, int version, List<WrappedKey> shares) {
        return groups.remove(groupId, userId, version, shares);
    }
    @Override public void shareGroupEncryption(long groupId, int version, List<WrappedKey> shares) {
        groups.shareEncryption(groupId, version, shares);
    }

    @Override public Message sendEncrypted(long chatId, int version, String ciphertext) {
        return chat.sendEncrypted(chatId, version, ciphertext);
    }
    @Override public void reportEncryptedSpam(long chatId, long messageId, String reason, String plainText) {
        chatExtras.report(chatId, messageId, reason, plainText);
    }
}
