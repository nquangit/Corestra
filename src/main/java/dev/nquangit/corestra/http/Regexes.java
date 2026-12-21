package dev.nquangit.corestra.http;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * User regexes run on Burp's handler threads (Auto Trigger criteria, live extraction, regex injection): patterns are
 * compiled once and cached, and the text they scan is wrapped by {@link #bounded} so a catastrophic pattern cannot hold
 * the thread: the scan stops with {@link Timeout} after {@link #LIMIT_MILLIS} or when the thread is interrupted.
 */
public final class Regexes {
    /** How long one regex operation may scan a message. */
    public static final long LIMIT_MILLIS = 2_000;
    private static final int MAX_CACHED = 512;
    private static final Map<String, Pattern> CACHE = new ConcurrentHashMap<>();

    private Regexes() {
    }

    /** {@link Pattern#compile(String, int)}, cached by pattern and flags. */
    public static Pattern compile(String regex, int flags) throws PatternSyntaxException {
        String key = flags + ":" + regex;
        Pattern cached = CACHE.get(key);
        if (cached != null) return cached;
        Pattern compiled = Pattern.compile(regex, flags);
        // shortcut: drop everything when full instead of LRU; projects hold far fewer than 512 distinct patterns.
        if (CACHE.size() >= MAX_CACHED) CACHE.clear();
        CACHE.put(key, compiled);
        return compiled;
    }

    /** {@code text} as seen by a matcher that must finish within {@link #LIMIT_MILLIS}. */
    public static CharSequence bounded(CharSequence text) {
        return bounded(text, LIMIT_MILLIS);
    }

    static CharSequence bounded(CharSequence text, long millis) {
        return new Deadline(text, System.nanoTime() + millis * 1_000_000L);
    }

    /**
     * Bounded {@code find} (or whole-text match) for live paths: a scan that runs out of time is logged at WARN under
     * {@code area}/{@code source} and counts as no match.
     */
    public static boolean find(Pattern pattern, CharSequence text, boolean whole,
                               dev.nquangit.corestra.diagnostics.CorestraLog.Area area, String source) {
        java.util.regex.Matcher matcher = pattern.matcher(bounded(text));
        try {
            return whole ? matcher.matches() : matcher.find();
        } catch (Timeout timeout) {
            dev.nquangit.corestra.diagnostics.CorestraLog.warn(area, source, "Pattern '" + pattern.pattern() + "' "
                    + timeout.getMessage() + "; treated as not matching", null);
            return false;
        }
    }

    /** A regex scan that ran out of time (or whose thread was interrupted); the operation must be treated as failed. */
    public static final class Timeout extends RuntimeException {
        Timeout(String message) {
            super(message, null, false, false);
        }
    }

    private static final class Deadline implements CharSequence {
        private final CharSequence text;
        private final long deadline;
        private int reads;

        Deadline(CharSequence text, long deadline) {
            this.text = text;
            this.deadline = deadline;
        }

        @Override public char charAt(int index) {
            if ((++reads & 0xFFF) == 0) {
                if (Thread.currentThread().isInterrupted()) throw new Timeout("regex stopped: the run was interrupted");
                if (System.nanoTime() - deadline > 0) throw new Timeout("regex took longer than " + LIMIT_MILLIS / 1000 + " s");
            }
            return text.charAt(index);
        }

        @Override public int length() {
            return text.length();
        }

        @Override public CharSequence subSequence(int start, int end) {
            return new Deadline(text.subSequence(start, end), deadline);
        }

        @Override public String toString() {
            return text.toString();
        }
    }
}
