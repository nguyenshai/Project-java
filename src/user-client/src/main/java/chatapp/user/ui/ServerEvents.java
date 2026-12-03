package chatapp.user.ui;

import chatapp.common.net.ServerEvent;

/** Receives "something changed" events from the server connection. */
public interface ServerEvents {
    /** May be called from any thread; the implementation moves to the Swing thread itself. */
    void onServerEvent(ServerEvent event);
}
