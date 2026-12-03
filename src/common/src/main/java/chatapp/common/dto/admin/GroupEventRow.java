package chatapp.common.dto.admin;

import chatapp.common.enums.GroupEventKind;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * One line of a group's activity. {@code actor} (who did it, or who wrote the message) and {@code target} (who it
 * was done to) can be null. {@code oldValue} and {@code newValue} carry a rename or a role change. {@code text} is the
 * message text (at most 300 characters); it is null for an encrypted message, whose content never leaves the server.
 */
public record GroupEventRow(LocalDateTime at, GroupEventKind kind, Person actor, Person target,
                            String oldValue, String newValue, String text) implements Serializable {
    private static final long serialVersionUID = 1L;
}
