package dev.nquangit.corestra.integration;

import burp.api.montoya.core.ToolSource;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.handler.HttpRequestToBeSent;
import burp.api.montoya.http.handler.HttpResponseReceived;
import burp.api.montoya.http.handler.RequestToBeSentAction;
import burp.api.montoya.http.handler.ResponseReceivedAction;
import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionExtractionRule;
import dev.nquangit.corestra.session.SessionInjectionRule;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionState;
import dev.nquangit.corestra.session.SessionToolSources;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
class CorestraSessionHttpHandlerTest {
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(61_000), ZoneOffset.UTC);
    private MontoyaObjectFactory previousFactory;
    private SessionProfileRepository repository;
    private SessionManager manager;
    private CorestraSessionHttpHandler handler;

    @BeforeEach
    void setUp() {
        previousFactory = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = proxy(MontoyaObjectFactory.class, (p, m, a) -> switch (m.getName()) {
            case "httpHeader" -> header((String) a[0], (String) a[1]);
            case "requestResult" -> proxy(RequestToBeSentAction.class, (q, n, b) -> switch(n.getName()) {
                case "request" -> a.length == 4 ? a[1] : a[0];
                case "action" -> a.length == 4 ? a[0] : burp.api.montoya.http.handler.RequestAction.CONTINUE;
                default -> null;
            });
            case "actionResult" -> proxy(burp.api.montoya.http.sessions.ActionResult.class,
                    (q, n, b) -> n.getName().equals("request") ? a[0] : null);
            case "responseResult" -> proxy(ResponseReceivedAction.class,
                    (q, n, b) -> n.getName().equals("response") ? a[0] : null);
            default -> throw new UnsupportedOperationException(m.getName());
        });
        repository = new SessionProfileRepository();
        repository.saveProfile(profile("", List.of()));
        manager = manager(List.of(), r -> loginResponse("unused"));
        handler = new CorestraSessionHttpHandler(manager, new InjectionService());
    }

    @AfterEach
    void restoreFactory() {
        ObjectFactoryLocator.FACTORY = previousFactory;
    }

    @Test
    void proxyLoginResponseRemainsExcludedAfterAutoTriggerRemovesMarker() {
        HttpRequestToBeSent login = request(101, "/login", List.of(
                header(ProxyPipelineHttpClient.MARKER_HEADER, "internal-login")));
        handler.handleHttpRequestToBeSent(login);
        try (AutoTriggerHttpHandler autoTrigger = new AutoTriggerHttpHandler(
                List::of, TestFlowEngineFactory.withHttpClient(r -> loginResponse("unused")),
                new ExtractionService(), new InjectionService())) {
            HttpRequest wireRequest = autoTrigger.handleHttpRequestToBeSent(login).request();
            assertFalse(wireRequest.hasHeader(ProxyPipelineHttpClient.MARKER_HEADER));
            handler.handleHttpResponseReceived(response(101, wireRequest, "intermediate-login-token"));
        }
        assertEquals("old", stateToken());
    }

    @Test
    void copiedInitiatingRequestCannotBypassGenerationCheck() {
        HttpRequestToBeSent original = request(102, "/api", List.of());
        handler.handleHttpRequestToBeSent(original);
        manager.clearState(SessionProfile.GENERAL_ID);
        repository.updateState(SessionProfile.GENERAL_ID, ignored -> state("fresh"));

        // Montoya exposes the sent request as a separate immutable object on response callbacks.
        handler.handleHttpResponseReceived(response(102, request(102, "/api", List.of()), "stale"));

        assertEquals("fresh", stateToken());
    }

    @Test
    void debugHeadersNameTheSessionUsedOnlyWhenEnabled() {
        HttpResponse plain = handler.handleHttpResponseReceived(
                editable(130, request(130, "/api", List.of()))).response();
        handler.handleHttpRequestToBeSent(request(130, "/api", List.of()));
        assertFalse(handler.handleHttpResponseReceived(editable(130, request(130, "/api", List.of()))).response()
                .hasHeader(ResponseDebugHeaders.SESSION), "off by default");
        assertFalse(plain.hasHeader(ResponseDebugHeaders.SESSION));

        ResponseDebugHeaders.setEnabled(true);
        try {
            handler.handleHttpRequestToBeSent(request(131, "/api", List.of()));
            HttpResponse shown = handler.handleHttpResponseReceived(editable(131, request(131, "/api", List.of()))).response();

            assertEquals("General", shown.headerValue(ResponseDebugHeaders.SESSION));
            assertTrue(shown.headerValue(ResponseDebugHeaders.DETAIL).startsWith("tool=PROXY; selected-by=scope; generation="),
                    shown.headerValue(ResponseDebugHeaders.DETAIL));
            assertFalse(shown.hasHeader(ResponseDebugHeaders.BOUND));
        } finally {
            ResponseDebugHeaders.setEnabled(false);
        }
    }

    /** A received response that supports the header edits the debug headers make. */
    private static HttpResponseReceived editable(int id, HttpRequest request) {
        return editable(id, request, List.of());
    }

    private static HttpResponseReceived editable(int id, HttpRequest request, List<HttpHeader> headers) {
        return proxy(HttpResponseReceived.class, (p, m, a) -> switch (m.getName()) {
            case "messageId" -> id;
            case "initiatingRequest" -> request;
            case "toolSource" -> proxy(ToolSource.class, (q, n, b) -> n.getName().equals("toolType") ? ToolType.PROXY : null);
            case "statusCode" -> (short) 200;
            case "httpVersion" -> "HTTP/1.1";
            case "headers" -> headers;
            case "bodyToString" -> "";
            case "hasHeader" -> headers.stream().anyMatch(h -> h.name().equalsIgnoreCase((String) a[0]));
            case "headerValue" -> headers.stream().filter(h -> h.name().equalsIgnoreCase((String) a[0]))
                    .map(HttpHeader::value).findFirst().orElse(null);
            case "withAddedHeader" -> {
                List<HttpHeader> updated = new ArrayList<>(headers);
                updated.add(header((String) a[0], (String) a[1]));
                yield editable(id, request, updated);
            }
            case "withRemovedHeader" -> editable(id, request,
                    headers.stream().filter(h -> !h.name().equalsIgnoreCase((String) a[0])).toList());
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    @Test
    void extensionTrafficIsLeftAloneUnlessTheScopeOptsIn() {
        SessionInjectionRule bearer = new SessionInjectionRule("auth", true, InjectRule.Target.REQUEST_HEADER,
                "Authorization", "Bearer {{session.accessToken}}", InjectRule.WriteStrategy.OVERWRITE, List.of());
        repository.saveProfile(profile("", List.of(bearer)));
        handler = liveHandler();

        assertNull(handler.handleHttpRequestToBeSent(request(140, "/api", List.of(), ToolType.EXTENSIONS))
                .request().headerValue("Authorization"), "Extensions are off by default");

        SessionProfile general = repository.profile(SessionProfile.GENERAL_ID).orElseThrow();
        repository.saveProfile(general.withConfig(general.name(),
                general.scope().withTools(new SessionToolSources(true, List.of(), true)), general.authConfig(),
                general.scheduler(), general.injectionRules(), general.extractionRules()));

        assertEquals("Bearer old", handler.handleHttpRequestToBeSent(
                request(141, "/api", List.of(), ToolType.EXTENSIONS)).request().headerValue("Authorization"));
    }

    @Test
    void scopeToolSourcesDecideWhichBurpToolsAProfileApplies() {
        SessionInjectionRule bearer = new SessionInjectionRule("auth", true, InjectRule.Target.REQUEST_HEADER,
                "Authorization", "Bearer {{session.accessToken}}", InjectRule.WriteStrategy.OVERWRITE, List.of());
        SessionProfile general = profile("", List.of(bearer));
        repository.saveProfile(general.withConfig(general.name(),
                general.scope().withTools(new SessionToolSources(false, List.of("REPEATER"), false)), general.authConfig(),
                general.scheduler(), general.injectionRules(), general.extractionRules()));
        handler = liveHandler();

        assertNull(handler.handleHttpRequestToBeSent(request(142, "/api", List.of(), ToolType.PROXY))
                .request().headerValue("Authorization"));
        assertEquals("Bearer old", handler.handleHttpRequestToBeSent(
                request(143, "/api", List.of(), ToolType.REPEATER)).request().headerValue("Authorization"));
    }

    /** The production wiring: a traffic origin, so foreign extension traffic can be told apart from Corestra's own. */
    private CorestraSessionHttpHandler liveHandler() {
        var selector = new dev.nquangit.corestra.session.SessionSelectionService(manager,
                dev.nquangit.corestra.session.SessionSelectionConfig::disabled, (context, choices, timeout) -> java.util.Optional.empty());
        return new CorestraSessionHttpHandler(manager, new InjectionService(), selector, message -> { },
                traffic -> false, new CorestraTrafficOrigin());
    }

    @Test
    void currentResponseWithCopiedRequestStillUpdatesState() {
        handler.handleHttpRequestToBeSent(request(103, "/api", List.of()));
        handler.handleHttpResponseReceived(response(103, request(103, "/api", List.of()), "rotated"));
        assertEquals("rotated", stateToken());
    }

    @Test
    void pausedLiveHandlingInjectsAndExtractsNothing() {
        SessionInjectionRule bearer = new SessionInjectionRule("auth", true, InjectRule.Target.REQUEST_HEADER,
                "Authorization", "Bearer {{session.accessToken}}", InjectRule.WriteStrategy.OVERWRITE, List.of());
        repository.saveProfile(profile("", List.of(bearer)));
        java.util.concurrent.atomic.AtomicBoolean paused = new java.util.concurrent.atomic.AtomicBoolean(true);
        handler.setLivePaused(paused::get);

        assertNull(handler.handleHttpRequestToBeSent(request(150, "/api", List.of())).request().headerValue("Authorization"));
        handler.handleHttpResponseReceived(response(150, request(150, "/api", List.of()), "rotated"));
        assertEquals("old", stateToken(), "no live extraction while paused");

        // In flight when paused: the response is not processed either.
        paused.set(false);
        handler.handleHttpRequestToBeSent(request(151, "/api", List.of()));
        paused.set(true);
        handler.handleHttpResponseReceived(response(151, request(151, "/api", List.of()), "rotated"));
        assertEquals("old", stateToken());

        paused.set(false);
        assertEquals("Bearer old", handler.handleHttpRequestToBeSent(request(152, "/api", List.of())).request()
                .headerValue("Authorization"));
    }

    @Test
    void responseWithoutRequestContextCannotChangeSessionState() {
        handler.handleHttpResponseReceived(response(104, request(104, "/api", List.of()), "unknown"));
        assertEquals("old", stateToken());
    }

    @Test
    void pendingContextsAreBoundedAndEvictionCannotBypassGenerationChecks() {
        handler = new CorestraSessionHttpHandler(manager, new InjectionService(), CLOCK, 2, 1_000);
        for (int id = 110; id <= 112; id++) {
            handler.handleHttpRequestToBeSent(request(id, "/api", List.of()));
        }
        handler.handleHttpResponseReceived(response(110, request(110, "/api", List.of()), "evicted"));
        assertEquals("old", stateToken());
        handler.handleHttpResponseReceived(response(111, request(111, "/api", List.of()), "current"));
        assertEquals("current", stateToken());
    }

    @Test
    void expiredContextCannotUpdateSessionState() {
        AtomicInteger elapsed = new AtomicInteger();
        Clock advancingClock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(millis()); }
            @Override public long millis() { return CLOCK.millis() + elapsed.get(); }
        };
        handler = new CorestraSessionHttpHandler(manager, new InjectionService(), advancingClock, 2, 1_000);
        handler.handleHttpRequestToBeSent(request(113, "/api", List.of()));
        elapsed.set(1_000);
        handler.handleHttpResponseReceived(response(113, request(113, "/api", List.of()), "expired"));
        assertEquals("old", stateToken());
    }

    @Test
    void closingHandlerDiscardsPendingAndNewRequests() {
        handler.handleHttpRequestToBeSent(request(114, "/api", List.of()));
        handler.close();
        handler.handleHttpResponseReceived(response(114, request(114, "/api", List.of()), "pending"));
        handler.handleHttpRequestToBeSent(request(115, "/api", List.of()));
        handler.handleHttpResponseReceived(response(115, request(115, "/api", List.of()), "new"));
        assertEquals("old", stateToken());
    }

    @Test
    void linkedAuthRenewalInjectsBothNewCookiesAndIgnoresLateOldAndInternalResponses() throws Exception {
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository();
        Map<String, String> oldPair = Map.of("JSESSIONID", "old-id", "token", "old-token");
        Map<String, String> newPair = Map.of("JSESSIONID", "new-id", "token", "new-token");
        AuthProvider provider = new AuthProvider("provider", "Login", "", true, "login", "", "",
                List.of(cookieRule("JSESSIONID"), cookieRule("token")), List.of(), List.of(),
                AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, 300L);
        accessRepository.saveAuthProvider(provider);
        accessRepository.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", provider.id(), Map.of(),
                new AuthState(oldPair, Map.of(), Map.of(), 1_000_000, 1_000), true));
        repository.saveProfile(new SessionProfile(SessionProfile.GENERAL_ID, "General", true, true,
                SessionScope.custom(List.of()), "alice", SessionAuthConfig.defaults(),
                new SessionSchedulerConfig(true, 60, false),
                new SessionState(Map.of(), 1_000, 1_000_000, 1_000), List.of(), List.of()));
        CountDownLatch loginStarted = new CountDownLatch(1);
        CountDownLatch finishLogin = new CountDownLatch(1);
        AtomicInteger loginRuns = new AtomicInteger();
        AuthManager authManager = new AuthManager(accessRepository, (flowId, actor, p, env, purpose, mode) -> {
            loginRuns.incrementAndGet();
            handler.handleHttpRequestToBeSent(request(301, "/login", List.of(
                    header(ProxyPipelineHttpClient.MARKER_HEADER, "internal-login"))));
            handler.handleHttpResponseReceived(cookieResponse(301, request(301, "/login", List.of()),
                    "intermediate-token"));
            loginStarted.countDown();
            try {
                assertTrue(finishLogin.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return AuthFlowRunResult.executed(true, "ok", 200, newPair, "", List.of());
        }, new AuthRuleEvaluator(), CLOCK);
        manager = new SessionManager(repository, List::of,
                TestFlowEngineFactory.withHttpClient(r -> loginResponse("unused")), new ExtractionService(),
                CLOCK, accessRepository, authManager, new AuthInjectionRuleRenderer());
        handler = new CorestraSessionHttpHandler(manager, new InjectionService());
        handler.handleHttpRequestToBeSent(request(300, "/api", List.of()));
        var executor = Executors.newFixedThreadPool(3);
        try {
            var renewal = executor.submit(() -> manager.refreshScheduledProfile(SessionProfile.GENERAL_ID));
            assertTrue(loginStarted.await(5, TimeUnit.SECONDS));
            assertEquals(oldPair, accessRepository.authProfile("alice").orElseThrow().state().variables());
            var outgoing = executor.submit(() -> handler.handleHttpRequestToBeSent(request(302, "/api", List.of(
                    header("Cookie", "JSESSIONID=old-id; token=old-token; preference=keep")))).request());
            var lateOldResponse = executor.submit(() -> handler.handleHttpResponseReceived(
                    cookieResponse(300, request(300, "/api", List.of()), "stale-token")));
            awaitQueuedProfileRequest(manager);
            assertFalse(outgoing.isDone(), "Both cookies must wait for the completed login");
            finishLogin.countDown();
            renewal.get(5, TimeUnit.SECONDS);
            HttpRequest sent = outgoing.get(5, TimeUnit.SECONDS);
            lateOldResponse.get(5, TimeUnit.SECONDS);
            assertEquals("JSESSIONID=new-id; token=new-token; preference=keep", sent.headerValue("Cookie"));
            assertEquals(newPair, accessRepository.authProfile("alice").orElseThrow().state().variables());
            assertEquals(1, loginRuns.get(), "Waiting traffic must reuse the scheduled login");
            // An unmarked internal response arriving after publication must also remain excluded.
            handler.handleHttpResponseReceived(cookieResponse(301, request(301, "/login", List.of()), "late-login"));
            assertEquals(newPair, accessRepository.authProfile("alice").orElseThrow().state().variables());
        } finally {
            finishLogin.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static AuthInjectionRule cookieRule(String name) {
        return new AuthInjectionRule(name, name, true, AuthInjectionLocation.COOKIE, name,
                "{{auth." + name + "}}", AuthInjectionMode.OVERRIDE);
    }

    @Test
    void scheduledMultiStepProxyLoginBlocksRequestThenInjectsCompleteNewSession() throws Exception {
        CountDownLatch loginStarted = new CountDownLatch(1);
        CountDownLatch finishLogin = new CountDownLatch(1);
        AtomicInteger loginSteps = new AtomicInteger();
        List<SessionInjectionRule> rules = List.of(
                new SessionInjectionRule("token", true, InjectRule.Target.REQUEST_HEADER, "Authorization",
                        "Bearer {{session.accessToken}}", InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY")),
                new SessionInjectionRule("cookie", true, InjectRule.Target.REQUEST_COOKIE, "sid",
                        "{{session.sid}}", InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY")));
        repository.saveProfile(profile("login", rules));
        FlowDefinition loginFlow = new FlowDefinition("login", "Login", "", true,
                List.of(step("begin", List.of()), step("finish", List.of(
                        new ExtractRule("token", "Token", true, ExtractRule.SourceSide.RESPONSE,
                                ExtractRule.ExtractorType.HEADER, "X-Token", "session.accessToken", List.of()),
                        new ExtractRule("sid", "Session cookie", true, ExtractRule.SourceSide.RESPONSE,
                                ExtractRule.ExtractorType.COOKIE, "sid", "session.sid", List.of())))),
                null, null, null);
        manager = manager(List.of(loginFlow), r -> {
            int step = loginSteps.incrementAndGet();
            if (step == 1) {
                // Model the internal login request traversing Burp Proxy and losing its marker.
                HttpRequestToBeSent internal = request(201, "/login", List.of(
                        header(ProxyPipelineHttpClient.MARKER_HEADER, "login")));
                handler.handleHttpRequestToBeSent(internal);
                handler.handleHttpResponseReceived(response(201,
                        request(201, "/login", List.of()), "intermediate"));
                loginStarted.countDown();
                try {
                    assertTrue(finishLogin.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return loginResponse(step == 1 ? "intermediate" : "fresh");
        });
        handler = new CorestraSessionHttpHandler(manager, new InjectionService());
        var executor = Executors.newFixedThreadPool(2);
        try {
            var renewal = executor.submit(() -> manager.refreshScheduledProfile(SessionProfile.GENERAL_ID));
            assertTrue(loginStarted.await(5, TimeUnit.SECONDS));
            assertEquals("old", stateToken(), "Internal login response must not modify the live state mid-flow");
            var outgoing = executor.submit(() -> handler.handleHttpRequestToBeSent(request(202, "/api", List.of(
                    header("Authorization", "Bearer old"), header("Cookie", "sid=old-sid; preference=keep")))).request());
            awaitQueuedProfileRequest(manager);
            assertFalse(outgoing.isDone(), "User request must wait until all login steps finish");
            finishLogin.countDown();
            renewal.get(5, TimeUnit.SECONDS);
            HttpRequest sent = outgoing.get(5, TimeUnit.SECONDS);
            assertEquals("Bearer fresh", sent.headerValue("Authorization"));
            assertEquals("sid=fresh-sid; preference=keep", sent.headerValue("Cookie"));
            assertEquals(2, loginSteps.get(), "Waiting request must not run another login");
            assertEquals("fresh", stateToken());
        } finally {
            finishLogin.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void explicitChoiceOverridesDefaultProfileAndTracksChosenResponse() {
        repository.saveProfile(profile("", List.of(new SessionInjectionRule("auth", true,
                InjectRule.Target.REQUEST_HEADER, "Authorization", "Bearer {{session.accessToken}}",
                InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY")))));
        SessionProfile chosen = new SessionProfile("alice", "Alice", true, false,
                SessionScope.custom(List.of(new dev.nquangit.corestra.session.SessionScopeCriterion(
                        dev.nquangit.corestra.session.SessionCriterionType.HOST, "", "never-matches"))),
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), state("alice"),
                List.of(new SessionInjectionRule("auth", true, InjectRule.Target.REQUEST_HEADER, "Authorization",
                        "Bearer {{session.accessToken}}", InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY"))),
                repository.profile(SessionProfile.GENERAL_ID).orElseThrow().extractionRules());
        repository.saveProfile(chosen);
        java.util.concurrent.atomic.AtomicInteger prompts = new java.util.concurrent.atomic.AtomicInteger();
        configureSelection((context, choices, timeout) -> {
            prompts.incrementAndGet();
            assertTrue(choices.stream().anyMatch(choice -> choice.profileId().equals("alice")));
            return java.util.Optional.of("alice");
        });
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(301, "/api", List.of(
                header("X-User-Selection", "yes"), header("Authorization", "Bearer captured")))).request();
        assertEquals("Bearer alice", sent.headerValue("Authorization"));
        assertFalse(sent.hasHeader("X-User-Selection"));
        assertEquals(1, prompts.get());
        handler.handleHttpResponseReceived(response(301, sent, "alice-rotated"));
        assertEquals("alice-rotated", repository.profile("alice").orElseThrow().state().values().get("accessToken"));
        assertEquals("old", stateToken());
    }

    @Test
    void cancelNoUsableSessionAndExpirationWhileChoosingDropTheRequest() {
        repository.saveProfile(profile("", List.of(new SessionInjectionRule("auth", true,
                InjectRule.Target.REQUEST_HEADER, "Authorization", "Bearer {{session.accessToken}}",
                InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY")))));
        configureSelection((context, choices, timeout) -> java.util.Optional.empty());
        assertNull(handler.handleHttpRequestToBeSent(request(302, "/api", List.of(header("X-User-Selection", "1")))).request());
        configureSelection((context, choices, timeout) -> {
            manager.clearState(SessionProfile.GENERAL_ID);
            return java.util.Optional.of(SessionProfile.GENERAL_ID);
        });
        assertNull(handler.handleHttpRequestToBeSent(request(303, "/api", List.of(header("X-User-Selection", "1")))).request());
        configureSelection((context, choices, timeout) -> { fail("No sessions must not show a choice popup"); return java.util.Optional.empty(); });
        assertNull(handler.handleHttpRequestToBeSent(request(304, "/api", List.of(header("X-User-Selection", "1")))).request());
    }

    @Test
    void unmatchedAndInternalRequestsNeverAskForSession() {
        configureSelection((context, choices, timeout) -> { fail("Request should bypass selection"); return java.util.Optional.empty(); });
        HttpRequestToBeSent ordinary = request(305, "/api", List.of());
        assertSame(ordinary, handler.handleHttpRequestToBeSent(ordinary).request());
        HttpRequestToBeSent internal = request(306, "/api", List.of(header("X-User-Selection", "1"),
                header(ProxyPipelineHttpClient.MARKER_HEADER, "internal")));
        assertSame(internal, handler.handleHttpRequestToBeSent(internal).request());
        dev.nquangit.corestra.session.SessionGuard.enter();
        try {
            HttpRequestToBeSent guarded = request(307, "/api", List.of(header("X-User-Selection", "1")));
            assertSame(guarded, handler.handleHttpRequestToBeSent(guarded).request());
        } finally { dev.nquangit.corestra.session.SessionGuard.exit(); }
    }

    @Test
    void cancelledNativePrerequisiteMarkerDropsParentRequest() {
        var action = handler.handleHttpRequestToBeSent(request(308, "/api", List.of(
                header(CorestraSessionHandlingAction.INTERACTION_ABORT_HEADER, "true"))));
        assertEquals(burp.api.montoya.http.handler.RequestAction.DROP, action.action());
        assertNull(action.request());
    }

    @Test
    void nativeActionCancellationMarksParentForActualDrop() {
        var flow = new FlowDefinition("native", "Native", "", true, List.of(), null, null,
                new dev.nquangit.corestra.flow.FlowTriggerConfig(List.of(), List.of(), null, true, List.of()));
        var nativeAction = new CorestraSessionHandlingAction(() -> List.of(flow), selected -> {
            throw new dev.nquangit.corestra.interaction.InteractionAbortedException("Cancelled");
        }, new SessionHandlingFlowMapper());
        var original = request(309, "/api", List.of());
        var result = nativeAction.performAction(proxy(burp.api.montoya.http.sessions.SessionHandlingActionData.class,
                (p, m, a) -> m.getName().equals("request") ? original : null));
        assertTrue(result.request().hasHeader(CorestraSessionHandlingAction.INTERACTION_ABORT_HEADER));
        assertEquals(burp.api.montoya.http.handler.RequestAction.DROP,
                handler.handleHttpRequestToBeSent((HttpRequestToBeSent) result.request()).action());
    }

    @Test
    void failedSelectedSessionMutationDropsRatherThanSendingOriginalBody() {
        repository.saveProfile(profile("", List.of(new SessionInjectionRule("json", true,
                InjectRule.Target.REQUEST_JSON_PATH, "token", "{{session.accessToken}}",
                InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY")))));
        configureSelection((context, choices, timeout) -> java.util.Optional.of(SessionProfile.GENERAL_ID));
        var action = handler.handleHttpRequestToBeSent(request(310, "/api", List.of(header("X-User-Selection", "1"))));
        assertEquals(burp.api.montoya.http.handler.RequestAction.DROP, action.action());
        assertNull(action.request());
    }

    @Test
    void requestTemplatesResolveFromTheSelectedSessionAtSendTime() {
        String secret = "otpauth://totp/Corestra:alice?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        repository.updateState(SessionProfile.GENERAL_ID, state -> new SessionState(
                Map.of("accessToken", "old", "otp", secret), 1_000, 1_000_000, 1_000));
        List<String> diagnostics = new ArrayList<>();
        handler = new CorestraSessionHttpHandler(manager, new InjectionService(),
                new dev.nquangit.corestra.session.SessionSelectionService(manager,
                        dev.nquangit.corestra.session.SessionSelectionConfig::disabled, (c, choices, t) -> java.util.Optional.empty()),
                diagnostics::add);

        HttpRequest sent = handler.handleHttpRequestToBeSent(request(320, "/api/{{session.accessToken}}", List.of(
                header("X-Missing", "{{session.nope}}"), header("X-Other", "{{foo}}")))).request();

        assertEquals("/api/old", sent.path());
        assertEquals("{{session.nope}}", sent.headerValue("X-Missing"));
        assertEquals("{{foo}}", sent.headerValue("X-Other"));
        assertEquals(1, diagnostics.size());
        assertTrue(diagnostics.getFirst().contains("{{session.nope}}"));

        // TOTP codes use the handler's clock at send time.
        handler = new CorestraSessionHttpHandler(manager, new InjectionService(), CLOCK, 10, 60_000);
        HttpRequest withCode = handler.handleHttpRequestToBeSent(request(322, "/mfa", List.of(
                header("X-Otp", "{{ totp:session.otp }}")))).request();
        assertEquals(dev.nquangit.corestra.http.transform.Totp.code(secret, CLOCK.millis()), withCode.headerValue("X-Otp"));
    }

    @Test
    void requestWithoutTemplatesOrRulesIsSentUnchanged() {
        HttpRequestToBeSent original = request(321, "/api", List.of(header("X-A", "1")));
        assertSame(original, handler.handleHttpRequestToBeSent(original).request());
    }

    @Test
    void requestTemplatesShareOneRuntimeValueAcrossRequestLineAndHeaders() {
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(323, "/api/{{runtime.uuid}}", List.of(
                header("X-Request", "{{runtime.uuid}}")))).request();

        String generated = sent.path().substring("/api/".length());
        assertEquals(generated, sent.headerValue("X-Request"));
    }

    @Test
    void profileVariablesAreFilledWithOrWithoutASessionButNotWhilePaused() {
        dev.nquangit.corestra.http.transform.ProfileValues.install(() -> List.of(
                new dev.nquangit.corestra.http.transform.ProfileValues.Profile("Bob", java.util.Set.of("auth"), true, 0,
                        Map.of("auth.token", "bob-token"))));
        try {
            handler.setProfileVariables(new ProfileVariableFill(dev.nquangit.corestra.persistence.ProfileVariableConfig::defaults));
            List<HttpHeader> headers = List.of(header("X-Bob", "{{profile.bob.auth.token}}"), header("X-Own", "{{session.accessToken}}"));

            HttpRequest both = handler.handleHttpRequestToBeSent(request(330, "/api", headers, ToolType.REPEATER)).request();
            assertEquals("bob-token", both.headerValue("X-Bob"));
            assertEquals("old", both.headerValue("X-Own"), "the request's own session still applies");

            repository.saveProfile(repository.profile(SessionProfile.GENERAL_ID).orElseThrow().withEnabled(false));
            HttpRequest none = handler.handleHttpRequestToBeSent(request(331, "/api", headers, ToolType.REPEATER)).request();
            assertEquals("bob-token", none.headerValue("X-Bob"), "no session is needed");

            handler.setLivePaused(() -> true);
            HttpRequest paused = handler.handleHttpRequestToBeSent(request(332, "/api", headers, ToolType.REPEATER)).request();
            assertEquals("{{profile.bob.auth.token}}", paused.headerValue("X-Bob"));
        } finally {
            dev.nquangit.corestra.http.transform.ProfileValues.reset();
        }
    }

    @Test
    void theSessionsOwnVariablesFollowTheProxySwitch() {
        var config = new java.util.concurrent.atomic.AtomicReference<>(dev.nquangit.corestra.persistence.ProfileVariableConfig.defaults());
        ProfileVariableFill fill = new ProfileVariableFill(config::get);
        SessionDecisions decisions = new SessionDecisions();
        handler.setDecisions(decisions);
        handler.setProfileVariables(fill);
        List<HttpHeader> headers = List.of(header("X-Own", "{{session.accessToken}}"));

        HttpRequest off = handler.handleHttpRequestToBeSent(request(340, "/api", headers)).request();
        assertEquals("{{session.accessToken}}", off.headerValue("X-Own"));
        assertEquals("{{session.accessToken}}", fill.lastUnfilled().placeholder(), "the Sessions view says so");
        assertTrue(decisions.snapshot().getFirst().skipped().getFirst().startsWith("{{session.accessToken}} sent as written: variables in Proxy are off"));

        for (ToolType tool : List.of(ToolType.REPEATER, ToolType.INTRUDER, ToolType.SCANNER)) {
            assertEquals("old", handler.handleHttpRequestToBeSent(request(341, "/api", headers, tool)).request().headerValue("X-Own"));
        }

        config.set(config.get().withProxy(true)); // the test host is in Burp's target scope
        assertEquals("old", handler.handleHttpRequestToBeSent(request(342, "/api", headers)).request().headerValue("X-Own"));

        config.set(new dev.nquangit.corestra.persistence.ProfileVariableConfig(true, true, true,
                dev.nquangit.corestra.persistence.ProfileVariableConfig.Scope.HOSTS, List.of("other.test")));
        assertEquals("{{session.accessToken}}",
                handler.handleHttpRequestToBeSent(request(343, "/api", headers)).request().headerValue("X-Own"));

        config.set(new dev.nquangit.corestra.persistence.ProfileVariableConfig(true, true, true, null, List.of(),
                java.util.Set.of(dev.nquangit.corestra.persistence.ProfileVariableConfig.Variable.SESSION)));
        HttpRequest some = handler.handleHttpRequestToBeSent(request(344, "/api",
                List.of(header("X-Own", "{{session.accessToken}}"), header("X-Id", "{{runtime.uuid}}")))).request();
        assertEquals("old", some.headerValue("X-Own"));
        assertEquals("{{runtime.uuid}}", some.headerValue("X-Id"), "only the picked kinds");

        // What a browser sends for a placeholder typed into the address bar; Repeater keeps it.
        String typed = "/api?a=%7B%7Bsession.accessToken%7D%7D&b=%7B%7Bruntime.uuid%7D%7D";
        assertEquals("/api?a=old&b=%7B%7Bruntime.uuid%7D%7D", handler.handleHttpRequestToBeSent(request(345, typed, List.of())).request().path());
        assertEquals(typed, handler.handleHttpRequestToBeSent(request(346, typed, List.of(), ToolType.REPEATER)).request().path());

        String piped = "/api?a=%7B%7Bsession.accessToken|upper%7D%7D"; // browsers encode the braces, not ':' or '|' in a path
        assertEquals("/api?a=OLD", handler.handleHttpRequestToBeSent(request(349, piped, List.of())).request().path());

        // An opening nothing closes, long enough to overflow the stack of a recursive pattern.
        String open = "/api?a=%7B%7B" + "a".repeat(200_000);
        assertEquals(open, handler.handleHttpRequestToBeSent(request(348, open, List.of())).request().path());

        // {{profile.…}} left as written is listed next to the session's own.
        handler.handleHttpRequestToBeSent(request(347, "/api", List.of(header("X-P", "{{profile.nobody.auth.token}}"), header("X-Id", "{{runtime.uuid}}"))));
        assertEquals(List.of("{{profile.nobody.auth.token}} sent as written: Profile variables are off in Proxy",
                "{{runtime.uuid}} sent as written: Runtime variables are off in Proxy"), decisions.snapshot().getFirst().skipped().stream()
                .filter(note -> note.contains("sent as written")).toList());
    }

    @Test
    void aMissingProfileValueIsAnsweredInsteadOfSent() {
        var sentTexts = new ArrayList<String>();
        MontoyaObjectFactory before = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = proxy(MontoyaObjectFactory.class, (p, m, a) -> switch (m.getName()) {
            case "httpResponse" -> { sentTexts.add(String.valueOf(a[0])); yield loginResponse("unused"); }
            case "spoofResponse", "requestResult" -> proxy(RequestToBeSentAction.class, (q, n, b) ->
                    n.getName().equals("action") ? burp.api.montoya.http.handler.RequestAction.SPOOF_RESPONSE : null);
            default -> m.invoke(before, a);
        });
        handler.setProfileVariables(new ProfileVariableFill(dev.nquangit.corestra.persistence.ProfileVariableConfig::defaults));

        var action = handler.handleHttpRequestToBeSent(request(333, "/api", List.of(
                header("X-Bob", "{{profile.nobody.auth.token}}")), ToolType.REPEATER));

        assertEquals(burp.api.montoya.http.handler.RequestAction.SPOOF_RESPONSE, action.action());
        assertTrue(sentTexts.getFirst().startsWith("HTTP/1.1 503"), sentTexts.toString());
        assertTrue(sentTexts.getFirst().contains("no profile named 'nobody'"), sentTexts.toString());
    }

    private void configureSelection(dev.nquangit.corestra.session.SessionChoicePrompt prompt) {
        var config = new dev.nquangit.corestra.session.SessionSelectionConfig(true,
                dev.nquangit.corestra.session.SessionSelectionConfig.disabled().scope(), List.of("PROXY"), 30, "X-User-Selection");
        var selector = new dev.nquangit.corestra.session.SessionSelectionService(manager, () -> config, prompt);
        handler = new CorestraSessionHttpHandler(manager, new InjectionService(), selector, message -> { });
    }

    private String stateToken() {
        return repository.profile(SessionProfile.GENERAL_ID).orElseThrow().state().values().get("accessToken");
    }

    private SessionManager manager(List<FlowDefinition> flows, HttpClient client) {
        return new SessionManager(repository, () -> flows, TestFlowEngineFactory.withHttpClient(client),
                new ExtractionService(), CLOCK);
    }

    private static SessionState state(String token) {
        return new SessionState(Map.of("accessToken", token, "sid", token + "-sid"), 1_000, 1_000_000, 1_000);
    }

    private static SessionProfile profile(String flowId, List<SessionInjectionRule> injectionRules) {
        return SessionProfile.general().withConfig("General", SessionScope.custom(List.of()),
                new SessionAuthConfig(flowId, 180, List.of()), new SessionSchedulerConfig(true, 60, false),
                injectionRules, List.of(new SessionExtractionRule("extract", true, ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER, "X-Token", "accessToken", List.of("PROXY"))))
                .withState(state("old"));
    }

    private static FlowStep step(String id, List<ExtractRule> extracts) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate("POST", "https", "example.com",
                443, "/login", List.of(), ""), extracts, List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static void awaitQueuedProfileRequest(SessionManager manager) throws Exception {
        var field = SessionManager.class.getDeclaredField("locks");
        field.setAccessible(true);
        var locks = (Map<?, ?>) field.get(manager);
        ReentrantLock lock = (ReentrantLock) locks.get(SessionProfile.GENERAL_ID);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!lock.hasQueuedThreads() && System.nanoTime() < deadline) Thread.onSpinWait();
        assertTrue(lock.hasQueuedThreads(), "Request should be queued on the authentication lock");
    }

    private static HttpRequestToBeSent request(int id, String path, List<HttpHeader> headers) {
        return request(id, path, headers, ToolType.PROXY);
    }

    private static HttpRequestToBeSent request(int id, String path, List<HttpHeader> headers, ToolType toolType) {
        HttpService service = proxy(HttpService.class, (p, m, a) -> switch (m.getName()) {
            case "host" -> "example.com";
            case "port" -> 443;
            case "secure" -> true;
            default -> null;
        });
        ToolSource tool = proxy(ToolSource.class, (p, m, a) -> m.getName().equals("toolType") ? toolType : null);
        return proxy(HttpRequestToBeSent.class, (p, m, a) -> switch (m.getName()) {
            case "messageId" -> id;
            case "toolSource" -> tool;
            case "isInScope" -> true;
            case "method" -> "GET";
            case "path" -> path;
            case "httpVersion" -> "HTTP/1.1";
            case "httpService" -> service;
            case "bodyToString" -> "";
            case "headers" -> headers;
            case "headerValue" -> headers.stream().filter(h -> h.name().equalsIgnoreCase((String) a[0]))
                    .map(HttpHeader::value).findFirst().orElse(null);
            case "hasHeader" -> headers.stream().anyMatch(h -> h.name().equalsIgnoreCase((String) a[0]));
            case "withHeader" -> {
                List<HttpHeader> updated = new ArrayList<>(headers.stream()
                        .filter(h -> !h.name().equalsIgnoreCase((String) a[0])).toList());
                updated.add(header((String) a[0], (String) a[1]));
                yield request(id, path, updated, toolType);
            }
            case "withMethod" -> request(id, path, headers, toolType);
            case "withPath" -> request(id, (String) a[0], headers, toolType);
            case "withRemovedHeaders" -> request(id, path, headers.stream().filter(h -> ((List<?>) a[0]).stream().noneMatch(x -> x == h)).toList(), toolType);
            case "withUpdatedHeader" -> request(id, path, headers.stream().map(h -> h.name().equalsIgnoreCase((String) a[0]) ? header((String) a[0], (String) a[1]) : h).toList(), toolType);
            case "withAddedHeaders" -> {
                List<HttpHeader> combined = new ArrayList<>(headers);
                @SuppressWarnings("unchecked") List<HttpHeader> added = (List<HttpHeader>) a[0];
                combined.addAll(added);
                yield request(id, path, combined, toolType);
            }
            case "withRemovedHeader" -> request(id, path,
                    headers.stream().filter(h -> !h.name().equalsIgnoreCase((String) a[0])).toList(), toolType);
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static HttpResponseReceived response(int id, HttpRequest request, String token) {
        return response(id, request, List.of(header("X-Token", token)));
    }

    private static HttpResponseReceived cookieResponse(int id, HttpRequest request, String token) {
        return response(id, request, List.of(header("Set-Cookie", "token=" + token + "; Path=/; HttpOnly")));
    }

    private static HttpResponseReceived response(int id, HttpRequest request, List<HttpHeader> headers) {
        return proxy(HttpResponseReceived.class, (p, m, a) -> switch (m.getName()) {
            case "messageId" -> id;
            case "initiatingRequest" -> request;
            case "toolSource" -> proxy(ToolSource.class,
                    (q, n, b) -> n.getName().equals("toolType") ? ToolType.PROXY : null);
            case "statusCode" -> (short) 200;
            case "httpVersion" -> "HTTP/1.1";
            case "headers" -> headers;
            case "bodyToString" -> "";
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static HttpResponse loginResponse(String token) {
        return proxy(HttpResponse.class, (p, m, a) -> switch (m.getName()) {
            case "statusCode" -> (short) 200;
            case "reasonPhrase" -> "OK";
            case "httpVersion" -> "HTTP/1.1";
            case "headers" -> List.of(header("X-Token", token), header("Set-Cookie", "sid=" + token + "-sid"));
            case "bodyToString" -> "";
            case "toString" -> "HTTP/1.1 200 OK\r\nX-Token: " + token + "\r\nSet-Cookie: sid=" + token + "-sid\r\n\r\n";
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static HttpHeader header(String name, String value) {
        return proxy(HttpHeader.class, (p, m, a) -> switch (m.getName()) {
            case "name" -> name;
            case "value" -> value;
            case "toString" -> name + ": " + value;
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler invocationHandler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, invocationHandler));
    }
}
