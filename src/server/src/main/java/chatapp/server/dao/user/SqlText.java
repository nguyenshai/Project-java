package chatapp.server.dao.user;

/**
 * Search text for {@code lower(col) LIKE '%' || lower(?) || '%' ESCAPE '\'}. {@code dao.Sql} is package-private,
 * so the same escaping lives here: a leading "@" is dropped, and {@code %}, {@code _} and {@code \} are plain characters.
 */
final class SqlText {

    private SqlText() {
    }

    /** The text to bind to {@code ?}; blank text gives "" (which matches everything). */
    static String escaped(String query) {
        String text = query == null ? "" : query.strip();
        if (text.startsWith("@")) {
            text = text.substring(1);
        }
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** Search text for message contents: stripped and escaped, but a leading "@" is part of the text. */
    static String literal(String query) {
        String text = query == null ? "" : query.strip();
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** True when there is something to search for. */
    static boolean isBlank(String query) {
        return query == null || query.isBlank();
    }
}
