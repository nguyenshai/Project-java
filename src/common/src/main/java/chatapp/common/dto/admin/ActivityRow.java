package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * What a User did in a period: sign-ins, app opens, the people they sent a private message to, and the groups they
 * sent a message in (each person and group counted once).
 */
public record ActivityRow(Person person, LocalDate created, int signIns, int opens, int people, int groups)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
