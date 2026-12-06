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
import chatapp.server.network.Session;
import chatapp.server.service.SignInGuard;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * The User service for one connection. A thin facade: the rules live in the helper classes of this package
 * ({@link AccountOps} for sign in, sign out, "who am I", register, profile and password). Everything else is still a stub.
 */
public final class UserServiceImpl implements UserService {

    private static final long FAILURE_DELAY_MS = 300;

    private final AccountOps account;

    /** {@code guard} is shared by every connection, so wrong tries are counted per IP address, not per connection. */
    public UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard) {
        this(session, db, accounts, hub, guard, FAILURE_DELAY_MS);
    }

    /** For tests: no delay after a wrong try. */
    UserServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard, long failureDelayMs) {
        this.account = new AccountOps(session, db, accounts, guard, failureDelayMs);
    }

    // ---- Account (F02): the rules live in AccountOps ----

    @Override
    public Account signIn(String username, String password) {
        return account.signIn(username, password);
    }

    @Override
    public void signOut() {
        account.signOut();
    }

    @Override
    public Account me() {
        return account.me();
    }

    @Override
    public Account register(String username, String fullName, String email, String address,
                            String birthDate, String gender, String password, String confirm) {
        return account.register(username, fullName, email, address, birthDate, gender, password, confirm);
    }

    @Override
    public Account updateProfile(String fullName, String email, String address, String birthDate, String gender) {
        return account.updateProfile(fullName, email, address, birthDate, gender);
    }

    @Override
    public void changePassword(String current, String password, String confirm) {
        account.changePassword(current, password, confirm);
    }

    @Override
    public LocalDate today() {
        return LocalDate.now(Times.ZONE);
    }

    // ======================================================================================================
    // TODO H4-H10: replace. Temporary stubs: lists are empty, everything else says "not available yet".
    // Delete each stub as its real method is written.
    // ======================================================================================================

    @Override public List<Person> friends(String query) { return List.of(); }
    @Override public List<Person> online(String query) { return List.of(); }
    @Override public List<Request> requests(String query) { return List.of(); }
    @Override public List<Request> sent() { return List.of(); }
    @Override public List<Person> findPeople(String query) { return List.of(); }
    @Override public List<Chat> chats(String query) { return List.of(); }
    @Override public List<Message> messages(long chatId) { return List.of(); }
    @Override public List<SearchHit> search(long chatId, String query) { return List.of(); }
    @Override public List<SearchHit> searchAll(String query) { return List.of(); }
    @Override public List<String> suggest(long chatId) { return List.of(); }
    @Override public List<Group> groups(String query) { return List.of(); }

    @Override public String resetPassword(String email) { throw notYet(); }
    @Override public void accept(long requestId) { throw notYet(); }
    @Override public void acceptFrom(long personId) { throw notYet(); }
    @Override public void decline(long requestId) { throw notYet(); }
    @Override public void unfriend(long personId) { throw notYet(); }
    @Override public void block(long personId) { throw notYet(); }
    @Override public void sendRequest(long personId) { throw notYet(); }
    @Override public Chat chat(long chatId) { throw notYet(); }
    @Override public Chat chatWith(long personId) { throw notYet(); }
    @Override public Message send(long chatId, String text) { throw notYet(); }
    @Override public void delete(long chatId, Collection<Long> messageIds) { throw notYet(); }
    @Override public void clearHistory(long chatId) { throw notYet(); }
    @Override public String improve(long chatId, String draft, String tone) { throw notYet(); }
    @Override public void reportSpam(long messageId, String reason) { throw notYet(); }
    @Override public Group group(long groupId) { throw notYet(); }
    @Override public Group createGroup(String name, Collection<String> usernames) { throw notYet(); }
    @Override public Group rename(long groupId, String name) { throw notYet(); }
    @Override public Group addMember(long groupId, String username) { throw notYet(); }
    @Override public Group makeAdmin(long groupId, long userId) { throw notYet(); }
    @Override public Group removeMember(long groupId, long userId) { throw notYet(); }
    @Override public Group setEncrypted(long groupId, boolean encrypted) { throw notYet(); }

    private static ServiceException notYet() {
        return new ServiceException(Code.SERVER, "This feature is not available yet.");
    }
}
