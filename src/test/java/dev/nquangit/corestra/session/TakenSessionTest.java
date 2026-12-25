package dev.nquangit.corestra.session;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.*;
import dev.nquangit.corestra.auth.runtime.*;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.variable.RenderMode;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** A session taken from a browser request, stored for an Auth Profile and used by its Session profile. */
class TakenSessionTest {
    private long now = 1_000_000L;
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository repository = new SessionProfileRepository();
    private final AuthManager auth = new AuthManager(access, (flow, actor, provider, env, purpose, mode) ->
            AuthFlowRunResult.executed(false, "login failed", 500, Map.of(), "HTTP/1.1 500 Error\n\n{}", List.of()),
            new AuthRuleEvaluator(), clock());
    private final SessionManager manager = new SessionManager(repository, List::of,
            TestFlowEngineFactory.withHttpClient(request -> { throw new AssertionError("no send"); }),
            new ExtractionService(), clock(), access, auth, new AuthInjectionRuleRenderer());

    @Test
    void isUsedWithoutLoginUntilTheTargetRefusesIt() {
        for (AuthFallbackPolicy policy : AuthFallbackPolicy.values()) {
            setup("", policy);
            take("s1");
            now += 86_400_000L; // the provider's TTL (300 s) says when to log in again: nothing here can
            assertFalse(ensure().failed(), policy + ": " + ensure().reason());
            SessionInjectionPlan plan = plan();
            assertEquals("", plan.notReady(), policy.name());
            assertEquals(List.of("s1"), plan.rules().stream().map(rule -> rule.staticValue()).toList(), policy.name());
        }
    }

    @Test
    void replacesTheSessionAsALoginDoes() {
        setup("login", AuthFallbackPolicy.LOGIN_ONLY);
        access.saveAuthProfile(alice(new AuthState(Map.of("sid", "old", "refreshToken", "r"), Map.of(), Map.of(), 1L, 1L)));
        assertFalse(plan().notReady().isEmpty(), "the login fails, so the Session profile backs off");
        assertTrue(manager.health("s").isPresent());
        long generation = manager.authenticationGeneration("s"), epoch = auth.authenticationEpoch("alice");

        AuthProfile saved = take("new");

        assertEquals(Map.of("sid", "new", "refreshToken", "r"), saved.state().variables());
        assertEquals(now + 300_000L, saved.state().expiresAtEpochMillis(), "a provider that logs in keeps its TTL");
        assertTrue(manager.authenticationGeneration("s") > generation);
        assertTrue(auth.authenticationEpoch("alice") > epoch);
        assertTrue(manager.health("s").isEmpty(), "the backoff ends");
        assertTrue(manager.lastAuthChange("s").orElseThrow().toString().contains("GET shop.test/me"));
        assertEquals("", plan().notReady());
    }

    @Test
    void expiredSessionSaysToTakeItAgain() {
        setup("", AuthFallbackPolicy.LOGIN_ONLY);
        access.saveAuthProfile(alice(new AuthState(Map.of("sid", "old"), Map.of(), Map.of(), now - 1, 1L)));

        assertTrue(ensure().failed());
        assertTrue(ensure().reason().contains("Take session for"), ensure().reason());
        assertTrue(plan().notReady().contains("Take session for"), plan().notReady());
        assertTrue(manager.health("s").isEmpty(), "no login was tried, so nothing backs off");
        SessionBindingException refused = assertThrows(SessionBindingException.class,
                () -> manager.prepareBoundSession("s", LinkedSessionAuthTest.context()));
        assertTrue(refused.getMessage().contains("Take session for"), refused.getMessage());
    }

    @Test
    void refusedSessionSaysToTakeItAgainAndIsKept() {
        for (AuthFallbackPolicy policy : AuthFallbackPolicy.values()) {
            for (AuthRetryPolicy retry : AuthRetryPolicy.values()) {
                setup("", "", policy, retry);
                take("s1");
                LiveAuthRecovery recovery = refused(manager.authenticationGeneration("s"));
                assertTrue(recovery.message().contains("Take session for"), recovery.message());
                assertEquals("", plan().notReady(), "a 401 may be a correct denial: the session is kept, " + policy + " " + retry);
                assertTrue(manager.health("s").isEmpty(), "nothing can log in, so nothing backs off");
            }
        }
    }

    @Test
    void lateRefusalOfTheOldSessionSaysNothingAboutTheNewOne() {
        setup("", AuthFallbackPolicy.MANUAL_ONLY);
        take("s1");
        long old = manager.authenticationGeneration("s");
        take("s2");
        assertFalse(refused(old).message().contains("Take session for"));
        assertTrue(refused(manager.authenticationGeneration("s")).message().contains("Take session for"));
    }

    @Test
    void refreshFlowStillRunsForAnExpiredManualOnlySession() {
        setup("", "refresh", AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.REFRESH_AND_RETRY_ONCE);
        access.saveAuthProfile(alice(new AuthState(Map.of("sid", "old"), Map.of(), Map.of(), now - 1, 1L)));
        assertFalse(ensure().failed(), "sent as before: the target's 401 starts the refresh");
        assertEquals(LiveAuthRecovery.Outcome.FAILED, refused(manager.authenticationGeneration("s")).outcome(), "the refresh ran (and failed here)");
    }

    @Test
    void keepAliveThatFindsTheSessionExpiredSaysToTakeItAgain() {
        access.saveAuthProvider(new AuthProvider("p", "Shop", "", true, "", "", "", List.of(), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 0L, new AuthKeepAliveConfig("ping", List.of(),
                List.of(new AuthFailureRule("x", "500", true, AuthRuleType.STATUS_CODE, "500", "")))));
        access.saveAuthProfile(alice(AuthState.empty()));
        take("s1");
        assertTrue(ensure().failed());
        assertTrue(ensure().reason().contains("Take session for"), ensure().reason());
    }

    private LiveAuthRecovery refused(long generation) {
        return manager.recoverFromLiveFailure("s", generation, 401, "HTTP/1.1 401 Unauthorized\r\n\r\n",
                new LiveAuthRecovery.Request("PROXY", "GET", "/me", 1));
    }

    @Test
    void profileWithoutASessionProfileIsStoredToo() {
        setup("", AuthFallbackPolicy.MANUAL_ONLY);
        repository.deleteProfile("s");
        assertEquals("s1", take("s1").state().variables().get("sid"));
        assertThrows(IllegalStateException.class, () -> manager.takeSession("gone", AuthState.empty(), "x"));
    }

    private AuthProfile take(String sid) {
        return manager.takeSession("alice", new AuthState(Map.of("sid", sid), Map.of(), Map.of(), 0L, 0L), "GET shop.test/me");
    }

    private AuthEnsureResult ensure() {
        return auth.ensureAuth("alice", "", Map.of(), RenderMode.STRICT);
    }

    private SessionInjectionPlan plan() {
        return manager.prepareInjectionRules(repository.profile("s").orElseThrow(), LinkedSessionAuthTest.context());
    }

    private void setup(String loginFlow, AuthFallbackPolicy policy) {
        setup(loginFlow, "", policy, AuthRetryPolicy.NO_RETRY);
    }

    private void setup(String loginFlow, String refreshFlow, AuthFallbackPolicy policy, AuthRetryPolicy retry) {
        access.saveAuthProvider(new AuthProvider("p", "Shop", "", true, loginFlow, refreshFlow, "",
                List.of(new AuthInjectionRule("r", "Sid", true, AuthInjectionLocation.COOKIE, "sid", "{{auth.sid}}", AuthInjectionMode.OVERRIDE)),
                List.of(), AuthFailureRule.defaultSessionLost(), policy, retry, 300L));
        access.saveAuthProfile(alice(AuthState.empty()));
        repository.saveProfile(new SessionProfile("s", "Alice", true, false, SessionScope.custom(List.of()), "alice",
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
    }

    private static AuthProfile alice(AuthState state) {
        return new AuthProfile("alice", "Alice", "USER", "p", Map.of(), state, true);
    }

    private Clock clock() {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now); }
        };
    }
}
