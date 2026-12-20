package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchExpectation;
import dev.nquangit.corestra.watch.WatchNumberFormat;
import dev.nquangit.corestra.watch.WatchObservation;
import dev.nquangit.corestra.watch.WatchProbe;
import dev.nquangit.corestra.watch.WatchProbeClient;
import dev.nquangit.corestra.watch.WatchProbeClient.ProbeResponse;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchSnapshot;
import dev.nquangit.corestra.watch.WatchTiming;
import dev.nquangit.corestra.watch.engine.DefaultWatchEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchBoardModelTest {
    private final Map<String, Deque<String>> bodies = new HashMap<>();
    private final DefaultWatchEngine engine = new DefaultWatchEngine(new WatchProbeClient() {
        @Override public ProbeResponse fetch(WatchDefinition d, Map<String, String> v, List<String> h, long t) {
            return ok(bodies.get("").poll());
        }

        @Override public ProbeResponse fetchAs(WatchDefinition d, Map<String, String> v, String actor, long t) {
            return ok(bodies.get(actor).poll());
        }
    }, () -> 1L, millis -> { });

    {
        engine.setActorNames(Map.of("a", "alice", "b", "bob")::get);
    }

    private static ProbeResponse ok(String body) {
        return new ProbeResponse(200, List.of(), body, null);
    }

    private void script(String actor, String... values) {
        bodies.put(actor, new ArrayDeque<>(List.of(values)));
    }

    private static WatchDefinition watch(List<String> actors) {
        StoredRequestTemplate probe = new StoredRequestTemplate("GET", "https", "bank.test", 443, "/me", List.of(), "");
        return WatchDefinition.empty("w1", "Transfer").withEnabled(true)
                .withProbe(new WatchProbe(probe, null))
                .withObservations(List.of(
                        new WatchObservation("o1", "balance", WatchObservation.Source.JSON_SELECTOR, "$.balance", "", "", "",
                                WatchObservation.ValueType.NUMBER, WatchNumberFormat.automatic()),
                        new WatchObservation("o2", "cards", WatchObservation.Source.JSON_COLLECTION, "", "$.cards", "id", "id",
                                WatchObservation.ValueType.TEXT, WatchNumberFormat.automatic())))
                .withExpectations(List.of(new WatchExpectation("e", true, "balance", WatchExpectation.Type.UNCHANGED, "", "", "",
                        WatchExpectation.AppliesTo.OTHERS)))
                .withTiming(new WatchTiming(5_000, 700, 1, 0, 60_000))
                .withActors(actors);
    }

    private static String body(int balance, int cards) {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < cards; i++) list.append(i == 0 ? "" : ",").append("{\"id\":\"c").append(i).append("\"}");
        return "{\"balance\":" + balance + ",\"cards\":[" + list + "]}";
    }

    private WatchResult run(WatchDefinition watch, String triggering) {
        WatchSnapshot before = engine.capture(watch, Map.of(), List.of(), triggering);
        return engine.complete(watch, Map.of(), List.of(), before, List.of());
    }

    @Test
    void rowShowsNotRunYetThenPerAccountValuesAndTheRequestsOwnChange() {
        WatchDefinition watch = watch(List.of("a", "b"));
        WatchResultHistory history = new WatchResultHistory(10);
        WatchBoardModel.Row empty = WatchBoardModel.rows(List.of(watch, watch.withEnabled(false)), history).getFirst();
        assertEquals("not run yet", empty.status());
        assertEquals(2, empty.tiles().size());

        script("a", body(100, 1), body(100, 1), body(100, 1), body(50, 2));
        script("b", body(10, 0), body(10, 0), body(10, 0), body(7, 0));
        history.add(1_000, run(watch, "a"), "Repeater");
        history.add(2_000, run(watch, "a"), "Repeater", WatchResultHistory.Kind.PASSIVE,
                new WatchResultHistory.Trigger("POST https://bank.test/transfer", null, Map.of()));

        List<WatchBoardModel.Row> rows = WatchBoardModel.rows(List.of(watch, watch.withEnabled(false)), history);
        assertEquals(1, rows.size(), "disabled watches are not on the board");
        WatchBoardModel.Row row = rows.getFirst();
        assertEquals("1 failed", row.status(), "bob (an other account) changed");
        assertEquals(Tone.BAD, row.statusTone());
        assertEquals("POST https://bank.test/transfer (alice)", row.trigger());

        WatchBoardModel.Tile balance = row.tiles().getFirst();
        assertEquals(Tone.BAD, balance.verdict());
        assertTrue(balance.changed());
        WatchBoardModel.Line alice = balance.lines().get(0), bob = balance.lines().get(1);
        assertTrue(alice.triggering());
        assertEquals("alice", alice.account());
        assertEquals("50", alice.value());
        assertEquals("▼ -50", alice.change());
        assertEquals(Tone.BAD, alice.tone());
        assertEquals("▼ -3", bob.change());
        assertEquals(List.of(new BigDecimal("100"), new BigDecimal("50")), balance.sparks().getFirst());
        assertEquals(balance.lines().size(), balance.sparks().size(), "one trend per account, in line order");

        WatchBoardModel.Tile cards = row.tiles().get(1);
        assertEquals("2 items", cards.lines().getFirst().value());
        assertEquals("▲ +1", cards.lines().getFirst().change());
        assertEquals(Tone.OK, cards.lines().getFirst().tone());
        assertNull(cards.verdict());
    }

    @Test
    void watchWithoutAccountsHasOneUnnamedLineAndFallsBackToTheRunsOwnBefore() {
        WatchDefinition watch = watch(List.of());
        script("", body(5, 0), body(8, 0));
        WatchResultHistory history = new WatchResultHistory(10);
        history.add(1_000, run(watch, null), "Repeater");

        WatchBoardModel.Row row = WatchBoardModel.rows(List.of(watch), history).getFirst();
        WatchBoardModel.Line line = row.tiles().getFirst().lines().getFirst();
        assertEquals("", line.account());
        assertFalse(line.triggering());
        assertEquals("8", line.value());
        assertEquals("▲ +3", line.change());
        assertEquals("OK", row.status(), "OTHERS expectations never apply without accounts");
    }

    /** A poll after a transfer must not replace the transfer's own BEFORE → AFTER (what each account sent / got). */
    @Test
    void tilesKeepTheLastRequestsChangeWhenLaterReadsArrive() {
        WatchDefinition watch = watch(List.of("a", "b"));
        WatchResultHistory history = new WatchResultHistory(10);
        script("a", body(100, 1), body(90, 1), body(80, 1), body(80, 1));
        script("b", body(10, 0), body(19, 0), body(19, 0), body(19, 0));
        history.add(1_000, run(watch, "a"), "Repeater", WatchResultHistory.Kind.PASSIVE,
                new WatchResultHistory.Trigger("POST https://bank.test/transfer", null, new java.util.TreeMap<>(Map.of("amount", "10", "to", "bob"))));
        history.add(2_000, run(watch, null), "Poll", WatchResultHistory.Kind.POLL, WatchResultHistory.Trigger.NONE);

        WatchBoardModel.Row row = WatchBoardModel.rows(List.of(watch), history).getFirst();
        assertEquals(List.of("amount = 10", "to = bob"), row.params());
        assertTrue(row.note().startsWith("read again"), row.note());
        assertEquals("POST https://bank.test/transfer (alice)", row.trigger());
        WatchBoardModel.Line alice = row.tiles().getFirst().lines().get(0), bob = row.tiles().getFirst().lines().get(1);
        assertEquals("90", alice.value());
        assertEquals("▼ -10", alice.change(), "sent: the request's own BEFORE → AFTER");
        assertEquals("80", alice.now(), "the later poll is a note, not the change");
        assertEquals("19", bob.value());
        assertEquals("▲ +9", bob.change(), "got 9 for 10 sent: visible side by side, not judged");
        assertEquals("", bob.now());
    }
}
