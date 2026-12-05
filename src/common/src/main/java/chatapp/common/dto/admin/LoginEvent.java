package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDateTime;

/** One successful sign-in, in the reporting time zone. */
public record LoginEvent(LocalDateTime at) implements Serializable {
    private static final long serialVersionUID = 1L;
}
