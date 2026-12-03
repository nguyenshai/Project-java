package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDateTime;

/** One lock or unlock of an account. {@code action} is LOCK or UNLOCK; {@code admin} is null if that admin is gone. */
public record LockEvent(LocalDateTime at, String action, Person admin) implements Serializable {
    private static final long serialVersionUID = 1L;
}
