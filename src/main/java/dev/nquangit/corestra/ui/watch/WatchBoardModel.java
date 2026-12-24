package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * What the Watch Board shows (pure, testable): one row per enabled watch, one tile per observation, one line per
 * account. When the watch has run around a live request, the tiles show the last such request: each account's AFTER
 * and AFTER − BEFORE of that request (later polls and checks only feed the sparklines and the "now" note). Without
 * a request yet, they show the latest read against the read before it.
 */
final class WatchBoardModel {
    /** Numeric points kept per sparkline. */
    static final int SPARK_POINTS = 30;

    private WatchBoardModel() {
    }

    /**
     * One board row.
     *
     * @param watchId    watch id
     * @param name       watch name
     * @param status     pill text: "OK", "N failed", "error", "not run yet"
     * @param statusTone pill tone
     * @param lastRun    "HH:mm:ss" of the latest run, "" when none
     * @param trigger    the request behind the shown run, e.g. "POST https://bank/api/transfer (alice)"; "" when none
     * @param params     that request's parameters, "name = value" (empty without a request)
     * @param note       "read again HH:mm:ss (Poll)" when a later read came after the shown request, else ""
     * @param seq        history seq of the latest run (0 = none); a new seq means a new run arrived
     * @param tiles      one per observation
     */
    record Row(String watchId, String name, String status, Tone statusTone, String lastRun, String trigger,
               List<String> params, String note, long seq, List<Tile> tiles) {
    }

    /**
     * One observation tile.
     *
     * @param name     observation name
     * @param lines    one per account (one unnamed line for a watch without accounts)
     * @param sparks   per line (same order as {@code lines}): last numeric values of that account, oldest first
     * @param verdict  OK / BAD by the expectations for its keys in the latest run, null when none applied
     * @param changed  whether any line changed in the latest run
     */
    record Tile(String name, List<Line> lines, List<List<BigDecimal>> sparks, Tone verdict, boolean changed) {
    }

    /**
     * One account's value in a tile.
     *
     * @param account    account name, "" for a watch without accounts
     * @param triggering whether this account sent the triggering request
     * @param value      latest value (count for a collection), "—" when absent
     * @param change     "▲ +3", "▼ -50", "=", "changed" or "" (not run)
     * @param tone       OK (up), BAD (down), MUTED (no change)
     * @param now        the value a later read showed when it differs from {@code value}, else ""
     */
    record Line(String account, boolean triggering, String value, String change, Tone tone, String now) {
    }

    /**
     * Builds the board.
     *
     * @param watches watches in tab order (disabled ones are left out)
     * @param history observations
     * @return rows
     */
    static List<Row> rows(List<WatchDefinition> watches, WatchResultHistory history) {
        List<Row> rows = new ArrayList<>();
        for (WatchDefinition watch : watches) {
            if (watch.enabled()) rows.add(row(watch, history.forWatch(watch.id())));
        }
        return rows;
    }

    static Row row(WatchDefinition watch, List<WatchResultHistory.Entry> timeline) {
        WatchResultHistory.Entry latest = timeline.isEmpty() ? null : timeline.getLast();
        WatchResultHistory.Entry request = WatchRuns.lastRequest(timeline);
        // The run the tiles describe: the last request (its own BEFORE → AFTER), else the latest read.
        WatchResultHistory.Entry shown = request != null ? request : latest;
        WatchResultHistory.Entry previous = request != null || timeline.size() < 2 ? null : timeline.get(timeline.size() - 2);
        List<Tile> tiles = new ArrayList<>();
        for (WatchObservation observation : watch.observations()) {
            tiles.add(tile(observation, shown, previous, request != null && latest != request ? latest : null, timeline));
        }
        if (shown == null) return new Row(watch.id(), watch.name(), "not run yet", Tone.MUTED, "", "", List.of(), "", 0, tiles);
        WatchResult result = shown.result();
        String status;
        Tone tone;
        switch (result.status()) {
            case FAIL -> {
                long failed = result.rows().stream().filter(r -> r.verdict() == WatchResult.Verdict.FAIL).count();
                status = Math.max(1, failed) + " failed";
                tone = Tone.BAD;
            }
            case ERROR -> {
                status = "error";
                tone = Tone.WARN;
            }
            default -> {
                status = "OK";
                tone = Tone.OK;
            }
        }
        String trigger = WatchRuns.request(shown);
        String sender = WatchRuns.sender(result);
        if (!sender.isEmpty()) trigger += " (" + sender + ")";
        String note = request != null && latest != request
                ? "read again " + WatchResultHistory.time(latest.receivedAtMillis()) + " (" + latest.source() + ")" : "";
        return new Row(watch.id(), watch.name(), status, tone, WatchResultHistory.time(shown.receivedAtMillis()), trigger,
                request == null ? List.of() : WatchRuns.params(request.trigger()), note, latest.seq(), tiles);
    }

    private static Tile tile(WatchObservation observation, WatchResultHistory.Entry shown, WatchResultHistory.Entry previous,
                             WatchResultHistory.Entry later, List<WatchResultHistory.Entry> timeline) {
        String name = observation.name();
        if (shown == null) return new Tile(name, List.of(new Line("", false, "—", "", Tone.MUTED, "")), List.of(List.of()), null, false);
        List<Line> lines = new ArrayList<>();
        boolean changed = false;
        for (WatchRuns.Account account : WatchRuns.accounts(shown.result())) {
            WatchSnapshot before = previous != null ? WatchRuns.part(previous.result().after(), account.id()) : null;
            if (before == null) before = account.before();
            WatchRuns.Cell cell = WatchRuns.cell(observation, before, account.after());
            String now = "";
            if (later != null) {
                WatchSnapshot laterAfter = WatchRuns.part(later.result().after(), account.id());
                WatchRuns.Cell read = WatchRuns.cell(observation, laterAfter, laterAfter);
                if (laterAfter != null && !read.after().equals(cell.after())) now = read.unknown() ? WatchRuns.NOT_READ : read.after();
            }
            changed |= !cell.zero() && !cell.unknown();
            lines.add(new Line(account.name(), account.triggering(), cell.after(), cell.zero() ? "=" : cell.change(),
                    cell.tone(), now));
        }
        Tone verdict = null;
        for (WatchResult.Row row : shown.result().rows()) {
            if (!matches(plainKey(row.key(), shown.result()), name)) continue;
            if (row.verdict() == WatchResult.Verdict.FAIL || row.verdict() == WatchResult.Verdict.ERROR) verdict = Tone.BAD;
            else if (row.verdict() == WatchResult.Verdict.OK && verdict == null) verdict = Tone.OK;
        }
        boolean collection = WatchRuns.collection(observation);
        List<List<BigDecimal>> sparks = new ArrayList<>();
        for (WatchRuns.Account account : WatchRuns.accounts(shown.result())) {
            List<BigDecimal> spark = new ArrayList<>();
            for (WatchResultHistory.Entry entry : timeline) {
                WatchSnapshot after = WatchRuns.part(entry.result().after(), account.id());
                BigDecimal point = after == null ? null
                        : collection ? BigDecimal.valueOf(WatchRuns.count(after, name)) : number(after, name);
                if (point != null) spark.add(point);
            }
            sparks.add(spark.size() > SPARK_POINTS ? List.copyOf(spark.subList(spark.size() - SPARK_POINTS, spark.size())) : spark);
        }
        return new Tile(name, lines, sparks, verdict, changed);
    }

    private static String plainKey(String key, WatchResult result) {
        for (WatchResult.Actor actor : result.actors()) {
            String prefix = actor.name() + WatchSnapshot.ACTOR_KEY_SEPARATOR;
            if (key.startsWith(prefix)) return key.substring(prefix.length());
        }
        return key;
    }

    private static boolean matches(String key, String observation) {
        return key.equals(observation) || key.startsWith(observation + "[");
    }

    private static BigDecimal number(WatchSnapshot snapshot, String key) {
        WatchSnapshot.Value value = snapshot == null ? null : snapshot.values().get(key);
        return value == null ? null : value.number();
    }
}
