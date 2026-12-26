package dev.nquangit.corestra.integration;

import burp.api.montoya.core.ToolSource;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.handler.HttpRequestToBeSent;
import burp.api.montoya.http.handler.HttpResponseReceived;
import burp.api.montoya.http.handler.RequestAction;
import burp.api.montoya.http.handler.RequestToBeSentAction;
import burp.api.montoya.http.handler.ResponseReceivedAction;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** CSRF tokens in live Burp traffic: which session learns them, which request gets them, and what the user is told. */
@ResourceLock("MontoyaObjectFactory")
class CsrfLiveTrafficTest {
    private static final String APP = "app.test";
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(61_000), ZoneOffset.UTC);

    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository repository = new SessionProfileRepository();
    private final CorestraLog log = new CorestraLog();
    private final SessionDecisions decisions = new SessionDecisions();
    private final List<HttpRequest> resent = new ArrayList<>();
    private String resendAnswer = "HTTP/1.1 200 OK\r\n\r\n";
    private int logins;
    private int lastId;
    private ToolType tool = ToolType.PROXY;
    private HttpResponse shown;
    private MontoyaObjectFactory previousFactory;
    private SessionManager manager;
    private CorestraSessionHttpHandler handler;

    @BeforeEach
    void setUp() {
        previousFactory = ObjectFactoryLocator.FACTORY;
        MontoyaObjectFactory messages = ManualTestMessages.factory();
        ObjectFactoryLocator.FACTORY = ManualTestMessages.proxy(MontoyaObjectFactory.class, (p, m, a) -> switch (m.getName()) {
            case "requestResult" -> ManualTestMessages.proxy(RequestToBeSentAction.class, (q, n, b) -> switch (n.getName()) {
                case "request" -> a.length == 4 ? a[1] : a[0];
                case "action" -> a.length == 4 ? a[0] : RequestAction.CONTINUE;
                default -> null;
            });
            case "responseResult" -> ManualTestMessages.proxy(ResponseReceivedAction.class,
                    (q, n, b) -> n.getName().equals("response") ? a[0] : null);
            default -> Proxy.getInvocationHandler(messages).invoke(messages, m, a);
        });
        CorestraLog.install(log);
        provider(List.of(), List.of(), new CsrfFields(true, CsrfFields.COMMON));
        AuthManager auth = new AuthManager(access, (flowId, actor, p, env, purpose, mode) ->
                AuthFlowRunResult.executed(true, "ok", 200, Map.of("token", actor.id() + "-login" + ++logins), "", List.of()),
                new AuthRuleEvaluator(), CLOCK);
        manager = new SessionManager(repository, List::of, TestFlowEngineFactory.withHttpClient(r -> { throw new AssertionError("extra request"); }),
                new ExtractionService(), CLOCK, access, auth, new AuthInjectionRuleRenderer());
        for (String user : List.of("Alice", "Bob")) {
            String id = user.toLowerCase();
            access.saveAuthProfile(new AuthProfile(id, user, "USER", "provider", Map.of(),
                    new AuthState(Map.of("token", id), Map.of(), Map.of(), 10_000_000, 1_000), true));
            manager.createLinkedProfile(id, user, true).orElseThrow();
        }
        handler = new CorestraSessionHttpHandler(manager, new InjectionService());
        handler.setDecisions(decisions);
        handler.setRetrySender(request -> { resent.add(request); return ManualTestMessages.response(resendAnswer); });
    }

    @AfterEach
    void restore() {
        ObjectFactoryLocator.FACTORY = previousFactory;
        CorestraLog.install(null);
    }

    // ── who gets which token ────────────────────────────────────────────────

    @Test
    void aliceAndBobOnTheSameHostEachSendOnlyTheirOwnToken() {
        visit("Alice", APP, "of-alice");
        assertEquals("_token=old", save("Bob", APP, "_token=old").bodyToString(), "Bob has no token yet: Alice's must not stand in");

        visit("Bob", APP, "of-bob");
        assertEquals("_token=of-alice", save("Alice", APP, "_token=old").bodyToString(), "Bob's newer token is not Alice's");
        assertEquals("_token=of-bob", save("Bob", APP, "_token=old").bodyToString());
    }

    @Test
    void aProfileBoundToAnotherUserSendsThatUsersToken() {
        visit("Alice", APP, "of-alice");
        visit("Bob", APP, "of-bob");
        manager.bind(profileId("alice"), profileId("bob"));

        HttpRequest sent = save("Alice", APP, "_token=old");

        assertEquals("token=bob", sent.headerValue("Cookie"));
        assertEquals("_token=of-bob", sent.bodyToString());
    }

    @Test
    void aTokenOfOneHostNeverGoesToAnother() {
        visit("Alice", APP, "of-app");
        assertEquals("_token=old", save("Alice", "other.test", "_token=old").bodyToString());
        visit("Alice", "other.test", "of-other");
        assertEquals("_token=of-other", save("Alice", "other.test", "_token=old").bodyToString());
        assertEquals("_token=of-app", save("Alice", APP, "_token=old").bodyToString());
    }

    @ParameterizedTest
    @EnumSource(value = SessionAction.class, names = {"LOGIN", "REFRESH"})
    void aLoginOrRefreshForgetsTheTokensOfTheOldSession(SessionAction action) {
        visit("Alice", APP, "of-old-session");
        assertTrue(manager.run(profileId("alice"), action).succeeded());

        HttpRequest sent = save("Alice", APP, "_token=old");

        assertEquals("token=alice-login1", sent.headerValue("Cookie"));
        assertEquals("_token=old", sent.bodyToString());
    }

    @Test
    void aLateResponseToARequestOfTheOldSessionTeachesNothingAndKeepsTheNewSessionsToken() {
        HttpRequest first = send("Alice", APP, "GET /form HTTP/1.1\r\n\r\n");
        int firstId = lastId;
        HttpRequest second = send("Alice", APP, "GET /form HTTP/1.1\r\n\r\n");
        int secondId = lastId;
        manager.run(profileId("alice"), SessionAction.LOGIN);

        receive(firstId, first, page("of-old-session"));
        assertEquals("_token=old", save("Alice", APP, "_token=old").bodyToString());

        visit("Alice", APP, "of-new-session");
        receive(secondId, second, page("of-old-session"));
        assertEquals("_token=of-new-session", save("Alice", APP, "_token=old").bodyToString());
    }

    // ── what changes in the request ─────────────────────────────────────────

    @Test
    void everyFieldTheRequestHasIsReplacedAndTheRestStaysByteForByte() {
        tool = ToolType.REPEATER; // a browser's own query token stays
        visit("Alice", APP, "new");

        HttpRequest form = send("Alice", APP, "POST /save?a=%20x&_token=old&b HTTP/1.1\r\nX-CSRF-Token: old\r\n"
                + "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: 28\r\n\r\nn=%C3%A9+1&_token=old&empty=");
        assertEquals("/save?a=%20x&_token=new&b", form.path());
        assertEquals("new", form.headerValue("X-CSRF-Token"));
        assertEquals("n=%C3%A9+1&_token=new&empty=", form.bodyToString());

        HttpRequest json = send("Alice", APP, "PUT /api HTTP/1.1\r\nContent-Type: application/json\r\n\r\n{ \"n\" : 1.0, \"_token\" : \"old\" }");
        assertEquals("{ \"n\" : 1.0, \"_token\" : \"new\" }", json.bodyToString());

        String upload = "--b\r\nContent-Disposition: form-data; name=\"_token\"\r\n\r\n%s\r\n--b--\r\n";
        HttpRequest multipart = send("Alice", APP, "POST /up HTTP/1.1\r\nContent-Type: multipart/form-data; boundary=b\r\nContent-Length: 1\r\n\r\n"
                + upload.formatted("a-longer-old-one"));
        assertEquals(upload.formatted("new"), multipart.bodyToString());
        assertEquals(String.valueOf(upload.formatted("new").length()), multipart.headerValue("Content-Length"));
    }

    @Test
    void aRequestWithoutACsrfFieldGetsNoneAndNothingExtraIsSent() {
        visit("Alice", APP, "new");
        HttpRequest sent = save("Alice", APP, "name=x");
        assertEquals("name=x", sent.bodyToString());
        assertEquals("/save", sent.path());
        assertEquals(List.of("Content-Type", "Cookie"), sent.headers().stream().map(h -> h.name()).sorted().toList());
        assertEquals(0, warnings());
        assertTrue(resent.isEmpty());
        assertEquals(0, logins);
    }

    @Test
    void aTypedPlaceholderWinsOverTheLearnedToken() {
        visit("Alice", APP, "learned");
        assertEquals("_token=alice", save("Alice", APP, "_token={{auth.token}}").bodyToString());
    }

    @Test
    void anInjectionRuleWinsOverTheLearnedToken() {
        provider(List.of(rule(AuthInjectionLocation.HEADER, "X-CSRF-Token", "rule-{{auth.token}}")), List.of(), on());
        visit("Alice", APP, "learned");
        HttpRequest sent = send("Alice", APP, "GET /api HTTP/1.1\r\nX-CSRF-Token: old\r\n\r\n");
        assertEquals(List.of("rule-alice"), sent.headers().stream().filter(h -> h.name().equals("X-CSRF-Token")).map(h -> h.value()).toList());
    }

    @Test
    void theTokenOfAPageStillOpenIsKeptAndSaysNothing() {
        visit("Alice", APP, "first-tab");
        visit("Alice", APP, "second-tab");

        assertEquals("_token=first-tab", save("Alice", APP, "_token=first-tab").bodyToString());

        assertEquals(List.of("token"), decisions.snapshot().getFirst().rules());
        assertEquals(List.of(), decisions.snapshot().getFirst().skipped());
        assertEquals(0, warnings());
        tool = ToolType.REPEATER;
        assertEquals("_token=second-tab", save("Alice", APP, "_token=first-tab").bodyToString(), "sent once already: replaced");
    }

    @Test
    void theSameOpenPageTokenInAHeaderAndTheBodyIsKeptInBoth() {
        visit("Alice", APP, "first-tab");
        visit("Alice", APP, "second-tab");

        HttpRequest sent = send("Alice", APP, "POST /save HTTP/1.1\r\nX-CSRF-Token: first-tab\r\n"
                + "Content-Type: application/x-www-form-urlencoded\r\n\r\n_token=first-tab");

        assertEquals("first-tab | _token=first-tab", sent.headerValue("X-CSRF-Token") + " | " + sent.bodyToString());
    }

    // ── what the user is told ───────────────────────────────────────────────

    @Test
    void theDecisionListsAReplacementAmongItsRulesAndAMissingTokenAsSkipped() {
        save("Alice", APP, "_token=old");
        SessionDecisions.Decision unknown = decisions.snapshot().getFirst();
        assertEquals(List.of("token"), unknown.rules());
        assertEquals(1, unknown.skipped().size(), unknown.toString());
        assertTrue(unknown.skipped().getFirst().startsWith("CSRF _token: no token seen yet on app.test"), unknown.toString());
        assertEquals(1, warnings());

        visit("Alice", APP, "new");
        save("Alice", APP, "_token=old");
        SessionDecisions.Decision replaced = decisions.snapshot().getFirst();
        assertEquals(List.of("CSRF _token from /form", "token"), replaced.rules());
        assertEquals(List.of(), replaced.skipped());
        assertEquals(1, warnings(), "no new warning");
    }

    // ── when nothing may happen ─────────────────────────────────────────────

    @Test
    void whileTheSwitchIsOffNothingIsReplacedAndNothingLearned() {
        visit("Alice", APP, "before");
        provider(List.of(), List.of(), CsrfFields.disabled());
        assertEquals("_token=old", save("Alice", APP, "_token=old").bodyToString());
        visit("Alice", APP, "while-off");
        assertEquals(0, warnings());

        provider(List.of(), List.of(), on());
        assertNotEquals("_token=while-off", save("Alice", APP, "_token=old").bodyToString());
    }

    @Test
    void aStandaloneProfileNeitherLearnsNorReplaces() {
        SessionProfile alice = repository.profile(profileId("alice")).orElseThrow();
        repository.saveProfile(new SessionProfile(alice.id(), alice.name(), true, false, alice.scope(), "", alice.authConfig(),
                alice.scheduler(), alice.state(), List.of(), List.of()));
        visit("Alice", APP, "new");
        assertEquals("_token=old", save("Alice", APP, "_token=old").bodyToString());
        assertEquals("Alice", decisions.snapshot().getFirst().profile(), "the profile did handle it");
        assertEquals(0, warnings());
    }

    @Test
    void aDisabledProviderNeitherLearnsNorReplaces() {
        visit("Alice", APP, "before");
        AuthProvider on = access.authProvider("provider").orElseThrow().withLiveResend(sendAnyway());
        access.saveAuthProvider(withEnabled(on, false));
        assertEquals("_token=old", save("Alice", APP, "_token=old").bodyToString());
        visit("Alice", APP, "while-off");
        access.saveAuthProvider(on);
        assertEquals("_token=before", save("Alice", APP, "_token=old").bodyToString());
    }

    @Test
    void aRequestSentAnywayAsTheCapturedUserNeitherGetsNorTeachesTheSessionsToken() {
        access.saveAuthProvider(access.authProvider("provider").orElseThrow().withLiveResend(sendAnyway()));
        visit("Alice", APP, "of-alice");
        AuthProfile alice = access.authProfile("alice").orElseThrow();
        access.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", "provider", Map.of(), alice.state(), false));

        HttpRequest sent = send("Alice", APP, "POST /save HTTP/1.1\r\nCookie: token=mallory\r\n"
                + "Content-Type: application/x-www-form-urlencoded\r\n\r\n_token=of-mallory");
        assertEquals("token=mallory", sent.headerValue("Cookie"));
        assertEquals("_token=of-mallory", sent.bodyToString(), "Alice's token must not go out with Mallory's cookie");
        receive(lastId, sent, page("next-of-mallory"));

        access.saveAuthProfile(alice);
        assertEquals("_token=of-alice", save("Alice", APP, "_token=old").bodyToString(), "Mallory's page must not teach Alice");
    }

    @Test
    void whileLiveSessionHandlingIsPausedNothingIsReplacedAndNothingLearned() {
        visit("Alice", APP, "before");
        boolean[] paused = {true};
        handler.setLivePaused(() -> paused[0]);
        HttpRequest sent = save("Alice", APP, "_token=old");
        assertEquals("_token=old", sent.bodyToString());
        assertFalse(sent.hasHeader("Cookie"));
        visit("Alice", APP, "while-paused");

        paused[0] = false;
        assertEquals("_token=before", save("Alice", APP, "_token=old").bodyToString());
    }

    @Test
    void aRequestNoProfileMatchesIsUntouchedAndTeachesNobody() {
        repository.saveProfile(repository.profile(SessionProfile.GENERAL_ID).orElseGet(SessionProfile::general).withEnabled(false));
        visit("Alice", APP, "of-alice");
        String raw = "POST /save HTTP/1.1\r\nContent-Type: application/x-www-form-urlencoded\r\n\r\n_token=old";

        HttpRequest sent = send(null, APP, raw);
        assertEquals("_token=old", sent.bodyToString());
        assertNull(decisions.snapshot().getFirst().profile());
        receive(lastId, sent, page("of-nobody"));

        assertEquals("_token=of-alice", save("Alice", APP, "_token=old").bodyToString());
    }

    // ── re-login ────────────────────────────────────────────────────────────

    @Test
    void theResendAfterAReloginCarriesTheNewSessionsTokenOnceKnownAndTheWrittenOneBefore() {
        access.saveAuthProvider(access.authProvider("provider").orElseThrow().withLiveResend(new LiveResendPolicy(List.of("*"), "/logout")));
        visit("Alice", APP, "of-old-session");
        HttpRequest first = save("Alice", APP, "_token=written-1");
        int firstId = lastId;
        HttpRequest second = save("Alice", APP, "_token=written-2");
        int secondId = lastId;
        assertEquals("_token=of-old-session", second.bodyToString());

        resendAnswer = page("of-new-session");
        receive(firstId, first, "HTTP/1.1 401 Unauthorized\r\n\r\n");
        receive(secondId, second, "HTTP/1.1 401 Unauthorized\r\n\r\n");

        assertEquals(1, logins);
        assertEquals(List.of("token=alice-login1", "token=alice-login1"), resent.stream().map(r -> r.headerValue("Cookie")).toList());
        assertEquals(List.of("_token=written-1", "_token=of-new-session"), resent.stream().map(HttpRequest::bodyToString).toList());
    }

    @Test
    void aSessionTokenRolledByLiveTrafficKeepsTheCsrfTokenOfTheSameResponse() {
        provider(List.of(), List.of(new ExtractRule("t", "t", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.HEADER,
                "X-Rolled", "token", List.of())), on());
        HttpRequest request = send("Alice", APP, "GET /form HTTP/1.1\r\n\r\n");
        receive(lastId, request, page("new").replace("\r\n\r\n", "\r\nX-Rolled: rolled\r\n\r\n"));

        HttpRequest sent = save("Alice", APP, "_token=old");

        assertEquals("token=rolled", sent.headerValue("Cookie"));
        assertEquals("_token=new", sent.bodyToString());
    }

    // ── sending the user's own value ────────────────────────────────────────

    @Test
    void theKeepHeaderSendsTheFieldsAsWrittenAndNeverReachesTheTarget() {
        tool = ToolType.REPEATER;
        visit("Alice", APP, "learned");
        String raw = "POST /save HTTP/1.1\r\nX-Corestra-Csrf: keep\r\nContent-Type: application/x-www-form-urlencoded\r\n\r\n_token=wrong";
        HttpRequest sent = send("Alice", APP, raw);
        assertEquals("_token=wrong", sent.bodyToString());
        assertFalse(sent.hasHeader("X-Corestra-Csrf"));
        assertTrue(decisions.snapshot().getFirst().rules().toString().contains("sent as written"), decisions.snapshot().toString());

        assertFalse(send(null, APP, raw).hasHeader("X-Corestra-Csrf"));
        provider(List.of(), List.of(), CsrfFields.disabled());
        assertFalse(send("Alice", APP, raw).hasHeader("X-Corestra-Csrf"), "also with the switch off");
    }

    @Test
    void theRepeaterResponseSaysThatAnotherTokenWasSent() {
        tool = ToolType.REPEATER;
        visit("Alice", APP, "learned");
        assertFalse(shown.hasHeader("X-Corestra-Csrf"));
        HttpRequest sent = save("Alice", APP, "_token=wrong");
        receive(lastId, sent, "HTTP/1.1 200 OK\r\n\r\n");
        assertTrue(shown.headerValue("X-Corestra-Csrf").startsWith("replaced _token from "), shown.toString());

        tool = ToolType.PROXY;
        sent = save("Alice", APP, "_token=other");
        receive(lastId, sent, "HTTP/1.1 200 OK\r\n\r\n");
        assertTrue(shown.headerValue("X-Corestra-Csrf").startsWith("replaced _token from "), "an edit in Intercept is replaced as well");
        sent = save("Alice", APP, "_token=learned");
        receive(lastId, sent, "HTTP/1.1 200 OK\r\n\r\n");
        assertFalse(shown.hasHeader("X-Corestra-Csrf"), "the browser's own token: nothing to say");
    }

    @Test
    void theTargetCannotSpeakForCorestra() {
        tool = ToolType.REPEATER;
        HttpRequest sent = send("Alice", APP, "GET / HTTP/1.1\r\n\r\n");
        receive(lastId, sent, "HTTP/1.1 200 OK\r\nX-Corestra-Csrf: replaced _token\r\nx-corestra-csrf: replaced _token\r\n\r\n");
        assertTrue(shown.headers().stream().noneMatch(h -> h.name().equalsIgnoreCase("X-Corestra-Csrf")));
    }

    @Test
    void afterAReloginTheResponseTellsWhatTheSecondSendCarried() {
        access.saveAuthProvider(access.authProvider("provider").orElseThrow().withLiveResend(new LiveResendPolicy(List.of("*"), "/logout")));
        tool = ToolType.REPEATER;
        visit("Alice", APP, "t1");
        HttpRequest sent = save("Alice", APP, "_token=typed");
        assertEquals("_token=t1", sent.bodyToString());
        receive(lastId, sent, "HTTP/1.1 401 Unauthorized\r\n\r\n");
        assertEquals("_token=typed", resent.getFirst().bodyToString());
        assertTrue(shown.headerValue("X-Corestra-Csrf").startsWith("sent as written: _token: no token seen yet"), shown.toString());
        assertTrue(decisions.snapshot().getFirst().relogin().contains("resent; CSRF field sent as written: _token"), decisions.snapshot().toString());
    }

    @Test
    void aRuleForTheCookieOfTheSameNameLeavesTheFieldToTheToken() {
        provider(List.of(rule(AuthInjectionLocation.COOKIE, "__RequestVerificationToken", "{{auth.token}}")), List.of(), on());
        HttpRequest get = send("Alice", APP, "GET /form HTTP/1.1\r\nCookie: __RequestVerificationToken=x\r\n\r\n");
        receive(lastId, get, "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nSet-Cookie: __RequestVerificationToken=of-page\r\n\r\n"
                + "<form action=/save><input name=__RequestVerificationToken value=fresh></form>");
        HttpRequest sent = send("Alice", APP, "POST /save HTTP/1.1\r\nCookie: __RequestVerificationToken=x\r\n"
                + "Content-Type: application/x-www-form-urlencoded\r\n\r\n__RequestVerificationToken=old");
        assertEquals("__RequestVerificationToken=fresh", sent.bodyToString());
        assertTrue(sent.headerValue("Cookie").startsWith("__RequestVerificationToken=alice;"), sent.toString());
        assertFalse(decisions.snapshot().getFirst().rules().toString().contains("which goes with"), "the rule writes that cookie");
    }

    @Test
    void aBrowserRequestKeepsAReceivedTokenThatRepeaterAlreadySent() {
        visit("Alice", APP, "tab");
        save("Alice", APP, "_token=tab");
        visit("Alice", APP, "newer");
        assertEquals("_token=tab", save("Alice", APP, "_token=tab").bodyToString());
        tool = ToolType.REPEATER;
        assertEquals("_token=newer", save("Alice", APP, "_token=tab").bodyToString());
    }

    @Test
    void aFieldAnInjectionRuleWritesIsNotReportedAsMissing() {
        provider(List.of(rule(AuthInjectionLocation.HEADER, "X-CSRF-Token", "rule-{{auth.token}}")), List.of(), on());
        HttpRequest sent = send("Alice", APP, "POST /api HTTP/1.1\r\nX-CSRF-Token: old\r\n\r\n");
        assertEquals("rule-alice", sent.headerValue("X-CSRF-Token"));
        assertEquals(0, warnings());
        assertEquals(List.of(), decisions.snapshot().getFirst().skipped());
    }

    // ── fixtures ────────────────────────────────────────────────────────────

    private static CsrfFields on() { return new CsrfFields(true, CsrfFields.COMMON); }

    private static LiveResendPolicy sendAnyway() {
        return new LiveResendPolicy(List.of("GET"), "/logout").withNotReady(LiveResendPolicy.NotReady.SEND);
    }

    /** Session cookie {@code token} plus {@code extra} rules; 401 = session lost. */
    private void provider(List<AuthInjectionRule> extra, List<ExtractRule> live, CsrfFields csrf) {
        List<AuthInjectionRule> rules = new ArrayList<>(List.of(rule(AuthInjectionLocation.COOKIE, "token", "{{auth.token}}")));
        rules.addAll(extra);
        access.saveAuthProvider(new AuthProvider("provider", "Login", "", true, "login", "refresh", "", rules, List.of(),
                List.of(new AuthFailureRule("401", "401", true, AuthRuleType.STATUS_CODE, "401", "")), AuthFallbackPolicy.LOGIN_ONLY,
                AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, 3_600L, AuthKeepAliveConfig.disabled(), live).withCsrf(csrf));
    }

    private static AuthProvider withEnabled(AuthProvider p, boolean enabled) {
        return new AuthProvider(p.id(), p.name(), p.description(), enabled, p.loginFlowId(), p.refreshFlowId(), p.validateFlowId(),
                p.injectionRules(), p.successRules(), p.failureRules(), p.fallbackPolicy(), p.targetRetryPolicy(), p.stateTtlSeconds(),
                p.keepAlive(), p.liveExtractRules(), p.liveResend(), p.whoami(), p.archived(), p.csrf());
    }

    private static AuthInjectionRule rule(AuthInjectionLocation where, String name, String template) {
        return new AuthInjectionRule(name, name, true, where, name, template, AuthInjectionMode.OVERRIDE);
    }

    private String profileId(String authProfileId) {
        return manager.profiles().stream().filter(p -> authProfileId.equals(p.linkedAuthProfileId())).findFirst().orElseThrow().id();
    }

    private long warnings() {
        return log.snapshot().stream().filter(e -> e.level() == CorestraLog.Level.WARN).count();
    }

    /** {@code user} opens a page whose form posts to /save with {@code token}. */
    private void visit(String user, String host, String token) {
        HttpRequest request = send(user, host, "GET /form HTTP/1.1\r\n\r\n");
        receive(lastId, request, page(token));
    }

    private static String page(String token) {
        return "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n\r\n<form action='/save'><input name='_token' value='" + token
                + "'></form><meta name='csrf-token' content='" + token + "'>";
    }

    private HttpRequest save(String user, String host, String body) {
        return send(user, host, "POST /save HTTP/1.1\r\nContent-Type: application/x-www-form-urlencoded\r\n\r\n" + body);
    }

    /** What leaves Burp for {@code raw} sent as {@code user} (null = nobody named). */
    private HttpRequest send(String user, String host, String raw) {
        HttpRequest request = ManualTestMessages.parse(ManualTestMessages.service(host, 443, true),
                user == null ? raw : raw.replaceFirst("\r\n", "\r\n" + SessionManager.ACTOR_HEADER + ": " + user + "\r\n"));
        int id = ++lastId;
        ToolSource proxy = ManualTestMessages.proxy(ToolSource.class, (p, m, a) -> tool);
        RequestToBeSentAction action = handler.handleHttpRequestToBeSent(ManualTestMessages.proxy(HttpRequestToBeSent.class,
                (p, m, a) -> switch (m.getName()) {
                    case "messageId" -> id;
                    case "toolSource" -> proxy;
                    default -> Proxy.getInvocationHandler(request).invoke(request, m, a);
                }));
        assertEquals(RequestAction.CONTINUE, action.action());
        return action.request();
    }

    private void receive(int id, HttpRequest sent, String raw) {
        HttpResponse response = ManualTestMessages.response(raw);
        shown = handler.handleHttpResponseReceived(ManualTestMessages.proxy(HttpResponseReceived.class, (p, m, a) -> switch (m.getName()) {
            case "messageId" -> id;
            case "initiatingRequest" -> sent;
            default -> Proxy.getInvocationHandler(response).invoke(response, m, a);
        })).response();
    }
}
