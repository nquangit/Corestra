package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What the Watch Board shows (pure, testable): one row per enabled watch, one tile per observation, one line per
 * account. Values are the latest run's AFTER; the change is against the previous run's AFTER of the same account
 * (the run's own BEFORE when there is no previous run).
 */
final class WatchBoardModel {
    /** Numeric points kept per sparkline. */
    static final int SPARK_POINTS = 30;
    private static final String ARROW_UP = "▲", ARROW_DOWN = "▼";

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
     * @param trigger    the request behind the latest run, e.g. "POST https://bank/api/transfer (alice)"; "" when none
     * @param seq        history seq of the latest run (0 = none); a new seq means a new run arrived
     * @param tiles      one per observation
     */
    record Row(String watchId, String name, String status, Tone statusTone, String lastRun, String trigger, long seq,
               List<Tile> tiles) {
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
     */
    record Line(String account, boolean triggering, String value, String change, Tone tone) {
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
        WatchResultHistory.Entry previous = timeline.size() < 2 ? null : timeline.get(timeline.size() - 2);
        List<Tile> tiles = new ArrayList<>();
        for (WatchObservation observation : watch.observations()) tiles.add(tile(observation, latest, previous, timeline));
        if (latest == null) return new Row(watch.id(), watch.name(), "not run yet", Tone.MUTED, "", "", 0, tiles);
        WatchResult result = latest.result();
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
        String trigger = latest.trigger().summary().isBlank() ? latest.source() : latest.trigger().summary();
        String sender = result.actors().stream().filter(WatchResult.Actor::triggering).map(WatchResult.Actor::name)
                .findFirst().orElse("");
        if (!sender.isEmpty()) trigger += " (" + sender + ")";
        return new Row(watch.id(), watch.name(), status, tone, WatchResultHistory.time(latest.receivedAtMillis()), trigger,
                latest.seq(), tiles);
    }

    private static Tile tile(WatchObservation observation, WatchResultHistory.Entry latest, WatchResultHistory.Entry previous,
                             List<WatchResultHistory.Entry> timeline) {
        String name = observation.name();
        boolean collection = observation.source() == WatchObservation.Source.JSON_COLLECTION
                || observation.source() == WatchObservation.Source.REGEX_COLLECTION;
        if (latest == null) return new Tile(name, List.of(new Line("", false, "—", "", Tone.MUTED)), List.of(List.of()), null, false);
        List<Line> lines = new ArrayList<>();
        boolean changed = false;
        for (Account account : accounts(latest.result())) {
            WatchSnapshot earlier = previous == null ? null : afterOf(previous.result(), account.id);
            if (earlier == null) earlier = beforeOf(latest.result(), account.id);
            Line line = collection ? countLine(account, name, earlier) : valueLine(account, name, earlier);
            changed |= line.tone() != Tone.MUTED;
            lines.add(line);
        }
        Tone verdict = null;
        for (WatchResult.Row row : latest.result().rows()) {
            if (!matches(plainKey(row.key(), latest.result()), name)) continue;
            if (row.verdict() == WatchResult.Verdict.FAIL || row.verdict() == WatchResult.Verdict.ERROR) verdict = Tone.BAD;
            else if (row.verdict() == WatchResult.Verdict.OK && verdict == null) verdict = Tone.OK;
        }
        List<List<BigDecimal>> sparks = new ArrayList<>();
        for (Account account : accounts(latest.result())) {
            List<BigDecimal> spark = new ArrayList<>();
            for (WatchResultHistory.Entry entry : timeline) {
                WatchSnapshot after = afterOf(entry.result(), account.id);
                BigDecimal point = after == null ? null : collection ? BigDecimal.valueOf(count(after, name)) : number(after, name);
                if (point != null) spark.add(point);
            }
            sparks.add(spark.size() > SPARK_POINTS ? List.copyOf(spark.subList(spark.size() - SPARK_POINTS, spark.size())) : spark);
        }
        return new Tile(name, lines, sparks, verdict, changed);
    }

    private record Account(String id, String name, boolean triggering, WatchSnapshot after) {
    }

    private static List<Account> accounts(WatchResult result) {
        if (result.actors().isEmpty()) return List.of(new Account(null, "", false, result.after()));
        return result.actors().stream().map(a -> new Account(a.actorId(), a.name(), a.triggering(),
                afterOf(result, a.actorId()))).toList();
    }

    /** AFTER of one account (null id = a watch without accounts); null when the result does not have that account. */
    private static WatchSnapshot afterOf(WatchResult result, String actorId) {
        return part(result.after(), actorId, result.actors().isEmpty());
    }

    private static WatchSnapshot beforeOf(WatchResult result, String actorId) {
        return part(result.before(), actorId, result.actors().isEmpty());
    }

    private static WatchSnapshot part(WatchSnapshot snapshot, String actorId, boolean single) {
        if (snapshot == null) return null;
        if (actorId == null) return single ? snapshot : null;
        return snapshot.actors().stream().filter(a -> a.actorId().equals(actorId)).map(WatchSnapshot.Actor::snapshot)
                .findFirst().orElse(null);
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

    private static int count(WatchSnapshot snapshot, String name) {
        return (int) snapshot.values().keySet().stream().filter(k -> k.startsWith(name + "[")).count();
    }

    private static BigDecimal number(WatchSnapshot snapshot, String key) {
        WatchSnapshot.Value value = snapshot == null ? null : snapshot.values().get(key);
        return value == null ? null : value.number();
    }

    private static Line valueLine(Account account, String name, WatchSnapshot earlier) {
        WatchSnapshot.Value now = account.after == null ? null : account.after.values().get(name);
        WatchSnapshot.Value old = earlier == null ? null : earlier.values().get(name);
        String value = now == null ? "—" : now.raw();
        BigDecimal delta = now != null && old != null && now.number() != null && old.number() != null
                ? now.number().subtract(old.number()) : null;
        boolean changed = earlier != null && !Objects.equals(now == null ? null : now.raw(), old == null ? null : old.raw());
        return line(account, value, delta, changed);
    }

    private static Line countLine(Account account, String name, WatchSnapshot earlier) {
        int count = account.after == null ? 0 : count(account.after, name);
        if (earlier == null) return line(account, items(count), null, false);
        return line(account, items(count), BigDecimal.valueOf(count - count(earlier, name)), false);
    }

    private static String items(int count) {
        return count + (count == 1 ? " item" : " items");
    }

    private static Line line(Account account, String value, BigDecimal delta, boolean changed) {
        String change;
        Tone tone;
        if (delta != null && delta.signum() != 0) {
            change = (delta.signum() > 0 ? ARROW_UP + " +" : ARROW_DOWN + " ") + delta.stripTrailingZeros().toPlainString();
            tone = delta.signum() > 0 ? Tone.OK : Tone.BAD;
        } else if (delta == null && changed) {
            change = "changed";
            tone = Tone.WARN;
        } else {
            change = "=";
            tone = Tone.MUTED;
        }
        return new Line(account.name, account.triggering, value, change, tone);
    }
}
