package chatapp.server.dao;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Opening a PostgreSQL connection costs more than most queries, so {@link Db} keeps them open. */
class DbPoolTest extends DbTestBase {
    private static final Db.Work<Integer> BACKEND = c -> {
        try (var s = c.createStatement(); var rs = s.executeQuery("SELECT pg_backend_pid()")) {
            rs.next();
            return rs.getInt(1);
        }
    };

    @Test
    void oneConnectionServesOneRequestAfterAnother() {
        int first = db.read(BACKEND);
        assertEquals(first, db.tx(BACKEND));
        assertEquals(first, db.read(BACKEND));
    }
}
