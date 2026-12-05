package chatapp.common.dto.admin;

import chatapp.common.enums.AccountStatus;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * A spam report in full. {@code message} is the text of the reported message (at most 300 characters). When the
 * message is encrypted the server cannot read it: {@code message} is then the reporter's own copy sent with the
 * report, or null when there is none. {@code encrypted} tells the two cases apart. {@code reportedStatus} is null
 * when the reported account is deleted.
 */
public record ReportDetail(long id, LocalDateTime at, Person reported, Person reporter, AccountStatus reportedStatus,
                           String reason, String message, boolean encrypted) implements Serializable {
    private static final long serialVersionUID = 1L;
}
