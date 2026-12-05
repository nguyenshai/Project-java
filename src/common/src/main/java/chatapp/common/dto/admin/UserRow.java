package chatapp.common.dto.admin;

import chatapp.common.enums.AccountStatus;

import java.io.Serializable;
import java.time.LocalDateTime;

/** One line of the Users list. {@code created} is in the reporting time zone (Asia/Ho_Chi_Minh). */
public record UserRow(long id, String fullName, String username, String email, AccountStatus status,
                      LocalDateTime created) implements Serializable {
    private static final long serialVersionUID = 1L;
}
