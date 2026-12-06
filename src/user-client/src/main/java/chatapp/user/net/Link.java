package chatapp.user.net;

import chatapp.common.net.ServerEvent;
import chatapp.common.service.UserService;
import java.util.function.Consumer;

/** One live connection to the server. When it is no longer connected it is replaced, never repaired. */
public interface Link {

    /** The server's User service on this connection. */
    UserService service();

    boolean isConnected();

    /** The listener runs on the connection's reader thread (Swing code must hop to the Swing thread). */
    void onEvent(Consumer<ServerEvent> listener);

    void close();
}
