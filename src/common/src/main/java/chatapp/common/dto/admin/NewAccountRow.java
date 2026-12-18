package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDateTime;

/** One registration in the Account History list. Deleted accounts are masked as in {@link SignInRow} (null email too). */
public record NewAccountRow(long userId, String username, String fullName, String email, boolean deleted,
                            LocalDateTime created)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
