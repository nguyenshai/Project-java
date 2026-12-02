package chatapp.server.dao;

import chatapp.server.model.Account;
import chatapp.server.model.Account.Status;
import chatapp.server.network.Role;
import chatapp.server.service.PasswordHasher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountDaoTest extends DbTestBase {

    private final AccountDao dao = new AccountDao();

    @Test
    void findsTheAdminAndItsPasswordChecks() {
        Account a = db.read(c -> dao.findByUsername(c, "admin")).orElseThrow();
        assertEquals(Role.ADMIN, a.role());
        assertEquals(Status.ACTIVE, a.status());
        assertTrue(PasswordHasher.matches("chatapp123", a.passwordHash()));
    }

    @Test
    void usernameLookupIgnoresCase() {
        Account a = db.read(c -> dao.findByUsername(c, "MayaChen")).orElseThrow();
        assertEquals("mayachen", a.username());
        assertEquals(Role.USER, a.role());
    }

    @Test
    void unknownNameIsEmpty() {
        assertFalse(db.read(c -> dao.findByUsername(c, "nobody_here")).isPresent());
    }

    @Test
    void lockedAccountsAreReturnedWithTheirStatus() {
        Account a = db.read(c -> dao.findByUsername(c, "linhng")).orElseThrow();
        assertEquals(Status.LOCKED, a.status());
    }

    @Test
    void deletedAccountsAreNotFoundByName() {
        db.tx(c -> {
            try (var ps = c.prepareStatement(
                    "UPDATE user_account SET status = 'DELETED', deleted_at = now() WHERE username = 'ryanh'")) {
                ps.executeUpdate();
            }
            return null;
        });
        assertFalse(db.read(c -> dao.findByUsername(c, "ryanh")).isPresent());
    }

    @Test
    void findByIdReturnsTheSameAccount() {
        Account byName = db.read(c -> dao.findByUsername(c, "admin")).orElseThrow();
        assertEquals(byName, db.read(c -> dao.findById(c, byName.id())).orElseThrow());
        assertFalse(db.read(c -> dao.findById(c, -5)).isPresent());
    }

    @Test
    void toStringHidesTheHash() {
        Account a = db.read(c -> dao.findByUsername(c, "admin")).orElseThrow();
        assertFalse(a.toString().contains("pbkdf2"));
    }
}
