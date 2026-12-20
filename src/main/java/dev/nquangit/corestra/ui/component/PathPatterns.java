package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.auth.LiveResendPolicy;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Swing-free codec between the "never re-login or resend" pattern rows and the single
 * {@link LiveResendPolicy#ignorePathRegex()} string, so the stored schema stays one regex.
 *
 * <ul>
 *   <li>{@link #join}: enabled, non-blank rows become {@code (?i)(?:p1)|(?:p2)…} (Contains/Prefix are quoted, Prefix
 *       gets {@code ^}); exactly the two default rows give back {@link LiveResendPolicy#DEFAULT_IGNORE_PATH_REGEX};
 *       a lone Advanced row is stored verbatim; no rows = blank (none).</li>
 *   <li>{@link #split}: the default regex gives the two default rows; a regex in exactly the joined form is split
 *       back (verified by re-joining); anything else becomes one editable Advanced row.</li>
 * </ul>
 */
public final class PathPatterns {
    /** How a row's pattern is matched against path + query. */
    public enum Kind {
        REGEX("Regex · i"), CONTAINS("Contains"), PREFIX("Prefix"), ADVANCED("Advanced regex");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** One pattern row; {@code enabled = false} rows are dropped from the stored regex. */
    public record Row(boolean enabled, String pattern, Kind kind) {
        public Row {
            pattern = Objects.requireNonNullElse(pattern, "");
            kind = Objects.requireNonNullElse(kind, Kind.REGEX);
        }

        /** {@code true} when this row is one of the two built-in defaults (shown with a "default" pill). */
        public boolean isDefault() {
            return DEFAULT_ROWS.stream().anyMatch(d -> d.pattern.equals(pattern) && d.kind == kind);
        }

        public Row withEnabled(boolean value) {
            return new Row(value, pattern, kind);
        }

        public Row withPattern(String value) {
            return new Row(enabled, value, kind);
        }

        public Row withKind(Kind value) {
            return new Row(enabled, pattern, value);
        }
    }

    /** The rows that {@link LiveResendPolicy#DEFAULT_IGNORE_PATH_REGEX} stands for. */
    public static final List<Row> DEFAULT_ROWS = List.of(
            new Row(true, "(log|sign)[-_]?(out|off)", Kind.REGEX),
            new Row(true, "revoke", Kind.CONTAINS));

    private static final String PREFIX = "(?i)";

    private PathPatterns() {
    }

    /** The regex stored for {@code rows}; blank when no enabled row has a pattern. */
    public static String join(List<Row> rows) {
        List<Row> used = new ArrayList<>();
        for (Row row : rows == null ? List.<Row>of() : rows) {
            if (row.enabled() && !row.pattern().isBlank()) used.add(row);
        }
        if (used.isEmpty()) return "";
        if (used.equals(DEFAULT_ROWS)) return LiveResendPolicy.DEFAULT_IGNORE_PATH_REGEX;
        if (used.size() == 1 && used.getFirst().kind() == Kind.ADVANCED) return used.getFirst().pattern().strip();
        StringBuilder out = new StringBuilder(PREFIX);
        for (int i = 0; i < used.size(); i++) {
            if (i > 0) out.append('|');
            out.append("(?:").append(piece(used.get(i))).append(')');
        }
        return out.toString();
    }

    /** The rows a stored regex stands for (blank = none). */
    public static List<Row> split(String regex) {
        String value = regex == null ? "" : regex.strip();
        if (value.isEmpty()) return List.of();
        if (value.equals(LiveResendPolicy.DEFAULT_IGNORE_PATH_REGEX)) return DEFAULT_ROWS;
        List<Row> parsed = parseJoined(value);
        if (parsed != null && join(parsed).equals(value)) return parsed;
        return List.of(new Row(true, value, Kind.ADVANCED));
    }

    /** The regex one row matches with (Regex/Contains/Prefix are case-insensitive). */
    public static String rowRegex(Row row) {
        return row.kind() == Kind.ADVANCED ? row.pattern().strip() : PREFIX + piece(row);
    }

    /** Compile error of a row's pattern, or {@code null} when it is valid (or blank). */
    public static String error(Row row) {
        if (row.pattern().isBlank()) return null;
        try {
            Pattern.compile(rowRegex(row));
            return null;
        } catch (PatternSyntaxException invalid) {
            return invalid.getDescription();
        }
    }

    /** Index of the first enabled row that matches {@code pathWithQuery} (find), or -1. Invalid rows never match. */
    public static int firstMatch(List<Row> rows, String pathWithQuery) {
        if (rows == null || pathWithQuery == null) return -1;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (!row.enabled() || row.pattern().isBlank() || error(row) != null) continue;
            if (Pattern.compile(rowRegex(row)).matcher(pathWithQuery).find()) return i;
        }
        return -1;
    }

    private static String piece(Row row) {
        String p = row.pattern().strip();
        return switch (row.kind()) {
            case CONTAINS -> Pattern.quote(p);
            case PREFIX -> "^" + Pattern.quote(p);
            case REGEX, ADVANCED -> p;
        };
    }

    /** Rows of a {@code (?i)(?:a)|(?:b)} string, or null when it is not in that shape. */
    private static List<Row> parseJoined(String value) {
        if (!value.startsWith(PREFIX)) return null;
        List<Row> rows = new ArrayList<>();
        int i = PREFIX.length();
        while (i < value.length()) {
            if (!value.startsWith("(?:", i)) return null;
            int end = closingParen(value, i + 3);
            if (end < 0) return null;
            rows.add(classify(value.substring(i + 3, end)));
            i = end + 1;
            if (i == value.length()) break;
            if (value.charAt(i) != '|') return null;
            i++;
            if (i == value.length()) return null;
        }
        return rows.isEmpty() ? null : rows;
    }

    /** Index of the ')' closing a group whose content starts at {@code from}, honouring escapes, \Q..\E and [..]. */
    private static int closingParen(String s, int from) {
        int depth = 0;
        boolean inClass = false;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                if (i + 1 < s.length() && s.charAt(i + 1) == 'Q') {
                    int close = s.indexOf("\\E", i + 2);
                    if (close < 0) return -1;
                    i = close + 1;
                } else {
                    i++;
                }
            } else if (inClass) {
                if (c == ']') inClass = false;
            } else if (c == '[') {
                inClass = true;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                if (depth == 0) return i;
                depth--;
            }
        }
        return -1;
    }

    private static Row classify(String piece) {
        String literal = unquote(piece);
        if (literal != null) return new Row(true, literal, Kind.CONTAINS);
        if (piece.startsWith("^")) {
            literal = unquote(piece.substring(1));
            if (literal != null) return new Row(true, literal, Kind.PREFIX);
        }
        return new Row(true, piece, Kind.REGEX);
    }

    /** The text {@link Pattern#quote} turned into {@code quoted}, or null. */
    private static String unquote(String quoted) {
        if (!quoted.startsWith("\\Q") || !quoted.endsWith("\\E") || quoted.length() < 4) return null;
        String inner = quoted.substring(2, quoted.length() - 2).replace("\\E\\\\E\\Q", "\\E");
        return Pattern.quote(inner).equals(quoted) ? inner : null;
    }
}
