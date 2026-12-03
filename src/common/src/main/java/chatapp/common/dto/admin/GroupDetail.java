package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDate;

/** The header of one group page. */
public record GroupDetail(long id, String name, LocalDate created, Person creator, boolean encrypted)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
