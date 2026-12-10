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
 * Thread-safe, bounded, in-memory log of runtime errors (never persisted). Consecutive identical
 * errors collapse into one entry with a repeat count.
 */
public final class ErrorLog {
    /** Default maximum number of retained entries. */
    public static final int DEFAULT_CAPACITY = 2_000;
    /** Maximum retained characters per message. */
    public static final int MAX_MESSAGE_CHARS = 16 * 1024;
    static final String CLIPPED_SUFFIX = " … [truncated]";

    private static final AtomicReference<ErrorLog> INSTALLED = new AtomicReference<>();

    /** Feature area an error came from. */
    public enum Area {
        FLOWISE("Flowise"), MANUAL_TESTING("Manual Testing"), AUTH("Auth"), SESSION("Session"),
        AUTO_TRIGGER("Auto Trigger"), ACCESS("Access"), GLOBAL_RETRY("Global Retry"), WATCH("Watch"),
        STORAGE("Storage"), HOTKEYS("Hotkeys");

        private final String label;

        Area(String label) { this.label = label; }

        @Override
        public String toString() { return label; }
    }

    /** One (possibly collapsed) error row. */
    public record Entry(long firstAtMillis, long lastAtMillis, Area area, String source, String message, int count) {
        boolean sameError(Area otherArea, String otherSource, String otherMessage) {
            return area == otherArea && source.equals(otherSource) && message.equals(otherMessage);
        }
    }

    private final int capacity;
    private final Clock clock;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private long reported;

    /** Creates a log with the default capacity and the system clock. */
    public ErrorLog() {
        this(DEFAULT_CAPACITY, Clock.systemUTC());
    }

    /** Creates a bounded log with an injected clock. */
    public ErrorLog(int capacity, Clock clock) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Records one error; a repeat of the newest entry only bumps its count and time. */
    public void add(Area area, String source, String message) {
        Objects.requireNonNull(area, "area");
        String cleanSource = source == null ? "" : source.strip();
        String cleanMessage = clip(message == null || message.isBlank() ? "(no message)" : message.strip());
        long now = clock.millis();
        synchronized (entries) {
            reported++;
            Entry newest = entries.peekFirst();
            if (newest != null && newest.sameError(area, cleanSource, cleanMessage)) {
                entries.removeFirst();
                entries.addFirst(new Entry(newest.firstAtMillis(), now, area, cleanSource, cleanMessage,
                        newest.count() == Integer.MAX_VALUE ? newest.count() : newest.count() + 1));
            } else {
                entries.addFirst(new Entry(now, now, area, cleanSource, cleanMessage, 1));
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

    /** Total errors reported since creation (repeats included; not reset by {@link #clear()}). */
    public long reportedCount() {
        synchronized (entries) {
            return reported;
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

    /** Returns a sink that records each message here and still forwards it to {@code also} (e.g. Burp's error log). */
    public Consumer<String> sink(Area area, Consumer<String> also) {
        Objects.requireNonNull(area, "area");
        return message -> {
            add(area, "", stripPrefix(message));
            if (also != null) also.accept(message);
        };
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            try { listener.run(); } catch (RuntimeException ignored) { /* A broken listener must not hide errors. */ }
        }
    }

    static String clip(String message) {
        return message.length() <= MAX_MESSAGE_CHARS ? message
                : message.substring(0, MAX_MESSAGE_CHARS - CLIPPED_SUFFIX.length()) + CLIPPED_SUFFIX;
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

    /** Makes {@code log} the process-wide target of {@link #report}; {@code null} uninstalls. */
    public static void install(ErrorLog log) {
        INSTALLED.set(log);
    }

    /** Records an error in the installed log; does nothing when none is installed (tests, unload). */
    public static void report(Area area, String source, String message) {
        ErrorLog log = INSTALLED.get();
        if (log != null) log.add(area, source, message);
    }
}
