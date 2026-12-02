package chatapp.common.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.net.Anonymous;

/**
 * Everything the Admin client may ask of the server. Every method except {@link #signIn} needs a signed-in
 * administrator; the server checks that, not the client. More methods are added in T6 and later.
 */
public interface AdminService {

    /**
     * Signs in an administrator. Wrong password, unknown name and a non-administrator account all fail with the
     * same message (a deleted account counts as unknown), so the answer does not reveal which accounts exist. A
     * locked administrator who gave the right password gets {@code ACCOUNT_LOCKED}. After five wrong tries on one
     * connection the server closes it.
     *
     * @throws ServiceException {@code RULE} (wrong sign-in or too many tries) or {@code ACCOUNT_LOCKED}
     */
    @Anonymous
    AdminProfile signIn(String username, String password);

    /** Ends the administrator session on this connection. */
    void signOut();
}
