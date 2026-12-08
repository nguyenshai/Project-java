package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.dto.admin.UserForm;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.UserAccountDao;
import chatapp.server.network.Role;
import chatapp.server.network.Session;
import chatapp.server.service.PasswordHasher;
import chatapp.server.service.SignInGuard;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sign in, sign out and "who am I" (F02) for one connection. Imitates {@code AdminServiceImpl.signIn}: the same
 * guard, the same hang-up after too many wrong tries, one generic answer for every kind of wrong sign-in.
 */
final class AccountOps {

    static final String WRONG = "Incorrect username or password.";
    static final String LOCKED = "This account is locked by an administrator. Contact support to restore access.";
    static final String TOO_MANY = "Too many wrong tries from this computer. Wait "
            + SignInGuard.WINDOW.toMinutes() + " minutes and try again.";
    static final String NOT_SIGNED_IN = "Please sign in first.";
    /** The database column holds at most this many characters, so a longer name cannot exist. */
    static final int MAX_USERNAME = 30;

    /** Checked when the name is unknown, so "no such user" takes as long as "wrong password". */
    private static final class Dummy {
        static final String HASH = PasswordHasher.hash("not a real password");
    }

    private final Session session;
    private final Db db;
    private final AccountDao accounts;
    private final SignInGuard guard;
    private final UserAccountDao users = new UserAccountDao();
    private final long failureDelayMs;
    /** True once this connection has logged its "app opened" event; signing out does not reset it. */
    private boolean appOpenLogged;

    AccountOps(Session session, Db db, AccountDao accounts, SignInGuard guard, long failureDelayMs) {
        this.session = session;
        this.db = db;
        this.accounts = accounts;
        this.guard = guard;
        this.failureDelayMs = failureDelayMs;
    }

    Account signIn(String username, String password) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (username == null || username.isBlank()) {
            errors.put("username", "Enter your username.");
        }
        if (password == null || password.isEmpty()) {
            errors.put("password", "Enter your password.");
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(errors);
        }
        String address = session.address();
        if (guard.blocked(address)) {
            session.closeAfterReply();
            throw new ServiceException(TOO_MANY);
        }
        String name = username.strip();
        var account = name.length() > MAX_USERNAME ? null
                : db.read(c -> accounts.findByUsername(c, name)).orElse(null);
        boolean passwordOk = PasswordHasher.matches(password, account == null ? Dummy.HASH : account.passwordHash());
        if (account == null || !passwordOk || account.role() != Role.USER) {
            throw failed();
        }
        if (account.status() != chatapp.server.model.Account.Status.ACTIVE) {
            throw new ServiceException(Code.ACCOUNT_LOCKED, LOCKED); // only after the right password; not a wrong try
        }
        guard.succeeded(address);
        boolean logOpen = !appOpenLogged;
        Account profile = db.tx(c -> {
            users.insertLogin(c, account.id());
            if (logOpen) {
                users.insertAppOpen(c, account.id());
            }
            return users.findProfile(c, account.id()).orElse(null);
        });
        appOpenLogged = true; // only after the transaction has committed
        if (profile == null) {
            throw new ServiceException(Code.SERVER, Db.GENERIC);
        }
        session.signIn(account.id(), Role.USER);
        return profile;
    }

    void signOut() {
        session.signOut();
    }

    Account me() {
        long id = requireUser();
        return db.read(c -> users.findProfile(c, id)).orElseThrow(AccountOps::notSignedIn);
    }

    // ------------------------------------------------------------------ F01 register

    /**
     * Creates the account and signs it in, like a successful sign in: one login, and the "app opened" event if
     * this connection has not logged one. Every wrong field is reported at once.
     */
    Account register(String username, String fullName, String email, String address, String birthDate,
                     String gender, String password, String confirm) {
        Map<String, String> errors = new LinkedHashMap<>();
        String user = AccountRules.cleanUsername(errors, username);
        String name = AccountRules.cleanFullName(errors, fullName);
        String mail = AccountRules.cleanEmail(errors, email);
        String where = AccountRules.cleanAddress(errors, address);
        String sex = AccountRules.cleanGender(errors, gender);
        LocalDate birth = AccountRules.cleanBirthDate(errors, birthDate);
        AccountRules.checkNewPassword(errors, "password", "confirm", password, confirm);
        String hash = errors.isEmpty() ? PasswordHasher.hash(password) : null; // slow: before a connection is opened
        boolean logOpen = !appOpenLogged;
        Account profile = db.tx(c -> {
            if (!errors.containsKey("username") && accounts.usernameTaken(c, user, 0)) {
                errors.put("username", AccountRules.USERNAME_TAKEN);
            }
            if (!errors.containsKey("email") && accounts.emailTaken(c, mail, 0)) {
                errors.put("email", AccountRules.EMAIL_TAKEN);
            }
            if (!errors.isEmpty()) {
                throw new ServiceException(errors);
            }
            long id;
            try {
                id = accounts.insertUser(c, new UserForm(name, user, mail, where, birth, sex, null), hash);
            } catch (SQLException e) {
                throw AccountRules.conflict(e);
            }
            users.insertLogin(c, id);
            if (logOpen) {
                users.insertAppOpen(c, id);
            }
            return users.findProfile(c, id).orElseThrow(() -> new ServiceException(Code.SERVER, Db.GENERIC));
        });
        appOpenLogged = true;
        session.signIn(profile.id(), Role.USER); // switches the session if it was signed in as somebody else
        return profile;
    }

    // ------------------------------------------------------------------ F03 profile, F05 password

    /** The username never changes. Nothing is written unless every field is right. */
    Account updateProfile(String fullName, String email, String address, String birthDate, String gender) {
        long id = requireUser();
        Map<String, String> errors = new LinkedHashMap<>();
        String name = AccountRules.cleanFullName(errors, fullName);
        String mail = AccountRules.cleanEmail(errors, email);
        String where = AccountRules.cleanAddress(errors, address);
        String sex = AccountRules.cleanGender(errors, gender);
        LocalDate birth = AccountRules.cleanBirthDate(errors, birthDate);
        return db.tx(c -> {
            Account current = users.findProfile(c, id).orElseThrow(AccountOps::notSignedIn);
            if (!errors.containsKey("email") && accounts.emailTaken(c, mail, id)) {
                errors.put("email", AccountRules.EMAIL_TAKEN); // my own email is fine: exceptId = me
            }
            if (!errors.isEmpty()) {
                throw new ServiceException(errors);
            }
            try {
                accounts.updateUser(c, id, new UserForm(name, current.username(), mail, where, birth, sex, null));
            } catch (SQLException e) {
                throw AccountRules.conflict(e);
            }
            return users.findProfile(c, id).orElseThrow(AccountOps::notSignedIn);
        });
    }

    /**
     * A wrong current password counts as a wrong try for the {@link SignInGuard}, like a wrong sign in, so this
     * page cannot be used to guess the password from a signed-in connection.
     */
    void changePassword(String current, String password, String confirm) {
        long id = requireUser();
        String address = session.address();
        if (guard.blocked(address)) {
            session.closeAfterReply();
            throw new ServiceException(TOO_MANY);
        }
        var row = db.read(c -> accounts.findById(c, id)).orElseThrow(AccountOps::notSignedIn);
        Map<String, String> errors = new LinkedHashMap<>();
        boolean wrongCurrent = false;
        if (current == null || current.isEmpty()) {
            errors.put("current", "Enter your current password.");
        } else if (!PasswordHasher.matches(current, row.passwordHash())) {
            errors.put("current", "Current password is incorrect.");
            wrongCurrent = true;
        }
        AccountRules.checkNewPassword(errors, "password", "confirm", password, confirm);
        if (errors.isEmpty() && password.equals(current)) {
            errors.put("password", "Choose a password you haven't used here.");
        }
        if (wrongCurrent) {
            recordFailure();
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(errors);
        }
        String hash = PasswordHasher.hash(password);
        db.tx(c -> {
            accounts.setPasswordHash(c, id, hash);
            return null;
        });
    }

    // ------------------------------------------------------------------ helpers

    private long requireUser() {
        return requireUser(session);
    }

    /** The signed-in User's id; anything else is refused. Shared by every part of the User service. */
    static long requireUser(Session session) {
        if (!session.isSignedIn()) {
            throw notSignedIn();
        }
        if (session.role() != Role.USER) {
            throw new ServiceException(Code.FORBIDDEN, "You are not allowed to do this.");
        }
        return session.accountId();
    }

    private static ServiceException notSignedIn() {
        return new ServiceException(Code.NOT_SIGNED_IN, NOT_SIGNED_IN);
    }

    private ServiceException failed() {
        recordFailure();
        return new ServiceException(WRONG);
    }

    /** One wrong try for this address; hangs up after too many, and waits a moment so guessing is slow. */
    private void recordFailure() {
        if (guard.failed(session.address())) {
            session.closeAfterReply();
        }
        try {
            Thread.sleep(failureDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
