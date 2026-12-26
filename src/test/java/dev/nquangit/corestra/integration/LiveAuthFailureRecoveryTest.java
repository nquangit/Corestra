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
import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionInjectionRule;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionState;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Live traffic handled by the Session Handler re-authenticates according to the user's configured
 * failure rules and retry policy, instead of waiting for the session TTL to expire.
 */
@ResourceLock("MontoyaObjectFactory")
class LiveAuthFailureRecoveryTest {
    private final java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(61_000);
    private final Clock CLOCK = new Clock() {
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
    };
    private int resendStatus = 200;
    private MontoyaObjectFactory previousFactory;
    private SessionProfileRepository repository;
    private InMemoryAccessRepository accessRepository;
    private final AtomicInteger loginRuns = new AtomicInteger();
    private final AtomicBoolean loginFails = new AtomicBoolean();
    private final List<HttpRequest> resent = new CopyOnWriteArrayList<>();
    private final List<String> diagnostics = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        previousFactory = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = proxy(MontoyaObjectFactory.class, (p, m, a) -> switch (m.getName()) {
            case "httpHeader" -> header((String) a[0], (String) a[1]);
            case "requestResult" -> proxy(RequestToBeSentAction.class, (q, n, b) -> switch (n.getName()) {
                case "request" -> a.length == 4 ? a[1] : a[0];
                case "action" -> a.length == 4 ? a[0] : burp.api.montoya.http.handler.RequestAction.CONTINUE;
                default -> null;
            });
            case "responseResult" -> proxy(ResponseReceivedAction.class,
                    (q, n, b) -> n.getName().equals("response") ? a[0] : null);
            case "httpResponse" -> { spoofed.add((String) a[0]); yield plainResponse(503, List.of(), (String) a[0]); }
            default -> throw new UnsupportedOperationException(m.getName());
        });
        repository = new SessionProfileRepository();
        accessRepository = new InMemoryAccessRepository();
        log.setRecordLevel(CorestraLog.Level.DEBUG);
        CorestraLog.install(log);
    }

    @AfterEach
    void restoreFactory() {
        ObjectFactoryLocator.FACTORY = previousFactory;
        CorestraLog.install(null);
    }

    private final CorestraLog log = new CorestraLog();

    private List<CorestraLog.Entry> entries(CorestraLog.Level level, String messagePart) {
        return log.snapshot().stream().filter(e -> e.level() == level && e.message().contains(messagePart)).toList();
    }

    @Test
    void logoutLikeRequestNeverTriggersReloginOrResendAndInjectionIsWarned() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of(), "POST", "/api/logout?all=1")).request();
        assertEquals("token=old", sent.headerValue("Cookie"), "The session is still injected (only warned)");
        HttpResponseReceived original = response(1, sent, 401, "denied");

        assertSame(original, handler.handleHttpResponseReceived(original).response());

        assertEquals(0, loginRuns.get(), "A logout response must not log the actor in again");
        assertTrue(resent.isEmpty(), "A logout must never be replayed");
        var warned = entries(CorestraLog.Level.WARN, "Session injected into logout-like request PROXY POST /api/logout?all=1");
        assertEquals(1, warned.size(), log.snapshot().toString());
        assertTrue(warned.getFirst().message().contains("Alice"), warned.toString());
        assertEquals("L-1", warned.getFirst().trace());
        var ignored = entries(CorestraLog.Level.INFO, "Ignored: POST /api/logout?all=1 matched the ignore pattern; no re-login");
        assertEquals(1, ignored.size(), log.snapshot().toString());
        assertEquals("L-1", ignored.getFirst().trace());
        assertEquals(1, entries(CorestraLog.Level.INFO, "Failure rule '401' matched (HTTP 401) on PROXY POST /api/logout?all=1").size(),
                log.snapshot().toString());
    }

    @Test
    void reloginStillHappensForUnsafeMethodsButTheRequestIsNotResent() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(7, List.of(), "POST", "/api/items")).request();
        HttpResponseReceived original = response(7, sent, 401, "denied");

        assertSame(original, handler.handleHttpResponseReceived(original).response(), "The original response is delivered");

        assertEquals(1, loginRuns.get());
        assertTrue(resent.isEmpty());
        assertEquals(1, entries(CorestraLog.Level.INFO, "Re-login succeeded").size(), log.snapshot().toString());
        assertEquals(1, entries(CorestraLog.Level.INFO,
                "Not resent: POST is not in the resend methods of Auth Provider 'Login'").size(), log.snapshot().toString());
        var login = entries(CorestraLog.Level.INFO, "LOGIN succeeded for 'Alice' (Login)");
        assertEquals(1, login.size(), log.snapshot().toString());
        assertEquals("L-7", login.getFirst().trace(), "The auth flow runs inside the live message's trace");
        assertEquals(CorestraLog.Area.AUTH, login.getFirst().area());
    }

    @Test
    void alreadyReauthenticatedUnsafeRequestIsNotResentAndIsLogged() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest first = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        HttpRequest second = handler.handleHttpRequestToBeSent(request(2, List.of(), "DELETE", "/api/items/3")).request();
        handler.handleHttpResponseReceived(response(1, first, 401, "denied"));
        HttpResponseReceived stale = response(2, second, 401, "denied");

        assertSame(stale, handler.handleHttpResponseReceived(stale).response());

        assertEquals(1, loginRuns.get());
        assertEquals(1, resent.size(), "Only the GET is resent");
        var skipped = entries(CorestraLog.Level.INFO, "Already re-authenticated by another request; not resent: DELETE");
        assertEquals(1, skipped.size(), log.snapshot().toString());
        assertEquals("L-2", skipped.getFirst().trace());
        assertEquals(1, entries(CorestraLog.Level.INFO, "Resent PROXY GET /api after re-login: HTTP 200").size());
    }

    @Test
    void lastAuthChangeNamesTheLiveRequestThatTriggeredTheRelogin() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(4821, List.of())).request();
        handler.handleHttpResponseReceived(response(4821, sent, 401, "denied"));

        assertEquals("re-login triggered by PROXY GET /api (L-4821)",
                manager.lastAuthChange(SessionProfile.GENERAL_ID).orElseThrow().describe());
    }

    @Test
    void standaloneProfileUsesItsOwnResendPolicy() {
        SessionManager standalone = standaloneManager(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        SessionProfile general = repository.profile(SessionProfile.GENERAL_ID).orElseThrow();
        repository.saveProfile(general.withConfig(general.name(), general.scope(), general.authConfig().withLiveResend(
                        new dev.nquangit.corestra.auth.LiveResendPolicy(List.of("*"), "/bye")),
                general.scheduler(), general.injectionRules(), general.extractionRules()));
        CorestraSessionHttpHandler handler = handler(standalone);

        HttpRequest bye = handler.handleHttpRequestToBeSent(request(1, List.of(), "GET", "/bye")).request();
        handler.handleHttpResponseReceived(response(1, bye, 401, "denied"));
        assertEquals(0, loginRuns.get());
        HttpRequest post = handler.handleHttpRequestToBeSent(request(2, List.of(), "POST", "/api")).request();
        handler.handleHttpResponseReceived(response(2, post, 401, "denied"));

        assertEquals(1, loginRuns.get());
        assertEquals(1, resent.size(), "'*' resends every method");
        assertEquals(1, entries(CorestraLog.Level.WARN, "Session injected into logout-like request PROXY GET /bye").size());
    }

    @Test
    void requestSideFailureSendsWithoutSessionAndIsAnError() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequestToBeSent broken = request(9, List.of(), "GET", "/api", true);

        HttpRequest sent = handler.handleHttpRequestToBeSent(broken).request();

        assertNull(sent.headerValue("Cookie"));
        var errors = entries(CorestraLog.Level.ERROR, "Request sent without session: PROXY GET /api");
        assertEquals(1, errors.size(), log.snapshot().toString());
        assertTrue(errors.getFirst().details().contains("body unavailable"), errors.getFirst().details());
    }

    @Test
    void debugExplainsSkippedAndAppliedRequests() {
        repository.saveProfile(SessionProfile.general().withConfig("General", SessionScope.custom(List.of(
                        new dev.nquangit.corestra.session.SessionScopeCriterion(
                                dev.nquangit.corestra.session.SessionCriterionType.HOST, "", "^other\\.test$"))),
                SessionAuthConfig.defaults(), new SessionSchedulerConfig(false, 60, false), List.of(), List.of()));
        CorestraSessionHttpHandler handler = handler(standaloneManagerWithoutProfiles());

        handler.handleHttpRequestToBeSent(request(3, List.of()));

        assertEquals(1, entries(CorestraLog.Level.DEBUG, "Skipped: no session profile matches").size(), log.snapshot().toString());
    }

    @Test
    void linkedProfileReauthenticatesByProviderPolicyAndResendsOnce() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);

        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        assertEquals("token=old", sent.headerValue("Cookie"));

        HttpResponse delivered = handler.handleHttpResponseReceived(response(1, sent, 401, "denied")).response();

        assertEquals(1, loginRuns.get());
        assertEquals(1, resent.size(), "The failed request is sent once more");
        assertEquals("token=new", resent.getFirst().headerValue("Cookie"));
        assertEquals(200, delivered.statusCode(), "Burp receives the response of the retried request");
        assertEquals("new", accessRepository.authProfile("alice").orElseThrow().state().variables().get("token"));
        assertEquals(1, entries(CorestraLog.Level.INFO, "Re-login succeeded").size(), log.snapshot().toString());
        assertEquals(1, entries(CorestraLog.Level.INFO, "Resent PROXY GET /api after re-login: HTTP 200").size());
    }

    @Test
    void concurrentFailuresFromTheSameSessionTriggerOnlyOneLogin() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest first = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        HttpRequest second = handler.handleHttpRequestToBeSent(request(2, List.of())).request();

        handler.handleHttpResponseReceived(response(1, first, 401, "denied"));
        HttpResponse delivered = handler.handleHttpResponseReceived(response(2, second, 401, "denied")).response();

        assertEquals(1, loginRuns.get(), "The second stale response reuses the new session");
        assertEquals(2, resent.size());
        assertEquals("token=new", resent.get(1).headerValue("Cookie"));
        assertEquals(200, delivered.statusCode());
    }

    @Test
    void responsesThatDoNotMatchFailureRulesAreUntouched() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        HttpResponseReceived original = response(1, sent, 403, "forbidden by business rule");

        HttpResponse delivered = handler.handleHttpResponseReceived(original).response();

        assertSame(original, delivered);
        assertEquals(0, loginRuns.get());
        assertTrue(resent.isEmpty());
    }

    @Test
    void noRetryPolicyLeavesTheLiveResponseAlone() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.NO_RETRY);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        HttpResponseReceived original = response(1, sent, 401, "denied");

        assertSame(original, handler.handleHttpResponseReceived(original).response());
        assertEquals(0, loginRuns.get());
        assertTrue(resent.isEmpty());
    }

    @Test
    void failedReauthenticationBacksOffInsteadOfLoggingInOnEveryResponse() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        loginFails.set(true);
        HttpRequest first = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        HttpResponseReceived failed = response(1, first, 401, "denied");

        assertSame(failed, handler.handleHttpResponseReceived(failed).response());
        HttpRequest second = handler.handleHttpRequestToBeSent(request(2, List.of())).request();
        handler.handleHttpResponseReceived(response(2, second, 401, "denied"));

        assertEquals(1, loginRuns.get(), "Repeated failures must not hammer the login endpoint");
        assertTrue(resent.isEmpty());
        assertEquals(1, entries(CorestraLog.Level.WARN, "Re-login failed: bad credentials").size(), log.snapshot().toString());
        assertEquals(1, entries(CorestraLog.Level.INFO, "Re-login skipped").size(), log.snapshot().toString());
        assertEquals(1, entries(CorestraLog.Level.WARN, "LOGIN failed for 'Alice' (Login)").size(), log.snapshot().toString());
    }

    @Test
    void failedLoginOnDemandBacksOffWithAGrowingWait() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, AuthState.empty());
        loginFails.set(true);

        handler.handleHttpRequestToBeSent(request(1, List.of()));
        handler.handleHttpRequestToBeSent(request(2, List.of()));
        assertEquals(1, loginRuns.get(), "the second request waits for the backoff");
        var status = manager.health(SessionProfile.GENERAL_ID).orElseThrow();
        assertEquals("Login failing · retry in 30 s", status.label(now.get()));
        assertEquals(1, entries(CorestraLog.Level.WARN, "Login on demand failed for 'General'").size(), log.snapshot().toString());

        now.addAndGet(30_000);
        handler.handleHttpRequestToBeSent(request(3, List.of()));
        assertEquals(2, loginRuns.get());
        now.addAndGet(30_000);
        handler.handleHttpRequestToBeSent(request(4, List.of()));
        assertEquals(2, loginRuns.get(), "the second wait is 60 s");
        now.addAndGet(30_000);
        handler.handleHttpRequestToBeSent(request(5, List.of()));
        assertEquals(3, loginRuns.get());

        loginFails.set(false);
        now.addAndGet(120_000);
        handler.handleHttpRequestToBeSent(request(6, List.of()));
        assertEquals(4, loginRuns.get());
        assertTrue(manager.health(SessionProfile.GENERAL_ID).isEmpty(), "a login that worked clears the backoff");
    }

    @Test
    void profilePausesAfterFiveFailedLoginsUntilRetryNow() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, AuthState.empty());
        loginFails.set(true);
        for (int i = 1; i <= 8; i++) {
            handler.handleHttpRequestToBeSent(request(i, List.of()));
            now.addAndGet(300_000);
        }

        assertEquals(5, loginRuns.get(), "no automatic login once paused");
        var status = manager.health(SessionProfile.GENERAL_ID).orElseThrow();
        assertTrue(status.paused());
        assertEquals("Paused after 5 failed logins", status.label(now.get()));
        assertEquals(1, entries(CorestraLog.Level.WARN, "paused after 5 failed logins").size(), log.snapshot().toString());

        loginFails.set(false);
        assertTrue(manager.retryNow(SessionProfile.GENERAL_ID).succeeded());
        assertEquals(6, loginRuns.get());
        assertTrue(manager.health(SessionProfile.GENERAL_ID).isEmpty());
    }

    @Test
    void reloginThatDoesNotHelpBacksOff() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        resendStatus = 401; // e.g. a failure rule that matches a normal "denied"

        HttpRequest first = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        handler.handleHttpResponseReceived(response(1, first, 401, "denied"));
        HttpRequest second = handler.handleHttpRequestToBeSent(request(2, List.of())).request();
        handler.handleHttpResponseReceived(response(2, second, 401, "denied"));

        assertEquals(1, loginRuns.get(), "a useless re-login must not repeat on every response");
        assertEquals(1, resent.size());
        assertEquals(1, entries(CorestraLog.Level.WARN, "Re-login did not help").size(), log.snapshot().toString());
        assertEquals(1, entries(CorestraLog.Level.INFO, "Re-login skipped").size(), log.snapshot().toString());
    }

    @Test
    void tooManyReloginsWithinAMinuteBackOff() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        for (int i = 1; i <= 8; i++) { // POST: never resent, so only the rate tells a loop
            HttpRequest sent = handler.handleHttpRequestToBeSent(request(i, List.of(), "POST", "/api")).request();
            handler.handleHttpResponseReceived(response(i, sent, 401, "denied"));
            now.addAndGet(1_000);
        }

        assertEquals(dev.nquangit.corestra.session.SessionHealth.MAX_RELOGINS_PER_WINDOW, loginRuns.get());
        assertEquals(1, entries(CorestraLog.Level.WARN, "re-logins within a minute").size(), log.snapshot().toString());
    }

    private final List<String> spoofed = new CopyOnWriteArrayList<>();
    private AuthManager authManager;
    private volatile java.util.concurrent.CountDownLatch loginGate;
    private final java.util.concurrent.CountDownLatch loginStarted = new java.util.concurrent.CountDownLatch(1);

    @Test
    void sessionHandlerWritesToTheActorWaitForALoginOfAnotherFeature() throws Exception {
        linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        loginGate = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            // An Access Testing run logs Alice in: it holds only AuthManager's actor lock.
            var login = pool.submit(() -> authManager.forceAuth("alice", "", Map.of(), dev.nquangit.corestra.variable.RenderMode.STRICT));
            assertTrue(loginStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));
            var expire = pool.submit(() -> manager.run(SessionProfile.GENERAL_ID, dev.nquangit.corestra.session.SessionAction.EXPIRE_NOW));
            Thread.sleep(200);
            assertFalse(expire.isDone(), "the expiry waits for the login instead of writing the old state over it");

            loginGate.countDown();
            login.get(5, java.util.concurrent.TimeUnit.SECONDS);
            expire.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            loginGate.countDown();
            pool.shutdownNow();
        }
        AuthState state = accessRepository.authProfile("alice").orElseThrow().state();
        assertEquals("new", state.variables().get("token"), "the login's token survives");
        assertEquals(now.get(), state.expiresAtEpochMillis(), "and the expiry was applied on top of it");
    }

    @Test
    void sessionThatIsNotReadyGetsACorestraResponseInsteadOfTheStaleIdentity() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, AuthState.empty());
        loginFails.set(true);

        RequestToBeSentAction action = handler.handleHttpRequestToBeSent(request(1, List.of(header("Cookie", "token=captured"))));

        assertEquals(burp.api.montoya.http.handler.RequestAction.SPOOF_RESPONSE, action.action());
        assertEquals(1, spoofed.size());
        assertTrue(spoofed.getFirst().startsWith("HTTP/1.1 503 "), spoofed.getFirst());
        assertTrue(spoofed.getFirst().contains("Corestra: session 'General' not ready (login failed: "), spoofed.getFirst());
        assertEquals(1, entries(CorestraLog.Level.WARN, "Request stopped (Corestra response): session 'General' not ready").size(),
                log.snapshot().toString());
        now.addAndGet(1_000);
        assertEquals(burp.api.montoya.http.handler.RequestAction.SPOOF_RESPONSE,
                handler.handleHttpRequestToBeSent(request(2, List.of())).action(), "still stopped while backing off");
        assertEquals(1, loginRuns.get());
    }

    @Test
    void notReadyBehaviourIsAProviderOption() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, AuthState.empty());
        loginFails.set(true);
        AuthProvider provider = accessRepository.authProvider("provider").orElseThrow();
        accessRepository.saveAuthProvider(provider.withLiveResend(provider.liveResend()
                .withNotReady(dev.nquangit.corestra.auth.LiveResendPolicy.NotReady.DROP)));
        assertEquals(burp.api.montoya.http.handler.RequestAction.DROP,
                handler.handleHttpRequestToBeSent(request(1, List.of())).action());

        accessRepository.saveAuthProvider(provider.withLiveResend(provider.liveResend()
                .withNotReady(dev.nquangit.corestra.auth.LiveResendPolicy.NotReady.SEND)));
        RequestToBeSentAction sent = handler.handleHttpRequestToBeSent(request(2, List.of(header("Cookie", "token=captured"))));
        assertEquals(burp.api.montoya.http.handler.RequestAction.CONTINUE, sent.action());
        assertEquals("token=captured", sent.request().headerValue("Cookie"), "Send anyway keeps the request as it is");
        assertEquals(1, entries(CorestraLog.Level.WARN, "Request sent anyway: session 'General' not ready").size());
    }

    @Test
    void readySessionKeepsSendingWhileUselessReloginsBackOff() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        resendStatus = 401;
        HttpRequest first = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        handler.handleHttpResponseReceived(response(1, first, 401, "denied"));

        RequestToBeSentAction next = handler.handleHttpRequestToBeSent(request(2, List.of()));
        assertEquals(burp.api.montoya.http.handler.RequestAction.CONTINUE, next.action(), "the token is still valid by its expiry");
        assertEquals("token=new", next.request().headerValue("Cookie"));
    }

    @Test
    void actorHeaderNamingADisabledProfileIsNeverSentAsGeneral() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        accessRepository.saveAuthProfile(new AuthProfile("bob", "Bob", "USER", "provider", Map.of(),
                new AuthState(Map.of("token", "bob"), Map.of(), Map.of(), 10_000_000, 1_000), true));
        SessionProfile bob = manager.createLinkedProfile("bob", "Bob").orElseThrow();

        RequestToBeSentAction action = handler.handleHttpRequestToBeSent(request(1, List.of(header(SessionManager.ACTOR_HEADER, "Bob"))));

        assertEquals(burp.api.montoya.http.handler.RequestAction.SPOOF_RESPONSE, action.action());
        assertTrue(spoofed.getFirst().contains("no session for X-Corestra-User: Bob (session 'Bob' is off"), spoofed.getFirst());
        assertEquals(Map.of(bob.id(), "Bob"), manager.requestedWhileOff());
        assertEquals(1, entries(CorestraLog.Level.WARN, "Request stopped: X-Corestra-User: Bob").size(), log.snapshot().toString());

        RequestToBeSentAction typo = handler.handleHttpRequestToBeSent(request(2, List.of(header(SessionManager.ACTOR_HEADER, "Bbo"))));
        assertEquals(burp.api.montoya.http.handler.RequestAction.SPOOF_RESPONSE, typo.action());
        assertTrue(spoofed.getLast().contains("no Session profile matches X-Corestra-User: Bbo"), spoofed.getLast());

        manager.saveProfile(bob.withEnabled(true));
        assertTrue(manager.requestedWhileOff().isEmpty());
        HttpRequest asBob = handler.handleHttpRequestToBeSent(request(3, List.of(header(SessionManager.ACTOR_HEADER, "Bob")))).request();
        assertEquals("token=bob", asBob.headerValue("Cookie"));
        assertFalse(asBob.hasHeader(SessionManager.ACTOR_HEADER));
    }

    @Test
    void mappedPwnFoxColourSendsAsThatUserAndNeverReachesTheTarget() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        accessRepository.saveAuthProfile(new AuthProfile("bob", "Bob", "USER", "provider", Map.of(),
                new AuthState(Map.of("token", "bob"), Map.of(), Map.of(), 10_000_000, 1_000), true));
        manager.saveProfile(manager.createLinkedProfile("bob", "Bob").orElseThrow().withEnabled(true));
        manager.setPwnFoxColours(() -> Map.of("green", "bob"));

        HttpRequest green = handler.handleHttpRequestToBeSent(request(1, List.of(header(SessionManager.PWNFOX_HEADER, "green"))))
                .request();
        assertEquals("token=bob", green.headerValue("Cookie"));
        assertFalse(green.hasHeader(SessionManager.PWNFOX_HEADER));

        HttpRequest red = handler.handleHttpRequestToBeSent(request(2, List.of(header(SessionManager.PWNFOX_HEADER, "red"))))
                .request();
        assertFalse(red.hasHeader(SessionManager.PWNFOX_HEADER));
        handler.handleHttpRequestToBeSent(request(3, List.of(header(SessionManager.PWNFOX_HEADER, "red"))));
        assertEquals(1, entries(CorestraLog.Level.WARN, "PwnFox colour 'red' is not mapped").size(), log.snapshot().toString());
    }

    @Test
    void decisionsSayWhichSessionWasUsedWhyAndWhatHappened() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        SessionDecisions decisions = new SessionDecisions();
        handler.setDecisions(decisions);
        resendStatus = 200;

        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        handler.handleHttpResponseReceived(response(1, sent, 401, "denied"));
        handler.handleHttpRequestToBeSent(request(2, List.of(header(SessionManager.ACTOR_HEADER, "Nobody"))));

        SessionDecisions.Decision stopped = decisions.snapshot().get(0);
        assertEquals("X-Corestra-User: Nobody", stopped.why());
        assertTrue(stopped.outcome().startsWith("stopped: Corestra 503 (no Session profile matches"), stopped.outcome());
        assertNull(stopped.profile());
        SessionDecisions.Decision first = decisions.snapshot().get(1);
        assertEquals("General", first.profile());
        assertEquals("General (no other profile matched)", first.why());
        assertEquals("sent with session", first.outcome());
        assertEquals(List.of("token"), first.rules());
        assertEquals("Proxy", first.tool());
        assertEquals("GET /api", first.request());
        assertEquals("session lost, re-login, resent", first.relogin());
        assertEquals(200, first.status());
    }

    @Test
    void testSendInjectsLikeLiveTrafficAndReportsTheResponse() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        resendStatus = 204;

        CorestraSessionHttpHandler.Probe probe = handler.probe(SessionProfile.GENERAL_ID,
                request(9, List.of(header(SessionManager.ACTOR_HEADER, "x"), header("Cookie", "token=captured"))));

        assertEquals("General", probe.profile());
        assertEquals(List.of("token"), probe.rules());
        assertEquals("", probe.notReady());
        assertEquals("token=old", probe.sent().headerValue("Cookie"));
        assertFalse(probe.sent().hasHeader(SessionManager.ACTOR_HEADER));
        assertEquals(204, probe.response().statusCode());
        assertEquals(1, resent.size(), "sent once through the Corestra-origin transport");
    }

    @Test
    void aFailureOnARequestNamingAUserStopsItInsteadOfSendingTheCapturedIdentity() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        accessRepository.saveAuthProfile(new AuthProfile("bob", "Bob", "USER", "provider", Map.of(),
                new AuthState(Map.of("token", "bob"), Map.of(), Map.of(), 10_000_000, 1_000), true));
        manager.saveProfile(manager.createLinkedProfile("bob", "Bob").orElseThrow().withEnabled(true));

        RequestToBeSentAction named = handler.handleHttpRequestToBeSent(
                request(1, List.of(header(SessionManager.ACTOR_HEADER, "Bob")), "GET", "/api", true));
        assertEquals(burp.api.montoya.http.handler.RequestAction.SPOOF_RESPONSE, named.action());
        assertTrue(spoofed.getLast().contains("session could not be applied"), spoofed.getLast());

        RequestToBeSentAction anonymous = handler.handleHttpRequestToBeSent(request(2, List.of(), "GET", "/api", true));
        assertEquals(burp.api.montoya.http.handler.RequestAction.CONTINUE, anonymous.action(), "no user named: sent as before");
    }

    @Test
    void stripCapturedIdentityRemovesTheCapturedUsersCookies() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        List<HttpHeader> captured = List.of(header("Cookie", "PHPSESSID=alice; theme=dark; token=alice"));
        assertEquals("PHPSESSID=alice; theme=dark; token=old",
                handler.handleHttpRequestToBeSent(request(1, captured)).request().headerValue("Cookie"), "off by default");

        AuthProvider provider = accessRepository.authProvider("provider").orElseThrow();
        accessRepository.saveAuthProvider(provider.withLiveResend(provider.liveResend().withStripCapturedIdentity(true)));
        assertEquals("theme=dark; token=old",
                handler.handleHttpRequestToBeSent(request(2, captured)).request().headerValue("Cookie"));
    }

    @Test
    void providerRulesSessionHandlerCannotApplyAreWarnedOnce() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        AuthProvider provider = accessRepository.authProvider("provider").orElseThrow();
        List<AuthInjectionRule> rules = new ArrayList<>(provider.injectionRules());
        rules.add(new AuthInjectionRule("csrf", "CSRF in body", true, AuthInjectionLocation.BODY_JSON, "csrf",
                "{{auth.token}}", AuthInjectionMode.OVERRIDE));
        accessRepository.saveAuthProvider(new AuthProvider(provider.id(), provider.name(), "", true, "login", "", "", rules,
                List.of(), provider.failureRules(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, 3_600L));

        handler.handleHttpRequestToBeSent(request(1, List.of()));
        handler.handleHttpRequestToBeSent(request(2, List.of()));

        assertEquals(1, entries(CorestraLog.Level.WARN, "rule 'CSRF in body' (BODY_JSON) is not applied by Session Handler").size(),
                log.snapshot().toString());
    }

    @Test
    void everyCopyOfTheActorHeaderIsRemoved() {
        HttpRequest twice = firstOnlyRemoval(List.of(header(SessionManager.ACTOR_HEADER, "Bob"), header("Accept", "*/*"),
                header(SessionManager.ACTOR_HEADER, "Bob")));
        HttpRequest stripped = CorestraSessionHttpHandler.stripActorHeader(twice);
        assertFalse(stripped.hasHeader(SessionManager.ACTOR_HEADER));
        assertTrue(stripped.hasHeader("Accept"));
    }

    /** A request whose withRemovedHeader removes only the first copy, like Burp's. */
    private static HttpRequest firstOnlyRemoval(List<HttpHeader> headers) {
        return proxy(HttpRequest.class, (p, m, a) -> switch (m.getName()) {
            case "hasHeader" -> headers.stream().anyMatch(h -> h.name().equalsIgnoreCase((String) a[0]));
            case "withRemovedHeader" -> {
                List<HttpHeader> rest = new ArrayList<>(headers);
                for (int i = 0; i < rest.size(); i++) {
                    if (rest.get(i).name().equalsIgnoreCase((String) a[0])) { rest.remove(i); break; }
                }
                yield firstOnlyRemoval(rest);
            }
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    @Test
    void notReadyResponseIsAPlainTextServiceUnavailable() {
        String named = CorestraSessionHttpHandler.notReadyText("session 'Quế' not ready", "login failed");
        String namedBody = named.substring(named.indexOf("\r\n\r\n") + 4);
        assertTrue(namedBody.contains("Qu\u00e1\u00ba\u00bf"), namedBody); // UTF-8 bytes, one char each
        assertTrue(named.contains("Content-Length: " + namedBody.length() + "\r\n"), named);
        String text = CorestraSessionHttpHandler.notReadyText("session 'Alice' not ready", "login failed:\r\nbad");
        assertTrue(text.startsWith("HTTP/1.1 503 Service Unavailable\r\n"), text);
        assertTrue(text.contains("\r\nX-Corestra-Blocked: session 'Alice' not ready (login failed: bad)\r\n"), text);
        String body = text.substring(text.indexOf("\r\n\r\n") + 4);
        assertTrue(text.contains("Content-Length: " + body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + "\r\n"));
    }

    @Test
    void liveTrafficOptionsRoundTripAndDefaultToBlockWithoutStripping() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var old = mapper.readValue("{\"methods\":[\"GET\"],\"ignorePathRegex\":\"x\"}", dev.nquangit.corestra.auth.LiveResendPolicy.class);
        assertEquals(dev.nquangit.corestra.auth.LiveResendPolicy.NotReady.BLOCK, old.notReady());
        assertFalse(old.stripCapturedIdentity());
        var edited = old.withNotReady(dev.nquangit.corestra.auth.LiveResendPolicy.NotReady.SEND).withStripCapturedIdentity(true);
        assertEquals(edited, mapper.readValue(mapper.writeValueAsString(edited), dev.nquangit.corestra.auth.LiveResendPolicy.class));
    }

    @Test
    void standaloneProfileUsesItsOwnFailureRules() {
        SessionManager manager = standaloneManager(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        CorestraSessionHttpHandler handler = handler(manager);

        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        assertEquals("Bearer old", sent.headerValue("Authorization"));
        HttpResponse ignored = handler.handleHttpResponseReceived(response(1, sent, 200, "ok")).response();
        assertEquals(200, ignored.statusCode());
        assertEquals(0, loginRuns.get());

        HttpRequest next = handler.handleHttpRequestToBeSent(request(2, List.of())).request();
        HttpResponse delivered = handler.handleHttpResponseReceived(
                response(2, next, 200, "{\"error\":\"Session expired\"}")).response();

        assertEquals(1, loginRuns.get(), "BODY_CONTAINS failure rule triggers re-login");
        assertEquals("Bearer fresh", resent.getFirst().headerValue("Authorization"));
        assertEquals(200, delivered.statusCode());
        assertEquals("fresh", repository.profile(SessionProfile.GENERAL_ID).orElseThrow().state().values().get("accessToken"));
    }

    @Test
    void standaloneNoRetryPolicyLeavesTheResponseUntouched() {
        CorestraSessionHttpHandler handler = handler(standaloneManager(AuthRetryPolicy.NO_RETRY));
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        HttpResponseReceived original = response(1, sent, 401, "denied");

        assertSame(original, handler.handleHttpResponseReceived(original).response());
        assertEquals(0, loginRuns.get());
        assertTrue(resent.isEmpty());
    }

    @Test
    void standaloneFailureRulesRoundTripThroughJson() throws Exception {
        SessionAuthConfig config = new SessionAuthConfig("login", 30, List.of(),
                List.of(new AuthFailureRule("r1", "401", true, AuthRuleType.STATUS_CODE, "401", "")),
                AuthRetryPolicy.NO_RETRY);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        String json = mapper.writeValueAsString(config);
        SessionAuthConfig restored = mapper.readValue(json, SessionAuthConfig.class);
        SessionAuthConfig empty = mapper.readValue(
                "{\"mainAuthFlowId\":\"login\",\"ttlSeconds\":30,\"triggerCriteria\":[]}", SessionAuthConfig.class);

        assertEquals(config, restored);
        assertFalse(json.contains("reloginStatusCodes"), json);
        assertTrue(empty.failureRules().isEmpty());
        assertEquals(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, empty.retryPolicy());
    }

    @Test
    void legacyReloginFieldsMigrateToFailureRules() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        SessionAuthConfig legacy = mapper.readValue("{\"mainAuthFlowId\":\"login\",\"ttlSeconds\":30,"
                + "\"triggerCriteria\":[],\"reloginStatusCodes\":\"401,419\","
                + "\"reloginBodyContains\":\"expired\",\"resendAfterRelogin\":false}", SessionAuthConfig.class);

        assertEquals(List.of(AuthRuleType.STATUS_CODE, AuthRuleType.STATUS_CODE, AuthRuleType.BODY_CONTAINS),
                legacy.failureRules().stream().map(AuthFailureRule::type).toList());
        assertEquals(List.of("401", "419", "expired"),
                legacy.failureRules().stream().map(AuthFailureRule::expression).toList());
        assertTrue(legacy.failureRules().stream().allMatch(AuthFailureRule::enabled));
        assertEquals(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, legacy.retryPolicy());
    }

    @Test
    void standaloneHasNoRefreshFlowSoRefreshPoliciesMeanLogin() {
        SessionAuthConfig config = new SessionAuthConfig("login", 0, List.of(), List.of(),
                AuthRetryPolicy.REFRESH_THEN_LOGIN_AND_RETRY_ONCE);
        assertEquals(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, config.retryPolicy());
    }

    private SessionManager standaloneManager(AuthRetryPolicy policy) {
        repository.saveProfile(SessionProfile.general().withConfig("General", SessionScope.custom(List.of()),
                        new SessionAuthConfig("login", 0, List.of(), List.of(
                                new AuthFailureRule("s401", "401", true, AuthRuleType.STATUS_CODE, "401", ""),
                                new AuthFailureRule("body", "expired", true, AuthRuleType.BODY_CONTAINS,
                                        "Session expired", "")), policy),
                        new SessionSchedulerConfig(false, 60, false),
                        List.of(new SessionInjectionRule("auth", true, InjectRule.Target.REQUEST_HEADER,
                                "Authorization", "Bearer {{session.accessToken}}", InjectRule.WriteStrategy.OVERWRITE,
                                List.of("PROXY"))),
                        List.of())
                .withState(new SessionState(Map.of("accessToken", "old"), 1_000, 0, 1_000)));
        FlowDefinition loginFlow = new FlowDefinition("login", "Login", "", true, List.of(new FlowStep("s", "s", true, "",
                new StoredRequestTemplate("POST", "https", "example.com", 443, "/login", List.of(), ""),
                List.of(new ExtractRule("t", "Token", true, ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER, "X-Token", "session.accessToken", List.of())),
                List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)), null, null, null);
        SessionManager manager = new SessionManager(repository, () -> List.of(loginFlow),
                TestFlowEngineFactory.withHttpClient(request -> {
                    loginRuns.incrementAndGet();
                    return plainResponse(200, List.of(header("X-Token", "fresh")), "");
                }), new ExtractionService(), CLOCK);
        return manager;
    }

    // ── fixtures ────────────────────────────────────────────────────────────

    private CorestraSessionHttpHandler linkedHandler(AuthRetryPolicy policy) {
        return linkedHandler(policy, new AuthState(Map.of("token", "old"), Map.of(), Map.of(), 10_000_000, 1_000));
    }

    private CorestraSessionHttpHandler linkedHandler(AuthRetryPolicy policy, AuthState aliceState) {
        AuthProvider provider = new AuthProvider("provider", "Login", "", true, "login", "", "",
                List.of(new AuthInjectionRule("token", "token", true, AuthInjectionLocation.COOKIE, "token",
                        "{{auth.token}}", AuthInjectionMode.OVERRIDE)),
                List.of(),
                List.of(new AuthFailureRule("unauthorized", "401", true, AuthRuleType.STATUS_CODE, "401", "")),
                AuthFallbackPolicy.LOGIN_ONLY, policy, 3_600L);
        accessRepository.saveAuthProvider(provider);
        accessRepository.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", provider.id(), Map.of(),
                aliceState, true));
        repository.saveProfile(new SessionProfile(SessionProfile.GENERAL_ID, "General", true, true,
                SessionScope.custom(List.of()), "alice", SessionAuthConfig.defaults(),
                new SessionSchedulerConfig(false, 60, false),
                new SessionState(Map.of(), 1_000, 10_000_000, 1_000), List.of(), List.of()));
        authManager = new AuthManager(accessRepository, (flowId, actor, p, env, purpose, mode) -> {
            loginRuns.incrementAndGet();
            java.util.concurrent.CountDownLatch gate = loginGate;
            if (gate != null) {
                loginStarted.countDown();
                try { gate.await(5, java.util.concurrent.TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            return loginFails.get()
                    ? AuthFlowRunResult.executed(false, "bad credentials", 401, Map.of(), "", List.of())
                    : AuthFlowRunResult.executed(true, "ok", 200, Map.of("token", "new"), "", List.of());
        }, new AuthRuleEvaluator(), CLOCK);
        manager = new SessionManager(repository, () -> List.of(LOGIN),
                TestFlowEngineFactory.withHttpClient(r -> plainResponse(200, List.of(), "")), new ExtractionService(),
                CLOCK, accessRepository, authManager, new AuthInjectionRuleRenderer());
        return handler(manager);
    }

    private SessionManager manager;

    private SessionManager standaloneManagerWithoutProfiles() {
        return new SessionManager(repository, List::of, TestFlowEngineFactory.withHttpClient(r -> plainResponse(200, List.of(), "")),
                new ExtractionService(), CLOCK);
    }

    private CorestraSessionHttpHandler handler(SessionManager manager) {
        CorestraSessionHttpHandler handler = new CorestraSessionHttpHandler(manager, new InjectionService());
        handler.setDiagnostics(diagnostics::add);
        handler.setRetrySender(request -> {
            resent.add(request);
            return plainResponse(resendStatus, List.of(), "retried");
        });
        return handler;
    }

    private static HttpRequestToBeSent request(int id, List<HttpHeader> headers) {
        return request(id, headers, "GET", "/api");
    }

    private static HttpRequestToBeSent request(int id, List<HttpHeader> headers, String method, String path) {
        return request(id, headers, method, path, false);
    }

    private static HttpRequestToBeSent request(int id, List<HttpHeader> headers, String method, String path, boolean brokenBody) {
        HttpService service = proxy(HttpService.class, (p, m, a) -> switch (m.getName()) {
            case "host" -> "example.com";
            case "port" -> 443;
            case "secure" -> true;
            default -> null;
        });
        ToolSource tool = proxy(ToolSource.class, (p, m, a) -> m.getName().equals("toolType") ? ToolType.PROXY : null);
        return proxy(HttpRequestToBeSent.class, (p, m, a) -> switch (m.getName()) {
            case "messageId" -> id;
            case "toolSource" -> tool;
            case "isInScope" -> true;
            case "method" -> method;
            case "path" -> path;
            case "httpVersion" -> "HTTP/1.1";
            case "httpService" -> service;
            case "bodyToString" -> {
                if (brokenBody) throw new IllegalStateException("body unavailable");
                yield "";
            }
            case "headers" -> headers;
            case "headerValue" -> headers.stream().filter(h -> h.name().equalsIgnoreCase((String) a[0]))
                    .map(HttpHeader::value).findFirst().orElse(null);
            case "hasHeader" -> headers.stream().anyMatch(h -> h.name().equalsIgnoreCase((String) a[0]));
            case "withHeader" -> {
                List<HttpHeader> updated = new ArrayList<>(headers.stream()
                        .filter(h -> !h.name().equalsIgnoreCase((String) a[0])).toList());
                updated.add(header((String) a[0], (String) a[1]));
                yield request(id, updated, method, path, brokenBody);
            }
            case "withMethod", "withPath" -> request(id, headers, method, path, brokenBody);
            case "withRemovedHeaders" -> request(id, headers.stream().filter(h -> ((List<?>) a[0]).stream().noneMatch(x -> x == h)).toList(), method, path, brokenBody);
            case "withUpdatedHeader" -> request(id, headers.stream().map(h -> h.name().equalsIgnoreCase((String) a[0]) ? header((String) a[0], (String) a[1]) : h).toList(), method, path, brokenBody);
            case "withAddedHeaders" -> {
                List<HttpHeader> combined = new ArrayList<>(headers);
                @SuppressWarnings("unchecked") List<HttpHeader> added = (List<HttpHeader>) a[0];
                combined.addAll(added);
                yield request(id, combined, method, path, brokenBody);
            }
            case "withRemovedHeader" -> request(id,
                    headers.stream().filter(h -> !h.name().equalsIgnoreCase((String) a[0])).toList(), method, path, brokenBody);
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static HttpResponseReceived response(int id, HttpRequest request, int status, String body) {
        return proxy(HttpResponseReceived.class, (p, m, a) -> switch (m.getName()) {
            case "messageId" -> id;
            case "initiatingRequest" -> request;
            case "toolSource" -> proxy(ToolSource.class,
                    (q, n, b) -> n.getName().equals("toolType") ? ToolType.PROXY : null);
            case "statusCode" -> (short) status;
            case "httpVersion" -> "HTTP/1.1";
            case "reasonPhrase" -> "";
            case "headers" -> List.<HttpHeader>of();
            case "bodyToString" -> body;
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static HttpResponse plainResponse(int status, List<HttpHeader> headers, String body) {
        return proxy(HttpResponse.class, (p, m, a) -> switch (m.getName()) {
            case "statusCode" -> (short) status;
            case "reasonPhrase" -> "OK";
            case "httpVersion" -> "HTTP/1.1";
            case "headers" -> headers;
            case "bodyToString" -> body;
            case "toString" -> "HTTP/1.1 " + status + " OK\r\n\r\n" + body;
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

    // ── rolling tokens ──────────────────────────────────────────────────────

    /** The login flow declares {@code token} only: a CSRF token is learned from traffic. */
    private static final FlowDefinition LOGIN = new FlowDefinition("login", "Login", "", true, List.of(new FlowStep("s", "s", true, "",
            new StoredRequestTemplate("POST", "https", "example.com", 443, "/login", List.of(), ""),
            List.of(jsonRule("t", "token")), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)), null, null, null);

    private static ExtractRule jsonRule(String field, String variable) {
        return new ExtractRule(field, field, true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.JSON_PATH,
                field, variable, List.of());
    }

    private void provider(List<AuthInjectionRule> extra, List<ExtractRule> live, long ttlSeconds) {
        AuthProvider base = accessRepository.authProvider("provider").orElseThrow();
        List<AuthInjectionRule> rules = new ArrayList<>(base.injectionRules());
        rules.addAll(extra);
        accessRepository.saveAuthProvider(new AuthProvider(base.id(), base.name(), "", true, "login", "", "", rules, List.of(),
                base.failureRules(), base.fallbackPolicy(), base.targetRetryPolicy(), ttlSeconds,
                dev.nquangit.corestra.auth.AuthKeepAliveConfig.disabled(), live));
    }

    private static AuthInjectionRule headerRule(String header, String template, AuthInjectionMode mode) {
        return new AuthInjectionRule(header, header, true, AuthInjectionLocation.HEADER, header, template, mode);
    }

    private long expiresAt() {
        return accessRepository.authProfile("alice").orElseThrow().state().expiresAtEpochMillis();
    }

    @Test
    void resendRendersThePlaceholdersOfTheOriginalRequestWithTheNewSession() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of(header("X-CSRF-Token", "{{auth.token}}"),
                header(SessionManager.PWNFOX_HEADER, "none")))).request();
        assertEquals("old", sent.headerValue("X-CSRF-Token"));

        handler.handleHttpResponseReceived(response(1, sent, 401, "denied"));

        assertEquals("new", resent.getFirst().headerValue("X-CSRF-Token"));
        assertFalse(resent.getFirst().hasHeader(SessionManager.PWNFOX_HEADER));
    }

    @Test
    void resendAppendsTheNewValueOnceAndKeepsWhatLaterHandlersChanged() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        provider(List.of(headerRule("X-A", "[{{auth.token}}]", AuthInjectionMode.APPEND)), List.of(), 3_600L);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of(header("X-A", "base")))).request();
        assertEquals(List.of("Cookie: token=old", "X-A: [old]", "X-A: base"), lines(sent));
        HttpRequest later = sent.withAddedHeaders(List.of(header("X-Trigger", "by another handler")));

        handler.handleHttpResponseReceived(response(1, later, 401, "denied"));

        assertEquals(List.of("Cookie: token=new", "X-A: [new]", "X-A: base", "X-Trigger: by another handler"), lines(resent.getFirst()));
    }

    private static List<String> lines(HttpRequest request) {
        return request.headers().stream().map(h -> h.name() + ": " + h.value()).sorted().toList();
    }

    @Test
    void loginDropsTheCsrfTokenOfTheOldSessionAndTheNextResponseBringsANewOne() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, new AuthState(
                Map.of("token", "old", "csrf", "of-old-session", "typed", "by hand"), Map.of(), Map.of(), 10_000_000, 1_000));
        provider(List.of(headerRule("X-CSRF", "{{auth.csrf}}", AuthInjectionMode.OVERRIDE)), List.of(jsonRule("c", "csrf")), 3_600L);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        assertEquals("of-old-session", sent.headerValue("X-CSRF"));

        handler.handleHttpResponseReceived(response(1, sent, 401, "denied"));

        assertEquals("token=new", resent.getFirst().headerValue("Cookie"));
        assertNull(resent.getFirst().headerValue("X-CSRF"));
        assertEquals("by hand", accessRepository.authProfile("alice").orElseThrow().state().variables().get("typed"));

        HttpRequest next = handler.handleHttpRequestToBeSent(request(2,
                List.of(header("X-CSRF", "of-the-captured-user"), header("Authorization", "kept")))).request();
        assertNull(next.headerValue("X-CSRF"), "the captured value must not stand in");
        assertEquals("kept", next.headerValue("Authorization"), "only the field of the waiting rule is removed");
        assertTrue(spoofed.isEmpty(), "a value only traffic can bring must not stop the traffic: " + spoofed);
        handler.handleHttpResponseReceived(response(2, next, 200, "{\"c\":\"fresh\"}"));
        assertEquals("fresh", handler.handleHttpRequestToBeSent(request(3, List.of())).request().headerValue("X-CSRF"));
    }

    @Test
    void aMissingValueTheLoginShouldHaveReturnedStillStopsTheRequest() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE,
                new AuthState(Map.of("other", "x"), Map.of(), Map.of(), 10_000_000, 1_000));
        provider(List.of(), List.of(jsonRule("t", "token")), 3_600L);

        handler.handleHttpRequestToBeSent(request(1, List.of()));

        assertTrue(spoofed.getLast().contains("has no value"), spoofed.toString());
    }

    @Test
    void aRolledSessionTokenRestartsTheTtlButACsrfTokenDoesNot() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        provider(List.of(headerRule("X-CSRF", "{{auth.csrf}}", AuthInjectionMode.OVERRIDE)),
                List.of(jsonRule("t", "token"), jsonRule("c", "csrf")), 300);
        now.set(9_999_000);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        handler.handleHttpResponseReceived(response(1, sent, 200, "{\"c\":\"csrf\"}"));
        assertEquals(10_000_000, expiresAt());

        sent = handler.handleHttpRequestToBeSent(request(2, List.of())).request();
        handler.handleHttpResponseReceived(response(2, sent, 200, "{\"t\":\"rolled\"}"));
        assertEquals(9_999_000 + 300_000, expiresAt());

        now.set(10_000_001);
        assertEquals("token=rolled", handler.handleHttpRequestToBeSent(request(3, List.of())).request().headerValue("Cookie"));
        assertEquals(0, loginRuns.get());
    }

    @Test
    void aCsrfTokenFromAResponseGoesIntoTheNextRequestAndALoginForgetsIt() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        accessRepository.saveAuthProvider(accessRepository.authProvider("provider").orElseThrow()
                .withCsrf(new CsrfFields(true, List.of("X-CSRF-Token"))));
        List<HttpHeader> captured = List.of(header("X-CSRF-Token", "captured"));

        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, captured)).request();
        assertEquals("captured", sent.headerValue("X-CSRF-Token"), "nothing known yet: sent as written");
        assertEquals(1, entries(CorestraLog.Level.WARN, "CSRF field sent as written").size(), log.snapshot().toString());
        handler.handleHttpResponseReceived(response(1, sent, 200, "<meta name=\"csrf-token\" content=\"t1\">"));

        sent = handler.handleHttpRequestToBeSent(request(2, captured)).request();
        assertEquals("t1", sent.headerValue("X-CSRF-Token"));

        handler.handleHttpResponseReceived(response(2, sent, 401, "<meta name=\"csrf-token\" content=\"login-page\">"));
        assertEquals("captured", resent.getFirst().headerValue("X-CSRF-Token"), "the token of the lost session is not used again");
        assertEquals("captured", handler.handleHttpRequestToBeSent(request(3, captured)).request().headerValue("X-CSRF-Token"),
                "a session-lost page brings no token");
    }

    @Test
    void csrfFieldsStayAsWrittenWhileTheProviderSwitchIsOff() {
        CorestraSessionHttpHandler handler = linkedHandler(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        HttpRequest sent = handler.handleHttpRequestToBeSent(request(1, List.of())).request();
        handler.handleHttpResponseReceived(response(1, sent, 200, "<meta name=\"csrf-token\" content=\"t1\">"));
        assertEquals("wrong", handler.handleHttpRequestToBeSent(request(2, List.of(header("X-CSRF-Token", "wrong"))))
                .request().headerValue("X-CSRF-Token"));
    }
}
