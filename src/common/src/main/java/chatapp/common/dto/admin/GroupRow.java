package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDate;

/** One line of the group list. {@code members} and {@code admins} count current members (deleted accounts excluded). */
public record GroupRow(long id, String name, LocalDate created, int members, int admins) implements Serializable {
    private static final long serialVersionUID = 1L;
}
