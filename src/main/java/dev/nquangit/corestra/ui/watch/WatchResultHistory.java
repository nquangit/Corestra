package dev.nquangit.corestra.ui.watch;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded, newest-first list of Watch observations (passive results from Repeater / Manual Testing, console
 * baselines, checks and polls) plus the text formatting the panel shows. Memory only, never persisted.
 *
 * <p>Bounds: {@code capacity} entries <em>per watch</em> (oldest of that watch dropped), and at most
 * {@link #BODY_BUDGET_CHARS} characters of probe bodies over all entries: beyond it the oldest entries keep
 * their values but lose their bodies. Not thread-safe: the panel only touches it on the EDT.</p>
 */
public final class WatchResultHistory {
    /** Default number of observations kept per watch. */
    public static final int DEFAULT_CAPACITY = 200;
    /** Probe body characters kept over all entries (bodies of older entries are dropped first). */
    public static final long BODY_BUDGET_CHARS = 16L * 1024 * 1024;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final int capacity;
    private final long bodyBudget;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private long nextSeq = 1;

    /**
     * Creates a history.
     *
     * @param capacity maximum entries per watch (at least 1)
     */
    public WatchResultHistory(int capacity) {
        this(capacity, BODY_BUDGET_CHARS);
    }

    WatchResultHistory(int capacity, long bodyBudgetChars) {
        this.capacity = Math.max(1, capacity);
        this.bodyBudget = Math.max(0, bodyBudgetChars);
    }

    /** How an observation was made. */
    public enum Kind {
        /** A watched Repeater or manual send (BEFORE/AFTER around it). */
        PASSIVE,
        /** Console "Snapshot baseline". */
        BASELINE,
        /** Console "Check now". */
        CHECK,
        /** Console polling. */
        POLL
    }

    /**
     * The live request behind a passive observation (memory only).
     *
     * @param summary   e.g. {@code POST https://bank/api/transfer}; "" when none
     * @param request   the request as sent, or null (then "Open in Repeater" is unavailable)
     * @param variables request variables extracted from it
     */
    public record Trigger(String summary, HttpRequest request, Map<String, String> variables) {
        /** No request. */
        public static final Trigger NONE = new Trigger("", null, Map.of());

        public Trigger {
            summary = summary == null ? "" : summary;
            variables = variables == null ? Map.of() : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(variables)); // keeps the request order
        }
    }

    /**
     * One observation; {@code result.after()} is the observed snapshot, {@code result.before()} what it was
     * compared with when it was made (the BEFORE capture, the baseline or the previous point).
     *
     * @param seq              unique, increasing id
     * @param receivedAtMillis time it was received
     * @param result           result
     * @param source           where it came from, e.g. "Repeater", "Manual · Alice", "Check now"
     * @param kind             how it was made
     * @param trigger          the live request behind it, or {@link Trigger#NONE}
     */
    public record Entry(long seq, long receivedAtMillis, WatchResult result, String source, Kind kind, Trigger trigger) {
        public Entry {
            trigger = trigger == null ? Trigger.NONE : trigger;
        }

        /** The observed snapshot. */
        public WatchSnapshot snapshot() {
            return result.after();
        }

        Entry withoutBodies() {
            WatchResult r = result;
            WatchResult stripped = new WatchResult(r.watchId(), r.watchName(), r.status(), r.rows(), r.settled(),
                    r.settleMillis(), r.before() == null ? null : r.before().withoutBody(),
                    r.after() == null ? null : r.after().withoutBody(), r.notes(), r.actors());
            return new Entry(seq, receivedAtMillis, stripped, source, kind, trigger);
        }

        long bodyChars() {
            return bodyChars(result.before()) + bodyChars(result.after());
        }

        private static long bodyChars(WatchSnapshot snapshot) {
            if (snapshot == null) return 0;
            long chars = snapshot.probeBody().length();
            for (WatchSnapshot.Actor actor : snapshot.actors()) chars += actor.snapshot().probeBody().length();
            return chars;
        }
    }

    /** Adds a result from a Repeater request. */
    public void add(long receivedAtMillis, WatchResult result) {
        add(receivedAtMillis, result, "Repeater");
    }

    /**
     * Adds a passive result at the front.
     *
     * @param receivedAtMillis receive time
     * @param result           result
     * @param source           where the watched request came from
     */
    public void add(long receivedAtMillis, WatchResult result, String source) {
        add(receivedAtMillis, result, source, Kind.PASSIVE, Trigger.NONE);
    }

    /**
     * Adds an observation at the front, then applies the per-watch and body bounds.
     *
     * @return the stored entry
     */
    public Entry add(long receivedAtMillis, WatchResult result, String source, Kind kind, Trigger trigger) {
        Entry entry = new Entry(nextSeq++, receivedAtMillis, result, source, kind, trigger);
        entries.addFirst(entry);
        int sameWatch = 0;
        long bodies = 0;
        List<Entry> kept = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            if (Objects.equals(e.result().watchId(), result.watchId()) && ++sameWatch > capacity) continue;
            bodies += e.bodyChars();
            kept.add(bodies > bodyBudget ? e.withoutBodies() : e);
        }
        entries.clear();
        entries.addAll(kept);
        return entry;
    }

    /**
     * Observations of one watch, oldest first (timeline order).
     *
     * @param watchId watch id
     * @return entries
     */
    public List<Entry> forWatch(String watchId) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (Objects.equals(e.result().watchId(), watchId)) out.addFirst(e);
        return out;
    }

    /** Removes all entries. */
    public void clear() {
        entries.clear();
    }

    /**
     * Returns entries, newest first.
     *
     * @return snapshot list
     */
    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    /**
     * Returns the entry count.
     *
     * @return size
     */
    public int size() {
        return entries.size();
    }

    /**
     * Formats a receive time as local HH:mm:ss.
     *
     * @param millis epoch millis
     * @return time text
     */
    public static String time(long millis) {
        return TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    /**
     * One-line summary: verdict counts, changed rows and settle state.
     *
     * @param result result
     * @return summary
     */
    public static String summary(WatchResult result) {
        long changed = result.rows().stream().filter(WatchResult.Row::changed).count();
        long failed = result.rows().stream().filter(row -> row.verdict() == WatchResult.Verdict.FAIL).count();
        long ok = result.rows().stream().filter(row -> row.verdict() == WatchResult.Verdict.OK).count();
        long errors = result.rows().stream().filter(row -> row.verdict() == WatchResult.Verdict.ERROR).count();
        StringBuilder text = new StringBuilder();
        text.append(result.rows().size()).append(" key(s), ").append(changed).append(" changed");
        if (ok > 0) text.append(", ").append(ok).append(" ok");
        if (failed > 0) text.append(", ").append(failed).append(" failed");
        if (errors > 0) text.append(", ").append(errors).append(" error(s)");
        text.append(result.settled() ? "; settled" : "; NOT settled").append(" in ").append(result.settleMillis()).append(" ms");
        if (!result.notes().isEmpty()) text.append("; ").append(result.notes().getFirst());
        return text.toString();
    }

    /**
     * Rows for the detail table: key, before, after, delta, verdict, explanation.
     *
     * @param result result
     * @return table rows
     */
    public static List<Object[]> detailRows(WatchResult result) {
        List<Object[]> rows = new ArrayList<>();
        for (WatchResult.Row row : result.rows()) {
            rows.add(new Object[]{row.key(), nullText(row.beforeRaw()), nullText(row.afterRaw()),
                    delta(row.delta()), EnumLabels.label(row.verdict()), row.explanation()});
        }
        return rows;
    }

    /**
     * Notes plus BEFORE/AFTER capture errors as text.
     *
     * @param result result
     * @return multi-line text
     */
    public static String notesText(WatchResult result) {
        StringBuilder text = new StringBuilder();
        text.append("Watch: ").append(result.watchName()).append("  Status: ").append(result.status()).append('\n');
        for (String note : result.notes()) text.append("• ").append(note).append('\n');
        appendErrors(text, "BEFORE", result.before());
        appendErrors(text, "AFTER", result.after());
        return text.toString().stripTrailing();
    }

    /**
     * Rows for the "Test probe" table: key, raw, parsed number; errors as rows with key "error".
     *
     * @param snapshot snapshot
     * @return table rows
     */
    public static List<Object[]> snapshotRows(WatchSnapshot snapshot) {
        List<Object[]> rows = new ArrayList<>();
        for (Map.Entry<String, WatchSnapshot.Value> entry : snapshot.values().entrySet()) {
            WatchSnapshot.Value value = entry.getValue();
            rows.add(new Object[]{entry.getKey(), value.raw(),
                    value.number() == null ? "" : value.number().toPlainString()});
        }
        for (String error : snapshot.errors()) {
            rows.add(new Object[]{"error", error, ""});
        }
        return rows;
    }

    private static void appendErrors(StringBuilder text, String label, WatchSnapshot snapshot) {
        if (snapshot == null) return;
        for (String error : snapshot.errors()) text.append(label).append(" error: ").append(error).append('\n');
    }

    private static String delta(BigDecimal delta) {
        if (delta == null) return "";
        String plain = delta.toPlainString();
        return delta.signum() > 0 ? "+" + plain : plain;
    }

    private static String nullText(String value) {
        return value == null ? "(absent)" : value;
    }
}
