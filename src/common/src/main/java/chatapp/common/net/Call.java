package chatapp.common.net;

import java.io.Serializable;

/** One request from a client: which service interface, which method, which arguments. */
public record Call(long id, String service, String method, Object[] args) implements Serializable {
    private static final long serialVersionUID = 1L;
}
