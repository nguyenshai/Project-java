package chatapp.common.dto.admin;

import java.io.Serializable;
import java.util.List;

/** A friend of a friend, and the full names of the direct friends they have in common (sorted). */
public record FriendOfFriendRow(Person person, List<String> through) implements Serializable {
    private static final long serialVersionUID = 1L;
}
