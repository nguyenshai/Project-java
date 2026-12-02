package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.NewAccountRow;
import chatapp.common.dto.admin.SignInRow;
import chatapp.server.dao.Db;
import chatapp.server.dao.HistoryDao;

import java.time.LocalDate;
import java.util.List;

/** The Account History part of the administrator's service (F14, F17): read only. */
final class AdminHistory {

    /** A longer list would not fit the 4 MB wire limit comfortably, so it is refused with a clear message. */
    static final int MAX_ROWS = 20_000;
    static final String TOO_MANY = "Too many results. Choose a shorter period or search for a name.";

    private final Db db;
    private final HistoryDao history;
    private final int maxRows;

    AdminHistory(Db db, HistoryDao history) {
        this(db, history, MAX_ROWS);
    }

    AdminHistory(Db db, HistoryDao history, int maxRows) {
        this.db = db;
        this.history = history;
        this.maxRows = maxRows;
    }

    List<SignInRow> signIns(String query, LocalDate from, LocalDate toExclusive) {
        checkPeriod(from, toExclusive);
        return capped(db.read(c -> history.signIns(c, query, from, toExclusive, maxRows + 1)));
    }

    List<NewAccountRow> newAccounts(String query, LocalDate from, LocalDate toExclusive) {
        checkPeriod(from, toExclusive);
        return capped(db.read(c -> history.newAccounts(c, query, from, toExclusive, maxRows + 1)));
    }

    private <T> List<T> capped(List<T> rows) {
        if (rows.size() > maxRows) {
            throw new ServiceException(TOO_MANY);
        }
        return rows;
    }

    private static void checkPeriod(LocalDate from, LocalDate toExclusive) {
        if (from == null || toExclusive == null || !from.isBefore(toExclusive)) {
            throw new ServiceException("Choose a period that starts before it ends.");
        }
    }
}
