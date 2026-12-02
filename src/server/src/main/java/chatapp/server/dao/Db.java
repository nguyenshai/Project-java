package chatapp.server.dao;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Runs database work in one transaction: commit on success, rollback on any exception, always close.
 * One new connection per call (simple; fine for this project's size). DAOs receive the {@link Connection}
 * and never see commit, rollback or JDBC exceptions.
 */
public final class Db {

    private static final Logger LOG = LoggerFactory.getLogger(Db.class);
    public static final String GENERIC = "Something went wrong on the server.";

    @FunctionalInterface
    public interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    private final String url;
    private final String user;
    private final String password;

    public Db(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    /** Runs {@code work} in a transaction. A {@link ServiceException} from the work passes through unchanged. */
    public <T> T tx(Work<T> work) {
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (Throwable e) {
                rollback(c);
                throw e;
            }
        } catch (ServiceException e) {
            throw e;
        } catch (SQLException e) {
            LOG.error("Database error", e);
            throw new ServiceException(Code.SERVER, GENERIC);
        }
    }

    /** For queries that change nothing. The connection is read-only, so a stray write fails. */
    public <T> T read(Work<T> work) {
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            c.setAutoCommit(false); // the PostgreSQL driver enforces read-only only inside a transaction
            c.setReadOnly(true);
            return work.run(c); // nothing to commit; closing the connection ends the transaction
        } catch (SQLException e) {
            LOG.error("Database error", e);
            throw new ServiceException(Code.SERVER, GENERIC);
        }
    }

    private static void rollback(Connection c) {
        try {
            c.rollback();
        } catch (SQLException e) {
            LOG.error("Rollback failed", e);
        }
    }
}
