package chatapp.user.ui;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;

/**
 * A page that can re-read its data from the server and redraw while it is open. It keeps the UI
 * state: the selected chat, filter text, open tab, search in the chat, selection mode and the text
 * being typed in the message box. Called on the Swing thread when the server reports a change.
 */
public interface Refreshable {
    /**
     * Re-reads and redraws. A {@link ServiceException} with {@link Code#CONNECTION} or
     * {@link Code#NOT_SIGNED_IN} means the session is gone and is passed on to the caller; any other
     * failure of the open item (e.g. a chat I was removed from) is handled by the page itself.
     */
    void refresh();

    /** True when this failure means the connection or the session is gone, not just one item. */
    static boolean connectionLost(ServiceException e) {
        return e.code() == Code.CONNECTION || e.code() == Code.NOT_SIGNED_IN;
    }
}
