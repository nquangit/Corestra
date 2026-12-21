package dev.nquangit.corestra.http;

/**
 * Per-host request limits for Access runs, races and Manual Testing sends.
 *
 * @param maxConcurrent most requests in flight to one host at a time; 0 = no limit
 * @param minDelayMillis least time between the starts of two requests to one host; 0 = none (races ignore it)
 */
public record ThrottleLimits(int maxConcurrent, long minDelayMillis) {
    /** Upper bound of {@link #maxConcurrent()}. */
    public static final int MAX_CONCURRENT = 100;
    /** Upper bound of {@link #minDelayMillis()} (one minute). */
    public static final long MAX_DELAY_MILLIS = 60_000;
    /** No throttling. */
    public static final ThrottleLimits NONE = new ThrottleLimits(0, 0);

    public ThrottleLimits {
        maxConcurrent = Math.max(0, Math.min(MAX_CONCURRENT, maxConcurrent));
        minDelayMillis = Math.max(0, Math.min(MAX_DELAY_MILLIS, minDelayMillis));
    }

    /** Whether nothing is limited. */
    public boolean off() {
        return maxConcurrent == 0 && minDelayMillis == 0;
    }

    /** One line for status and log text, e.g. "2 concurrent, 500 ms apart per host". */
    public String describe() {
        if (off()) return "no throttling";
        String concurrent = maxConcurrent == 0 ? "" : maxConcurrent + " concurrent";
        String delay = minDelayMillis == 0 ? "" : minDelayMillis + " ms apart";
        return (concurrent.isEmpty() ? delay : delay.isEmpty() ? concurrent : concurrent + ", " + delay) + " per host";
    }
}
