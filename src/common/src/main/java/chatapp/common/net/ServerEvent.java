package chatapp.common.net;

import java.io.Serializable;

/**
 * "Something changed". Events carry no data: on receiving one, the page asks the server again.
 *
 * <p>{@code targetId} is the conversation id for {@code MESSAGE}, {@code DELIVERY} and {@code GROUP};
 * the user id for the other server-sent types; 0 for {@code DISCONNECTED}, which the client makes itself.
 */
public record ServerEvent(Type type, long targetId) implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum Type { MESSAGE, DELIVERY, FRIENDS, GROUP, PRESENCE, ACCOUNT_LOCKED, ACCOUNT_DELETED, DISCONNECTED }
}
