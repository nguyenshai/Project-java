package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDateTime;

/** One registration in the Account History list. Deleted accounts are masked as in {@link SignInRow}. */
public record NewAccountRow(long userId, String username, String fullName, boolean deleted, LocalDateTime created)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
