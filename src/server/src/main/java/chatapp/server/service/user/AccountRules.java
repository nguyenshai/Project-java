package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views;
import chatapp.common.service.UserService;
import chatapp.server.dao.Db;
import chatapp.server.dao.Times;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The rules for the fields of an account (F01, F03, F05): the same texts and field names as the preview, plus the
 * limits of the database columns. Each {@code clean...} method puts its message under the field's key (when there
 * is a problem) and returns the trimmed value, so one pass reports every wrong field at once.
 */
final class AccountRules {

    static final int MAX_NAME = 100;
    static final int MAX_ADDRESS = 255;
    static final int MAX_EMAIL = 254;
    static final int MAX_PASSWORD = 128; // hashing is slow on purpose: do not let huge inputs in
    static final String USERNAME_TAKEN = "This username is already taken.";
    static final String EMAIL_TAKEN = "This email is already in use.";
    static final String BAD_DATE = "Enter a valid past date (YYYY-MM-DD).";

    static final String USERNAME_INDEX = "user_account_username_uk";
    static final String EMAIL_INDEX = "user_account_email_uk";

    private static final Logger LOG = LoggerFactory.getLogger(AccountRules.class);
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._]{3,30}");
    /** The same pattern as the CHECK on user_account.email. */
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final LocalDate EARLIEST_BIRTH = LocalDate.of(1900, 1, 1); // the CHECK on birth_date

    private AccountRules() {}

    /** Same day as {@code UserService.today()}. */
    static LocalDate today() {
        return LocalDate.now(Times.ZONE);
    }

    static String cleanUsername(Map<String, String> errors, String raw) {
        String username = strip(raw);
        if (username.isEmpty()) {
            errors.put("username", "Enter a username.");
        } else if (!USERNAME.matcher(username).matches()) {
            errors.put("username", "Use 3\u201330 letters, digits, dots or underscores.");
        }
        return username;
    }

    static String cleanFullName(Map<String, String> errors, String raw) {
        String name = strip(raw);
        if (name.isEmpty()) {
            errors.put("fullName", "Enter your full name.");
        } else if (tooLong(name, MAX_NAME)) {
            errors.put("fullName", "Use at most " + MAX_NAME + " characters.");
        }
        return name;
    }

    static String cleanEmail(Map<String, String> errors, String raw) {
        String email = strip(raw);
        if (email.isEmpty()) {
            errors.put("email", "Enter your email.");
        } else if (tooLong(email, MAX_EMAIL)) {
            errors.put("email", "Use at most " + MAX_EMAIL + " characters.");
        } else if (!EMAIL.matcher(email).matches() || email.codePoints().anyMatch(AccountRules::isSpace)) {
            errors.put("email", "Enter a valid email address.");
        }
        return email;
    }

    /** Optional: blank gives null. */
    static String cleanAddress(Map<String, String> errors, String raw) {
        String address = strip(raw);
        if (address.isEmpty()) {
            return null;
        }
        if (tooLong(address, MAX_ADDRESS)) {
            errors.put("address", "Use at most " + MAX_ADDRESS + " characters.");
        }
        return address;
    }

    static String cleanGender(Map<String, String> errors, String gender) {
        if (gender == null || !Views.GENDERS.contains(gender)) {
            errors.put("gender", "Choose a gender.");
        }
        return gender;
    }

    /** Optional "YYYY-MM-DD", before today and not before 1900-01-01; blank gives null. */
    static LocalDate cleanBirthDate(Map<String, String> errors, String raw) {
        String text = strip(raw);
        if (text.isEmpty()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(text);
            if (!date.isBefore(today()) || date.isBefore(EARLIEST_BIRTH)) {
                throw new DateTimeException("out of range");
            }
            return date;
        } catch (DateTimeException e) {
            errors.put("birthDate", BAD_DATE);
            return null;
        }
    }

    static void checkNewPassword(Map<String, String> errors, String field, String confirmField,
                                 String password, String confirm) {
        if (password == null || password.length() < UserService.MIN_PASSWORD) {
            errors.put(field, "Use at least " + UserService.MIN_PASSWORD + " characters.");
        } else if (password.length() > MAX_PASSWORD) {
            errors.put(field, "Use at most " + MAX_PASSWORD + " characters.");
        } else if (!password.equals(confirm)) {
            errors.put(confirmField, "Passwords do not match.");
        }
    }

    /**
     * Two requests can pass the "is it taken" check together; the unique index then decides. The violated
     * index becomes the same field error the check would have given. Anything else is a server error whose
     * log line has no message text (a failing row would contain the password hash).
     */
    static ServiceException conflict(SQLException e) {
        String state = e.getSQLState();
        String constraint = constraintOf(e);
        if ("23505".equals(state)) {
            if (EMAIL_INDEX.equals(constraint)) {
                return new ServiceException("email", EMAIL_TAKEN);
            }
            if (USERNAME_INDEX.equals(constraint)) {
                return new ServiceException("username", USERNAME_TAKEN);
            }
        }
        if ("23514".equals(state) && constraint != null) {
            if (constraint.contains("email")) {
                return new ServiceException("email", "Enter a valid email address.");
            }
            if (constraint.contains("birth")) {
                return new ServiceException("birthDate", BAD_DATE);
            }
        }
        LOG.error("Database error while saving an account (SQL state {})", state);
        return new ServiceException(Code.SERVER, Db.GENERIC);
    }

    /**
     * The violated constraint's name. PostgreSQL sends it as its own field, which does not depend on the server's
     * language; the message text is only a fallback, for a server that leaves the field out.
     */
    private static String constraintOf(SQLException e) {
        if (e instanceof org.postgresql.util.PSQLException p && p.getServerErrorMessage() != null
                && p.getServerErrorMessage().getConstraint() != null) {
            return p.getServerErrorMessage().getConstraint();
        }
        String message = String.valueOf(e.getMessage());
        for (String name : new String[]{EMAIL_INDEX, USERNAME_INDEX}) {
            if (message.contains("\"" + name + "\"")) {
                return name;
            }
        }
        return null;
    }

    private static boolean isSpace(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    /** The columns count characters, not UTF-16 units: an emoji is one. */
    private static boolean tooLong(String text, int max) {
        return text.codePointCount(0, text.length()) > max;
    }

    private static String strip(String s) {
        return s == null ? "" : s.strip();
    }
}
