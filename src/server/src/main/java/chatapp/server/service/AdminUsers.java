package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.FriendRow;
import chatapp.common.dto.admin.LoginEvent;
import chatapp.common.dto.admin.UserDetail;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.admin.UserGroupRow;
import chatapp.common.dto.admin.UserRow;
import chatapp.common.enums.AccountStatus;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import chatapp.server.dao.LockLogDao;
import chatapp.server.dao.Times;
import chatapp.server.dao.UserActivityDao;
import chatapp.server.network.EventHub;
import chatapp.server.network.Session;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The Users part of the administrator's service (F13): rules, transactions and who must be told. */
final class AdminUsers {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AdminUsers.class);

    static final int MIN_PASSWORD = 8;
    private static final int MAX_PASSWORD = 128; // hashing is slow on purpose: do not let huge inputs in
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._]{3,30}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final Set<String> GENDERS = Set.of("Male", "Female", "Other");
    private static final LocalDate EARLIEST_BIRTH = LocalDate.of(1900, 1, 1);
    private static final String GONE = "This user does not exist any more.";

    private final Session session;
    private final Db db;
    private final AccountDao accounts;
    private final LockLogDao lockLog = new LockLogDao();
    private final UserActivityDao activity = new UserActivityDao();
    private final EventHub hub;

    AdminUsers(Session session, Db db, AccountDao accounts, EventHub hub) {
        this.session = session;
        this.db = db;
        this.accounts = accounts;
        this.hub = hub;
    }

    List<UserRow> list(String query, AccountStatus status) {
        return db.read(c -> accounts.listUsers(c, query, status));
    }

    UserDetail get(long id) {
        return db.read(c -> find(c, id));
    }

    UserDetail add(UserForm raw) {
        UserForm form = clean(raw);
        Map<String, String> errors = check(form, true);
        if (!errors.isEmpty()) {
            throw new ServiceException(errors);
        }
        String hash = PasswordHasher.hash(form.password()); // slow: done before a connection is opened
        return db.tx(c -> {
            rejectDuplicates(c, form, 0);
            try {
                return find(c, accounts.insertUser(c, form, hash));
            } catch (SQLException e) {
                throw conflict(e);
            }
        });
    }

    UserDetail update(long id, UserForm raw) {
        UserForm form = clean(raw);
        Map<String, String> errors = check(form, false);
        if (!errors.isEmpty()) {
            throw new ServiceException(errors);
        }
        return db.tx(c -> {
            find(c, id);
            rejectDuplicates(c, form, id);
            try {
                accounts.updateUser(c, id, form);
            } catch (SQLException e) {
                throw conflict(e);
            }
            return find(c, id);
        });
    }

    void delete(long id) {
        db.tx(c -> {
            find(c, id);
            if (!accounts.softDelete(c, id)) {
                throw new ServiceException(GONE);
            }
            return null;
        });
        hub.kick(id, new ServerEvent(Type.ACCOUNT_DELETED, id)); // after the commit, so nobody sees a half change
    }

    UserDetail lock(long id) {
        return lock(id, null);
    }

    /** {@code reportId} is the spam report the lock is made from, or null. */
    UserDetail lock(long id, Long reportId) {
        UserDetail user = db.tx(c -> {
            find(c, id);
            if (!accounts.changeStatus(c, id, AccountStatus.ACTIVE, AccountStatus.LOCKED)) {
                throw new ServiceException("This account is already locked.");
            }
            lockLog.log(c, id, session.accountId(), "LOCK", reportId);
            return find(c, id);
        });
        hub.kick(id, new ServerEvent(Type.ACCOUNT_LOCKED, id));
        return user;
    }

    UserDetail unlock(long id) {
        return db.tx(c -> {
            find(c, id);
            if (!accounts.changeStatus(c, id, AccountStatus.LOCKED, AccountStatus.ACTIVE)) {
                throw new ServiceException("This account is not locked.");
            }
            lockLog.log(c, id, session.accountId(), "UNLOCK");
            return find(c, id);
        });
    }

    void setPassword(long id, String newPassword) {
        String problem = passwordProblem(newPassword);
        if (problem != null) {
            throw new ServiceException("password", problem);
        }
        String hash = PasswordHasher.hash(newPassword);
        db.tx(c -> {
            find(c, id);
            accounts.setPasswordHash(c, id, hash);
            return null;
        });
    }

    List<LoginEvent> loginHistory(long id, LocalDate from, LocalDate toExclusive) {
        if (from == null || toExclusive == null || !from.isBefore(toExclusive)) {
            throw new ServiceException("Choose a period that starts before it ends.");
        }
        return db.read(c -> {
            find(c, id);
            return activity.loginHistory(c, id, from, toExclusive);
        });
    }

    List<FriendRow> friends(long id) {
        return db.read(c -> {
            find(c, id);
            return activity.friends(c, id);
        });
    }

    List<UserGroupRow> groupsOf(long id) {
        return db.read(c -> {
            find(c, id);
            return activity.groupsOf(c, id);
        });
    }

    // ---- helpers ----

    private UserDetail find(Connection c, long id) throws SQLException {
        return accounts.findUser(c, id).orElseThrow(() -> new ServiceException(GONE));
    }

    private void rejectDuplicates(Connection c, UserForm f, long exceptId) throws SQLException {
        Map<String, String> errors = new LinkedHashMap<>();
        if (accounts.usernameTaken(c, f.username(), exceptId)) {
            errors.put("username", "This username is already in use.");
        }
        if (accounts.emailTaken(c, f.email(), exceptId)) {
            errors.put("email", "This email is already in use.");
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(errors);
        }
    }

    /** Two requests can pass the duplicate check together; the unique index then decides. */
    private static ServiceException conflict(SQLException e) {
        if ("23505".equals(e.getSQLState())) {
            return EMAIL_INDEX.equals(constraintOf(e))
                    ? new ServiceException("email", "This email is already in use.")
                    : new ServiceException("username", "This username is already in use.");
        }
        LOG.error("Database error while saving a user", e); // Db.tx only logs what reaches it
        return new ServiceException(chatapp.common.ServiceException.Code.SERVER, Db.GENERIC);
    }

    private static final String EMAIL_INDEX = "user_account_email_uk";

    /**
     * The violated constraint's name. PostgreSQL sends it as its own field, which does not depend on the server's
     * language ({@code lc_messages}); the message text is only a fallback, for a server that leaves the field out.
     */
    private static String constraintOf(SQLException e) {
        if (e instanceof org.postgresql.util.PSQLException p && p.getServerErrorMessage() != null
                && p.getServerErrorMessage().getConstraint() != null) {
            return p.getServerErrorMessage().getConstraint();
        }
        return String.valueOf(e.getMessage()).contains("\"" + EMAIL_INDEX + "\"") ? EMAIL_INDEX : null;
    }

    private static UserForm clean(UserForm f) {
        if (f == null) {
            throw new ServiceException("Fill in the form.");
        }
        return new UserForm(strip(f.fullName()), strip(f.username()), strip(f.email()), blankToNull(f.address()),
                f.birthDate(), strip(f.gender()), f.password());
    }

    private static Map<String, String> check(UserForm f, boolean adding) {
        Map<String, String> e = new LinkedHashMap<>();
        if (f.fullName().isEmpty() || f.fullName().length() > 100) {
            e.put("fullName", "Enter a full name of up to 100 characters.");
        }
        if (!USERNAME.matcher(f.username()).matches()) {
            e.put("username", "Use 3 to 30 letters, digits, dots or underscores.");
        }
        if (f.email().length() > 254 || !EMAIL.matcher(f.email()).matches()) {
            e.put("email", "Enter a valid email address.");
        }
        if (f.address() != null && f.address().length() > 255) {
            e.put("address", "The address can have up to 255 characters.");
        }
        if (f.birthDate() != null && (f.birthDate().isBefore(EARLIEST_BIRTH)
                || f.birthDate().isAfter(LocalDate.now(Times.ZONE)))) {
            e.put("birthDate", "Enter a birth date between 1900 and today.");
        }
        if (!GENDERS.contains(f.gender())) {
            e.put("gender", "Choose Male, Female or Other.");
        }
        if (adding) {
            String problem = passwordProblem(f.password());
            if (problem != null) {
                e.put("password", problem);
            }
        }
        return e;
    }

    private static String passwordProblem(String password) {
        if (password == null || password.length() < MIN_PASSWORD) {
            return "The password needs at least " + MIN_PASSWORD + " characters.";
        }
        if (password.length() > MAX_PASSWORD) {
            return "The password can have up to " + MAX_PASSWORD + " characters.";
        }
        return null;
    }

    private static String strip(String s) {
        return s == null ? "" : s.strip();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
