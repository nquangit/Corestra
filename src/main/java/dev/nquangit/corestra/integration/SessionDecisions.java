package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

/**
 * What Session Handler decided for the last live requests and why (the Sessions view's "Why this session" page).
 * Runtime only, never persisted; the oldest entries drop out past the capacity.
 */
public final class SessionDecisions {
    /** Entries kept by default. */
    public static final int CAPACITY = 200;

    /**
     * One live request.
     *
     * @param profile  Session profile whose session was used (the bind target), or null when none
     * @param selected profile picked for the request when it is bound to {@code profile}, else null
     * @param why      how the profile was picked (actor header, PwnFox colour, scope, General, choice) or why none
     * @param outcome  what happened to the request (sent with session, 503, dropped, …)
     * @param rules    injection rules that ran; {@code skipped} = the ones that changed nothing, with the reason
     * @param relogin  response side: session lost, re-login, resend; null when nothing happened
     * @param sent     request as Corestra handed it on (null when stopped before); {@code response} as Burp got it
     */
    public record Decision(long seq, long at, int messageId, String tool, String request, String host, String profile,
                           String selected, String why, String outcome, List<String> rules, List<String> skipped,
                           String relogin, HttpRequest sent, HttpResponse response) {
        public Decision {
            rules = rules == null ? List.of() : List.copyOf(rules);
            skipped = skipped == null ? List.of() : List.copyOf(skipped);
        }

        Decision withSeq(long value) {
            return new Decision(value, at, messageId, tool, request, host, profile, selected, why, outcome, rules, skipped,
                    relogin, sent, response);
        }

        public Decision withRelogin(String value) {
            return new Decision(seq, at, messageId, tool, request, host, profile, selected, why, outcome, rules, skipped,
                    value, sent, response);
        }

        public Decision withResponse(HttpResponse value) {
            return new Decision(seq, at, messageId, tool, request, host, profile, selected, why, outcome, rules, skipped,
                    relogin, sent, value);
        }
    }

    private final int capacity;
    private final ArrayDeque<Decision> entries = new ArrayDeque<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private long nextSeq = 1;

    public SessionDecisions() {
        this(CAPACITY);
    }

    public SessionDecisions(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
    }

    /** Adds a decision (its sequence number is assigned here). */
    public void record(Decision decision) {
        Objects.requireNonNull(decision, "decision");
        synchronized (entries) {
            entries.addLast(decision.withSeq(nextSeq++));
            while (entries.size() > capacity) entries.removeFirst();
        }
        notifyListeners();
    }

    /** Changes the newest entry of {@code messageId}; nothing when it is no longer kept. */
    public void update(int messageId, UnaryOperator<Decision> change) {
        boolean changed = false;
        synchronized (entries) {
            List<Decision> copy = new ArrayList<>(entries);
            for (int i = copy.size() - 1; i >= 0; i--) {
                if (copy.get(i).messageId() != messageId) continue;
                copy.set(i, change.apply(copy.get(i)));
                entries.clear();
                entries.addAll(copy);
                changed = true;
                break;
            }
        }
        if (changed) notifyListeners();
    }

    /** Entries, newest first. */
    public List<Decision> snapshot() {
        synchronized (entries) {
            List<Decision> newestFirst = new ArrayList<>(entries.size());
            for (Iterator<Decision> it = entries.descendingIterator(); it.hasNext(); ) newestFirst.add(it.next());
            return List.copyOf(newestFirst);
        }
    }

    public void clear() {
        synchronized (entries) {
            entries.clear();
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
