package dev.nquangit.corestra.manual;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.session.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Two manual lanes (FIXED alice / FIXED bob) share one transport, engine and SessionManager with truly overlapping sends. */
@ResourceLock("MontoyaObjectFactory")
class ManualLaneConcurrencyTest {
    private static final int ITERATIONS = 200;
    private MontoyaObjectFactory old;

    @BeforeEach void factory() { old = ObjectFactoryLocator.FACTORY; ObjectFactoryLocator.FACTORY = ManualTestMessages.factory(); }
    @AfterEach void restore() { ObjectFactoryLocator.FACTORY = old; }

    private static SessionProfile actor(String name) {
        return new SessionProfile(name, name, true, false, SessionScope.custom(List.of()), SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), new SessionState(Map.of("token", name + "-tok"), 1_000, 0, 1_000),
                List.of(new SessionInjectionRule("actor", true, InjectRule.Target.REQUEST_HEADER, "X-Actor", name,
                                InjectRule.WriteStrategy.OVERWRITE, List.of("REPEATER")),
                        new SessionInjectionRule("token", true, InjectRule.Target.REQUEST_HEADER, "X-Token", "{{session.token}}",
                                InjectRule.WriteStrategy.OVERWRITE, List.of("REPEATER"))),
                List.of(new SessionExtractionRule("seq", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.JSON_PATH,
                        "$.seq", "lastSeq", List.of("REPEATER"))));
    }

    @Test void concurrentLanesNeverLeakSessionsVariablesOrExtractions() throws Exception {
        var extraction = new ExtractionService(); var injection = new InjectionService();
        var sessions = new SessionProfileRepository();
        sessions.saveProfile(SessionProfile.general().withEnabled(false));
        sessions.saveProfile(actor("alice")); sessions.saveProfile(actor("bob"));
        var manager = new SessionManager(sessions, List::of, new FlowEngine(extraction, injection, r -> null), extraction, Clock.systemUTC());
        var selector = new SessionSelectionService(manager, SessionSelectionConfig::disabled, (c, o, t) -> Optional.empty());

        Queue<String> violations = new ConcurrentLinkedQueue<>();
        AtomicReference<CyclicBarrier> barrier = new AtomicReference<>();
        Map<String, Integer> counters = new ConcurrentHashMap<>();
        var transport = new ManualSessionHttpClient(request -> {
            try { barrier.get().await(5, TimeUnit.SECONDS); } // both lanes are inside send() at the same time
            catch (Exception e) { throw new IllegalStateException("lanes did not overlap", e); }
            List<String> actors = values(request, "X-Actor");
            if (actors.size() != 1) { violations.add("X-Actor headers " + actors + " on " + request.path()); return ManualTestMessages.response("{}"); }
            String a = actors.getFirst();
            if (!values(request, "X-Token").equals(List.of(a + "-tok"))) violations.add(a + " sent X-Token " + values(request, "X-Token"));
            if (request.path().equals("/two") && !values(request, "X-Who").equals(List.of(a))) violations.add(a + " sent X-Who " + values(request, "X-Who"));
            int n = counters.merge(a, 1, Integer::sum);
            return ManualTestMessages.response("{\"actor\":\"" + a + "\",\"seq\":\"" + a + "-" + n + "\"}");
        }, manager, selector, injection);
        var engine = new FlowEngine(extraction, injection, transport);
        var runner = new ManualTestRunner(engine, transport);

        var step1 = new FlowStep("one", "One", true, "", new StoredRequestTemplate("POST", "https", "api.test", 443, "/one", List.of(), "{}"),
                List.of(new ExtractRule("who", "who", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.JSON_PATH, "$.actor", "who", List.of())),
                List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var step2 = new FlowStep("two", "Two", true, "", new StoredRequestTemplate("GET", "https", "api.test", 443, "/two", List.of("X-Who: {{who}}"), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var flow = new FlowDefinition("flow", "Flow", "", true, List.of(step1, step2), null, null, null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < ITERATIONS; i++) {
                barrier.set(new CyclicBarrier(2));
                List<Future<ManualTestRunner.Outcome>> lanes = new ArrayList<>();
                for (String lane : List.of("alice", "bob")) lanes.add(pool.submit(() -> runner.run(flow, 0, 1, false, Map.of(),
                        ManualTestRunner.State.empty(), new ManualRunOptions(ManualRunOptions.Mode.FIXED, lane, "REPEATER", List.of()), new AtomicBoolean())));
                for (int l = 0; l < 2; l++) {
                    String lane = l == 0 ? "alice" : "bob";
                    var outcome = lanes.get(l).get(30, TimeUnit.SECONDS);
                    assertTrue(outcome.result().success(), "iteration " + i + " " + lane + ": " + outcome.result().failureMessage());
                    assertEquals(lane, outcome.state().variables().get("who"), "iteration " + i);
                    var bound = SessionExecutionBinding.read(ExecutionContext.start("check", "flow", outcome.state().binding(), 0));
                    assertEquals(lane, bound.profileId(), "iteration " + i);
                }
                assertTrue(violations.isEmpty(), "iteration " + i + ": " + violations);
            }
        } finally { pool.shutdownNow(); }
        for (String lane : List.of("alice", "bob")) {
            var state = manager.profiles().stream().filter(p -> p.id().equals(lane)).findFirst().orElseThrow().state();
            assertEquals(lane + "-tok", state.values().get("token"));
            assertEquals(lane + "-" + (ITERATIONS * 2), state.values().get("lastSeq"), "every extraction of " + lane + " is kept, none from the other lane");
        }
    }

    private static List<String> values(HttpRequest request, String name) {
        return request.headers().stream().filter(h -> h.name().equalsIgnoreCase(name)).map(h -> h.value()).toList();
    }
}
