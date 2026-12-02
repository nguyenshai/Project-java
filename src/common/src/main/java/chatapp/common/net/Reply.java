package chatapp.common.net;

import chatapp.common.ServiceException;
import java.io.Serializable;

/** The answer to one {@link Call}: a result or an error, never both. */
public record Reply(long id, Object result, ServiceException error) implements Serializable {
    private static final long serialVersionUID = 1L;

    public static Reply ok(long id, Object result) {
        return new Reply(id, result, null);
    }

    public static Reply fail(long id, ServiceException error) {
        return new Reply(id, null, error);
    }
}
