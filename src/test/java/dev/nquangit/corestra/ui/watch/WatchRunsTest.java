package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.watch.WatchDefinition;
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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A KHR → USD transfer, read the way a tester checks it: what each account had before and after. */
class WatchRunsTest {
    private static final char FS = WatchRuns.FIGURE_SPACE;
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
        engine.setActorNames(Map.of("a", "alice", "b", "bob", "c", "carol")::get);
    }

    private static ProbeResponse ok(String body) {
        return new ProbeResponse(200, List.of(), body, null);
    }

    private static String bank(String khr, String usd) {
        return "{\"balance_khr\":\"" + khr + "\",\"balance_usd\":\"" + usd + "\"}";
    }

    private static WatchObservation number(String id, String name) {
        return new WatchObservation(id, name, WatchObservation.Source.JSON_SELECTOR, "$." + name, "", "", "",
                WatchObservation.ValueType.NUMBER, WatchNumberFormat.automatic());
    }

    private static WatchDefinition watch() {
        StoredRequestTemplate probe = new StoredRequestTemplate("GET", "http", "bank.test", 80, "/api/balance", List.of(), "");
        return WatchDefinition.empty("w1", "Transfer").withEnabled(true)
                .withProbe(new WatchProbe(probe, null))
                .withObservations(List.of(number("o1", "balance_khr"), number("o2", "balance_usd")))
                .withTiming(new WatchTiming(5_000, 700, 1, 0, 60_000))
                .withActors(List.of("a", "b", "c"));
    }

    private WatchResult transfer(WatchDefinition watch, String[] alice, String[] bob, String[] carol) {
        bodies.put("a", new ArrayDeque<>(List.of(alice)));
        bodies.put("b", new ArrayDeque<>(List.of(bob)));
        bodies.put("c", new ArrayDeque<>(List.of(carol)));
        WatchSnapshot before = engine.capture(watch, Map.of(), List.of(), "a");
        return engine.complete(watch, Map.of(), List.of(), before, List.of());
    }

    private static Map<String, String> params(String amount, String to, String target) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("amount", amount);
        params.put("currency", "KHR");
        params.put("to", to);
        params.put("target_currency", target);
        return params;
    }

    private WatchResultHistory history(WatchDefinition watch) {
        WatchResultHistory history = new WatchResultHistory(20);
        String[] same = {bank("100000.00", "25.0000"), bank("100000.00", "25.0000")};
        history.add(1_000, transfer(watch, new String[]{bank("100000.00", "25.0000"), bank("99990.00", "25.0000")},
                        new String[]{bank("100000.00", "25.0000"), bank("100000.00", "25.0024")}, same),
                "Repeater", WatchResultHistory.Kind.PASSIVE,
                new WatchResultHistory.Trigger("POST http://bank.test/api/transfer", null, params("10", "bob", "USD")));
        history.add(2_000, transfer(watch, new String[]{bank("99990.00", "25.0000"), bank("99990.00", "25.0000")},
                        new String[]{bank("100000.00", "25.0024"), bank("100000.00", "25.0024")},
                        new String[]{bank("100000.00", "25.0000"), bank("100000.00", "25.0000")}),
                "Poll", WatchResultHistory.Kind.POLL, WatchResultHistory.Trigger.NONE);
        history.add(3_000, transfer(watch, new String[]{bank("99990.00", "25.0000"), bank("99980.00", "25.0000")},
                        new String[]{bank("100000.00", "25.0024"), bank("100009.00", "25.0024")}, same),
                "Repeater", WatchResultHistory.Kind.PASSIVE,
                new WatchResultHistory.Trigger("POST http://bank.test/api/transfer", null, params("10", "bob", "KHR")));
        return history;
    }

    @Test
    void runTableShowsEachAccountsBeforeAfterAndChangeOfOneRequest() {
        WatchDefinition watch = watch();
        WatchResultHistory history = history(watch);
        WatchResultHistory.Entry first = history.forWatch("w1").getFirst();

        WatchRuns.RunTable table = WatchRuns.runTable(watch, first);
        assertEquals("alice", table.sender());
        assertEquals(List.of("amount = 10", "currency = KHR", "to = bob", "target_currency = USD"), table.params());
        assertEquals(List.of("balance_khr", "balance_usd"), table.observations());
        WatchRuns.Cell aliceKhr = table.cells().get(0).get(0), bobUsd = table.cells().get(1).get(1);
        assertEquals("100000.00", aliceKhr.before());
        assertEquals("99990.00", aliceKhr.after());
        assertEquals("-10", WatchRuns.signed(aliceKhr), "sent");
        assertEquals(Tone.BAD, aliceKhr.tone());
        assertEquals("+0.0024", WatchRuns.signed(bobUsd), "received, in its own currency: nothing converted");
        assertEquals(Tone.OK, bobUsd.tone());
        assertTrue(table.cells().get(2).stream().allMatch(WatchRuns.Cell::zero), "carol untouched");
    }

    @Test
    void ledgerHasOneLinePerRequestNewestFirstAndCanHideColumnsThatNeverChanged() {
        WatchDefinition watch = watch();
        WatchResultHistory history = history(watch);

        WatchRuns.Ledger all = WatchRuns.ledger(watch, history.forWatch("w1"), false);
        assertEquals(6, all.columns().size(), "3 accounts × 2 observations");
        assertEquals(2, all.rows().size(), "polls are not requests");

        WatchRuns.Ledger changed = WatchRuns.ledger(watch, history.forWatch("w1"), true);
        assertEquals(List.of("alice Δ balance_khr", "bob Δ balance_khr", "bob Δ balance_usd"),
                changed.columns().stream().map(WatchRuns.LedgerColumn::title).toList());
        WatchRuns.LedgerRow newest = changed.rows().getFirst();
        assertEquals("amount = 10, currency = KHR, to = bob, target_currency = KHR", newest.params());
        assertEquals(List.of("-10", "+9", "0"), newest.cells().stream().map(WatchRuns::signed).toList(),
                "sent 10, got 9: side by side, not judged");
        assertEquals(List.of("-10", "0", "+0.0024"), changed.rows().get(1).cells().stream().map(WatchRuns::signed).toList());

        String csv = WatchRuns.csv(changed);
        assertTrue(csv.startsWith("Time,Request,From,Parameters,alice Δ balance_khr,bob Δ balance_khr,bob Δ balance_usd\r\n"), csv);
        assertTrue(csv.contains(",alice,\"amount = 10, currency = KHR, to = bob, target_currency = KHR\",-10,+9,0\r\n"), csv);
    }

    @Test
    void aFailedProbeIsNotReadNeverZero() {
        WatchSnapshot good = new WatchSnapshot(1, 200, Map.of("balance_khr", new WatchSnapshot.Value("10", java.math.BigDecimal.TEN)), List.of(), "{}");
        WatchSnapshot failed = WatchSnapshot.failed(2, 0, "timeout");
        assertEquals("not read", WatchRuns.signed(WatchRuns.cell(number("o1", "balance_khr"), failed, failed)));
        WatchRuns.Cell half = WatchRuns.cell(number("o1", "balance_khr"), good, failed);
        assertEquals("not read", half.change());
        assertTrue(!half.zero(), "stays visible when unchanged columns are hidden");
        assertTrue(new WatchSnapshot(3, 200, Map.of(), List.of("cart: body is not valid JSON"), "<html>").unread());
        assertTrue(!new WatchSnapshot(3, 200, Map.of(), List.of("cart: " + WatchSnapshot.NO_ELEMENTS), "[]").unread(), "the last item left the cart");
    }

    @Test
    void decimalsLineUpOnThePointWhenRightAligned() {
        assertEquals(List.of("100000.00" + FS + FS, "25.0024", "-10" + FS + FS + FS + FS + FS, "—", "changed"),
                WatchRuns.alignDecimals(List.of("100000.00", "25.0024", "-10", "—", "changed")));
        assertEquals(List.of("12", "-3"), WatchRuns.alignDecimals(List.of("12", "-3")), "integers only: untouched");
    }
}
