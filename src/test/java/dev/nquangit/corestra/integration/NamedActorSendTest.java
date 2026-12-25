package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.manual.ManualLaneRunner;
import dev.nquangit.corestra.manual.ManualRunOptions;
import dev.nquangit.corestra.manual.ManualSessionHttpClient;
import dev.nquangit.corestra.manual.ManualTestRunner;
import dev.nquangit.corestra.session.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Flowise and Manual sends naming a user Corestra has no session for never leave as the captured user (false IDOR). */
@ResourceLock("MontoyaObjectFactory")
class NamedActorSendTest {
    private static final String REASON = "no session for X-Corestra-User: Bob (session 'Bob' is off (enable it in the Sessions view))";
    private final ExtractionService extraction = new ExtractionService();
    private final InjectionService injection = new InjectionService();
    private final SessionProfileRepository profiles = new SessionProfileRepository();
    private final SessionManager manager = new SessionManager(profiles, List::of,
            new FlowEngine(extraction, injection, r -> fail("must not log in")), extraction, Clock.systemUTC());
    private final List<HttpRequest> sent = new ArrayList<>();
    private final HttpClient target = request -> { sent.add(request); return ManualTestMessages.response("{}"); };
    private final FlowEngine flowise = new FlowEngine(extraction, injection,
            new SessionAwareHttpClient(target, () -> manager, injection));
    private MontoyaObjectFactory previous;

    @BeforeEach void setup() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = ManualTestMessages.factory();
        profiles.saveProfile(bob(false));
    }

    @AfterEach void restore() {
        ObjectFactoryLocator.FACTORY = previous;
        CorestraLog.install(null);
    }

    @Test void flowiseStopsBeforeSendingAsTheCapturedUserEvenWhenStepsContinueOnError() {
        ExecutionResult result = run(flow("X-Corestra-User: Bob"));
        assertFalse(result.success());
        assertTrue(result.failureMessage().contains(REASON), result.failureMessage());
        assertTrue(sent.isEmpty(), "neither this step nor the next one is sent");
        assertEquals(Map.of("bob", "Bob"), manager.requestedWhileOff(), "the Sessions view offers Enable");

        assertTrue(run(flow("X-Corestra-User: Bbo")).failureMessage().contains("no Session profile matches X-Corestra-User: Bbo"));
        assertTrue(sent.isEmpty());

        manager.saveProfile(bob(true));
        assertTrue(run(flow("X-Corestra-User: Bob")).success());
        assertEquals("bob", sent.getFirst().headerValue("Authorization"));
    }

    @Test void flowiseStopsWhenTheNamedUsersSessionIsNotReadyButStillSendsForNobody() {
        var access = new dev.nquangit.corestra.access.repository.InMemoryAccessRepository();
        access.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("actor", "Bob", "USER", "manual", Map.of(),
                dev.nquangit.corestra.auth.AuthState.empty(), false));
        var auth = new dev.nquangit.corestra.auth.runtime.AuthManager(access, (flowId, profile, p, env, purpose, mode) ->
                fail("must not log in"), new dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator(), Clock.systemUTC());
        var linked = new SessionManager(profiles, List::of, new FlowEngine(extraction, injection, r -> fail("must not log in")),
                extraction, Clock.systemUTC(), access, auth, new dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer());
        var engine = new FlowEngine(extraction, injection, new SessionAwareHttpClient(target, () -> linked, injection));
        profiles.saveProfile(offUser("X-Corestra-User", "^Bob$"));

        ExecutionResult result = engine.execute(flow("X-Corestra-User: Bob"), ExecutionContext.start("run", "flow", Map.of(), 1));
        assertFalse(result.success());
        assertTrue(result.failureMessage().contains("no session for X-Corestra-User: Bob (session 'Bob' is not ready: Auth Profile 'Bob' is off)"),
                result.failureMessage());
        assertTrue(sent.isEmpty());

        profiles.saveProfile(offUser("X-Other", "1"));
        assertTrue(engine.execute(flow("X-Other: 1"), ExecutionContext.start("run", "flow", Map.of(), 1)).success());
        assertEquals("captured", sent.getFirst().headerValue("Authorization"), "names nobody: sent with a WARN, as before");
    }

    private static SessionProfile offUser(String header, String pattern) {
        return new SessionProfile("bob", "Bob", true, false, SessionScope.custom(List.of(new SessionScopeCriterion(
                SessionCriterionType.HEADER, header, pattern))), "actor", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of());
    }

    @Test void requestsNamingNobodyAreSentAsBefore() {
        assertTrue(run(flow("X-Other: 1")).success());
        assertEquals("captured", sent.getFirst().headerValue("Authorization"));
        sent.clear();
        assertTrue(manual(flow("X-Other: 1"), ManualRunOptions.Mode.SCOPED).result().success());
        assertEquals("captured", sent.getFirst().headerValue("Authorization"));
    }

    @Test void manualScopedStopsAndLogsWhileNoSessionStillSendsAsWritten() {
        CorestraLog log = new CorestraLog();
        CorestraLog.install(log);
        ExecutionResult result = manual(flow("X-Corestra-User: Bob"), ManualRunOptions.Mode.SCOPED).result();
        assertFalse(result.success());
        assertTrue(result.failureMessage().contains(REASON), result.failureMessage());
        assertTrue(sent.isEmpty());
        assertTrue(log.snapshot().stream().anyMatch(entry -> entry.level() == CorestraLog.Level.ERROR
                && entry.message().equals("Request not sent: " + REASON)), log.snapshot().toString());

        assertTrue(manual(flow("X-Corestra-User: Bob"), ManualRunOptions.Mode.NONE).result().success(), "No session is the tester's own choice");
        assertEquals("captured", sent.getFirst().headerValue("Authorization"));
    }

    @Test void anAutoTriggerPrerequisiteFailsWithTheErrorThatStopsTheLiveRequest() {
        FlowDefinition flow = flow("X-Corestra-User: Bob");
        try (AutoTriggerHttpHandler trigger = new AutoTriggerHttpHandler(List::of, flowise, extraction, injection)) {
            SessionBindingException stopped = assertThrows(SessionBindingException.class, () -> trigger.runStepRange(
                    flow, flow.steps(), 0, 1, ExecutionContext.start("run", flow.id(), Map.of(), 1)));
            assertTrue(stopped.getMessage().contains(REASON), stopped.getMessage());
            assertFalse(stopped.getMessage().contains("Bound"), "nothing was bound: " + stopped.getMessage());
        }
        assertTrue(sent.isEmpty());
    }

    @Test void aBreakpointRenderSaysWhyInsteadOfShowingTheCapturedUsersRequest() {
        var selector = new SessionSelectionService(manager, SessionSelectionConfig::disabled, (c, o, t) -> Optional.empty());
        var transport = new ManualSessionHttpClient(target, manager, selector, injection);
        var lanes = new ManualLaneRunner(new ManualTestRunner(new FlowEngine(extraction, injection, transport), transport));
        var lane = new ManualLaneRunner.Lane("a", Map.of(), ManualTestRunner.State.empty(),
                new ManualRunOptions(ManualRunOptions.Mode.SCOPED, "", "REPEATER", List.of()));
        FlowDefinition flow = flow("X-Corestra-User: Bob");
        var pause = new ManualLaneRunner.Pause(flow, 0, flow.steps().getFirst(),
                List.of(new ManualLaneRunner.LaneSnapshot(lane, "run", null)));
        var refused = assertThrows(IllegalStateException.class, () -> lanes.render(pause,
                ManualLaneRunner.Decision.of(ManualLaneRunner.Action.CONTINUE), "a", new AtomicBoolean()));
        assertTrue(refused.getMessage().contains(REASON), refused.getMessage());
    }

    private ExecutionResult run(FlowDefinition flow) {
        return flowise.execute(flow, ExecutionContext.start("run", flow.id(), Map.of(), 1));
    }

    private ManualTestRunner.Outcome manual(FlowDefinition flow, ManualRunOptions.Mode mode) {
        var selector = new SessionSelectionService(manager, SessionSelectionConfig::disabled, (c, o, t) -> Optional.empty());
        var transport = new ManualSessionHttpClient(target, manager, selector, injection);
        return new ManualTestRunner(new FlowEngine(extraction, injection, transport), transport).run(flow, 0, 1, false, Map.of(),
                ManualTestRunner.State.empty(), new ManualRunOptions(mode, "", "REPEATER", List.of()), new AtomicBoolean());
    }

    private static SessionProfile bob(boolean enabled) {
        return new SessionProfile("bob", "Bob", enabled, false, SessionScope.custom(List.of(new SessionScopeCriterion(
                SessionCriterionType.HEADER, SessionManager.ACTOR_HEADER, "^Bob$"))), SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(new SessionInjectionRule("auth", true,
                InjectRule.Target.REQUEST_HEADER, "Authorization", "bob", InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY"))), List.of());
    }

    private static FlowDefinition flow(String header) {
        return new FlowDefinition("flow", "Flow", "", true, List.of(step("one", header), step("two", "X-Other: 1")), null, null, null);
    }

    private static FlowStep step(String id, String header) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate("GET", "https", "api.test", 443, "/orders/7",
                List.of("Authorization: captured", header), ""), List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.CONTINUE_FLOW);
    }
}
