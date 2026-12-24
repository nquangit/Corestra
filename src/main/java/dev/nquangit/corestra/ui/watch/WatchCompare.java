package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Swing-free rules of the Watch console: which two observations are compared, and the colour state of a
 * timeline point.
 */
public final class WatchCompare {
    private WatchCompare() {
    }

    /** Compare mode. */
    public enum Mode {
        /** Baseline ↔ selected (or latest). */
        BASELINE,
        /** The point before the selected one ↔ selected. */
        PREVIOUS,
        /** Two picked points, older ↔ newer. */
        PICK
    }

    /** Timeline point colour. */
    public enum State { BASELINE, CHANGED, SAME, FAILED }

    /**
     * Two observations to compare, or the reason there are none.
     *
     * @param a      older side, or null
     * @param b      newer side, or null
     * @param reason why nothing is compared ("" when a and b are set)
     */
    public record Pair(WatchResultHistory.Entry a, WatchResultHistory.Entry b, String reason) {
        static Pair none(String reason) {
            return new Pair(null, null, reason);
        }

        /** Whether both sides are set. */
        public boolean ready() {
            return a != null && b != null;
        }
    }

    /**
     * The timeline: the baseline (when set and no longer in {@code history}) plus the history entries, oldest first.
     *
     * @param baseline current baseline or null
     * @param history  entries of the watch, any order
     * @return points by sequence
     */
    public static List<WatchResultHistory.Entry> timeline(WatchResultHistory.Entry baseline, List<WatchResultHistory.Entry> history) {
        List<WatchResultHistory.Entry> points = new ArrayList<>(history);
        if (baseline != null && points.stream().noneMatch(e -> e.seq() == baseline.seq())) points.add(baseline);
        points.sort(Comparator.comparingLong(WatchResultHistory.Entry::seq));
        return points;
    }

    /**
     * Picks the compared pair.
     *
     * @param mode     mode
     * @param baseline current baseline or null
     * @param timeline points, oldest first
     * @param selected selected point or null (= latest)
     * @param picks    picked points (PICK mode)
     * @return pair or reason
     */
    public static Pair select(Mode mode, WatchResultHistory.Entry baseline, List<WatchResultHistory.Entry> timeline,
                              WatchResultHistory.Entry selected, List<WatchResultHistory.Entry> picks) {
        if (timeline.isEmpty()) return Pair.none("No observations yet: take a baseline, check now, or send a watched request.");
        WatchResultHistory.Entry b = selected != null ? find(timeline, selected.seq()) : null;
        if (b == null) b = timeline.getLast();
        switch (mode) {
            case BASELINE -> {
                if (baseline == null) return Pair.none("No baseline yet: click Snapshot baseline.");
                if (b.seq() == baseline.seq()) return Pair.none("The baseline is selected: select a later point.");
                return new Pair(baseline, b, "");
            }
            case PREVIOUS -> {
                int index = indexOf(timeline, b.seq());
                if (index <= 0) return Pair.none("No earlier observation than the selected one.");
                return new Pair(timeline.get(index - 1), b, "");
            }
            default -> {
                List<WatchResultHistory.Entry> chosen = new ArrayList<>();
                for (WatchResultHistory.Entry pick : picks) {
                    WatchResultHistory.Entry found = find(timeline, pick.seq());
                    if (found != null && chosen.stream().noneMatch(e -> e.seq() == found.seq())) chosen.add(found);
                }
                if (chosen.size() != 2) return Pair.none("Pick two points: Ctrl+click them on the timeline, or select two History rows.");
                chosen.sort(Comparator.comparingLong(WatchResultHistory.Entry::seq));
                return new Pair(chosen.get(0), chosen.get(1), "");
            }
        }
    }

    /**
     * Toggles {@code entry} in the picks, keeping at most the two most recent picks.
     *
     * @param picks current picks
     * @param entry clicked point
     * @return new picks
     */
    public static List<WatchResultHistory.Entry> togglePick(List<WatchResultHistory.Entry> picks, WatchResultHistory.Entry entry) {
        List<WatchResultHistory.Entry> next = new ArrayList<>(picks);
        if (next.removeIf(e -> e.seq() == entry.seq())) return List.copyOf(next);
        next.add(entry);
        while (next.size() > 2) next.removeFirst();
        return List.copyOf(next);
    }

    /**
     * Colour of a point: what the observation found against what it was compared with when it was made
     * (a passive send: its own BEFORE; a check: the baseline or previous point).
     *
     * @param entry point
     * @return state
     */
    public static State state(WatchResultHistory.Entry entry) {
        if (entry.kind() == WatchResultHistory.Kind.BASELINE) return State.BASELINE;
        WatchSnapshot after = entry.result().after();
        WatchSnapshot sent = entry.kind() == WatchResultHistory.Kind.PASSIVE ? entry.result().before() : null;
        if (after == null || unread(after) || sent != null && unread(sent)) return State.FAILED;
        if (entry.result().rows().stream().anyMatch(WatchResult.Row::changed)) return State.CHANGED;
        WatchSnapshot before = entry.result().before();
        if (before != null && (bodyChanged(before, after) || after.actors().stream().anyMatch(actor -> {
            WatchSnapshot own = WatchRuns.part(before, actor.actorId());
            return own != null && bodyChanged(own, actor.snapshot());
        }))) return State.CHANGED;
        return State.SAME;
    }

    /** Nothing could be read: no answer or an error status, for the watch or for one of its accounts. */
    private static boolean unread(WatchSnapshot snapshot) {
        return snapshot.failed() && (snapshot.probeBody().isEmpty() || snapshot.probeStatusCode() >= 400)
                || snapshot.actors().stream().anyMatch(actor -> unread(actor.snapshot()));
    }

    static boolean bodyChanged(WatchSnapshot before, WatchSnapshot after) {
        return !before.probeBody().isEmpty() && !after.probeBody().isEmpty() && !before.probeBody().equals(after.probeBody());
    }

    /** Index of the point with {@code seq}, or -1. */
    public static int indexOf(List<WatchResultHistory.Entry> timeline, long seq) {
        for (int i = 0; i < timeline.size(); i++) if (timeline.get(i).seq() == seq) return i;
        return -1;
    }

    private static WatchResultHistory.Entry find(List<WatchResultHistory.Entry> timeline, long seq) {
        int index = indexOf(timeline, seq);
        return index < 0 ? null : timeline.get(index);
    }

    /**
     * Short result label for one compared key: PASS / FAIL / ERROR from expectations, else CHANGED / SAME.
     *
     * @param row row
     * @return label
     */
    public static String verdict(WatchResult.Row row) {
        return switch (Objects.requireNonNull(row.verdict())) {
            case OK -> "PASS";
            case FAIL -> "FAIL";
            case ERROR -> "ERROR";
            case INFO -> row.changed() ? "CHANGED" : "SAME";
        };
    }
}
