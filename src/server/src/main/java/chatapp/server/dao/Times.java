package chatapp.server.dao;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** Reads {@code timestamptz} columns as local time in the reporting zone, whatever the JVM's zone is. */
public final class Times {

    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private Times() {
    }

    public static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.atZoneSameInstant(ZONE).toLocalDateTime();
    }

    public static LocalDate date(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = dateTime(rs, column);
        return value == null ? null : value.toLocalDate();
    }

    /** The start of this day in the reporting zone, for use as a {@code timestamptz} parameter. */
    public static OffsetDateTime startOf(LocalDate day) {
        return day.atStartOfDay(ZONE).toOffsetDateTime();
    }
}
