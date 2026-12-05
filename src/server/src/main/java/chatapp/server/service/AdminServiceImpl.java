package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.admin.ActivityRow;
import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.dto.admin.FriendCountRow;
import chatapp.common.dto.admin.FriendOfFriendRow;
import chatapp.common.dto.admin.Overview;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.GroupDetail;
import chatapp.common.dto.admin.GroupEventRow;
import chatapp.common.dto.admin.GroupMemberRow;
import chatapp.common.dto.admin.GroupRow;
import chatapp.common.dto.admin.LoginEvent;
import chatapp.common.dto.admin.LockEvent;
import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.ReportDetail;
import chatapp.common.dto.admin.ReportRow;
import chatapp.common.dto.admin.SignInRow;
import chatapp.common.dto.admin.UserDetail;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.service.AdminService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.AnalyticsDao;
import chatapp.server.dao.Db;
import chatapp.server.dao.GroupDao;
import chatapp.server.dao.HistoryDao;
import chatapp.server.dao.ReportDao;
import chatapp.server.model.Account;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.Session;

import java.time.LocalDate;
import java.util.List;

/** The administrator's service for one connection. */
public final class AdminServiceImpl implements AdminService {

    static final String WRONG = "Wrong username or password.";
    static final String LOCKED = "This account is locked.";
    static final String TOO_MANY = "Too many wrong tries from this computer. Wait "
            + SignInGuard.WINDOW.toMinutes() + " minutes and try again.";
    static final int MAX_FAILURES = SignInGuard.MAX_FAILURES;
    private static final long FAILURE_DELAY_MS = 300;

    /** Checked when the name is unknown, so "no such user" takes as long as "wrong password". */
    private static final class Dummy {
        static final String HASH = PasswordHasher.hash("not a real password");
    }

    private final Session session;
    private final Db db;
    private final AccountDao accounts;
    private final AdminUsers users;
    private final AdminHistory history;
    private final AdminGroups groups;
    private final AdminReports reports;
    private final AdminAnalytics analytics;
    private final long failureDelayMs;
    private final SignInGuard guard;

    /** {@code guard} is shared by every connection, so wrong tries are counted per IP address, not per connection. */
    public AdminServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard) {
        this(session, db, accounts, hub, guard, FAILURE_DELAY_MS);
    }

    /** For tests: a guard of its own and no delay after a wrong try. */
    AdminServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, long failureDelayMs) {
        this(session, db, accounts, hub, new SignInGuard(), failureDelayMs);
    }

    AdminServiceImpl(Session session, Db db, AccountDao accounts, EventHub hub, SignInGuard guard, long failureDelayMs) {
        this.guard = guard;
        this.session = session;
        this.db = db;
        this.accounts = accounts;
        this.users = new AdminUsers(session, db, accounts, hub);
        this.history = new AdminHistory(db, new HistoryDao());
        this.groups = new AdminGroups(db, new GroupDao());
        this.reports = new AdminReports(db, new ReportDao(), users);
        this.analytics = new AdminAnalytics(db, new AnalyticsDao());
        this.failureDelayMs = failureDelayMs;
    }

    @Override
    public AdminProfile signIn(String username, String password) {
        if (guard.blocked(session.address())) {
            session.closeAfterReply();
            throw new ServiceException(TOO_MANY);
        }
        Account account = username == null || username.isBlank() ? null
                : db.read(c -> accounts.findByUsername(c, username.strip())).orElse(null);
        boolean passwordOk = PasswordHasher.matches(password, account == null ? Dummy.HASH : account.passwordHash());
        if (account == null || !passwordOk || account.role() != Role.ADMIN) {
            throw failed();
        }
        if (account.status() != Account.Status.ACTIVE) {
            throw new ServiceException(Code.ACCOUNT_LOCKED, LOCKED); // only after the right password
        }
        guard.succeeded(session.address());
        session.signIn(account.id(), Role.ADMIN);
        return new AdminProfile(account.id(), account.username(), account.fullName());
    }

    @Override
    public void signOut() {
        session.signOut();
    }

    // ---- Users (F13): the rules live in AdminUsers ----

    @Override
    public List<UserRow> listUsers(String query, AccountStatus status) {
        return users.list(query, status);
    }

    @Override
    public UserDetail getUser(long id) {
        return users.get(id);
    }

    @Override
    public UserDetail addUser(UserForm form) {
        return users.add(form);
    }

    @Override
    public UserDetail updateUser(long id, UserForm form) {
        return users.update(id, form);
    }

    @Override
    public void deleteUser(long id) {
        users.delete(id);
    }

    @Override
    public UserDetail lockUser(long id) {
        return users.lock(id);
    }

    @Override
    public UserDetail unlockUser(long id) {
        return users.unlock(id);
    }

    @Override
    public void setPassword(long id, String newPassword) {
        users.setPassword(id, newPassword);
    }

    @Override
    public List<LoginEvent> loginHistory(long id, LocalDate from, LocalDate toExclusive) {
        return users.loginHistory(id, from, toExclusive);
    }

    @Override
    public List<FriendRow> friends(long id) {
        return users.friends(id);
    }

    @Override
    public List<UserGroupRow> groupsOf(long id) {
        return users.groupsOf(id);
    }

    // ---- Account History (F14, F17): read only, in AdminHistory ----

    @Override
    public List<SignInRow> signIns(String query, LocalDate from, LocalDate toExclusive) {
        return history.signIns(query, from, toExclusive);
    }

    @Override
    public List<NewAccountRow> newAccounts(String query, LocalDate from, LocalDate toExclusive) {
        return history.newAccounts(query, from, toExclusive);
    }

    // ---- Chat Groups (F15): read only, in AdminGroups ----

    @Override
    public List<GroupRow> listGroups(String query) {
        return groups.list(query);
    }

    @Override
    public GroupDetail getGroup(long id) {
        return groups.get(id);
    }

    @Override
    public List<GroupMemberRow> groupMembers(long id) {
        return groups.members(id);
    }

    @Override
    public List<GroupEventRow> groupActivity(long id, LocalDate from, LocalDate toExclusive) {
        return groups.activity(id, from, toExclusive);
    }

    // ---- Spam Reports (F16): in AdminReports ----

    @Override
    public List<ReportRow> listReports(String query, LocalDate from, LocalDate toExclusive) {
        return reports.list(query, from, toExclusive);
    }

    @Override
    public List<ReportRow> reportsAbout(long userId, LocalDate from, LocalDate toExclusive) {
        return reports.about(userId, from, toExclusive);
    }

    @Override
    public ReportDetail getReport(long id) {
        return reports.get(id);
    }

    @Override
    public ReportDetail lockFromReport(long id) {
        return reports.lockFromReport(id);
    }

    @Override
    public List<LockEvent> lockHistory(long userId, LocalDate from, LocalDate toExclusive) {
        return reports.lockHistory(userId, from, toExclusive);
    }

    // ---- Analytics (F18-F21): read only, in AdminAnalytics ----

    @Override
    public Overview analyticsOverview(int year) {
        return analytics.overview(year);
    }

    @Override
    public List<FriendCountRow> friendCounts(String query) {
        return analytics.friendCounts(query);
    }

    @Override
    public List<FriendOfFriendRow> friendsOfFriends(long id) {
        return analytics.friendsOfFriends(id);
    }

    @Override
    public List<ActivityRow> activity(String query, LocalDate from, LocalDate toExclusive) {
        return analytics.activity(query, from, toExclusive);
    }

    private ServiceException failed() {
        if (guard.failed(session.address())) {
            session.closeAfterReply();
        }
        try {
            Thread.sleep(failureDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new ServiceException(WRONG);
    }
}
