package chatapp.server.dao;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DbTest extends DbTestBase {

    private int countLike(String name) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT count(*) FROM user_account WHERE username = ?")) {
                ps.setString(1, name);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    private static void insert(java.sql.Connection c, String name) throws SQLException {
        try (var ps = c.prepareStatement("INSERT INTO user_account (username, password_hash, full_name, gender, email) "
                + "VALUES (?, 'pbkdf2$x', 'T', 'Other', ?)")) {
            ps.setString(1, name);
            ps.setString(2, name + "@example.com");
            ps.executeUpdate();
        }
    }

    @Test
    void commitsWhenTheWorkSucceeds() {
        db.tx(c -> {
            insert(c, "tx_commit");
            return null;
        });
        assertEquals(1, countLike("tx_commit"));
    }

    @Test
    void rollsBackWhenTheWorkFails() {
        ServiceException e = assertThrows(ServiceException.class, () -> db.tx(c -> {
            insert(c, "tx_rollback");
            throw new ServiceException("name", "taken");
        }));
        assertEquals("taken", e.fieldErrors().get("name"));
        assertEquals(0, countLike("tx_rollback"));
    }

    @Test
    void serviceExceptionPassesThroughUnchanged() {
        ServiceException mine = new ServiceException("nope");
        assertSame(mine, assertThrows(ServiceException.class, () -> db.tx(c -> {
            throw mine;
        })));
    }

    @Test
    void sqlErrorsBecomeAGenericServerError() {
        ServiceException e = assertThrows(ServiceException.class, () -> db.tx(c -> {
            insert(c, "tx_dup");
            insert(c, "tx_dup"); // violates the unique username index
            return null;
        }));
        assertEquals(Code.SERVER, e.code());
        assertEquals("Something went wrong on the server.", e.getMessage());
        assertEquals(0, countLike("tx_dup")); // the first insert was rolled back too
    }

    @Test
    void readOnlyConnectionRefusesWrites() {
        assertEquals(Code.SERVER, assertThrows(ServiceException.class, () -> db.read(c -> {
            insert(c, "ro_write");
            return null;
        })).code());
    }
}
