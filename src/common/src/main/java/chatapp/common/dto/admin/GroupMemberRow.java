package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDate;

/** A current member of a group. {@code role} is ADMIN or MEMBER. */
public record GroupMemberRow(Person person, String role, LocalDate joined) implements Serializable {
    private static final long serialVersionUID = 1L;
}
