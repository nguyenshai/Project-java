package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.GroupDetail;
import chatapp.common.dto.admin.GroupEventRow;
import chatapp.common.dto.admin.GroupMemberRow;
import chatapp.common.dto.admin.GroupRow;
import chatapp.server.dao.Db;
import chatapp.server.dao.GroupDao;

import java.time.LocalDate;
import java.util.List;

/** The Chat Groups part of the administrator's service (F15): read only. */
final class AdminGroups {

    static final int MAX_ROWS = 20_000;
    static final String NO_GROUP = "This group does not exist any more.";

    private final Db db;
    private final GroupDao groups;
    private final int maxRows;

    AdminGroups(Db db, GroupDao groups) {
        this(db, groups, MAX_ROWS);
    }

    AdminGroups(Db db, GroupDao groups, int maxRows) {
        this.db = db;
        this.groups = groups;
        this.maxRows = maxRows;
    }

    List<GroupRow> list(String query) {
        return db.read(c -> groups.list(c, query));
    }

    GroupDetail get(long id) {
        return db.read(c -> groups.find(c, id)).orElseThrow(() -> new ServiceException(NO_GROUP));
    }

    List<GroupMemberRow> members(long id) {
        return db.read(c -> {
            groups.find(c, id).orElseThrow(() -> new ServiceException(NO_GROUP));
            return groups.members(c, id);
        });
    }

    List<GroupEventRow> activity(long id, LocalDate from, LocalDate toExclusive) {
        if (from == null || toExclusive == null || !from.isBefore(toExclusive)) {
            throw new ServiceException("Choose a period that starts before it ends.");
        }
        List<GroupEventRow> rows = db.read(c -> {
            groups.find(c, id).orElseThrow(() -> new ServiceException(NO_GROUP));
            return groups.activity(c, id, from, toExclusive, maxRows + 1);
        });
        if (rows.size() > maxRows) {
            throw new ServiceException(AdminHistory.TOO_MANY);
        }
        return rows;
    }
}
