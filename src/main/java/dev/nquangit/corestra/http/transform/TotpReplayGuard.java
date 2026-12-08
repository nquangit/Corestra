package dev.nquangit.corestra.http.transform;

import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Prevents reuse of a TOTP code for the same secret and time window. */
public final class TotpReplayGuard {
    private static final Consumer<String> NO_NOTICE = message -> { };
    private static final ConcurrentHashMap<String, Usage> USAGE = new ConcurrentHashMap<>();
    private static volatile boolean enabled;
    private static volatile Consumer<String> notice = NO_NOTICE;
    private static volatile Sleeper sleeper = Thread::sleep;

    private TotpReplayGuard() { }

    /** Enables or disables fresh-code waiting. Disabled by default. */
    public static void setEnabled(boolean enabled) {
        TotpReplayGuard.enabled = enabled;
    }

    /** Installs the non-secret notice sink used when a send must wait. */
    public static void setNotice(Consumer<String> notice) {
        TotpReplayGuard.notice = notice == null ? NO_NOTICE : notice;
    }

    /** Clears process-wide usage and restores disabled defaults. */
    public static void reset() {
        enabled = false;
        notice = NO_NOTICE;
        sleeper = Thread::sleep;
        USAGE.clear();
    }

    /**
     * Reserves a TOTP window and returns the time from which its code must be generated.
     * Invalid secrets pass through so {@link Totp#code(String, long)} keeps its established error.
     */
    public static long sendTime(String secretOrUri, long nowMillis) {
        if (!enabled) return nowMillis;
        Parsed parsed = parsed(secretOrUri);
        if (parsed == null) return nowMillis;
        Usage usage = USAGE.computeIfAbsent(parsed.key(), ignored -> new Usage());
        synchronized (usage) {
            long step = Math.floorDiv(nowMillis, parsed.periodMillis());
            // First unused step: codes depend only on the step number, so steps reserved in another
            // clock frame (local-time copy, a host with a different TotpClockSkew offset) never block for minutes.
            long target = step;
            while (usage.used.contains(target)) target++;
            long boundary = target * parsed.periodMillis();
            long wait = boundary - nowMillis;
            if (wait > 0) {
                long waitSeconds = Math.floorDiv(wait + 999L, 1_000L);
                notice.accept("Corestra: TOTP code for this secret was already sent in this "
                        + parsed.periodSeconds() + " s window; waiting " + waitSeconds + " s for the next code");
                try {
                    sleeper.sleep(wait + 250L);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while waiting for a fresh TOTP code", exception);
                }
                usage.reserve(target);
                return Math.max(nowMillis, boundary + 250L);
            }
            usage.reserve(target);
            return nowMillis;
        }
    }

    /** Marks the current code as consumed, for example after copying it to the clipboard. */
    public static void markUsed(String secretOrUri, long nowMillis) {
        if (!enabled) return;
        Parsed parsed = parsed(secretOrUri);
        if (parsed == null) return;
        Usage usage = USAGE.computeIfAbsent(parsed.key(), ignored -> new Usage());
        synchronized (usage) {
            long step = Math.floorDiv(nowMillis, parsed.periodMillis());
            usage.reserve(step);
        }
    }

    static void setSleeper(Sleeper sleeper) {
        TotpReplayGuard.sleeper = sleeper == null ? Thread::sleep : sleeper;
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
        private static final int MAX_STEPS = 64;
        private final java.util.TreeSet<Long> used = new java.util.TreeSet<>();

        /** Records a sent step; no step-based pruning, as another clock frame may still be on an older step. */
        private void reserve(long step) {
            used.add(step);
            while (used.size() > MAX_STEPS) used.pollFirst();
        }
    }

    private record Parsed(String key, int periodSeconds, long periodMillis) { }
}
