package dev.nquangit.corestra.http;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Per-host request limiter shared by every throttled sender (Access runs, races, Manual Testing): at most
 * {@link ThrottleLimits#maxConcurrent()} requests in flight to one host, request starts at least
 * {@link ThrottleLimits#minDelayMillis()} apart. Limits are read at each request: the project setting, or the
 * calling thread's override (an Access plan run).
 */
public final class HostThrottle {
    /** A held slot; closing it lets the next request to the host go. */
    public interface Permit extends AutoCloseable {
        @Override void close();
    }

    private static final Permit FREE = () -> { };
    private static final ThreadLocal<ThrottleLimits> OVERRIDE = new ThreadLocal<>();

    private final Supplier<ThrottleLimits> projectLimits;
    // shortcut: one entry per host ever throttled, never pruned; prune idle hosts if sessions hit thousands of hosts.
    private final Map<String, Host> hosts = new HashMap<>();
    private int waiting;

    private static final class Host {
        int active;
        boolean started;
        long nextStartNanos;
    }

    /** @param projectLimits the project setting, read at each request (null value = no throttling) */
    public HostThrottle(Supplier<ThrottleLimits> projectLimits) {
        this.projectLimits = Objects.requireNonNull(projectLimits, "projectLimits");
    }

    /** Runs {@code work} with {@code limits} in place of the project setting for requests sent by this thread. */
    public static <T> T withOverride(ThrottleLimits limits, Supplier<T> work) {
        if (limits == null) return work.get();
        ThrottleLimits previous = OVERRIDE.get();
        OVERRIDE.set(limits);
        try {
            return work.get();
        } finally {
            if (previous == null) OVERRIDE.remove(); else OVERRIDE.set(previous);
        }
    }

    /** The limits a request sent from this thread gets now. */
    public ThrottleLimits limits() {
        ThrottleLimits override = OVERRIDE.get();
        if (override != null) return override;
        ThrottleLimits project = projectLimits.get();
        return project == null ? ThrottleLimits.NONE : project;
    }

    /**
     * Waits until a request to {@code host} may start, then holds a slot until the permit is closed.
     *
     * @param host target host (case-insensitive)
     * @param delay false for race workers, which keep only the concurrency limit
     */
    public Permit acquire(String host, boolean delay) throws InterruptedException {
        ThrottleLimits limits = limits();
        if (limits.off() || (!delay && limits.maxConcurrent() == 0)) return FREE;
        String key = Objects.requireNonNullElse(host, "").toLowerCase(Locale.ROOT);
        Host state;
        synchronized (this) {
            state = hosts.computeIfAbsent(key, k -> new Host());
            boolean counted = false;
            try {
                while (true) {
                    long waitNanos = 0;
                    if (limits.maxConcurrent() > 0 && state.active >= limits.maxConcurrent()) {
                        waitNanos = Long.MAX_VALUE; // until a slot is released
                    } else if (delay && limits.minDelayMillis() > 0) {
                        waitNanos = state.started ? state.nextStartNanos - System.nanoTime() : 0;
                    }
                    if (waitNanos <= 0) break;
                    if (!counted) { waiting++; counted = true; }
                    if (waitNanos == Long.MAX_VALUE) wait();
                    else TimeUnit.NANOSECONDS.timedWait(this, waitNanos);
                }
            } finally {
                if (counted) waiting--;
            }
            if (delay && limits.minDelayMillis() > 0) {
                state.started = true;
                state.nextStartNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.minDelayMillis());
            }
            state.active++;
        }
        Host held = state;
        return new Permit() {
            private boolean closed;

            @Override
            public void close() {
                synchronized (HostThrottle.this) {
                    if (closed) return;
                    closed = true;
                    held.active--;
                    HostThrottle.this.notifyAll();
                }
            }
        };
    }

    /** Requests waiting for a slot right now, across hosts (shown as "throttled: N waiting"). */
    public synchronized int waiting() {
        return waiting;
    }

    /** "throttled: N waiting", or empty when nothing waits. */
    public String status() {
        int now = waiting();
        return now == 0 ? "" : "throttled: " + now + " waiting";
    }
}
