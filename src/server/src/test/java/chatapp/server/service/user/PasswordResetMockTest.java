package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;

/** Mock tests: a bad address is refused before the database or the mailer is touched. */
@ExtendWith(MockitoExtension.class)
class PasswordResetMockTest {
    @Mock Db db;
    @Mock AccountDao accounts;
    @Mock Mailer mailer;

    @Test
    void invalidInputNeverReachesTheDatabaseOrTheMailer() {
        PasswordReset reset = new PasswordReset(db, accounts, mailer, Clock.systemUTC());

        for (String input : new String[]{null, "", "   ", "no-at-sign", "a@b", "a b@c.de"}) {
            ServiceException error = assertThrows(ServiceException.class, () -> reset.reset(input));
            assertEquals(true, error.fieldErrors().containsKey("email"), String.valueOf(input));
        }

        verifyNoInteractions(db, accounts, mailer);
    }
}
