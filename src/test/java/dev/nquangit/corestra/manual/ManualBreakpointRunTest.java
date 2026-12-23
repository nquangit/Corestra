package dev.nquangit.corestra.manual;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.manual.ManualLaneRunner.*;
import dev.nquangit.corestra.session.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Breakpoint (segmented) lane runs over the real manual engine + session boundary, with FIXED alice/bob sessions. */
@ResourceLock("MontoyaObjectFactory")
class ManualBreakpointRunTest {
    private MontoyaObjectFactory old;
    private final List<HttpRequest> sent = Collections.synchronizedList(new ArrayList<>());
    private ManualLaneRunner lanes;
    private ManualSessionHttpClient transport;
    /** Sends block here while set (parallel Stop test); counts sends that returned. */
    private volatile java.util.concurrent.CountDownLatch release;
    private final java.util.concurrent.atomic.AtomicInteger returned = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(2);

    private static SessionProfile actor(String name) {
        return new SessionProfile(name, name, true, false, SessionScope.custom(List.of()), SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), new SessionState(Map.of("token", name + "-tok"), 1_000, 0, 1_000),
                List.of(new SessionInjectionRule("actor", true, InjectRule.Target.REQUEST_HEADER, "X-Actor", name,
                        InjectRule.WriteStrategy.OVERWRITE, List.of("REPEATER"))), List.of());
    }

    @BeforeEach void setup() {
        old = ObjectFactoryLocator.FACTORY; ObjectFactoryLocator.FACTORY = ManualTestMessages.factory();
        var extraction = new ExtractionService(); var injection = new InjectionService();
        var sessions = new SessionProfileRepository();
        sessions.saveProfile(SessionProfile.general().withEnabled(false));
        sessions.saveProfile(actor("alice")); sessions.saveProfile(actor("bob"));
        var manager = new SessionManager(sessions, List::of, new FlowEngine(extraction, injection, r -> null), extraction, Clock.systemUTC());
        var selector = new SessionSelectionService(manager, SessionSelectionConfig::disabled, (c, o, t) -> Optional.empty());
        transport = new ManualSessionHttpClient(request -> {
            sent.add(request);
            entered.countDown();
            var gate = release;
            boolean interrupted = false;
            // A real send is not interruptible: it returns even when the lane thread is interrupted.
            while (gate != null) {
                try { gate.await(); break; } catch (InterruptedException e) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
            returned.incrementAndGet();
            return ManualTestMessages.response("{\"me\":\"" + request.headerValue("X-Who") + "\"}");
        }, manager, selector, injection);
        lanes = new ManualLaneRunner(new ManualTestRunner(new FlowEngine(extraction, injection, transport), transport));
    }
    @AfterEach void restore() { ObjectFactoryLocator.FACTORY = old; }

    private static FlowStep step(String id, String method, String path, List<String> headers, String body, List<ExtractRule> extract) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate(method, "https", "api.test", 443, path, headers, body),
                extract, List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }
    private static final FlowDefinition FLOW = new FlowDefinition("flow", "Flow", "", true, List.of(
            step("one", "GET", "/one", List.of("X-Who: {{who}}"), "", List.of(new ExtractRule("e", "me", true, ExtractRule.SourceSide.RESPONSE,
                    ExtractRule.ExtractorType.JSON_PATH, "me", "me", List.of()))),
            step("two", "POST", "/two", List.of(), "{{me}}", List.of()),
            step("three", "GET", "/three", List.of("X-Who: {{who}}"), "", List.of())), null, null, null);

    private static Lane lane(String who) {
        return new Lane(who, Map.of("who", who), ManualTestRunner.State.empty(), new ManualRunOptions(ManualRunOptions.Mode.FIXED, who, "REPEATER", List.of()));
    }
    private List<LaneOutcome> run(Set<String> breakpoints, PauseHandler handler, AtomicBoolean cancelled, List<Event> events, Lane... input) {
        return lanes.runWithBreakpoints(FLOW, 0, 2, false, breakpoints, List.of(input), Order.ONE_AFTER_ANOTHER, cancelled, events::add, handler);
    }
    private List<String> trace() { return sent.stream().map(r -> r.path() + ":" + r.headerValue("X-Actor") + ":" + r.headerValue("X-Who") + ":" + r.bodyToString()).toList(); }

    @Test void segmentsSplitBeforeBreakpointsAndSkipDisabledOnes() {
        var s = FLOW.steps();
        var four = new ArrayList<>(s); four.add(step("four", "GET", "/4", List.of(), "", List.of()));
        assertEquals(List.of(new ManualSegments.Segment(0, 2, false)), ManualSegments.split(s, 0, 2, false, Set.of()));
        assertEquals(List.of(new ManualSegments.Segment(0, 0, false), new ManualSegments.Segment(1, 2, true)), ManualSegments.split(s, 0, 2, false, Set.of("two")));
        assertEquals(List.of(new ManualSegments.Segment(0, 2, true)), ManualSegments.split(s, 0, 2, false, Set.of("one", "x")));
        assertEquals(List.of(new ManualSegments.Segment(0, 1, true), new ManualSegments.Segment(2, 3, true)), ManualSegments.split(four, 0, 3, false, Set.of("one", "three")));
        assertEquals(List.of(new ManualSegments.Segment(1, 2, false)), ManualSegments.split(s, 1, 2, false, Set.of("one")), "breakpoints outside the range are ignored");
        var disabled = List.of(s.get(0).withEnabled(false), s.get(1).withEnabled(false), s.get(2));
        assertEquals(List.of(new ManualSegments.Segment(0, 2, false)), ManualSegments.split(disabled, 0, 2, false, Set.of("two")), "disabled step breakpoint ignored");
        assertEquals(List.of(new ManualSegments.Segment(1, 1, true)), ManualSegments.split(disabled, 1, 1, true, Set.of("two")), "single step runs disabled steps");
        assertEquals(List.of(new ManualSegments.Segment(2, 2, true)), ManualSegments.split(disabled, 0, 2, false, Set.of("three")), "no pause after sending nothing");
        assertThrows(IllegalArgumentException.class, () -> ManualSegments.split(s, 2, 1, false, Set.of()));
    }

    @Test void continueAppliesSwappedVariablesAndKeepsOneRunIdPerLane() {
        List<Event> events = new ArrayList<>();
        List<ManualSwapModel> models = new ArrayList<>();
        var outcomes = run(Set.of("two"), pause -> {
            assertEquals("two", pause.nextStep().id()); assertEquals(1, pause.nextIndex());
            assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:"), trace(), "every lane finished the segment before the pause");
            assertEquals("alice", pause.lanes().get(0).lastOutcome().outcome().state().variables().get("me"));
            var model = new ManualSwapModel(pause); models.add(model);
            model.swap("me", "alice", "bob");
            return model.decision(Action.CONTINUE);
        }, new AtomicBoolean(), events, lane("alice"), lane("bob"));
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:", "/two:alice:null:bob", "/three:alice:alice:", "/two:bob:null:alice", "/three:bob:bob:"), trace());
        assertEquals(2, outcomes.size());
        for (var outcome : outcomes) {
            assertNull(outcome.failure());
            assertEquals(3, outcome.outcome().result().stepRecords().size(), "records of both segments merged");
            assertTrue(outcome.outcome().result().success());
            assertTrue(events.stream().filter(e -> e.laneId().equals(outcome.laneId())).allMatch(e -> e.progress().runId().equals(outcome.runId())));
        }
        assertEquals(List.of(new ManualSwapModel.SwapEvent("two", "me", "alice", "bob", "alice"), new ManualSwapModel.SwapEvent("two", "me", "bob", "alice", "bob")),
                models.getFirst().events());
    }

    @Test void renderShowsTheDraftWithoutSendingAndContinueSendsAnEditedRequestOnlyForItsLane() {
        var outcomes = run(Set.of("three"), pause -> {
            int before = sent.size();
            var model = new ManualSwapModel(pause);
            model.edit("bob", "who", "mallory");
            String bob = lanes.render(pause, model.decision(Action.CONTINUE), "bob", new AtomicBoolean());
            assertTrue(bob.startsWith("GET /three"), bob);
            assertTrue(bob.contains("X-Who: mallory") && bob.contains("X-Actor: bob"), "variables and session applied: " + bob);
            assertEquals(before, sent.size(), "rendering sends nothing");
            // Alice's request is edited by hand: sent exactly, without session injection; Bob is rendered normally.
            String edited = "DELETE /three?edited=1 HTTP/1.1\r\nHost: api.test\r\nX-Who: hand\r\n\r\n";
            var decision = model.decision(Action.CONTINUE);
            return new Decision(decision.action(), decision.variables(), decision.sessionFrom(), Map.of("alice", edited));
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of("/one:alice:alice:", "/two:alice:null:alice", "/one:bob:bob:", "/two:bob:null:bob",
                "/three?edited=1:null:hand:", "/three:bob:mallory:"), trace());
        assertEquals("DELETE", sent.get(4).method());
        assertTrue(outcomes.stream().allMatch(o -> o.outcome().result().success()));
    }

    @Test void skipStepSkipsTheNextStepForEveryLane() {
        run(Set.of("two"), pause -> Decision.of(Action.SKIP_STEP), new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:", "/three:alice:alice:", "/three:bob:bob:"), trace());
    }

    @Test void skipOfTheLastStepOfASegmentGoesToTheNextPause() {
        int[] pauses = {0};
        run(Set.of("two", "three"), pause -> { pauses[0]++; return Decision.of(Action.SKIP_STEP); }, new AtomicBoolean(), new ArrayList<>(), lane("alice"));
        assertEquals(2, pauses[0]);
        assertEquals(List.of("/one:alice:alice:"), trace());
    }

    @Test void stopSendsNothingMore() {
        var outcomes = run(Set.of("two"), pause -> Decision.of(Action.STOP), new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:"), trace());
        assertEquals(1, outcomes.getFirst().outcome().result().stepRecords().size());
        assertTrue(run(Set.of("one"), pause -> null, new AtomicBoolean(), new ArrayList<>(), lane("alice")).isEmpty(), "null = stop");
    }

    @Test void cancellationDuringAPauseStopsEverything() {
        var cancelled = new AtomicBoolean();
        run(Set.of("two"), pause -> { cancelled.set(true); return Decision.of(Action.CONTINUE); }, cancelled, new ArrayList<>(), lane("alice"));
        var interrupted = new AtomicBoolean();
        run(Set.of("three"), pause -> { throw new InterruptedException(); }, interrupted, new ArrayList<>(), lane("bob"));
        assertTrue(Thread.interrupted(), "interrupt flag restored"); assertTrue(interrupted.get());
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:", "/two:bob:null:bob"), trace());
    }

    @Test void swapSessionsChangesWhichSessionEachLaneUsesForTheRest() {
        run(Set.of("two"), pause -> {
            var model = new ManualSwapModel(pause);
            model.swapSessions("alice", "bob");
            assertEquals("bob", model.sessionOf("alice"));
            return model.decision(Action.CONTINUE);
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:", "/two:bob:null:alice", "/three:bob:alice:", "/two:alice:null:bob", "/three:alice:bob:"), trace());
    }

    @Test void singleLanePausesBeforeTheFirstStepToEditVariables() {
        var outcomes = run(Set.of("one"), pause -> {
            assertTrue(sent.isEmpty()); assertNull(pause.lanes().getFirst().lastOutcome());
            var model = new ManualSwapModel(pause);
            assertEquals(List.of("who"), model.rows(true, false));
            model.edit("alice", "who", "carol");
            return model.decision(Action.CONTINUE);
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"));
        assertEquals(List.of("/one:alice:carol:", "/two:alice:null:carol", "/three:alice:carol:"), trace());
        assertEquals(3, outcomes.getFirst().outcome().result().stepRecords().size());
    }

    @Test void aFailedLaneEndsAndInvalidDecisionsAreRejected() {
        var broken = new Lane("mallory", Map.of("who", "m"), ManualTestRunner.State.empty(), new ManualRunOptions(ManualRunOptions.Mode.FIXED, "missing", "REPEATER", List.of()));
        List<Integer> paused = new ArrayList<>();
        var outcomes = run(Set.of("two"), pause -> { paused.add(pause.lanes().size()); return Decision.of(Action.CONTINUE); }, new AtomicBoolean(), new ArrayList<>(), broken, lane("bob"));
        assertEquals(List.of(1), paused, "the failed lane is not offered to the pause");
        assertEquals(2, outcomes.size());
        assertThrows(IllegalArgumentException.class, () -> run(Set.of("two"), pause -> new Decision(Action.CONTINUE, Map.of(), Map.of("alice", "bob")),
                new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob")), "not a permutation");
    }

    @Test void renderWhileTheLaneRunIdIsActiveAndTwiceAtOnce() {
        run(Set.of("two"), pause -> {
            var model = new ManualSwapModel(pause);
            String runId = pause.lanes().getFirst().runId();
            // Continue begins the next segment under the lane's run id while a render may still be running.
            try (var segment = transport.begin(runId, pause.lanes().getFirst().lane().options(), Map.of(), new AtomicBoolean())) {
                assertTrue(lanes.render(pause, model.decision(Action.CONTINUE), "alice", new AtomicBoolean()).startsWith("POST /two"));
            }
            var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                var a = pool.submit(() -> lanes.render(pause, model.decision(Action.CONTINUE), "alice", new AtomicBoolean()));
                var b = pool.submit(() -> lanes.render(pause, model.decision(Action.CONTINUE), "alice", new AtomicBoolean()));
                assertEquals(a.get(), b.get());
            } catch (java.util.concurrent.ExecutionException e) { fail(e.getCause()); }
            finally { pool.shutdownNow(); }
            return model.decision(Action.CONTINUE);
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"));
        assertEquals(List.of("/one:alice:alice:", "/two:alice:null:alice", "/three:alice:alice:"), trace());
    }

    @Test void swappedSessionsLastForThatRunOnly() {
        var outcomes = run(Set.of("two"), pause -> {
            var model = new ManualSwapModel(pause);
            model.swapSessions("alice", "bob");
            return model.decision(Action.CONTINUE);
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        for (var outcome : outcomes) {
            var state = outcome.outcome().state();
            assertEquals(outcome.laneId(), state.options().profileId(), "each lane leaves with its own session options");
            var bound = SessionExecutionBinding.read(dev.nquangit.corestra.flow.execution.ExecutionContext.start("c", "flow", state.binding(), 0));
            assertEquals(outcome.laneId(), bound.profileId(), "and its own session's binding");
        }
        sent.clear();
        var alice = outcomes.getFirst().outcome().state();
        lanes.run(FLOW, 2, 2, true, List.of(new Lane("alice", alice.variables(), alice, lane("alice").options())), Order.ONE_AFTER_ANOTHER,
                new AtomicBoolean(), e -> { });
        assertEquals(List.of("/three:alice:alice:"), trace(), "the next run continues with alice's own session (variables kept)");
    }

    private static String boundTo(LaneOutcome outcome) {
        return SessionExecutionBinding.read(dev.nquangit.corestra.flow.execution.ExecutionContext.start("c", "flow",
                outcome.outcome().state().binding(), 0)).profileId();
    }

    @Test void sessionsSwappedBeforeASkippedLastStepStillGoBackToTheirOwners() {
        var outcomes = run(Set.of("three"), pause -> {
            var model = new ManualSwapModel(pause);
            model.swapSessions("alice", "bob");
            return model.decision(Action.SKIP_STEP);
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        for (var outcome : outcomes) assertEquals(outcome.laneId(), boundTo(outcome));
    }

    private static Decision stopping(Action action, String... lanes) { return new Decision(action, Map.of(), Map.of(), Map.of(), Set.of(lanes)); }

    @Test void aStoppedActorSendsNothingMoreAndLaterPausesDoNotOfferIt() {
        List<List<String>> offered = new ArrayList<>();
        var outcomes = run(Set.of("two", "three"), pause -> {
            offered.add(pause.lanes().stream().map(l -> l.lane().laneId()).toList());
            return offered.size() == 1 ? stopping(Action.CONTINUE, "bob") : Decision.of(Action.CONTINUE);
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of(List.of("alice", "bob"), List.of("alice")), offered);
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:", "/two:alice:null:alice", "/three:alice:alice:"), trace());
        assertEquals(List.of(3, 1), outcomes.stream().map(o -> o.outcome().result().stepRecords().size()).toList(), "bob keeps what he did");
        assertEquals("bob", outcomes.get(1).outcome().state().variables().get("me"));
    }

    @Test void skipStepAlsoStopsActorsAndStoppingAllEndsTheRun() {
        run(Set.of("two"), pause -> stopping(Action.SKIP_STEP, "alice"), new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:", "/three:bob:bob:"), trace());
        sent.clear();
        assertTrue(run(Set.of("one", "two"), pause -> stopping(Action.CONTINUE, "alice", "bob"), new AtomicBoolean(), new ArrayList<>(),
                lane("alice"), lane("bob")).isEmpty());
        assertTrue(sent.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> run(Set.of("two"), pause -> stopping(Action.CONTINUE, "eve"), new AtomicBoolean(),
                new ArrayList<>(), lane("alice")));
    }

    @Test void anActorCanGoOnWithTheSessionOfAStoppedOne() {
        var outcomes = run(Set.of("two"), pause -> {
            var model = new ManualSwapModel(pause);
            model.swapSessions("alice", "bob");
            var d = model.decision(Action.CONTINUE);
            return new Decision(d.action(), d.variables(), d.sessionFrom(), Map.of(), Set.of("bob"));
        }, new AtomicBoolean(), new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of("/one:alice:alice:", "/one:bob:bob:", "/two:bob:null:alice", "/three:bob:alice:"), trace());
        for (var outcome : outcomes) {
            assertEquals(outcome.laneId(), outcome.outcome().state().options().profileId());
            assertEquals(outcome.laneId(), boundTo(outcome), "each session goes back to its owner");
        }
    }

    @Test void stopDuringAParallelRunKeepsPartialResultsAndReturnsAfterSendsEnd() throws Exception {
        release = new java.util.concurrent.CountDownLatch(1);
        var cancelled = new AtomicBoolean();
        var result = new java.util.concurrent.atomic.AtomicReference<List<LaneOutcome>>();
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var returnedAtEnd = new java.util.concurrent.atomic.AtomicInteger(-1);
        Thread runner = new Thread(() -> {
            try { result.set(lanes.run(FLOW, 0, 2, false, List.of(lane("alice"), lane("bob")), Order.PARALLEL, cancelled, e -> { })); }
            catch (Throwable t) { failure.set(t); }
            finally { returnedAtEnd.set(returned.get()); }
        });
        runner.start();
        assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS), "both lanes are sending");
        runner.interrupt(); // Stop
        Thread.sleep(200);
        assertTrue(runner.isAlive(), "the run waits for the sends in flight");
        release.countDown();
        runner.join(10_000);
        assertNull(failure.get());
        assertEquals(2, returnedAtEnd.get(), "returned only after both sends ended");
        assertTrue(cancelled.get());
        assertEquals(2, result.get().size(), "one outcome per lane");
        for (var outcome : result.get()) {
            assertNotNull(outcome.outcome(), "the step already sent is kept");
            assertEquals(1, outcome.outcome().result().stepRecords().stream().filter(r -> r.responseStatusCode() > 0).count());
        }
        assertEquals(2, sent.size(), "nothing more was sent");
    }
}
