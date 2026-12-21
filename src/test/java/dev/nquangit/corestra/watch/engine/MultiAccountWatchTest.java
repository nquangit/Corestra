package dev.nquangit.corestra.watch.engine;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchDefinitionValidator;
import dev.nquangit.corestra.watch.WatchExpectation;
import dev.nquangit.corestra.watch.WatchExpectation.AppliesTo;
import dev.nquangit.corestra.watch.WatchExpectation.Type;
import dev.nquangit.corestra.watch.WatchObservation.ValueType;
import dev.nquangit.corestra.watch.WatchProbe;
import dev.nquangit.corestra.watch.WatchProbeClient;
import dev.nquangit.corestra.watch.WatchProbeClient.ProbeResponse;
import dev.nquangit.corestra.watch.WatchResult;
import dev.nquangit.corestra.watch.WatchResult.Status;
import dev.nquangit.corestra.watch.WatchResult.Verdict;
import dev.nquangit.corestra.watch.WatchSnapshot;
import dev.nquangit.corestra.watch.WatchTiming;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.nquangit.corestra.watch.engine.WatchFixtures.jsonSelector;
import static dev.nquangit.corestra.watch.engine.WatchFixtures.ok;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiAccountWatchTest {
    private static final Map<String, String> NAMES = Map.of("a", "alice", "b", "bob", "c", "carol");

    private final Map<String, Deque<ProbeResponse>> byActor = new HashMap<>();
    private final List<String> calls = new ArrayList<>();
    private final WatchProbeClient client = new WatchProbeClient() {
        @Override
        public ProbeResponse fetch(WatchDefinition definition, Map<String, String> variables, List<String> headers, long timeout) {
            calls.add("inherited " + headers);
            return ok("{\"balance\":1}");
        }

        @Override
        public ProbeResponse fetchAs(WatchDefinition definition, Map<String, String> variables, String actorId, long timeout) {
            calls.add(actorId);
            return byActor.get(actorId).poll();
        }

        @Override
        public ProbeSession probeSession(String actorId) {
            return routes.get(actorId);
        }
    };
    private final Map<String, WatchProbeClient.ProbeSession> routes = new HashMap<>();
    private final DefaultWatchEngine engine = new DefaultWatchEngine(client, () -> 1_000L, millis -> { });

    {
        engine.setActorNames(NAMES::get);
    }

    private void script(String actor, ProbeResponse... responses) {
        byActor.put(actor, new ArrayDeque<>(List.of(responses)));
    }

    private static ProbeResponse balance(int value) {
        return ok("{\"balance\":" + value + "}");
    }

    private static WatchDefinition watch(List<String> actors, WatchExpectation... expectations) {
        StoredRequestTemplate probe = new StoredRequestTemplate("GET", "https", "bank.test", 443, "/me",
                List.of("Host: bank.test"), "");
        return WatchDefinition.empty("w1", "Transfer")
                .withProbe(new WatchProbe(probe, null))
                .withObservations(List.of(jsonSelector("balance", "$.balance", ValueType.NUMBER)))
                .withExpectations(List.of(expectations))
                .withTiming(new WatchTiming(5_000, 700, 1, 0, 60_000))
                .withActors(actors);
    }

    private static WatchExpectation expect(Type type, String expression, AppliesTo appliesTo) {
        return new WatchExpectation("e-" + type, true, "balance", type, expression, "", "", appliesTo);
    }

    @Test
    void accountsBoundToOneSessionAreRefusedAndABoundAccountIsNamed() {
        routes.put("a", new WatchProbeClient.ProbeSession("s-a", "alice-session", null));
        routes.put("b", new WatchProbeClient.ProbeSession("s-a", "alice-session", "bob-session"));
        routes.put("c", new WatchProbeClient.ProbeSession("s-x", "shared", "carol-session"));
        script("c", balance(100), balance(100));
        WatchDefinition watch = watch(List.of("a", "b", "c"));

        WatchSnapshot before = engine.capture(watch, Map.of(), List.of(), null);
        assertEquals(List.of("c"), calls, "alice and bob resolve to one session: neither is probed");
        assertTrue(before.actors().get(0).snapshot().errors().getFirst().contains("alice, bob use the same session 'alice-session'"),
                before.actors().get(0).snapshot().errors().toString());

        WatchResult result = engine.complete(watch, Map.of(), List.of(), before, List.of());
        assertTrue(result.notes().contains("carol probed with session 'shared' ('carol-session' is bound to it)"), result.notes().toString());
    }

    @Test
    void probesOncePerAccountWithItsSessionAndMarksTheTriggeringOne() {
        script("a", balance(100), balance(50));
        script("b", balance(100), balance(100));
        WatchDefinition watch = watch(List.of("a", "b"));

        WatchSnapshot before = engine.capture(watch, Map.of(), List.of("Cookie: live"), "a");

        assertEquals(List.of("a", "b"), calls, "inherited headers are never used for a watch with accounts");
        assertEquals(2, before.actors().size());
        assertTrue(before.actors().get(0).triggering());
        assertFalse(before.actors().get(1).triggering());
        assertEquals("alice", before.actors().get(0).name());
        assertEquals("100", before.values().get("alice · balance").raw());
        assertEquals("a", before.triggeringActorId());

        WatchResult result = engine.complete(watch, Map.of(), List.of(), before, List.of());

        assertEquals("a", result.after().triggeringActorId(), "AFTER keeps the triggering account");
        assertEquals(2, result.actors().size());
        assertEquals(List.of("alice · balance", "bob · balance"), result.rows().stream().map(WatchResult.Row::key).toList());
        assertEquals("-50", result.actors().get(0).rows().getFirst().delta().toPlainString());
        assertEquals(Status.CHANGED, result.status());
    }

    @Test
    void appliesToSplitsExpectationsBetweenTheTriggeringAccountAndTheOthers() {
        script("a", balance(100), balance(50));
        script("b", balance(100), balance(100));
        script("c", balance(100), balance(50));
        WatchDefinition watch = watch(List.of("a", "b", "c"),
                expect(Type.DELTA_EQUALS, "-50", AppliesTo.TRIGGERING),
                expect(Type.UNCHANGED, "", AppliesTo.OTHERS));

        WatchSnapshot before = engine.capture(watch, Map.of(), List.of(), "a");
        WatchResult result = engine.complete(watch, Map.of(), List.of(), before, List.of());

        assertEquals(Status.PASS, result.actors().get(0).status());
        assertEquals(Status.PASS, result.actors().get(1).status());
        assertEquals(Status.FAIL, result.actors().get(2).status());
        assertEquals(Status.FAIL, result.status());
        WatchResult.Row carol = result.rows().stream().filter(r -> r.key().equals("carol · balance")).findFirst().orElseThrow();
        assertEquals(Verdict.FAIL, carol.verdict());
        assertTrue(carol.explanation().startsWith("carol: expected no change"), carol.explanation());
    }

    @Test
    void oneAccountFailingKeepsTheOthersResults() {
        script("a", balance(100), balance(50));
        script("b", ProbeResponse.failure("Session profile 'bob' is disabled"), ProbeResponse.failure("Session profile 'bob' is disabled"));
        WatchDefinition watch = watch(List.of("a", "b"), expect(Type.DELTA_EQUALS, "-50", AppliesTo.ALL));

        WatchSnapshot before = engine.capture(watch, Map.of(), List.of(), "a");
        assertFalse(before.failed(), "one account failing does not fail the whole capture");
        WatchResult result = engine.complete(watch, Map.of(), List.of(), before, List.of());

        assertEquals(Status.PASS, result.actors().get(0).status());
        assertEquals(Status.ERROR, result.actors().get(1).status());
        assertEquals(Status.ERROR, result.status());
        assertTrue(result.notes().stream().anyMatch(n -> n.startsWith("bob: BEFORE: Probe failed: Session profile 'bob' is disabled")),
                String.join("\n", result.notes()));
    }

    @Test
    void unknownTriggeringAccountSkipsScopedExpectationsWithANote() {
        script("a", balance(100), balance(50));
        script("b", balance(100), balance(100));
        WatchDefinition watch = watch(List.of("a", "b"), expect(Type.UNCHANGED, "", AppliesTo.OTHERS));

        WatchSnapshot before = engine.capture(watch, Map.of(), List.of(), null);
        WatchResult result = engine.complete(watch, Map.of(), List.of(), before, List.of());

        assertNull(before.triggeringActorId());
        assertEquals(Status.CHANGED, result.status());
        assertTrue(result.notes().stream().anyMatch(n -> n.startsWith("Triggering account unknown")));
    }

    @Test
    void deletedAccountIsNamedAndWithoutAccountsOthersNeverApply() {
        script("gone", balance(1), balance(1));
        WatchSnapshot snapshot = engine.capture(watch(List.of("gone")), Map.of(), List.of(), null);
        assertEquals("(deleted profile)", snapshot.actors().getFirst().name());

        WatchDefinition single = watch(List.of(), expect(Type.UNCHANGED, "", AppliesTo.OTHERS),
                expect(Type.CHANGED, "", AppliesTo.TRIGGERING));
        WatchSnapshot b = engine.capture(single, Map.of(), List.of(), null);
        WatchResult result = engine.evaluate(single, Map.of(), b, b, true, 0, List.of());
        assertEquals(Status.FAIL, result.status(), "the TRIGGERING CHANGED check applies, the OTHERS one does not");
        assertTrue(result.actors().isEmpty());
    }

    @Test
    void validatorLimitsAccountsAndReportsDeletedOnesWithoutIds() {
        WatchDefinition nine = watch(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"));
        assertTrue(WatchDefinitionValidator.validate(nine).errors().stream().anyMatch(e -> e.contains("at most 8")));
        WatchDefinitionValidator.Result deleted = WatchDefinitionValidator.validate(watch(List.of("a", "zz-id")), NAMES::get);
        assertEquals(1, deleted.errors().size());
        assertTrue(deleted.errors().getFirst().contains("deleted profile"));
        assertFalse(deleted.errors().getFirst().contains("zz-id"));
        assertTrue(WatchDefinitionValidator.validate(watch(List.of(), expect(Type.UNCHANGED, "", AppliesTo.OTHERS)))
                .warnings().stream().anyMatch(w -> w.contains("Other accounts")));
    }
}
