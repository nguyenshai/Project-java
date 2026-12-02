package chatapp.common.dto.admin;

import chatapp.common.enums.AccountStatus;

import java.io.Serializable;
import java.time.LocalDate;

/** A friend of the user being viewed. */
public record FriendRow(long id, String fullName, String username, String email, AccountStatus status,
                        LocalDate since) implements Serializable {
    private static final long serialVersionUID = 1L;
}
