package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDate;

/** A chat group the user belongs to. {@code role} is ADMIN or MEMBER; {@code members} counts current members. */
public record UserGroupRow(long groupId, String name, String role, int members, LocalDate created, LocalDate joined)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
