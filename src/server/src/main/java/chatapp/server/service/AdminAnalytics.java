package chatapp.server.service;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.ActivityRow;
import chatapp.common.dto.admin.FriendCountRow;
import chatapp.common.dto.admin.FriendOfFriendRow;
import chatapp.common.dto.admin.Overview;
import chatapp.server.dao.AnalyticsDao;
import chatapp.server.dao.Db;

import java.time.LocalDate;
import java.util.List;

/** The Analytics part of the administrator's service (F18 to F21): read only. */
final class AdminAnalytics {

    static final int MAX_ROWS = 20_000;
    static final String NO_USER = "This user does not exist any more.";

    private final Db db;
    private final AnalyticsDao analytics;
    private final int maxRows;

    AdminAnalytics(Db db, AnalyticsDao analytics) {
        this(db, analytics, MAX_ROWS);
    }

    AdminAnalytics(Db db, AnalyticsDao analytics, int maxRows) {
        this.db = db;
        this.analytics = analytics;
        this.maxRows = maxRows;
    }

    Overview overview(int year) {
        if (year < 1900 || year > 2200) {
            throw new ServiceException("Choose a year from 1900 to 2200.");
        }
        return db.read(c -> analytics.overview(c, year));
    }

    List<FriendCountRow> friendCounts(String query) {
        return capped(db.read(c -> analytics.friendCounts(c, query)));
    }

    List<FriendOfFriendRow> friendsOfFriends(long id) {
        return db.read(c -> {
            if (!analytics.userExists(c, id)) {
                throw new ServiceException(NO_USER);
            }
            return analytics.friendsOfFriends(c, id);
        });
    }

    List<ActivityRow> activity(String query, LocalDate from, LocalDate toExclusive) {
        if (from == null || toExclusive == null || !from.isBefore(toExclusive)) {
            throw new ServiceException("Choose a period that starts before it ends.");
        }
        return capped(db.read(c -> analytics.activity(c, query, from, toExclusive)));
    }

    private <T> List<T> capped(List<T> rows) {
        if (rows.size() > maxRows) {
            throw new ServiceException(AdminHistory.TOO_MANY);
        }
        return rows;
    }
}
