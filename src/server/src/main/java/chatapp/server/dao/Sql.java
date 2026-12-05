package chatapp.server.dao;

/** Small helpers shared by the DAOs. */
final class Sql {

    private Sql() {
    }

    /**
     * A {@code LIKE} pattern (lower case, for {@code ... LIKE ? ESCAPE '\'}) that finds the text anywhere. A leading
     * "@" is dropped, and {@code %}, {@code _} and {@code \} in the text are plain characters.
     */
    static String contains(String query) {
        String text = query == null ? "" : query.strip();
        return like(text.startsWith("@") ? text.substring(1) : text);
    }

    /** Like {@link #contains} but keeps a leading "@" (for names that are not usernames, such as group names). */
    static String containsName(String query) {
        return like(query == null ? "" : query.strip());
    }

    private static String like(String text) {
        return "%" + text.toLowerCase(java.util.Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
    }

    /** True when the pattern from {@link #contains} matches everything (no search text). */
    static boolean matchesAll(String pattern) {
        return pattern.equals("%%");
    }
}
