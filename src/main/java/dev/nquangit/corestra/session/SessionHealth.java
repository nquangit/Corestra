package dev.nquangit.corestra.session;

import java.util.ArrayDeque;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime login health per Session profile (never persisted): failed or useless logins back off (30 s, doubling, at most
 * 5 min) and after {@value #PAUSE_AFTER} in a row the profile stops logging in until the user retries. Shared by login on
 * demand, live re-login and scheduled authentication, so a wrong password cannot lock the account.
 */
public final class SessionHealth {
    /** First wait after a failed login. */
    public static final long FIRST_BACKOFF_MILLIS = 30_000L;
    /** Longest wait between automatic attempts. */
    public static final long MAX_BACKOFF_MILLIS = 300_000L;
    /** Failed or useless logins in a row that pause automatic logins. */
    public static final int PAUSE_AFTER = 5;
    /** More successful re-logins than this within {@link #RELOGIN_WINDOW_MILLIS} count as a failure. */
    public static final int MAX_RELOGINS_PER_WINDOW = 5;
    /** Window of {@link #MAX_RELOGINS_PER_WINDOW}. */
    public static final long RELOGIN_WINDOW_MILLIS = 60_000L;

    /**
     * One profile's health.
     *
     * @param failures failed or useless logins in a row
     * @param retryAtEpochMillis no automatic login before this time
     * @param paused no automatic login until the user retries
     * @param lastProblem why the last attempt failed
     */
    public record Status(int failures, long retryAtEpochMillis, boolean paused, String lastProblem) {
        /** Whether automatic logins wait at {@code now}. */
        public boolean blocks(long now) {
            return paused || now < retryAtEpochMillis;
        }

        /** Whole seconds until the next automatic attempt (at least 1 while waiting). */
        public long secondsLeft(long now) {
            return Math.max(1L, (retryAtEpochMillis - now + 999L) / 1_000L);
        }

        /** "Paused after 5 failed logins", "Login failing · retry in 27 s" or, once the wait is over, "… · retries on next request". */
        public String label(long now) {
            if (paused) return "Paused after " + failures + " failed logins";
            return now < retryAtEpochMillis ? "Login failing · retry in " + secondsLeft(now) + " s"
                    : "Login failing · retries on next request";
        }
    }

    private final ConcurrentHashMap<String, Status> statuses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ArrayDeque<Long>> relogins = new ConcurrentHashMap<>();

    /** The profile's health while something failed; empty when healthy. */
    public Optional<Status> status(String profileId) {
        return Optional.ofNullable(profileId == null ? null : statuses.get(profileId));
    }

    /** The status when it blocks automatic logins at {@code now}. */
    Optional<Status> blocking(String profileId, long now) {
        return status(profileId).filter(status -> status.blocks(now));
    }

    /** Records a failed or useless login and returns the new status. */
    Status failed(String profileId, String problem, long now) {
        return statuses.compute(profileId, (id, previous) -> {
            int failures = previous == null ? 1 : previous.failures() + 1;
            long delay = Math.min(MAX_BACKOFF_MILLIS, FIRST_BACKOFF_MILLIS << Math.min(failures - 1, 10));
            return new Status(failures, now + delay, failures >= PAUSE_AFTER, problem == null ? "" : problem);
        });
    }

    /** Records a successful re-login; true when it is one too many within the window. */
    boolean reloginSucceeded(String profileId, long now) {
        ArrayDeque<Long> times = relogins.computeIfAbsent(profileId, id -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= RELOGIN_WINDOW_MILLIS) times.pollFirst();
            times.addLast(now);
            return times.size() >= MAX_RELOGINS_PER_WINDOW;
        }
    }

    /** Forgets failures after a login that worked; the re-login rate window is kept. True when there were any. */
    boolean recovered(String profileId) {
        return statuses.remove(profileId) != null;
    }

    /** Forgets everything (a user retry, a cleared state, a saved profile); true when there were failures. */
    boolean reset(String profileId) {
        relogins.remove(profileId);
        return recovered(profileId);
    }
}
