package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.manual.ManualLaneRunner;
import dev.nquangit.corestra.manual.ManualRunOptions;
import dev.nquangit.corestra.manual.ManualRunOptions.Mode;
import dev.nquangit.corestra.manual.ManualSessionHttpClient;
import dev.nquangit.corestra.manual.ManualTestRunner;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionCriterionType;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionScopeCriterion;
import dev.nquangit.corestra.session.SessionSelectionConfig;
import dev.nquangit.corestra.session.SessionSelectionService;
import dev.nquangit.corestra.session.SessionState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static dev.nquangit.corestra.integration.ManualTestMessages.factory;
import static dev.nquangit.corestra.integration.ManualTestMessages.response;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CSRF tokens in Manual Testing runs of Alice, Bob and the provider's Anonymous profile. */
@ResourceLock("MontoyaObjectFactory")
class CsrfManualRunTest {
    private final List<HttpRequest> sent = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger prompts = new AtomicInteger();
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository profiles = new SessionProfileRepository();
    private final CorestraLog log = new CorestraLog();
    private volatile Function<HttpRequest, HttpResponse> server = request -> response("ok");
    private MontoyaObjectFactory previous;
    private SessionManager manager;
    private ManualTestRunner runner;

    @BeforeEach
    void setup() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = factory();
        CorestraLog.install(log);
        access.saveAuthProvider(new AuthProvider("shop", "Shop", "", true, "login", "", "", List.of(new AuthInjectionRule(
                "cookie", "Cookie", true, AuthInjectionLocation.COOKIE, "token", "{{auth.token}}", AuthInjectionMode.OVERRIDE)),
                List.of(), List.of(), null, null).withCsrf(new CsrfFields(true, CsrfFields.COMMON)));
        profiles.saveProfile(SessionProfile.general().withEnabled(false));
        for (String user : List.of("alice", "bob")) {
            actor(new AuthProfile(user, user, "user", "shop", Map.of(),
                    new AuthState(Map.of("token", user), Map.of(), Map.of(), 900_000, 100), true));
        }
        actor(AuthProfile.anonymous("anonymous", "Anonymous - Shop", "shop"));

        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
        ExtractionService extraction = new ExtractionService();
        InjectionService injection = new InjectionService();
        AuthManager auth = new AuthManager(access, (flowId, actor, provider, env, purpose, mode) -> AuthFlowRunResult.executed(
                true, "ok", 200, Map.of("token", actor.id()), "HTTP/1.1 200 OK\r\n\r\n", List.of()), new AuthRuleEvaluator(), clock);
        manager = new SessionManager(profiles, List::of, new FlowEngine(extraction, injection, request -> {
            throw new AssertionError("no standalone login");
        }), extraction, clock, access, auth, new AuthInjectionRuleRenderer());
        ManualSessionHttpClient transport = new ManualSessionHttpClient(new HttpClient() {
            @Override public HttpResponse send(HttpRequest request) { return send(request, null); }
            @Override public HttpResponse send(HttpRequest request, HttpSendMode mode) {
                sent.add(request);
                return server.apply(request);
            }
        }, manager, new SessionSelectionService(manager, SessionSelectionConfig::disabled, (context, choices, timeout) -> {
            prompts.incrementAndGet();
            return Optional.of("alice");
        }), injection);
        runner = new ManualTestRunner(new FlowEngine(extraction, injection, transport, id -> Optional.empty(), ms -> { }), transport);
    }

    @AfterEach
    void cleanup() {
        CorestraLog.install(null);
        ObjectFactoryLocator.FACTORY = previous;
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"SCOPED", "FIXED", "ASK"})
    void theAnswerToOneWizardPostCarriesTheTokenOfTheNext(Mode mode) {
        server = request -> response("<form action='/confirm'><input type=hidden name=_token value='for-confirm'></form>");

        var outcome = run(wizard(), mode, mode == Mode.FIXED ? "alice" : "");

        assertTrue(outcome.result().success(), outcome.result().failureMessage());
        assertEquals(List.of("_token=captured&amount=10", "_token=for-confirm&amount=10"), bodies());
        assertEquals(List.of("token=alice", "token=alice"), sent.stream().map(r -> r.headerValue("Cookie")).toList());
        assertEquals(mode == Mode.ASK ? 1 : 0, prompts.get(), "asked once per run");
    }

    @Test
    void parallelActorsEachPostTheirOwnNewestToken() {
        CyclicBarrier bothOnThePage = new CyclicBarrier(2);
        Map<String, String> newest = new ConcurrentHashMap<>();
        AtomicInteger issued = new AtomicInteger();
        server = request -> {
            if (!request.path().equals("/start")) return response("done");
            String token = request.headerValue("Cookie") + "-" + issued.incrementAndGet();
            newest.put(request.headerValue("Cookie"), token);
            await(bothOnThePage);
            return page("/confirm", token);
        };
        for (int round = 0; round < 20; round++) {
            sent.clear();
            lanes(ManualLaneRunner.Order.PARALLEL, wizard());
            List<HttpRequest> confirms = List.copyOf(sent).stream().filter(r -> r.path().equals("/confirm")).toList();
            assertEquals(Set.of("token=alice", "token=bob"), Set.copyOf(confirms.stream().map(r -> r.headerValue("Cookie")).toList()));
            for (HttpRequest confirm : confirms) {
                String own = newest.get(confirm.headerValue("Cookie")).replace("=", "%3D");
                assertEquals("_token=" + own + "&amount=10", confirm.bodyToString());
            }
        }
    }

    @Test
    void anActorWithoutATokenNeverBorrowsTheOneOfTheActorBefore() {
        server = request -> request.headerValue("Cookie").equals("token=alice") ? page("/confirm", "alices") : response("no form here");

        lanes(ManualLaneRunner.Order.ONE_AFTER_ANOTHER, wizard());

        assertEquals(List.of("_token=captured&amount=10", "_token=alices&amount=10", "_token=captured&amount=10",
                "_token=captured&amount=10"), bodies());
    }

    @Test
    void aHeaderTokenThatRollsWithEveryResponseIsFollowedStepByStep() {
        AtomicInteger rolled = new AtomicInteger();
        server = request -> response("HTTP/1.1 200 OK\r\nX-CSRF-Token: roll-" + rolled.incrementAndGet() + "\r\n\r\n{}");
        FlowStep[] steps = new FlowStep[4];
        for (int i = 0; i < steps.length; i++) steps[i] = step("s" + i, "/api/" + i, "{}", "X-CSRF-Token: captured");

        var outcome = run(flow(steps), Mode.FIXED, "alice");

        assertTrue(outcome.result().success(), outcome.result().failureMessage());
        assertEquals(List.of("captured", "roll-1", "roll-2", "roll-3"), sent.stream().map(r -> r.headerValue("X-CSRF-Token")).toList());
    }

    @Test
    void aRunWithoutASessionLeavesTheFieldAloneEvenWhenATokenIsKnown() {
        server = request -> page("/confirm", "alices");
        run(wizard(), Mode.FIXED, "alice");
        sent.clear();

        assertTrue(run(wizard(), Mode.NONE, "").result().success());

        assertEquals(List.of("_token=captured&amount=10", "_token=captured&amount=10"), bodies());
    }

    @Test
    void theAnonymousProfileLeavesTheFieldAlone() {
        server = request -> page("/confirm", "anonymous-token");

        var outcome = run(wizard(), Mode.FIXED, "anonymous");

        assertTrue(outcome.result().success(), outcome.result().failureMessage());
        assertEquals(List.of("_token=captured&amount=10", "_token=captured&amount=10"), bodies());
        assertNull(sent.getLast().headerValue("Cookie"), "really sent as Anonymous");
    }

    @Test
    void theAnswerSaysWhenAnotherTokenWasSentThanTheStepShows() {
        server = request -> page("/confirm", "fresh");
        String answer = run(wizard(), Mode.FIXED, "alice").result().stepRecords().getLast().receivedResponse();
        assertTrue(answer.contains("X-Corestra-Csrf: replaced _token from /start"), answer);
    }

    @Test
    void withTheProviderSwitchOffTheFieldIsSentAsWrittenAndNothingIsLogged() {
        access.saveAuthProvider(access.authProvider("shop").orElseThrow().withCsrf(new CsrfFields(false, CsrfFields.COMMON)));
        server = request -> page("/confirm", "fresh");

        assertTrue(run(wizard(), Mode.FIXED, "alice").result().success());

        assertEquals(List.of("_token=captured&amount=10", "_token=captured&amount=10"), bodies());
        assertTrue(csrfEntries().isEmpty(), csrfEntries().toString());
    }

    @Test
    void anUnknownTokenIsSentAsWrittenWithAWarningThatSaysWhatToDo() {
        assertTrue(run(flow(step("confirm", "/confirm", "_token=captured&amount=10")), Mode.FIXED, "alice").result().success());

        assertEquals(List.of("_token=captured&amount=10"), bodies());
        assertEquals(1, csrfEntries().size(), csrfEntries().toString());
        CorestraLog.Entry warning = csrfEntries().getFirst();
        assertEquals(CorestraLog.Level.WARN, warning.level());
        assertEquals("alice", warning.source());
        assertEquals("CSRF field sent as written: _token: no token seen yet on api.test; "
                + "open the page that has it with this session first", warning.message());
    }

    @Test
    void aRequestEditedByHandAtABreakpointKeepsTheTokenTheUserTyped() {
        server = request -> page("/confirm", "fresh");
        String typed = "POST /confirm HTTP/1.1\r\nHost: api.test\r\nContent-Type: application/x-www-form-urlencoded\r\n"
                + "X-CSRF-Token: typed\r\nCookie: token=typed\r\n\r\n_token=typed&amount=99";

        var outcomes = new ManualLaneRunner(runner).runWithBreakpoints(wizard(), 0, 1, false, Set.of("confirm"), List.of(lane("alice")),
                ManualLaneRunner.Order.ONE_AFTER_ANOTHER, new AtomicBoolean(), event -> { }, pause -> new ManualLaneRunner.Decision(
                        ManualLaneRunner.Action.CONTINUE, Map.of(), Map.of(), Map.of("alice", typed)));

        assertNull(outcomes.getFirst().failure());
        assertTrue(outcomes.getFirst().outcome().result().success(), outcomes.getFirst().outcome().result().failureMessage());
        assertEquals(2, sent.size());
        assertEquals(typed, sent.getLast().toString());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"SCOPED", "FIXED"})
    void theAnswerToARequestEditedAtABreakpointBringsTheNextToken(Mode mode) {
        server = request -> page("/confirm", "after-edit");
        for (String cookie : List.of("alice", "someone-else")) {
            var edited = new ManualLaneRunner.Decision(ManualLaneRunner.Action.CONTINUE, Map.of(), Map.of(), Map.of("alice",
                    "POST /start HTTP/1.1\r\nHost: api.test\r\nX-User: alice\r\nCookie: token=" + cookie + "\r\n\r\namount=-1"));
            var lane = new ManualLaneRunner.Lane("alice", Map.of(), ManualTestRunner.State.empty(), options(mode, mode == Mode.FIXED ? "alice" : ""));
            manager.run("alice", SessionAction.CLEAR);
            manager.run("alice", SessionAction.LOGIN); // starts without tokens

            new ManualLaneRunner(runner).runWithBreakpoints(wizard(), 0, 1, false, Set.of("start"), List.of(lane),
                    ManualLaneRunner.Order.ONE_AFTER_ANOTHER, new AtomicBoolean(), event -> { }, pause -> edited);

            assertEquals("_token=" + (cookie.equals("alice") ? "after-edit" : "captured") + "&amount=10", sent.getLast().bodyToString(), cookie);
        }
    }

    @Test
    void lookingAtARequestAtABreakpointDoesNotChangeTheTokenThatIsSent() {
        server = request -> page("/confirm", "token-of" + request.path());
        FlowDefinition flow = flow(step("a", "/a", "x=1"), step("b", "/b", "x=1"), step("confirm", "/confirm", "_token=token-of/a"));
        ManualLaneRunner lanes = new ManualLaneRunner(runner);

        lanes.runWithBreakpoints(flow, 0, 2, false, Set.of("confirm"), List.of(lane("alice")), ManualLaneRunner.Order.ONE_AFTER_ANOTHER,
                new AtomicBoolean(), event -> { }, pause -> {
                    var goOn = ManualLaneRunner.Decision.of(ManualLaneRunner.Action.CONTINUE);
                    assertTrue(lanes.render(pause, goOn, "alice", new AtomicBoolean()).endsWith("_token=token-of/a"));
                    return goOn;
                });

        assertEquals("_token=token-of/a", sent.getLast().bodyToString(), "an unsent token of an earlier page stays");
        assertTrue(csrfEntries().isEmpty(), "nothing was replaced, and a preview logs nothing: " + csrfEntries());
    }

    @Test
    void aLoginBetweenTwoRunsOfAPinnedActorAsksForAResetAndForgetsTheOldToken() {
        server = request -> page("/confirm", "old-login");
        ManualRunOptions alice = options(Mode.FIXED, "alice");
        var first = runner.run(wizard(), 0, 0, true, Map.of(), ManualTestRunner.State.empty(), alice, new AtomicBoolean());
        assertTrue(first.result().success(), first.result().failureMessage());
        assertTrue(manager.run("alice", SessionAction.LOGIN).succeeded());

        var refused = runner.run(wizard(), 1, 1, true, Map.of(), first.state(), alice, new AtomicBoolean());

        assertFalse(refused.result().success());
        assertEquals(1, sent.size(), "the second step is not sent");
        assertTrue(refused.result().failureMessage().contains("Reset this actor"), refused.result().failureMessage());
        assertEquals(1, csrfEntries().size(), "only the first step was \"sent as written\": " + csrfEntries());

        var afterReset = runner.run(wizard(), 1, 1, true, Map.of(), ManualTestRunner.State.empty(), alice, new AtomicBoolean());
        assertTrue(afterReset.result().success(), afterReset.result().failureMessage());
        assertEquals("_token=captured&amount=10", sent.getLast().bodyToString(), "the token of the old login is gone");
    }

    private void actor(AuthProfile profile) {
        access.saveAuthProfile(profile);
        profiles.saveProfile(new SessionProfile(profile.id(), profile.name(), true, false, SessionScope.custom(List.of(
                new SessionScopeCriterion(SessionCriterionType.HEADER, "X-User", "^" + profile.id() + "$"))), profile.id(),
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
    }

    private static HttpResponse page(String action, String token) {
        return response("<form action='" + action + "'><input type=hidden name=_token value='" + token + "'></form>");
    }

    /** Two form posts, both captured with an old token; the second is where the answer to the first posts to. */
    private static FlowDefinition wizard() {
        return flow(step("start", "/start", "_token=captured&amount=10"), step("confirm", "/confirm", "_token=captured&amount=10"));
    }

    private static FlowStep step(String id, String path, String body, String... headers) {
        List<String> lines = new ArrayList<>(List.of("Host: api.test", "X-User: alice", "Cookie: token=captured",
                "Content-Type: application/x-www-form-urlencoded"));
        lines.addAll(List.of(headers));
        return new FlowStep(id, id, true, "", new StoredRequestTemplate("POST", "https", "api.test", 443, path, lines, body),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static FlowDefinition flow(FlowStep... steps) {
        return new FlowDefinition("flow", "Flow", "", true, List.of(steps), null, null, null);
    }

    private static ManualRunOptions options(Mode mode, String profileId) {
        return new ManualRunOptions(mode, profileId, "REPEATER", List.of());
    }

    private ManualTestRunner.Outcome run(FlowDefinition flow, Mode mode, String profileId) {
        return runner.run(flow, 0, flow.steps().size() - 1, false, Map.of(), ManualTestRunner.State.empty(),
                options(mode, profileId), new AtomicBoolean());
    }

    private static ManualLaneRunner.Lane lane(String user) {
        return new ManualLaneRunner.Lane(user, Map.of(), ManualTestRunner.State.empty(), options(Mode.FIXED, user));
    }

    private void lanes(ManualLaneRunner.Order order, FlowDefinition flow) {
        for (var outcome : new ManualLaneRunner(runner).run(flow, 0, flow.steps().size() - 1, false,
                List.of(lane("alice"), lane("bob")), order, new AtomicBoolean(), event -> { })) {
            assertNull(outcome.failure());
            assertTrue(outcome.outcome().result().success(), outcome.outcome().result().failureMessage());
        }
    }

    private List<String> bodies() {
        return sent.stream().map(HttpRequest::bodyToString).toList();
    }

    private List<CorestraLog.Entry> csrfEntries() {
        return log.snapshot().stream().filter(entry -> entry.message().contains("CSRF")).toList();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(5, TimeUnit.SECONDS);
        } catch (Exception failed) {
            throw new AssertionError("the actors did not overlap", failed);
        }
    }
}
