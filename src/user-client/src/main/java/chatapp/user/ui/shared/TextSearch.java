package chatapp.user.ui.shared;

/** Text matching shared by the preview server's search and the result highlight in the UI. */
public final class TextSearch {
    private TextSearch() {}

    /**
     * Where {@code query} next occurs in {@code text} from {@code from}, ignoring case, or -1. Compares
     * character by character, so the index is valid in {@code text} itself (lower-casing the whole string
     * can change its length, e.g. "İ"). Search and the result highlight both use this one rule.
     */
    public static int indexOfIgnoreCase(String text, String query, int from) {
        if (query.isEmpty()) return -1;
        for (int i = Math.max(0, from); i + query.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, query, 0, query.length())) return i;
        }
        return -1;
    }
}
