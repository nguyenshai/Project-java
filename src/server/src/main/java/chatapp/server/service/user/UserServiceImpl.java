package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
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
 * ({@link AccountOps} for sign in, sign out, "who am I", register, profile and password). Everything else is still a stub.
 */
public final class UserServiceImpl implements UserService {

    private static final long FAILURE_DELAY_MS = 300;

    private final Session session;
    private final AccountOps account;
    private final FriendOps friends;
    private final ChatOps chat;
    private final GroupOps groups;
    private final PasswordReset passwordReset;

    /** {@code guard} is shared by every connection, so wrong tries are counted per IP address, not per connection. */
    public UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard) {
        this(session, db, accounts, hub, guard, FAILURE_DELAY_MS);
    }

    /** Configured integrations and rate limits are shared across the server's connections. */
    public static Function<Session, UserServiceImpl> factory(Db db, AccountDao accounts, EventHub hub,
                                                             SignInGuard guard) {
        PasswordReset reset = new PasswordReset(db, accounts, UserSettings.load().mailer(), Clock.systemUTC());
        return session -> new UserServiceImpl(session, db, accounts, hub, guard, FAILURE_DELAY_MS, reset);
    }

    /** For tests: no delay after a wrong try. */
    UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard, long failureDelayMs) {
        this(session, db, accounts, hub, guard, failureDelayMs,
                new PasswordReset(db, accounts, new SmtpMailer(null), Clock.systemUTC()));
    }

    private UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard,
                            long failureDelayMs, PasswordReset passwordReset) {
        this.passwordReset = passwordReset;
        this.session = session;
        this.account = new AccountOps(session, db, accounts, guard, failureDelayMs);
        this.friends = new FriendOps(session, db, hub);
        this.chat = new ChatOps(session, db, hub);
        this.groups = new GroupOps(session, db, hub, accounts);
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

    // ======================================================================================================
    // TODO H4-H10: replace. Temporary stubs: lists are empty, everything else says "not available yet".
    // Delete each stub as its real method is written.
    // ======================================================================================================

    @Override public List<String> suggest(long chatId) { return List.of(); }
    @Override public List<Group> groups(String query) { return groups.groups(query); }

    @Override public String resetPassword(String email) { return passwordReset.reset(email); }
    @Override public String improve(long chatId, String draft, String tone) { throw notYet(); }
    @Override public void reportSpam(long messageId, String reason) { throw notYet(); }
    @Override public Group group(long groupId) { return groups.group(groupId); }
    @Override public Group createGroup(String name, Collection<String> usernames) { return groups.create(name, usernames); }
    @Override public Group rename(long groupId, String name) { return groups.rename(groupId, name); }
    @Override public Group addMember(long groupId, String username) { return groups.add(groupId, username); }
    @Override public Group makeAdmin(long groupId, long userId) { return groups.promote(groupId, userId); }
    @Override public Group removeMember(long groupId, long userId) { return groups.remove(groupId, userId); }
    @Override public Group setEncrypted(long groupId, boolean encrypted) { throw new ServiceException("Encryption is not available yet."); }

    private static ServiceException notYet() {
        return new ServiceException(Code.SERVER, "This feature is not available yet.");
    }
}
