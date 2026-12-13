package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.service.PasswordHasher;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class PasswordResetTest extends DbTestBase {
    private static final String USER = "mayachen";
    private final AccountDao accounts = new AccountDao();

    @Test
    void mailsAUsablePasswordAndRateLimitsTheSameAccount() {
        String email = emailOf(USER);
        AtomicReference<String> delivered = new AtomicReference<>();
        PasswordReset reset = service((to, name, username, password) -> {
            assertEquals(email, to);
            assertEquals(USER, username);
            assertTrue(PasswordHasher.matches("chatapp123", currentHash()));
            assertTrue(delivered.compareAndSet(null, password));
        });

        assertEquals(email, reset.reset(" " + email.toUpperCase(Locale.ROOT) + " "));
        assertTrue(delivered.get().matches("[A-Za-z0-9]{12}"));
        assertTrue(PasswordHasher.matches(delivered.get(), currentHash()));
        assertFalse(PasswordHasher.matches("chatapp123", currentHash()));
        assertEquals("Wait one minute before requesting another email.",
                assertThrows(ServiceException.class, () -> reset.reset(email)).fieldErrors().get("email"));
    }

    @Test
    void preservesHashAfterMailFailureAndRejectsIneligibleAccounts() {
        PasswordReset reset = service((to, name, username, password) -> {
            throw new ServiceException(Code.SERVER, "SMTP failed");
        });

        String prior = currentHash();
        assertEquals("SMTP failed", assertThrows(ServiceException.class, () -> reset.reset(emailOf(USER))).getMessage());
        assertEquals(prior, currentHash());
        for (String email : new String[]{"invalid", "missing@example.test", emailOf("admin"), emailOf("linhng")}) {
            assertTrue(assertThrows(ServiceException.class, () -> reset.reset(email)).fieldErrors().containsKey("email"));
        }
    }

    private PasswordReset service(Mailer mailer) {
        return new PasswordReset(db, accounts, mailer, Clock.systemUTC());
    }

    private String currentHash() {
        return db.read(c -> accounts.findByUsername(c, USER).orElseThrow().passwordHash());
    }

    private String emailOf(String username) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT email FROM user_account WHERE username = ?")) {
                ps.setString(1, username);
                try (var rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    return rs.getString(1);
                }
            }
        });
    }
}
