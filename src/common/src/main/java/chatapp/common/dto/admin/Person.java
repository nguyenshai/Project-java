package chatapp.common.dto.admin;

import java.io.Serializable;

/**
 * A user as the administrator sees them inside another record. For a deleted account the server sends
 * {@code deleted = true} and null names, so the name never leaves the server.
 */
public record Person(long id, String username, String fullName, boolean deleted) implements Serializable {
    private static final long serialVersionUID = 1L;
}
