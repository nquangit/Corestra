package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.internal.*;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.execution.*;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.manual.*;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.session.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static dev.nquangit.corestra.integration.ManualTestMessages.*;
import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
class ManualLaneRunnerTest {
    private MontoyaObjectFactory previous;
    private final List<HttpRequest> sent = Collections.synchronizedList(new ArrayList<>());
    private volatile Function<HttpRequest, HttpResponse> respond = r -> response("{\"me\":\"" + r.headerValue("X-Who") + "\"}");
    private final FlowExecutionLog log = new FlowExecutionLog();
    private ManualTestRunner runner;
    private ManualLaneRunner lanes;

    @BeforeEach void setup() {
        previous = ObjectFactoryLocator.FACTORY; ObjectFactoryLocator.FACTORY = factory();
        var profiles = new SessionProfileRepository(); profiles.saveProfile(SessionProfile.general().withEnabled(false));
        var extraction = new ExtractionService(); var injection = new InjectionService();
        var manager = new SessionManager(profiles, List::of, new FlowEngine(extraction, injection, r -> { fail("Must not login"); return null; }), extraction, Clock.systemUTC());
        var selection = new SessionSelectionService(manager, SessionSelectionConfig::disabled, (c, o, t) -> Optional.empty());
        var transport = new ManualSessionHttpClient(new HttpClient() {
            public HttpResponse send(HttpRequest request) { return send(request, null); }
            public HttpResponse send(HttpRequest request, HttpSendMode mode) { sent.add(request); return respond.apply(request); }
        }, manager, selection, injection);
        var engine = new FlowEngine(extraction, injection, transport, id -> Optional.empty(), ms -> { });
        engine.addExecutionListener(log::record);
        runner = new ManualTestRunner(engine, transport); lanes = new ManualLaneRunner(runner);
    }
    @AfterEach void cleanup() { ObjectFactoryLocator.FACTORY = previous; assertFalse(SessionGuard.isActive()); }

    private static FlowDefinition flow() {
        var extract = new ExtractRule("e", "Me", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.JSON_PATH, "me", "me", List.of());
        var one = new FlowStep("one", "One", true, "", new StoredRequestTemplate("GET", "https", "api.test", 443, "/me", List.of("X-Who: {{who}}"), ""),
                List.of(extract), List.of(), List.of(), FlowStep.StepErrorStrategy.CONTINUE_FLOW);
        var two = new FlowStep("two", "Two", true, "", new StoredRequestTemplate("POST", "https", "api.test", 443, "/echo", List.of("X-Who: {{who}}"), "{{me}}"),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.CONTINUE_FLOW);
        return new FlowDefinition("flow", "Flow", "", true, List.of(one, two), null, null, null);
    }
    private static final ManualRunOptions NONE = new ManualRunOptions(ManualRunOptions.Mode.NONE, "", "REPEATER", List.of());
    private static ManualLaneRunner.Lane lane(String who) { return new ManualLaneRunner.Lane(who, Map.of("who", who), ManualTestRunner.State.empty(), NONE); }
    private List<ManualLaneRunner.LaneOutcome> run(ManualLaneRunner.Order order, List<ManualLaneRunner.Event> events, ManualLaneRunner.Lane... input) {
        return lanes.run(flow(), 0, 1, false, List.of(input), order, new AtomicBoolean(), events::add);
    }

    @Test void renderingRunsEarlierStepsAndPreparesTheTargetWithoutSendingIt() {
        var outcome = lanes.rendering("two").run(flow(), 0, 1, false, List.of(lane("alice")), ManualLaneRunner.Order.ONE_AFTER_ANOTHER,
                new AtomicBoolean(), e -> { }).getFirst();
        assertEquals(1, sent.size(), "only the earlier request is sent");
        var records = outcome.outcome().result().stepRecords();
        var last = records.getLast();
        assertEquals(ExecutionFailureType.RENDERED, last.failureType());
        assertEquals(StepExecutor.RENDERED_MESSAGE, last.errorMessage());
        assertTrue(last.renderedRequest().contains("X-Who: alice"), last.renderedRequest());
        assertTrue(last.renderedRequest().endsWith("alice"), "body rendered from the earlier step's extracted variable");
        assertEquals("alice", outcome.outcome().state().variables().get("me"), "state keeps variables for a following real send");
        var entry = log.snapshot().getFirst();
        assertEquals("two", entry.stepId()); assertTrue(entry.errorMessage().startsWith(StepExecutor.RENDERED_MESSAGE));
    }

    @Test void renderingASingleDisabledStepStillRendersIt() {
        var flow = flow(); var disabled = flow.steps().get(1).withEnabled(false);
        var edited = new FlowDefinition(flow.id(), flow.name(), "", true, List.of(flow.steps().get(0), disabled), null, null, null);
        var input = new ManualLaneRunner.Lane("alice", Map.of("who", "alice", "me", "x"), ManualTestRunner.State.empty(), NONE);
        var outcome = lanes.rendering("two").run(edited, 0, 1, false, List.of(input), ManualLaneRunner.Order.ONE_AFTER_ANOTHER,
                new AtomicBoolean(), e -> { }).getFirst();
        assertEquals(1, sent.size());
        assertEquals(ExecutionFailureType.RENDERED, outcome.outcome().result().stepRecords().getLast().failureType());
    }

    @Test void singleLaneIsTheDirectRunWithATraceableRunId() {
        var events = Collections.synchronizedList(new ArrayList<ManualLaneRunner.Event>());
        var caller = Thread.currentThread(); var base = respond;
        respond = r -> { assertSame(caller, Thread.currentThread(), "one lane runs on the caller thread"); return base.apply(r); };
        var outcome = run(ManualLaneRunner.Order.PARALLEL, events, lane("alice")).getFirst();
        assertNull(outcome.failure()); assertTrue(outcome.outcome().result().success());
        assertEquals("alice", outcome.outcome().state().variables().get("me"));
        assertEquals("alice", sent.getLast().bodyToString());
        assertTrue(events.stream().allMatch(e -> e.laneId().equals("alice") && e.progress().runId().equals(outcome.runId())));
        assertTrue(log.snapshot().stream().allMatch(e -> e.runId().equals(outcome.runId())));
    }
    @Test void parallelLanesShareOneManualTraceAndLogStartAndFinish() {
        var corestraLog = new dev.nquangit.corestra.diagnostics.CorestraLog();
        dev.nquangit.corestra.diagnostics.CorestraLog.install(corestraLog);
        try {
            Set<String> traces = ConcurrentHashMap.newKeySet();
            var base = respond;
            respond = r -> { traces.add(dev.nquangit.corestra.diagnostics.LogTrace.current()); return base.apply(r); };
            var named = new ManualLaneRunner.Lane("a", Map.of("who", "alice"), ManualTestRunner.State.empty(), NONE, null, "Alice");
            lanes.run(flow(), 0, 1, false, List.of(named, lane("bob")), ManualLaneRunner.Order.PARALLEL, new AtomicBoolean(), e -> { });

            assertEquals(1, traces.size(), "both lane threads carry the run's trace: " + traces);
            String trace = traces.iterator().next();
            assertTrue(trace.startsWith("M-"), trace);
            var entries = corestraLog.snapshot();
            var messages = entries.stream().map(e -> e.message()).toList();
            assertTrue(messages.contains("Manual run started: 'Flow' — Alice"), messages.toString());
            assertTrue(messages.contains("Manual run started: 'Flow' — actor 2"), messages.toString());
            assertEquals(2, messages.stream().filter(m -> m.startsWith("Manual run finished: 'Flow'") && m.endsWith(": completed")).count(), messages.toString());
            assertTrue(entries.stream().allMatch(e -> e.trace().equals(trace)), entries.toString());
            assertTrue(entries.stream().filter(e -> e.message().startsWith("Manual run started")).allMatch(e -> e.details().contains("no session")));
            assertEquals("", dev.nquangit.corestra.diagnostics.LogTrace.current(), "the caller's trace is restored");
        } finally {
            dev.nquangit.corestra.diagnostics.CorestraLog.install(null);
        }
    }

    @Test void refusedSessionIsAnErrorInTheLog() {
        var corestraLog = new dev.nquangit.corestra.diagnostics.CorestraLog();
        dev.nquangit.corestra.diagnostics.CorestraLog.install(corestraLog);
        try {
            var fixed = new ManualRunOptions(ManualRunOptions.Mode.FIXED, "ghost", "REPEATER", List.of());
            var outcome = lanes.run(flow(), 0, 0, false, List.of(new ManualLaneRunner.Lane("a", Map.of("who", "a"),
                    ManualTestRunner.State.empty(), fixed, null, "Alice")), ManualLaneRunner.Order.ONE_AFTER_ANOTHER, new AtomicBoolean(), e -> { }).getFirst();
            assertTrue(sent.isEmpty());
            assertFalse(outcome.outcome().result().success());
            var errors = corestraLog.snapshot().stream().filter(e -> e.level() == dev.nquangit.corestra.diagnostics.CorestraLog.Level.ERROR).toList();
            assertEquals(1, errors.size(), corestraLog.snapshot().toString());
            assertEquals("Request not sent: Selected Session Profile is disabled or missing", errors.getFirst().message());
            assertTrue(errors.getFirst().trace().startsWith("M-"));
        } finally {
            dev.nquangit.corestra.diagnostics.CorestraLog.install(null);
        }
    }

    @Test void oneAfterAnotherRunsWholeLanesInOrderWithTheirOwnVariables() {
        var outcomes = run(ManualLaneRunner.Order.ONE_AFTER_ANOTHER, new ArrayList<>(), lane("alice"), lane("bob"));
        assertEquals(List.of("alice", "alice", "bob", "bob"), sent.stream().map(r -> r.headerValue("X-Who")).toList());
        assertEquals(List.of("alice", "bob"), outcomes.stream().map(o -> o.outcome().state().variables().get("me")).toList());
        assertNotEquals(outcomes.get(0).runId(), outcomes.get(1).runId());
    }
    @Test void parallelLanesOverlapAndStayApart() throws Exception {
        var barrier = new CyclicBarrier(2);
        respond = r -> {
            if (r.path().equals("/me")) try { barrier.await(5, TimeUnit.SECONDS); } catch (Exception e) { throw new AssertionError("lanes did not overlap", e); }
            return response("{\"me\":\"" + r.headerValue("X-Who") + "\"}");
        };
        for (int i = 0; i < 20; i++) {
            sent.clear();
            var outcomes = run(ManualLaneRunner.Order.PARALLEL, Collections.synchronizedList(new ArrayList<>()), lane("alice"), lane("bob"));
            for (var o : outcomes) {
                assertNull(o.failure()); assertTrue(o.outcome().result().success(), o.outcome().result().failureMessage());
                assertEquals(o.laneId(), o.outcome().state().variables().get("me"));
            }
            synchronized (sent) {
                for (var r : sent) if (r.path().equals("/echo")) assertEquals(r.headerValue("X-Who"), r.bodyToString());
                assertEquals(4, sent.size());
            }
        }
    }
    @Test void oneLaneFailingDoesNotStopTheOther() {
        var broken = new ManualLaneRunner.Lane("mallory", Map.of("who", "mallory"), ManualTestRunner.State.empty(),
                new ManualRunOptions(ManualRunOptions.Mode.FIXED, "missing-profile", "REPEATER", List.of()));
        var outcomes = run(ManualLaneRunner.Order.PARALLEL, Collections.synchronizedList(new ArrayList<>()), broken, lane("bob"));
        var mallory = outcomes.get(0);
        assertTrue(mallory.failure() != null || !mallory.outcome().result().success());
        assertTrue(sent.stream().noneMatch(r -> "mallory".equals(r.headerValue("X-Who"))));
        assertTrue(outcomes.get(1).outcome().result().success());
    }
    @Test void cancelledBeforeStartSendsNothingAndInputIsChecked() {
        var cancelled = new AtomicBoolean(true);
        assertTrue(lanes.run(flow(), 0, 1, false, List.of(lane("alice"), lane("bob")), ManualLaneRunner.Order.ONE_AFTER_ANOTHER, cancelled, e -> { }).isEmpty());
        var parallel = lanes.run(flow(), 0, 1, false, List.of(lane("alice"), lane("bob")), ManualLaneRunner.Order.PARALLEL, cancelled, e -> { });
        assertTrue(parallel.stream().allMatch(o -> o.failure() != null));
        assertTrue(sent.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> lanes.run(flow(), 0, 1, false, List.of(), ManualLaneRunner.Order.PARALLEL, new AtomicBoolean(), e -> { }));
        assertThrows(IllegalArgumentException.class, () -> lanes.run(flow(), 0, 1, false, List.of(lane("a"), lane("a")), ManualLaneRunner.Order.PARALLEL, new AtomicBoolean(), e -> { }));
    }
}
