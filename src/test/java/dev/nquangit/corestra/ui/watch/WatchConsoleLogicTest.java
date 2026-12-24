package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.http.diff.ResponseDiff;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** History bounds, compare selection, timeline states, body diff and "watch this path". */
class WatchConsoleLogicTest {

    private static WatchSnapshot snap(String body) {
        return new WatchSnapshot(1, 200, Map.of("v", new WatchSnapshot.Value("1", BigDecimal.ONE)), List.of(), body);
    }

    private static WatchResult result(String watchId, WatchSnapshot before, WatchSnapshot after, boolean changed) {
        return new WatchResult(watchId, "W", changed ? WatchResult.Status.CHANGED : WatchResult.Status.NO_CHANGE,
                List.of(new WatchResult.Row("v", "1", changed ? "2" : "1", null, changed, WatchResult.Verdict.INFO, "")),
                true, 0, before, after, List.of());
    }

    private static WatchResultHistory.Entry add(WatchResultHistory history, String watchId, WatchResultHistory.Kind kind) {
        return history.add(0, result(watchId, snap("a"), snap("a"), false), kind.name(), kind, WatchResultHistory.Trigger.NONE);
    }

    // ── history bounds ──────────────────────────────────────────────────────

    @Test
    void historyKeepsCapacityPerWatchAndNewestFirst() {
        WatchResultHistory history = new WatchResultHistory(3);
        for (int i = 0; i < 5; i++) add(history, "w1", WatchResultHistory.Kind.CHECK);
        add(history, "w2", WatchResultHistory.Kind.PASSIVE);
        assertEquals(3, history.forWatch("w1").size());
        assertEquals(1, history.forWatch("w2").size(), "another watch's entries are not evicted by w1");
        List<WatchResultHistory.Entry> w1 = history.forWatch("w1");
        assertTrue(w1.get(0).seq() < w1.get(2).seq(), "forWatch is oldest first");
        assertEquals(5, w1.get(2).seq());
        assertEquals(6, history.entries().getFirst().seq(), "entries are newest first");
    }

    @Test
    void bodyBudgetDropsBodiesOfOlderEntriesButKeepsTheirValues() {
        WatchResultHistory history = new WatchResultHistory(200, 10);
        history.add(0, result("w", snap("12345"), snap("12345"), false), "old", WatchResultHistory.Kind.CHECK, null);
        history.add(0, result("w", snap("abcd"), snap("efgh"), false), "new", WatchResultHistory.Kind.CHECK, null);
        WatchResultHistory.Entry newest = history.entries().get(0), oldest = history.entries().get(1);
        assertEquals("efgh", newest.snapshot().probeBody());
        assertEquals("", oldest.snapshot().probeBody());
        assertEquals("", oldest.result().before().probeBody());
        assertEquals(1, oldest.snapshot().values().size());
        assertEquals(WatchResultHistory.Trigger.NONE, oldest.trigger());
    }

    // ── compare selection ───────────────────────────────────────────────────

    @Test
    void selectionFollowsTheMode() {
        WatchResultHistory history = new WatchResultHistory(200);
        WatchResultHistory.Entry passive = add(history, "w", WatchResultHistory.Kind.PASSIVE);
        WatchResultHistory.Entry baseline = add(history, "w", WatchResultHistory.Kind.BASELINE);
        WatchResultHistory.Entry check1 = add(history, "w", WatchResultHistory.Kind.CHECK);
        WatchResultHistory.Entry check2 = add(history, "w", WatchResultHistory.Kind.CHECK);
        List<WatchResultHistory.Entry> timeline = WatchCompare.timeline(baseline, history.forWatch("w"));
        assertEquals(List.of(passive.seq(), baseline.seq(), check1.seq(), check2.seq()), timeline.stream().map(WatchResultHistory.Entry::seq).toList());

        WatchCompare.Pair vsBaseline = WatchCompare.select(WatchCompare.Mode.BASELINE, baseline, timeline, null, List.of());
        assertEquals(baseline.seq(), vsBaseline.a().seq());
        assertEquals(check2.seq(), vsBaseline.b().seq(), "no selection = latest");

        WatchCompare.Pair previous = WatchCompare.select(WatchCompare.Mode.PREVIOUS, baseline, timeline, check1, List.of());
        assertEquals(baseline.seq(), previous.a().seq());
        assertEquals(check1.seq(), previous.b().seq());

        assertFalse(WatchCompare.select(WatchCompare.Mode.PREVIOUS, baseline, timeline, passive, List.of()).ready());
        assertFalse(WatchCompare.select(WatchCompare.Mode.BASELINE, null, timeline, null, List.of()).ready());
        assertFalse(WatchCompare.select(WatchCompare.Mode.BASELINE, baseline, timeline, baseline, List.of()).ready());

        WatchCompare.Pair picked = WatchCompare.select(WatchCompare.Mode.PICK, baseline, timeline, null, List.of(check2, passive));
        assertEquals(passive.seq(), picked.a().seq(), "picks are ordered older → newer");
        assertEquals(check2.seq(), picked.b().seq());
        assertFalse(WatchCompare.select(WatchCompare.Mode.PICK, baseline, timeline, null, List.of(check2)).ready());
        assertFalse(WatchCompare.select(WatchCompare.Mode.BASELINE, null, List.of(), null, List.of()).ready());
    }

    @Test
    void baselineDroppedFromHistoryStaysOnTheTimeline() {
        WatchResultHistory history = new WatchResultHistory(2);
        WatchResultHistory.Entry baseline = add(history, "w", WatchResultHistory.Kind.BASELINE);
        add(history, "w", WatchResultHistory.Kind.POLL);
        add(history, "w", WatchResultHistory.Kind.POLL);
        assertEquals(2, history.forWatch("w").size());
        List<WatchResultHistory.Entry> timeline = WatchCompare.timeline(baseline, history.forWatch("w"));
        assertEquals(3, timeline.size());
        assertEquals(baseline.seq(), timeline.getFirst().seq());
    }

    @Test
    void picksToggleAndKeepTheTwoMostRecent() {
        WatchResultHistory history = new WatchResultHistory(200);
        WatchResultHistory.Entry a = add(history, "w", WatchResultHistory.Kind.CHECK), b = add(history, "w", WatchResultHistory.Kind.CHECK),
                c = add(history, "w", WatchResultHistory.Kind.CHECK);
        List<WatchResultHistory.Entry> picks = WatchCompare.togglePick(WatchCompare.togglePick(List.of(), a), b);
        assertEquals(2, picks.size());
        picks = WatchCompare.togglePick(picks, c);
        assertEquals(List.of(b.seq(), c.seq()), picks.stream().map(WatchResultHistory.Entry::seq).toList());
        picks = WatchCompare.togglePick(picks, b);
        assertEquals(List.of(c.seq()), picks.stream().map(WatchResultHistory.Entry::seq).toList());
    }

    @Test
    void pointStates() {
        WatchResultHistory history = new WatchResultHistory(200);
        assertEquals(WatchCompare.State.BASELINE, WatchCompare.state(add(history, "w", WatchResultHistory.Kind.BASELINE)));
        assertEquals(WatchCompare.State.SAME, WatchCompare.state(add(history, "w", WatchResultHistory.Kind.CHECK)));
        assertEquals(WatchCompare.State.CHANGED, WatchCompare.state(history.add(0,
                result("w", snap("a"), snap("a"), true), "x", WatchResultHistory.Kind.PASSIVE, null)));
        assertEquals(WatchCompare.State.CHANGED, WatchCompare.state(history.add(0,
                result("w", snap("a"), snap("b"), false), "x", WatchResultHistory.Kind.CHECK, null)), "body changed, keys did not");
        WatchSnapshot failed = WatchSnapshot.failed(0, 0, "timeout");
        assertEquals(WatchCompare.State.FAILED, WatchCompare.state(history.add(0,
                new WatchResult("w", "W", WatchResult.Status.ERROR, List.of(), true, 0, failed, failed, List.of()), "x",
                WatchResultHistory.Kind.POLL, null)));
    }

    @Test
    void oneFailedAccountMakesThePointFailedAndTheDiffOffersEveryAccount() {
        WatchSnapshot ok = snap("a"), other = snap("b"), failed = WatchSnapshot.failed(0, 0, "timeout");
        WatchSnapshot before = WatchSnapshot.ofActors(List.of(new WatchSnapshot.Actor("1", "alice", true, ok), new WatchSnapshot.Actor("2", "bob", false, ok)));
        WatchSnapshot after = WatchSnapshot.ofActors(List.of(new WatchSnapshot.Actor("1", "alice", true, ok), new WatchSnapshot.Actor("2", "bob", false, other)));
        WatchSnapshot broken = WatchSnapshot.ofActors(List.of(new WatchSnapshot.Actor("1", "alice", true, ok), new WatchSnapshot.Actor("2", "bob", false, failed)));
        WatchResultHistory history = new WatchResultHistory(200);
        assertEquals(WatchCompare.State.FAILED, WatchCompare.state(history.add(0, result("w", broken, broken, false), "x", WatchResultHistory.Kind.BASELINE, null)));
        assertEquals(WatchCompare.State.FAILED, WatchCompare.state(history.add(0, result("w", before, broken, false), "x", WatchResultHistory.Kind.CHECK, null)));
        assertEquals(WatchCompare.State.CHANGED, WatchCompare.state(history.add(0, result("w", before, after, false), "x", WatchResultHistory.Kind.CHECK, null)));
        assertEquals(List.of("alice", "bob · changed"), WatchConsole.diffAccounts(before, after).stream().map(Object::toString).toList());
    }

    // ── body diff ───────────────────────────────────────────────────────────

    @Test
    void jsonDiffReportsChangedAddedRemovedByPath() {
        ResponseDiff.Result diff = WatchBodyDiff.json("{\"balance\":1250.00,\"pending\":0,\"gone\":1}",
                "{\"balance\":1150.00,\"pending\":0,\"new\":true}");
        assertTrue(diff.json());
        List<ResponseDiff.Field> changes = WatchBodyDiff.changes(diff);
        assertEquals(List.of("$.balance", "$.gone", "$.new"), changes.stream().map(ResponseDiff.Field::path).toList());
        assertEquals(List.of(ResponseDiff.Change.CHANGED, ResponseDiff.Change.REMOVED, ResponseDiff.Change.ADDED),
                changes.stream().map(ResponseDiff.Field::change).toList());
        assertFalse(WatchBodyDiff.json("<html>", "{}").json());
    }

    @Test
    void lineDiffAlignsCommonLinesAndPrettyPrintsJson() {
        List<WatchBodyDiff.Line> lines = WatchBodyDiff.lines("a\nb\nc", "a\nx\nc");
        assertEquals(List.of(new WatchBodyDiff.Line(' ', "a"), new WatchBodyDiff.Line('-', "b"), new WatchBodyDiff.Line('+', "x"),
                new WatchBodyDiff.Line(' ', "c")), lines);
        List<WatchBodyDiff.Line> json = WatchBodyDiff.lines("{\"a\":1.50,\"b\":2}", "{\"a\":1.50,\"b\":3}");
        assertTrue(json.stream().anyMatch(l -> l.mark() == '-' && l.text().contains("\"b\" : 2")), json.toString());
        assertTrue(json.stream().anyMatch(l -> l.mark() == ' ' && l.text().contains("1.50")), "exact decimals kept: " + json);
        assertEquals(List.of(new WatchBodyDiff.Line(' ', "same")), WatchBodyDiff.lines("same", "same"));
    }

    @Test
    void hugeMiddleSectionsFallBackToRemovedThenAdded() {
        String a = String.join("\n", java.util.Collections.nCopies(1_200, "a")) + "\n";
        String b = String.join("\n", java.util.Collections.nCopies(1_200, "b")) + "\n";
        List<WatchBodyDiff.Line> lines = WatchBodyDiff.lines(a, b);
        assertEquals('-', lines.getFirst().mark());
        assertEquals(2_401, lines.size());
    }

    @Test
    void idKeyedPathsBecomeFilters() {
        assertEquals("$.history[?(@.id==9913 || @.id=='9913')].amount", WatchBodyDiff.selector("$.history[id=9913].amount"));
        assertEquals("$.users[?(@.uuid=='ab-1')]", WatchBodyDiff.selector("$.users[uuid=ab-1]"));
        assertEquals("$.items[0].price", WatchBodyDiff.selector("$.items[0].price"));
    }

    // ── watch this path ─────────────────────────────────────────────────────

    @Test
    void watchThisPathBuildsAUniqueJsonSelectorObservation() {
        WatchObservation balance = WatchEditorModel.jsonObservation("o1", "$.balance", "1150.00", List.of("pending"));
        assertEquals("balance", balance.name());
        assertEquals(WatchObservation.Source.JSON_SELECTOR, balance.source());
        assertEquals("$.balance", balance.selector());
        assertEquals(WatchObservation.ValueType.NUMBER, balance.valueType());

        WatchObservation again = WatchEditorModel.jsonObservation("o2", "$.wallet.balance", "x", List.of("balance", "balance_2"));
        assertEquals("balance_3", again.name());
        assertEquals(WatchObservation.ValueType.TEXT, again.valueType());

        assertEquals("history", WatchEditorModel.jsonObservation("o3", "$.history[?(@.id==1 || @.id=='1')]", null, List.of()).name());
        assertEquals("items", WatchEditorModel.jsonObservation("o4", "$.items[0]", "1", List.of()).name());
        assertEquals("value", WatchEditorModel.jsonObservation("o5", "$", null, List.of()).name());
    }
}
