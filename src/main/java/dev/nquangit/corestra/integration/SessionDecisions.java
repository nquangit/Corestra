package dev.nquangit.corestra.integration;

import burp.api.montoya.core.ByteArray;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * What Session Handler decided for the last live requests and why (the Sessions view's "Why this session" page).
 * Runtime only, never persisted. Messages are kept as byte copies of at most {@link #MESSAGE_CAP} bytes each; the
 * oldest entries drop out past {@link #CAPACITY} entries or {@link #TOTAL_CAP} bytes of messages.
 */
public final class SessionDecisions {
    /** Entries kept by default. */
    public static final int CAPACITY = 200;
    /** Bytes kept of one request or response; longer messages are cut. */
    public static final int MESSAGE_CAP = 64 * 1024;
    /** Bytes of messages kept over all entries. */
    public static final long TOTAL_CAP = 8L * 1024 * 1024;

    /**
     * One live request.
     *
     * @param profile  Session profile whose session was used (the bind target), or null when none
     * @param selected profile picked for the request when it is bound to {@code profile}, else null
     * @param why      how the profile was picked (actor header, PwnFox colour, scope, General, choice) or why none
     * @param outcome  what happened to the request (sent with session, 503, dropped, …)
     * @param rules    injection rules that ran; {@code skipped} = the ones that changed nothing, with the reason
     * @param relogin  response side: session lost, re-login, resend; null when nothing happened
     * @param sent     request bytes as Corestra handed it on (≤ {@link #MESSAGE_CAP}; null when stopped before)
     * @param response response bytes as Burp got it (≤ {@link #MESSAGE_CAP}), or null
     * @param status   response status code, 0 when none
     */
    public record Decision(long seq, long at, int messageId, String tool, String request, String host, String profile,
                           String selected, String why, String outcome, List<String> rules, List<String> skipped,
                           String relogin, byte[] sent, byte[] response, int status) {
        public Decision {
            rules = rules == null ? List.of() : List.copyOf(rules);
            skipped = skipped == null ? List.of() : List.copyOf(skipped);
        }

        Decision withSeq(long value) {
            return new Decision(value, at, messageId, tool, request, host, profile, selected, why, outcome, rules, skipped,
                    relogin, sent, response, status);
        }

        public Decision withRelogin(String value) {
            return new Decision(seq, at, messageId, tool, request, host, profile, selected, why, outcome, rules, skipped,
                    value, sent, response, status);
        }

        /** The request as a later handler left it, or stopped it ({@code finalRequest} null). */
        public Decision withOutcome(String value, byte[] finalRequest) {
            return new Decision(seq, at, messageId, tool, request, host, profile, selected, why, value, rules, skipped,
                    relogin, finalRequest, response, status);
        }

        public Decision withResponse(byte[] value, int statusCode) {
            return new Decision(seq, at, messageId, tool, request, host, profile, selected, why, outcome, rules, skipped,
                    relogin, sent, value, statusCode);
        }

        long bytes() {
            return (sent == null ? 0 : sent.length) + (response == null ? 0 : response.length);
        }
    }

    /** A copy of at most {@link #MESSAGE_CAP} bytes of a message; null when it cannot be read. */
    public static byte[] capped(Supplier<ByteArray> message) {
        try {
            ByteArray bytes = message.get();
            if (bytes == null) return null;
            return (bytes.length() > MESSAGE_CAP ? bytes.subArray(0, MESSAGE_CAP) : bytes).getBytes();
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private final int capacity;
    private final long totalCap;
    /** seq → entry, oldest first; put on an existing key keeps its place. */
    private final LinkedHashMap<Long, Decision> entries = new LinkedHashMap<>();
    /** messageId → newest seq of that message. */
    private final Map<Integer, Long> byMessage = new HashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private long nextSeq = 1;
    private long bytes;

    public SessionDecisions() {
        this(CAPACITY, TOTAL_CAP);
    }

    public SessionDecisions(int capacity) {
        this(capacity, TOTAL_CAP);
    }

    SessionDecisions(int capacity, long totalCap) {
        if (capacity < 1 || totalCap < 1) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
        this.totalCap = totalCap;
    }

    /** Adds a decision (its sequence number is assigned here). */
    public void record(Decision decision) {
        Objects.requireNonNull(decision, "decision");
        synchronized (entries) {
            Decision numbered = decision.withSeq(nextSeq++);
            entries.put(numbered.seq(), numbered);
            byMessage.put(numbered.messageId(), numbered.seq());
            bytes += numbered.bytes();
            trim();
        }
        notifyListeners();
    }

    /** Changes the newest entry of {@code messageId}; nothing (and no work) when it is not kept. */
    public void update(int messageId, UnaryOperator<Decision> change) {
        synchronized (entries) {
            Long seq = byMessage.get(messageId);
            Decision current = seq == null ? null : entries.get(seq);
            if (current == null) return;
            Decision changed = change.apply(current);
            entries.put(seq, changed);
            bytes += changed.bytes() - current.bytes();
            trim();
        }
        notifyListeners();
    }

    private void trim() {
        Iterator<Decision> oldest = entries.values().iterator();
        while (oldest.hasNext() && (entries.size() > capacity || bytes > totalCap)) {
            Decision gone = oldest.next();
            oldest.remove();
            bytes -= gone.bytes();
            byMessage.remove(gone.messageId(), gone.seq());
        }
    }

    /** Entries, newest first. */
    public List<Decision> snapshot() {
        synchronized (entries) {
            List<Decision> newestFirst = new ArrayList<>(entries.values());
            java.util.Collections.reverse(newestFirst);
            return List.copyOf(newestFirst);
        }
    }

    /** Bytes of messages currently kept. */
    long bytes() {
        synchronized (entries) {
            return bytes;
        }
    }

    public void clear() {
        synchronized (entries) {
            entries.clear();
            byMessage.clear();
            bytes = 0;
        }
        notifyListeners();
    }

    /** Called (on the calling thread) after every change; returns a remover. */
    public Runnable addListener(Runnable listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
        return () -> listeners.remove(listener);
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException ignored) { /* A view must not break live traffic. */ }
        }
    }
}
