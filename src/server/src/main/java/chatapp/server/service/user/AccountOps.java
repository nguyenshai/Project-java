package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Account;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.UserAccountDao;
import chatapp.server.network.Role;
import chatapp.server.network.Session;
import chatapp.server.service.PasswordHasher;
import chatapp.server.service.SignInGuard;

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
        if (!session.isSignedIn()) {
            throw new ServiceException(Code.NOT_SIGNED_IN, NOT_SIGNED_IN);
        }
        if (session.role() != Role.USER) {
            throw new ServiceException(Code.FORBIDDEN, "You are not allowed to do this.");
        }
        return db.read(c -> users.findProfile(c, session.accountId()))
                .orElseThrow(() -> new ServiceException(Code.NOT_SIGNED_IN, NOT_SIGNED_IN));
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
