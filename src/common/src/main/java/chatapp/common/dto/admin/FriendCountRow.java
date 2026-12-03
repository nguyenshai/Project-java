package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * A User with today's friend counts. {@code network} is the direct friends plus the friends of friends who are
 * not the person or one of the direct friends. Deleted accounts are never counted.
 */
public record FriendCountRow(Person person, LocalDate created, int direct, int network) implements Serializable {
    private static final long serialVersionUID = 1L;
}
