package dev.nquangit.corestra.diagnostics;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Corestra's single runtime log (the Log tab): thread-safe, bounded, in memory only, never persisted and never
 * forwarded to Burp's Extensions output. Entries carry a {@link Level}, a feature {@link Area}, an optional
 * multi-line details block and the {@link LogTrace} id active on the reporting thread, so a cause and its
 * effects can be followed across features. Consecutive identical entries collapse into one with a repeat count.
 *
 * <p>Only entries at or above the {@linkplain #recordLevel() record level} are kept. Hot paths must check
 * {@link #enabled(Level)} (or the static {@link #isEnabled(Level)}) before building DEBUG text.</p>
 */
public final class CorestraLog {
    /** Default maximum number of retained entries. */
    public static final int DEFAULT_CAPACITY = 5_000;
    /** Maximum retained characters per message. */
    public static final int MAX_MESSAGE_CHARS = 16 * 1024;
    /** Maximum retained characters of the details block. */
    public static final int MAX_DETAILS_CHARS = 32 * 1024;
    /** Record level used until the user picks another one. */
    public static final Level DEFAULT_RECORD_LEVEL = Level.INFO;
    static final String CLIPPED_SUFFIX = " … [truncated]";

    private static final AtomicReference<CorestraLog> INSTALLED = new AtomicReference<>();

    /** Severity, most severe first. A record level keeps its own entries and every more severe one. */
    public enum Level {
        ERROR, WARN, INFO, DEBUG;

        /** Whether an entry of this level is kept when {@code recordLevel} is selected. */
        public boolean within(Level recordLevel) {
            return ordinal() <= Objects.requireNonNull(recordLevel, "recordLevel").ordinal();
        }
    }

    /** Feature area an entry came from. New values are appended. */
    public enum Area {
        FLOWISE("Flowise"), MANUAL_TESTING("Manual Testing"), AUTH("Auth"), SESSION("Session"),
        AUTO_TRIGGER("Auto Trigger"), ACCESS("Access"), GLOBAL_RETRY("Global Retry"), WATCH("Watch"),
        STORAGE("Storage"), HOTKEYS("Hotkeys"), EXTENSION("Extension"), SCHEDULER("Scheduler"), SHADOW("Shadow"),
        WEBSOCKET("WebSocket");

        private final String label;

        Area(String label) { this.label = label; }

        @Override
        public String toString() { return label; }
    }

    /**
     * One (possibly collapsed) row.
     *
     * @param details multi-line context ({@code key  value} lines, stack traces); empty when none
     * @param trace   {@link LogTrace} id active when reported; empty when none
     */
    public record Entry(long firstAtMillis, long lastAtMillis, Level level, Area area, String source, String message,
                        String details, String trace, int count) {
        boolean same(Level otherLevel, Area otherArea, String otherSource, String otherMessage, String otherTrace) {
            return level == otherLevel && area == otherArea && source.equals(otherSource)
                    && message.equals(otherMessage) && trace.equals(otherTrace);
        }
    }

    private final int capacity;
    private final Clock clock;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile Level recordLevel = DEFAULT_RECORD_LEVEL;
    private long problems;

    /** Creates a log with the default capacity and the system clock. */
    public CorestraLog() {
        this(DEFAULT_CAPACITY, Clock.systemUTC());
    }

    /** Creates a bounded log with an injected clock. */
    public CorestraLog(int capacity, Clock clock) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Lowest severity that is recorded (entries below it are dropped at the call). */
    public Level recordLevel() {
        return recordLevel;
    }

    /** Changes the record level; existing entries are kept. */
    public void setRecordLevel(Level level) {
        recordLevel = Objects.requireNonNull(level, "level");
        notifyListeners();
    }

    /** Whether an entry of {@code level} would be recorded now. */
    public boolean enabled(Level level) {
        return level.within(recordLevel);
    }

    /** Records an ERROR with the current trace (kept for the original Errors-tab callers). */
    public void add(Area area, String source, String message) {
        log(Level.ERROR, area, source, message, "");
    }

    /** Records an entry with the trace active on this thread. */
    public void log(Level level, Area area, String source, String message, String details) {
        log(level, area, source, message, details, LogTrace.current());
    }

    /** Records an entry with an explicit trace id (for work handed to another thread). */
    public void log(Level level, Area area, String source, String message, String details, String trace) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(area, "area");
        if (!enabled(level)) return;
        String cleanSource = source == null ? "" : source.strip();
        String cleanMessage = clip(message == null || message.isBlank() ? "(no message)" : message.strip(), MAX_MESSAGE_CHARS);
        String cleanDetails = details == null ? "" : clip(details.strip(), MAX_DETAILS_CHARS);
        String cleanTrace = trace == null ? "" : trace.strip();
        long now = clock.millis();
        synchronized (entries) {
            if (level.within(Level.WARN)) problems++;
            Entry newest = entries.peekFirst();
            if (newest != null && newest.same(level, area, cleanSource, cleanMessage, cleanTrace)) {
                entries.removeFirst();
                entries.addFirst(new Entry(newest.firstAtMillis(), now, level, area, cleanSource, cleanMessage,
                        cleanDetails, cleanTrace, newest.count() == Integer.MAX_VALUE ? newest.count() : newest.count() + 1));
            } else {
                entries.addFirst(new Entry(now, now, level, area, cleanSource, cleanMessage, cleanDetails, cleanTrace, 1));
                while (entries.size() > capacity) entries.removeLast();
            }
        }
        notifyListeners();
    }

    /** Returns a newest-first immutable snapshot. */
    public List<Entry> snapshot() {
        synchronized (entries) {
            return List.copyOf(entries);
        }
    }

    /** ERROR and WARN entries reported since creation, repeats included (not reset by {@link #clear()}); drives the tab badge. */
    public long reportedCount() {
        synchronized (entries) {
            return problems;
        }
    }

    /** Removes every entry. */
    public void clear() {
        synchronized (entries) {
            entries.clear();
        }
        notifyListeners();
    }

    /** Registers a change listener; it runs on the reporting thread. */
    public void addListener(Runnable listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Removes a change listener. */
    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /** Returns a sink that records each message as an ERROR of {@code area} (a leading "Corestra: " is dropped). */
    public Consumer<String> sink(Area area) {
        return sink(area, Level.ERROR);
    }

    /** Returns a sink that records each message at {@code level} in {@code area}. */
    public Consumer<String> sink(Area area, Level level) {
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(level, "level");
        return message -> log(level, area, "", stripPrefix(message), "");
    }

    /**
     * Formats context lines for an entry's details: pairs of label and value, one {@code label  value} line each;
     * pairs whose value is null or blank are skipped.
     */
    public static String details(Object... labelValuePairs) {
        if (labelValuePairs.length % 2 != 0) throw new IllegalArgumentException("details needs label/value pairs");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < labelValuePairs.length; i += 2) {
            Object value = labelValuePairs[i + 1];
            if (value == null || String.valueOf(value).isBlank()) continue;
            if (!text.isEmpty()) text.append('\n');
            text.append(String.format(java.util.Locale.ROOT, "%-12s %s", labelValuePairs[i], value));
        }
        return text.toString();
    }

    /** Formats a throwable for details: its class and message, plus the stack trace when DEBUG is recorded. */
    public static String describe(Throwable failure) {
        if (failure == null) return "";
        String head = failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        if (!isEnabled(Level.DEBUG)) return head;
        java.io.StringWriter trace = new java.io.StringWriter();
        failure.printStackTrace(new java.io.PrintWriter(trace));
        return trace.toString().strip();
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            try { listener.run(); } catch (RuntimeException ignored) { /* A broken listener must not hide entries. */ }
        }
    }

    static String clip(String message) {
        return clip(message, MAX_MESSAGE_CHARS);
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - CLIPPED_SUFFIX.length()) + CLIPPED_SUFFIX;
    }

    private static String stripPrefix(String message) {
        if (message == null) return null;
        return message.startsWith("Corestra: ") ? message.substring("Corestra: ".length()) : message;
    }

    /** Reports that a malformed stored document was moved aside so Corestra could start without it. */
    public static void reportQuarantine(String what, String quarantineKey) {
        report(Area.STORAGE, what, "Saved data could not be read and was moved to project key '" + quarantineKey
                + "'; Corestra continued without it.");
    }

    /** {@link #reportQuarantine(String, String)} with the parse error, so the user can tell what was wrong. */
    public static void reportQuarantine(String what, String quarantineKey, Throwable cause) {
        error(Area.STORAGE, what, "Saved data could not be read and was moved to project key '" + quarantineKey
                + "'; Corestra continued without it.", cause == null ? "" : details("Cause", describe(cause)));
    }

    /** Makes {@code log} the process-wide target of the static helpers; {@code null} uninstalls. */
    public static void install(CorestraLog log) {
        INSTALLED.set(log);
    }

    /** The installed log, if any. */
    public static java.util.Optional<CorestraLog> installed() {
        return java.util.Optional.ofNullable(INSTALLED.get());
    }

    /** Whether the installed log records {@code level}; false when none is installed (tests, unload). */
    public static boolean isEnabled(Level level) {
        CorestraLog log = INSTALLED.get();
        return log != null && log.enabled(level);
    }

    /** Records an ERROR in the installed log; does nothing when none is installed. */
    public static void report(Area area, String source, String message) {
        report(Level.ERROR, area, source, message, "");
    }

    /** Records an entry in the installed log with the current trace; does nothing when none is installed. */
    public static void report(Level level, Area area, String source, String message, String details) {
        CorestraLog log = INSTALLED.get();
        if (log != null) log.log(level, area, source, message, details);
    }

    /** ERROR shortcut for the installed log. */
    public static void error(Area area, String source, String message, String details) {
        report(Level.ERROR, area, source, message, details);
    }

    /** WARN shortcut for the installed log. */
    public static void warn(Area area, String source, String message, String details) {
        report(Level.WARN, area, source, message, details);
    }

    /** INFO shortcut for the installed log. */
    public static void info(Area area, String source, String message, String details) {
        report(Level.INFO, area, source, message, details);
    }

    /**
     * DEBUG shortcut for the installed log; the details supplier only runs when DEBUG is recorded, so callers on
     * hot paths pay nothing while debug is off.
     */
    public static void debug(Area area, String source, String message, java.util.function.Supplier<String> details) {
        if (!isEnabled(Level.DEBUG)) return;
        report(Level.DEBUG, area, source, message, details == null ? "" : details.get());
    }
}
