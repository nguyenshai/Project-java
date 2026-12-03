package chatapp.common.dto.admin;

import java.io.Serializable;

/**
 * The Analytics overview of one year. Each array has 12 entries, January first, with months cut at midnight in the
 * reporting zone. The totals are for the whole year: {@code activeUsersTotal} counts each person once, so it is
 * not the sum of the months.
 *
 * @param registrations   new User accounts (deleted ones included)
 * @param signIns         successful sign-ins of User accounts
 * @param activeUsers     distinct people who opened the app, per month
 * @param messages        messages sent (encrypted ones are only counted)
 */
public record Overview(int[] registrations, int[] signIns, int[] activeUsers, int[] messages,
                        int registrationsTotal, int signInsTotal, int activeUsersTotal, int messagesTotal)
        implements Serializable {
    private static final long serialVersionUID = 1L;
}
