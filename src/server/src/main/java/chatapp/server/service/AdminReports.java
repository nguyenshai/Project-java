package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.LockEvent;
import chatapp.common.dto.admin.ReportDetail;
import chatapp.common.dto.admin.ReportRow;
import chatapp.server.dao.Db;
import chatapp.server.dao.ReportDao;

import java.time.LocalDate;
import java.util.List;

/** The Spam Reports part of the administrator's service (F16). Locking goes through {@link AdminUsers}. */
final class AdminReports {

    static final int MAX_ROWS = 20_000;
    static final String NO_REPORT = "This report does not exist any more.";

    private final Db db;
    private final ReportDao reports;
    private final AdminUsers users;
    private final int maxRows;

    AdminReports(Db db, ReportDao reports, AdminUsers users) {
        this(db, reports, users, MAX_ROWS);
    }

    AdminReports(Db db, ReportDao reports, AdminUsers users, int maxRows) {
        this.db = db;
        this.reports = reports;
        this.users = users;
        this.maxRows = maxRows;
    }

    List<ReportRow> list(String query, LocalDate from, LocalDate toExclusive) {
        checkPeriod(from, toExclusive);
        List<ReportRow> rows = db.read(c -> reports.list(c, query, from, toExclusive, maxRows + 1));
        if (rows.size() > maxRows) {
            throw new ServiceException(AdminHistory.TOO_MANY);
        }
        return rows;
    }

    List<ReportRow> about(long userId, LocalDate from, LocalDate toExclusive) {
        checkPeriod(from, toExclusive);
        List<ReportRow> rows = db.read(c -> reports.about(c, userId, from, toExclusive, maxRows + 1));
        if (rows.size() > maxRows) {
            throw new ServiceException(AdminHistory.TOO_MANY);
        }
        return rows;
    }

    ReportDetail get(long id) {
        return db.read(c -> reports.find(c, id)).orElseThrow(() -> new ServiceException(NO_REPORT));
    }

    ReportDetail lockFromReport(long id) {
        ReportDetail report = get(id);
        users.lock(report.reported().id(), id);
        return get(id);
    }

    List<LockEvent> lockHistory(long userId, LocalDate from, LocalDate toExclusive) {
        checkPeriod(from, toExclusive);
        return db.read(c -> reports.lockHistory(c, userId, from, toExclusive));
    }

    private static void checkPeriod(LocalDate from, LocalDate toExclusive) {
        if (from == null || toExclusive == null || !from.isBefore(toExclusive)) {
            throw new ServiceException("Choose a period that starts before it ends.");
        }
    }
}
