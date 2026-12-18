package chatapp.common.service;

import chatapp.common.ServiceException;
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
import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.LockEvent;
import chatapp.common.dto.admin.ReportDetail;
import chatapp.common.dto.admin.ReportRow;
import chatapp.common.dto.admin.SignInRow;
import chatapp.common.dto.admin.UserDetail;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.net.Anonymous;

import java.time.LocalDate;
import java.util.List;

/**
 * Everything the Admin client may ask of the server. Every method except {@link #signIn} needs a signed-in
 * administrator; the server checks that, not the client. More methods are added in T6 and later.
 */
public interface AdminService {

    /**
     * Signs in an administrator. Wrong password, unknown name and a non-administrator account all fail with the
     * same message (a deleted account counts as unknown), so the answer does not reveal which accounts exist. A
     * locked administrator who gave the right password gets {@code ACCOUNT_LOCKED}. After five wrong tries on one
     * connection the server closes it.
     *
     * @throws ServiceException {@code RULE} (wrong sign-in or too many tries) or {@code ACCOUNT_LOCKED}
     */
    @Anonymous
    AdminProfile signIn(String username, String password);

    /** Ends the administrator session on this connection. */
    void signOut();

    // ---- Users (F13). Only User accounts are managed here; administrators never appear. ----

    /**
     * Users whose name or username contains {@code query} (any letter case; null or blank means everyone),
     * newest first. {@code status} is null for all, or ACTIVE or LOCKED. Deleted accounts are never listed.
     */
    List<UserRow> listUsers(String query, AccountStatus status);

    /** @throws chatapp.common.ServiceException {@code RULE} when the user does not exist or was deleted */
    UserDetail getUser(long id);

    /**
     * Adds an active user. The server checks every field and reports the failures by field name
     * ({@code fullName, username, email, birthDate, gender, password}) in {@code ServiceException.fieldErrors()}.
     */
    UserDetail addUser(UserForm form);

    /** Same checks as {@link #addUser}, except the password, which is ignored here (use {@link #setPassword}). */
    UserDetail updateUser(long id, UserForm form);

    /** Soft delete: the username becomes free again, and the user's open connections are closed. */
    void deleteUser(long id);

    /** Locks an active user, logs it, and closes the user's open connections. */
    UserDetail lockUser(long id);

    /** Unlocks a locked user and logs it. */
    UserDetail unlockUser(long id);

    /** Sets a new password (at least 8 characters). The user's open connections stay open. */
    void setPassword(long id, String newPassword);

    /** Sign-ins with {@code from <= time < toExclusive}, newest first. */
    List<LoginEvent> loginHistory(long id, LocalDate from, LocalDate toExclusive);

    /** Friends of the user, by name. Deleted accounts are left out. */
    List<FriendRow> friends(long id);

    /** Groups the user is a current member of, by name. */
    List<UserGroupRow> groupsOf(long id);

    // ---- Account History (F14, F17). Deleted accounts stay in the lists, masked (see SignInRow). ----

    /**
     * Sign-ins of Users with {@code from <= time < toExclusive}, newest first. {@code query} (null or blank for all)
     * matches name or username; deleted accounts are not searchable.
     *
     * @throws chatapp.common.ServiceException {@code RULE} for a bad period or more than 20,000 results
     */
    List<SignInRow> signIns(String query, LocalDate from, LocalDate toExclusive);

    /** Users who registered with {@code from <= created < toExclusive}, newest first; same rules as {@link #signIns}. */
    List<NewAccountRow> newAccounts(String query, LocalDate from, LocalDate toExclusive);

    // ---- Chat Groups (F15), read only. ----

    /** Groups whose name contains {@code query} (null or blank for all), newest first. */
    List<GroupRow> listGroups(String query);

    /** @throws chatapp.common.ServiceException {@code RULE} when the group does not exist */
    GroupDetail getGroup(long id);

    /** Current members, by name; left members and deleted accounts are left out. */
    List<GroupMemberRow> groupMembers(long id);

    /**
     * Messages and group events with {@code from <= time < toExclusive}, newest first. Encrypted messages have no text.
     *
     * @throws chatapp.common.ServiceException {@code RULE} for a bad period, an unknown group, or more than 20,000 rows
     */
    List<GroupEventRow> groupActivity(long id, LocalDate from, LocalDate toExclusive);

    // ---- Spam Reports (F16). ----

    /**
     * Reports made with {@code from <= time < toExclusive}, newest first. {@code query} matches the reported
     * account's username, full name or email (null or blank for all); deleted accounts never match.
     *
     * @throws chatapp.common.ServiceException {@code RULE} for a bad period or more than 20,000 rows
     */
    List<ReportRow> listReports(String query, LocalDate from, LocalDate toExclusive);

    /**
     * The reports about one account with {@code from <= time < toExclusive}, newest first. The 20,000-row cap
     * counts only this account's reports.
     *
     * @throws chatapp.common.ServiceException {@code RULE} for a bad period or more than 20,000 rows
     */
    List<ReportRow> reportsAbout(long userId, LocalDate from, LocalDate toExclusive);

    /** @throws chatapp.common.ServiceException {@code RULE} when the report does not exist */
    ReportDetail getReport(long id);

    /**
     * Locks the reported account and stores the report in the lock log. The account's open connections are closed.
     *
     * @throws chatapp.common.ServiceException {@code RULE} when the report is gone or the account is not active
     */
    ReportDetail lockFromReport(long id);

    /** Lock and unlock actions on one account with {@code from <= time < toExclusive}, newest first. */
    List<LockEvent> lockHistory(long userId, LocalDate from, LocalDate toExclusive);

    // ---- Analytics (F18-F21), read only. ----

    /**
     * The monthly figures and the totals of a calendar year.
     *
     * @throws chatapp.common.ServiceException {@code RULE} for a year outside 1900 to 2200
     */
    Overview analyticsOverview(int year);

    /** Existing Users whose name or username contains {@code query} (null or blank for all), by name. */
    List<FriendCountRow> friendCounts(String query);

    /**
     * The friends of the user's friends, by name.
     *
     * @throws chatapp.common.ServiceException {@code RULE} when the user does not exist
     */
    List<FriendOfFriendRow> friendsOfFriends(long id);

    /**
     * Existing Users with some activity in {@code from <= time < toExclusive}, by name; {@code query} works as in
     * {@link #friendCounts}.
     *
     * @throws chatapp.common.ServiceException {@code RULE} for a bad period
     */
    List<ActivityRow> activity(String query, LocalDate from, LocalDate toExclusive);
}
