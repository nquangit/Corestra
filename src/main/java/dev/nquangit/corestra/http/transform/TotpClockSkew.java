package dev.nquangit.corestra.http.transform;

import java.time.DateTimeException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Learns short-lived per-host clock offsets from HTTP Date response headers. */
public final class TotpClockSkew {
    public static final long THRESHOLD_MILLIS = 5_000L;
    static final long MAX_SAMPLE_MILLIS = 600_000L;
    static final long SAMPLE_TTL_MILLIS = 1_800_000L;
    static final int WINDOW = 5;
    static final int MAX_HOSTS = 256;

    private static final Consumer<String> NO_NOTICE = message -> { };
    private static final ConcurrentHashMap<String, HostSamples> SAMPLES = new ConcurrentHashMap<>();
    private static final ThreadLocal<String> CURRENT_HOST = new ThreadLocal<>();
    private static volatile boolean enabled;
    private static volatile Consumer<String> notice = NO_NOTICE;
    private static volatile long generation;

    private TotpClockSkew() { }

    /** Enables or disables learning and correction; disabling clears all learned offsets. */
    public static void setEnabled(boolean enabled) {
        synchronized (TotpClockSkew.class) {
            if (enabled) {
                TotpClockSkew.enabled = true;
                return;
            }
            TotpClockSkew.enabled = false;
            generation++;
            SAMPLES.clear();
        }
    }

    /** Returns whether clock-skew learning and correction are enabled. */
    public static boolean isEnabled() {
        return enabled;
    }

    /** Installs the non-secret notice sink used when a material skew is learned. */
    public static void setNotice(Consumer<String> notice) {
        TotpClockSkew.notice = notice == null ? NO_NOTICE : notice;
    }

    /** Restores disabled defaults and clears learned offsets and the current thread's host. */
    public static void reset() {
        setEnabled(false);
        notice = NO_NOTICE;
        CURRENT_HOST.remove();
    }

    /**
     * Adds a clock-offset sample from an HTTP Date header.
     *
     * @param host response host
     * @param dateHeader HTTP Date header value
     * @param hasAge whether the response also has an Age header
     * @param receivedAtMillis local time when the response was received
     */
    public static void observe(String host, String dateHeader, boolean hasAge, long receivedAtMillis) {
        long observedGeneration = generation;
        if (!enabled || hasAge) return;
        String normalizedHost = normalizeHost(host);
        Long dateMillis = parseDate(dateHeader);
        if (normalizedHost == null || dateMillis == null) return;

        long sample;
        try {
            sample = Math.subtractExact(Math.addExact(dateMillis, 500L), receivedAtMillis);
        } catch (ArithmeticException exception) {
            return;
        }
        if (sample < -MAX_SAMPLE_MILLIS || sample > MAX_SAMPLE_MILLIS) return;

        if (!enabled || generation != observedGeneration) return;
        HostSamples hostSamples = SAMPLES.computeIfAbsent(normalizedHost, ignored -> new HostSamples());
        synchronized (hostSamples) {
            if (!enabled || generation != observedGeneration) return;
            hostSamples.samples.addLast(new Sample(sample, receivedAtMillis));
            while (hostSamples.samples.size() > WINDOW) hostSamples.samples.removeFirst();
            String message = notice(hostSamples, normalizedHost,
                    median(hostSamples, receivedAtMillis).orElseThrow());
            if (message != null) notice.accept(message);
        }
        if (SAMPLES.size() > MAX_HOSTS) evictStale(receivedAtMillis);
    }

    /** Drops hosts whose samples have all expired, so browsing many hosts cannot grow the map forever. */
    private static void evictStale(long nowMillis) {
        SAMPLES.entrySet().removeIf(entry -> {
            synchronized (entry.getValue()) {
                return median(entry.getValue(), nowMillis).isEmpty();
            }
        });
    }

    /** Returns local time corrected for the host in the current thread's scope. */
    public static long correct(long localMillis) {
        if (!enabled) return localMillis;
        String host = CURRENT_HOST.get();
        if (host == null) return localMillis;
        OptionalLong offset = offset(host, localMillis);
        if (offset.isEmpty()) return localMillis;
        long value = offset.getAsLong();
        return value <= -THRESHOLD_MILLIS || value >= THRESHOLD_MILLIS ? localMillis + value : localMillis;
    }

    /** Runs a body with a normalized current host and restores the previous scope afterward. */
    public static <T> T forHost(String host, Supplier<T> body) {
        String previous = CURRENT_HOST.get();
        String normalizedHost = normalizeHost(host);
        if (normalizedHost == null) CURRENT_HOST.remove();
        else CURRENT_HOST.set(normalizedHost);
        try {
            return body.get();
        } finally {
            if (previous == null) CURRENT_HOST.remove();
            else CURRENT_HOST.set(previous);
        }
    }

    /** Like {@link #forHost} but keeps an enclosing scope's host; {@code host} is only the fallback. */
    public static <T> T forHostIfUnset(String host, Supplier<T> body) {
        return CURRENT_HOST.get() != null ? body.get() : forHost(host, body);
    }

    static int hostCount() {
        return SAMPLES.size();
    }

    static OptionalLong offset(String host, long nowMillis) {
        long observedGeneration = generation;
        if (!enabled) return OptionalLong.empty();
        String normalizedHost = normalizeHost(host);
        if (normalizedHost == null) return OptionalLong.empty();
        HostSamples hostSamples = SAMPLES.get(normalizedHost);
        if (hostSamples == null) return OptionalLong.empty();
        synchronized (hostSamples) {
            if (!enabled || generation != observedGeneration) return OptionalLong.empty();
            return median(hostSamples, nowMillis);
        }
    }

    private static Long parseDate(String dateHeader) {
        if (dateHeader == null || dateHeader.isBlank()) return null;
        try {
            return ZonedDateTime.parse(dateHeader.strip(), DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli();
        } catch (DateTimeException | ArithmeticException exception) {
            return null;
        }
    }

    private static String normalizeHost(String host) {
        if (host == null || host.isBlank()) return null;
        String normalized = host.strip().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[")) {
            int bracket = normalized.indexOf(']');
            if (bracket >= 0 && isPort(normalized, bracket + 1)) {
                normalized = normalized.substring(0, bracket + 1);
            }
        } else {
            int colon = normalized.lastIndexOf(':');
            if (colon >= 0 && normalized.indexOf(':') == colon && isPort(normalized, colon)) {
                normalized = normalized.substring(0, colon);
            }
        }
        return normalized.isBlank() ? null : normalized;
    }

    private static boolean isPort(String host, int colon) {
        if (colon >= host.length() || host.charAt(colon) != ':' || colon + 1 == host.length()) return false;
        for (int index = colon + 1; index < host.length(); index++) {
            if (host.charAt(index) < '0' || host.charAt(index) > '9') return false;
        }
        return true;
    }

    private static OptionalLong median(HostSamples hostSamples, long nowMillis) {
        long[] values = new long[hostSamples.samples.size()];
        int count = 0;
        for (Sample sample : hostSamples.samples) {
            if (!expired(sample.receivedAtMillis(), nowMillis)) values[count++] = sample.offsetMillis();
        }
        if (count == 0) return OptionalLong.empty();
        Arrays.sort(values, 0, count);
        int middle = count / 2;
        if ((count & 1) == 1) return OptionalLong.of(values[middle]);
        return OptionalLong.of(Math.floorDiv(values[middle - 1] + values[middle], 2L));
    }

    private static boolean expired(long receivedAtMillis, long nowMillis) {
        if (receivedAtMillis >= nowMillis) return false;
        try {
            return Math.subtractExact(nowMillis, receivedAtMillis) > SAMPLE_TTL_MILLIS;
        } catch (ArithmeticException exception) {
            return true;
        }
    }

    private static String notice(HostSamples hostSamples, String host, long median) {
        boolean material = median <= -THRESHOLD_MILLIS || median >= THRESHOLD_MILLIS;
        if (!material) {
            if (hostSamples.lastLogged == null) return null;
            hostSamples.lastLogged = null;
            return "Corestra: TOTP clock skew for " + host + " is back under 5 s; using local time";
        }
        if (hostSamples.lastLogged != null
                && Math.abs(median - hostSamples.lastLogged) < THRESHOLD_MILLIS) return null;
        hostSamples.lastLogged = median;
        long seconds = Math.round(median / 1_000.0);
        String signedSeconds = seconds >= 0 ? "+" + seconds : Long.toString(seconds);
        return "Corestra: TOTP clock skew for " + host + ": server clock is " + signedSeconds
                + " s from local; send-time TOTP codes for this host use server time";
    }

    private static final class HostSamples {
        private final ArrayDeque<Sample> samples = new ArrayDeque<>();
        private Long lastLogged;
    }

    private record Sample(long offsetMillis, long receivedAtMillis) { }
}
