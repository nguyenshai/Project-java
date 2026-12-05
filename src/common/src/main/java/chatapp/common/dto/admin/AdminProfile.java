package chatapp.common.dto.admin;

import java.io.Serializable;

/** Who the signed-in administrator is, as the Admin client shows it. */
public record AdminProfile(long id, String username, String fullName) implements Serializable {
    private static final long serialVersionUID = 1L;
}
