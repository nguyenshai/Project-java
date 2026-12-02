package chatapp.common.dto.admin;

import chatapp.common.enums.AccountStatus;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** The whole profile of one user. {@code address} and {@code birthDate} may be null. */
public record UserDetail(long id, String fullName, String username, String email, String address,
                         LocalDate birthDate, String gender, AccountStatus status, LocalDateTime created)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
