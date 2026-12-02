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
        if (text.startsWith("@")) {
            text = text.substring(1);
        }
        return "%" + text.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** True when the pattern from {@link #contains} matches everything (no search text). */
    static boolean matchesAll(String pattern) {
        return pattern.equals("%%");
    }
}
