package chatapp.common.dto.admin;

import chatapp.common.enums.AccountStatus;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * One line of the spam report list. {@code reportedStatus} is the reported account's status now (null when the
 * account is deleted, and then {@code reported} and {@code reportedEmail} are masked). {@code locks} is
 * how many times that account was locked in the period asked for.
 */
public record ReportRow(long id, LocalDateTime at, Person reported, String reportedEmail, Person reporter,
                        String reason, AccountStatus reportedStatus, int locks) implements Serializable {
    private static final long serialVersionUID = 1L;
}
