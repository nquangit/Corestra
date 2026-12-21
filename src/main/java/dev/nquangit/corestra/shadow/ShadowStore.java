package dev.nquangit.corestra.shadow;

import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.manual.ManualLaneMatrix;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Shadow results in memory only: one {@link Row} per replayed original request, oldest evicted first once there are
 * more than {@link #MAX_ROWS} rows or more than {@link #MAX_BYTES} stored. Thread-safe; rows are immutable.
 */
public final class ShadowStore {
    public static final int MAX_ROWS = 1_000;
    public static final long MAX_BYTES = 64L * 1024 * 1024;
    /** Stored body bytes per message; the rest is cut (the length column still shows the full size). */
    public static final int BODY_CAP = 256 * 1024;

    private final LinkedHashMap<Long, Row> rows = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private long nextId = 1;
    private long bytes;

    /** How a replay compares with the original response. */
    public enum Marker {
        /** Not replayed yet. */
        PENDING("…", "Waiting"),
        /** Same status, equal body after the ignore rules. */
        SAME("=", "Same as original"),
        /** Same status class (2xx, 4xx, ...), body differs. */
        SAME_STATUS("≈", "Same status class, different body"),
        /** Another status class. */
        DIFFERENT("≠", "Different status class"),
        /** Not sent: the actor could not be prepared, or the send failed. */
        FAILED("!", "Not sent");

        private final String symbol;
        private final String label;

        Marker(String symbol, String label) { this.symbol = symbol; this.label = label; }

        public String symbol() { return symbol; }

        @Override public String toString() { return label; }
    }

    /** One stored message: request and response bytes (body cut at {@link #BODY_CAP}), status and full body length. */
    public record Message(byte[] request, byte[] response, int status, int length, boolean cut) {
        public Message {
            request = Objects.requireNonNullElse(request, new byte[0]);
            response = Objects.requireNonNullElse(response, new byte[0]);
        }

        /** Caps both bodies and reads the status and body length of {@code response} (null = no response). */
        public static Message of(byte[] request, byte[] response) {
            byte[] req = capped(request);
            byte[] res = capped(response);
            return new Message(req, res, ShadowStore.status(response), bodyLength(response),
                    (request != null && req.length < request.length) || (response != null && res.length < response.length));
        }

        long size() { return request.length + response.length; }
    }

    /** One actor's replay. {@code message} is null when nothing was sent; {@code error} says why. */
    public record Result(String actorId, String actorName, Marker marker, Message message, String error) { }

    /** One original request and its replays, by actor id in column order. */
    public record Row(long id, long time, String method, String url, boolean secure, String host, int port, Message original,
                      Map<String, Result> results) {
        public Row {
            results = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(results));
        }

        Row with(Result result) {
            LinkedHashMap<String, Result> next = new LinkedHashMap<>(results);
            next.put(result.actorId(), result);
            return new Row(id, time, method, url, secure, host, port, original, next);
        }

        long size() {
            long size = original.size();
            for (Result result : results.values()) if (result.message() != null) size += result.message().size();
            return size;
        }
    }

    /** Adds a row whose actors are all {@link Marker#PENDING}; returns it. */
    public Row add(long time, ShadowRequest request, byte[] originalResponse, List<String> actorIds, List<String> actorNames) {
        LinkedHashMap<String, Result> pending = new LinkedHashMap<>();
        for (int i = 0; i < actorIds.size(); i++) {
            pending.put(actorIds.get(i), new Result(actorIds.get(i), actorNames.get(i), Marker.PENDING, null, null));
        }
        Row row;
        synchronized (this) {
            row = new Row(nextId++, time, request.method(), request.url(), request.secure(), request.host(), request.port(),
                    Message.of(request.raw(), originalResponse), pending);
            rows.put(row.id(), row);
            bytes += row.size();
            evict();
        }
        fire();
        return row;
    }

    /** Records one actor's result on row {@code id} (ignored when the row was removed meanwhile). */
    public void update(long id, Result result) {
        synchronized (this) {
            Row row = rows.get(id);
            if (row == null) return;
            Row next = row.with(result);
            rows.put(id, next);
            bytes += next.size() - row.size();
            evict();
        }
        fire();
    }

    /** Every row, oldest first. */
    public synchronized List<Row> rows() { return List.copyOf(rows.values()); }

    /** The row, or null when it was evicted or removed. */
    public synchronized Row row(long id) { return rows.get(id); }

    public void remove(long id) {
        synchronized (this) {
            Row row = rows.remove(id);
            if (row != null) bytes -= row.size();
        }
        fire();
    }

    public void clear() {
        synchronized (this) {
            rows.clear();
            bytes = 0;
        }
        fire();
    }

    synchronized long bytes() { return bytes; }

    /** Runs {@code listener} (on the changing thread) after every change. */
    public void addListener(Runnable listener) { listeners.add(Objects.requireNonNull(listener)); }

    private void evict() {
        var oldest = rows.values().iterator();
        while ((rows.size() > MAX_ROWS || bytes > MAX_BYTES) && oldest.hasNext()) {
            bytes -= oldest.next().size();
            oldest.remove();
        }
    }

    private void fire() {
        for (Runnable listener : listeners) listener.run();
    }

    /**
     * Compares a replay's response with the original: same status and equal body after {@code rules} → SAME; same
     * status class → SAME_STATUS; otherwise DIFFERENT. Reuses Manual Testing Compare's normalisation.
     */
    public static Marker compare(byte[] original, byte[] replay, ManualIgnoreRules rules) {
        int a = status(original);
        int b = status(replay);
        try {
            if (a == b && ManualLaneMatrix.normalize(original, rules).bodyKey().equals(ManualLaneMatrix.normalize(replay, rules).bodyKey())) {
                return Marker.SAME;
            }
        } catch (RuntimeException unreadable) { // compare by status only
        }
        return a / 100 == b / 100 ? Marker.SAME_STATUS : Marker.DIFFERENT;
    }

    static byte[] capped(byte[] raw) {
        if (raw == null) return new byte[0];
        int bodyStart = bodyStart(raw);
        return raw.length - bodyStart > BODY_CAP ? Arrays.copyOf(raw, bodyStart + BODY_CAP) : raw;
    }

    static int status(byte[] response) {
        if (response == null) return 0;
        String head = new String(response, 0, Math.min(response.length, 64), StandardCharsets.ISO_8859_1);
        String[] parts = head.split("[ \r\n]", 3);
        try { return parts.length > 1 ? Integer.parseInt(parts[1]) : 0; } catch (NumberFormatException e) { return 0; }
    }

    static int bodyLength(byte[] response) {
        return response == null ? 0 : response.length - bodyStart(response);
    }

    private static int bodyStart(byte[] raw) {
        for (int i = 0; i + 3 < raw.length; i++) {
            if (raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') return i + 4;
        }
        return raw.length;
    }
}
