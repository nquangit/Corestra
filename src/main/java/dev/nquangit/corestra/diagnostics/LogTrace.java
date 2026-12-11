package dev.nquangit.corestra.diagnostics;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Trace ids that link a cause to its effects in the Log tab. A trace is active per thread while a {@link Scope}
 * is open; every {@link CorestraLog} entry made on that thread carries it. Work handed to another thread must
 * capture {@link #current()} and reopen it there ({@link #open(String)}).
 *
 * <p>Ids are short and readable: {@code L-<messageId>} for a live Burp message, and {@code <prefix>-<n>} from
 * {@link #next(String)} for Corestra runs ({@code M} Manual Testing, {@code F} Flowise, {@code A} Access,
 * {@code S} scheduler, {@code T} Auto Trigger, {@code W} Watch).</p>
 */
public final class LogTrace {
    /** Prefix of Manual Testing run traces. */
    public static final String MANUAL = "M";
    /** Prefix of Flowise run traces. */
    public static final String FLOWISE = "F";
    /** Prefix of Access Testing run traces. */
    public static final String ACCESS = "A";
    /** Prefix of scheduler / keep-alive traces. */
    public static final String SCHEDULER = "S";
    /** Prefix of Auto Trigger traces started off a live message. */
    public static final String AUTO_TRIGGER = "T";
    /** Prefix of Watch traces. */
    public static final String WATCH = "W";

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();
    private static final Map<String, AtomicLong> COUNTERS = new ConcurrentHashMap<>();

    private LogTrace() {
    }

    /** The trace active on this thread, or "" when none. */
    public static String current() {
        String trace = CURRENT.get();
        return trace == null ? "" : trace;
    }

    /** The trace id of a live Burp message. */
    public static String live(int messageId) {
        return "L-" + messageId;
    }

    /** A new process-unique id such as {@code M-7}. */
    public static String next(String prefix) {
        return prefix + "-" + COUNTERS.computeIfAbsent(prefix, ignored -> new AtomicLong()).incrementAndGet();
    }

    /** Makes {@code trace} current until the scope closes, then restores the previous one. A blank id clears it. */
    public static Scope open(String trace) {
        String previous = CURRENT.get();
        if (trace == null || trace.isBlank()) CURRENT.remove();
        else CURRENT.set(trace.strip());
        return new Scope(previous);
    }

    /**
     * Keeps the active trace when there is one (the work is an effect of it), otherwise opens a new
     * {@code prefix-n} trace. Use for runs that may be started either directly or by another traced action.
     */
    public static Scope openIfAbsent(String prefix) {
        return open(current().isEmpty() ? next(prefix) : current());
    }

    /** Restores the previous trace on close; never throws. */
    public static final class Scope implements AutoCloseable {
        private final String previous;
        private boolean closed;

        private Scope(String previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }
}
