package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * One sign-in in the Account History list. For a deleted account the server sends {@code deleted = true} and
 * leaves {@code username} and {@code fullName} null; the screen shows "Deleted account" instead.
 */
public record SignInRow(long userId, String username, String fullName, boolean deleted, LocalDateTime at)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
