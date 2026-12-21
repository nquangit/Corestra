package dev.nquangit.corestra.http.transform;

import dev.nquangit.corestra.auth.TotpReuse;

import java.util.Base64;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

/** Prevents reuse of a TOTP code for the same secret and time window. */
public final class TotpReplayGuard {
    private static final Consumer<String> NO_NOTICE = message -> { };
    private static final Function<String, TotpReuse> DEFAULT_POLICY = secret -> TotpReuse.PROJECT_DEFAULT;
    private static final Sleeper DEFAULT_SLEEPER = Thread::sleep;
    private static final ConcurrentHashMap<String, Usage> USAGE = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<WaitListener> WAIT_LISTENERS = new CopyOnWriteArrayList<>();
    private static final Object WAKE_LOCK = new Object();
    private static final Set<ActiveWait> ACTIVE_WAITS = new HashSet<>();
    private static volatile boolean enabled;
    private static volatile Consumer<String> notice = NO_NOTICE;
    private static volatile Sleeper sleeper = DEFAULT_SLEEPER;
    private static volatile Function<String, TotpReuse> policy = DEFAULT_POLICY;
    private static long wakeGeneration;
    /** Set while a render-only step is prepared: its codes are never sent, so they reserve nothing and never wait. */
    private static final ThreadLocal<Boolean> PREVIEW = ThreadLocal.withInitial(() -> false);
    /** Windows a send path reserved before taking a lock (secret → send time); {@link #sendTime} returns them as is. */
    private static final ThreadLocal<java.util.Map<String, Long>> RESERVED = new ThreadLocal<>();

    private TotpReplayGuard() { }

    /** Enables or disables fresh-code waiting. Disabled by default. */
    public static void setEnabled(boolean enabled) {
        TotpReplayGuard.enabled = enabled;
    }

    /** Installs the non-secret notice sink used when a send must wait. */
    public static void setNotice(Consumer<String> notice) {
        TotpReplayGuard.notice = notice == null ? NO_NOTICE : notice;
    }

    /** Installs the per-secret TOTP reuse policy. A null policy follows the project setting. */
    public static void setPolicy(Function<String, TotpReuse> policy) {
        TotpReplayGuard.policy = policy == null ? DEFAULT_POLICY : policy;
    }

    /** Describes a fresh-code wait without exposing the TOTP secret. */
    public record Wait(int periodSeconds, long untilEpochMillis) { }

    /** Receives lifecycle events for sends waiting on a fresh TOTP code. */
    public interface WaitListener {
        /** Called immediately before a send starts waiting. */
        void started(Wait wait);

        /** Called after the wait ends, including interruption or an early send. */
        void ended(Wait wait);
    }

    /** Adds a wait listener and returns an idempotent remover. */
    public static Runnable addWaitListener(WaitListener listener) {
        WaitListener required = Objects.requireNonNull(listener, "listener");
        WAIT_LISTENERS.add(required);
        return () -> WAIT_LISTENERS.remove(required);
    }

    /** Runs {@code action} on this thread with the guard off (render-only previews: the code is shown, not sent). */
    public static <T> T unguarded(java.util.function.Supplier<T> action) {
        boolean previous = PREVIEW.get();
        PREVIEW.set(true);
        try { return action.get(); }
        finally { PREVIEW.set(previous); }
    }

    /**
     * Runs {@code action} on this thread with windows already reserved by {@link #sendTime} (secret → send time), e.g.
     * before a profile lock: renders inside it use those times and neither wait nor reserve again.
     */
    public static <T> T withReserved(java.util.Map<String, Long> reserved, java.util.function.Supplier<T> action) {
        java.util.Map<String, Long> previous = RESERVED.get();
        RESERVED.set(reserved);
        try { return action.get(); }
        finally { RESERVED.set(previous); }
    }

    /** Wakes every current waiter so it sends with the code valid at wake time. */
    public static void sendNow() {
        long nowMillis = System.currentTimeMillis();
        synchronized (WAKE_LOCK) {
            wakeGeneration++;
            for (ActiveWait active : ACTIVE_WAITS) {
                synchronized (active.usage()) {
                    active.usage().last = step(active.parsed(), nowMillis);
                }
            }
            WAKE_LOCK.notifyAll();
        }
    }

    /** Clears process-wide usage and restores disabled defaults. */
    public static void reset() {
        enabled = false;
        notice = NO_NOTICE;
        sleeper = DEFAULT_SLEEPER;
        policy = DEFAULT_POLICY;
        WAIT_LISTENERS.clear();
        synchronized (WAKE_LOCK) {
            wakeGeneration++;
            ACTIVE_WAITS.clear();
            USAGE.clear();
            WAKE_LOCK.notifyAll();
        }
    }

    /**
     * Reserves a TOTP window and returns the time from which its code must be generated.
     * Invalid secrets pass through so {@link Totp#code(String, long)} keeps its established error.
     */
    public static long sendTime(String secretOrUri, long nowMillis) {
        java.util.Map<String, Long> reserved = RESERVED.get();
        Long reservedAt = reserved == null ? null : reserved.get(secretOrUri);
        if (reservedAt != null) return reservedAt;
        if (!guarded(secretOrUri)) return nowMillis;
        Parsed parsed = parsed(secretOrUri);
        if (parsed == null) return nowMillis;
        Usage usage = USAGE.computeIfAbsent(parsed.key(), ignored -> new Usage());
        ActiveWait active;
        long boundary;
        long waitMillis;
        long generation;
        synchronized (WAKE_LOCK) {
            generation = wakeGeneration;
            synchronized (usage) {
                long step = step(parsed, nowMillis);
                long target = usage.last == null ? step : Math.max(step, usage.last + 1);
                boundary = target * parsed.periodMillis() - Totp.clockOffsetMillis();
                waitMillis = boundary - nowMillis;
                usage.last = target; // reserve before sleeping so concurrent sends take later windows
            }
            if (waitMillis <= 0) return nowMillis;
            active = new ActiveWait(usage, parsed, new Wait(parsed.periodSeconds(), boundary + 250L));
            ACTIVE_WAITS.add(active);
        }

        long waitSeconds = Math.floorDiv(waitMillis + 999L, 1_000L);
        notice.accept("Corestra: TOTP code for this secret was already sent in this "
                + parsed.periodSeconds() + " s window; waiting " + waitSeconds + " s for the next code");
        notifyStarted(active.details());
        boolean sentNow;
        long codeTime;
        try {
            sentNow = sleep(waitMillis + 250L, generation);
            codeTime = sentNow ? System.currentTimeMillis() : Math.max(nowMillis, boundary + 250L);
            if (sentNow) {
                synchronized (usage) {
                    usage.last = Math.max(usage.last, step(parsed, codeTime));
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a fresh TOTP code", exception);
        } finally {
            synchronized (WAKE_LOCK) {
                ACTIVE_WAITS.remove(active);
            }
            notifyEnded(active.details());
        }
        return codeTime;
    }

    private static long step(Parsed parsed, long nowMillis) {
        return Math.floorDiv(nowMillis + Totp.clockOffsetMillis(), parsed.periodMillis());
    }

    private static boolean sleep(long millis, long generation) throws InterruptedException {
        Sleeper selected = sleeper;
        if (selected != DEFAULT_SLEEPER) {
            synchronized (WAKE_LOCK) {
                if (wakeGeneration != generation) return true;
            }
            selected.sleep(millis);
            synchronized (WAKE_LOCK) {
                return wakeGeneration != generation;
            }
        }
        long remainingNanos = millis * 1_000_000L;
        long deadline = System.nanoTime() + remainingNanos;
        synchronized (WAKE_LOCK) {
            while (wakeGeneration == generation && remainingNanos > 0L) {
                long waitMillis = remainingNanos / 1_000_000L;
                int waitNanos = (int) (remainingNanos % 1_000_000L);
                WAKE_LOCK.wait(waitMillis, waitNanos);
                remainingNanos = deadline - System.nanoTime();
            }
            return wakeGeneration != generation;
        }
    }

    private static void notifyStarted(Wait wait) {
        for (WaitListener listener : WAIT_LISTENERS) {
            try {
                listener.started(wait);
            } catch (RuntimeException ignored) {
                // Observers must not break a send.
            }
        }
    }

    private static void notifyEnded(Wait wait) {
        for (WaitListener listener : WAIT_LISTENERS) {
            try {
                listener.ended(wait);
            } catch (RuntimeException ignored) {
                // Observers must not break a send.
            }
        }
    }

    private static boolean guarded(String secretOrUri) {
        if (PREVIEW.get()) return false;
        TotpReuse reuse;
        try {
            reuse = policy.apply(secretOrUri);
        } catch (RuntimeException exception) {
            reuse = TotpReuse.PROJECT_DEFAULT;
        }
        if (reuse == null) reuse = TotpReuse.PROJECT_DEFAULT;
        return switch (reuse) {
            case WAIT_FOR_FRESH -> true;
            case ALLOW_REUSE -> false;
            case PROJECT_DEFAULT -> enabled;
        };
    }

    /** Marks the current code as consumed, for example after copying it to the clipboard. */
    public static void markUsed(String secretOrUri, long nowMillis) {
        if (!guarded(secretOrUri)) return;
        Parsed parsed = parsed(secretOrUri);
        if (parsed == null) return;
        Usage usage = USAGE.computeIfAbsent(parsed.key(), ignored -> new Usage());
        synchronized (usage) {
            long current = step(parsed, nowMillis);
            usage.last = usage.last == null ? current : Math.max(current, usage.last);
        }
    }

    static void setSleeper(Sleeper sleeper) {
        TotpReplayGuard.sleeper = sleeper == null ? DEFAULT_SLEEPER : sleeper;
    }

    private static Parsed parsed(String secretOrUri) {
        try {
            Totp.Params params = Totp.parse(secretOrUri);
            int period = params.periodSeconds();
            String key = Base64.getEncoder().encodeToString(params.secret()) + ":" + period;
            return new Parsed(key, period, period * 1_000L);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private static final class Usage {
        private Long last;
    }

    private record ActiveWait(Usage usage, Parsed parsed, Wait details) { }

    private record Parsed(String key, int periodSeconds, long periodMillis) { }
}
