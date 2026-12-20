package dev.nquangit.corestra.session;

import dev.nquangit.corestra.auth.*;
import dev.nquangit.corestra.auth.runtime.*;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.http.extract.ExtractionService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SessionActionTest {
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(61_000), ZoneOffset.UTC);

    @Test
    void manualRefreshRunsOnlyTheRefreshFlowAndNeverFallsBackToLogin() {
        Fixture f = new Fixture(true);
        f.failing.add(AuthFlowPurpose.REFRESH);
        SessionAuthenticationResult result = f.manager.run("s", SessionAction.REFRESH);
        assertEquals(SessionAuthenticationResult.Outcome.FAILED, result.outcome());
        assertEquals(List.of(AuthFlowPurpose.REFRESH), f.runs);
        assertEquals("old", f.token());
    }

    @Test
    void manualRefreshUpdatesStateAndInvalidatesOlderResponses() {
        Fixture f = new Fixture(true);
        long before = f.generation();
        assertTrue(f.manager.run("s", SessionAction.REFRESH).succeeded());
        assertEquals("refresh-token", f.token());
        assertTrue(f.generation() > before);
    }

    @Test
    void manualLoginIgnoresTheFallbackPolicy() {
        Fixture f = new Fixture(true);
        assertTrue(f.manager.run("s", SessionAction.LOGIN).succeeded());
        assertEquals(List.of(AuthFlowPurpose.LOGIN), f.runs);
        assertEquals("login-token", f.token());
    }

    @Test
    void failedValidationOnlyReportsAndLeavesStateAlone() {
        Fixture f = new Fixture(true);
        f.failing.add(AuthFlowPurpose.VALIDATE);
        long before = f.generation();
        SessionAuthenticationResult result = f.manager.run("s", SessionAction.VALIDATE);
        assertEquals(SessionAuthenticationResult.Outcome.FAILED, result.outcome());
        assertEquals(List.of(AuthFlowPurpose.VALIDATE), f.runs);
        assertEquals(1_000_000, f.actor().state().expiresAtEpochMillis(), "Validation never expires the state");
        assertEquals(before, f.generation());
    }

    @Test
    void manualKeepAliveThatFindsTheSessionExpiredDoesNotLogIn() {
        Fixture f = new Fixture(true);
        f.failing.add(AuthFlowPurpose.KEEP_ALIVE);
        SessionAuthenticationResult result = f.manager.run("s", SessionAction.KEEP_ALIVE);
        assertEquals(SessionAuthenticationResult.Outcome.FAILED, result.outcome());
        assertEquals(List.of(AuthFlowPurpose.KEEP_ALIVE), f.runs);
    }

    @Test
    void autoRunsTheProviderPolicyEvenWhenStateIsFresh() {
        Fixture f = new Fixture(true);
        f.failing.add(AuthFlowPurpose.VALIDATE);
        f.failing.add(AuthFlowPurpose.REFRESH);
        assertTrue(f.manager.run("s", SessionAction.AUTO).succeeded());
        assertEquals(List.of(AuthFlowPurpose.VALIDATE, AuthFlowPurpose.REFRESH, AuthFlowPurpose.LOGIN), f.runs);
    }

    @Test
    void expireNowKeepsValuesAndMakesTheNextRequestAuthenticate() {
        Fixture f = new Fixture(true);
        long before = f.generation();
        assertTrue(f.manager.run("s", SessionAction.EXPIRE_NOW).succeeded());
        assertEquals("old", f.token());
        assertEquals(61_000, f.actor().state().expiresAtEpochMillis());
        assertTrue(f.generation() > before);
        assertTrue(f.runs.isEmpty(), "Expiring sends nothing");
    }

    @Test
    void clearEmptiesTheState() {
        Fixture f = new Fixture(true);
        assertTrue(f.manager.run("s", SessionAction.CLEAR).succeeded());
        assertTrue(f.actor().state().variables().isEmpty());
    }

    @Test
    void availabilityNamesWhatIsMissing() {
        Fixture f = new Fixture(false);
        Map<SessionAction, String> problems = f.manager.actionProblems("s");
        assertEquals(Set.of(SessionAction.REFRESH, SessionAction.VALIDATE, SessionAction.KEEP_ALIVE), problems.keySet());
        assertTrue(problems.get(SessionAction.REFRESH).contains("refresh flow"));
        assertTrue(problems.get(SessionAction.KEEP_ALIVE).contains("Keep-alive is not enabled"));
        SessionAuthenticationResult skipped = f.manager.run("s", SessionAction.REFRESH);
        assertTrue(skipped.skipped());
        assertTrue(f.runs.isEmpty());
    }

    @Test
    void refreshNeedsExistingState() {
        Fixture f = new Fixture(true);
        f.manager.run("s", SessionAction.CLEAR);
        assertTrue(f.manager.actionProblems("s").containsKey(SessionAction.REFRESH));
    }

    @Test
    void standaloneProfilesOnlyOfferLoginAndStateActions() {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(new SessionProfile("std", "std", true, false, SessionScope.custom(List.of()),
                "", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                new SessionState(Map.of("t", "v"), 1_000, 1_000_000, 1_000), List.of(), List.of()));
        SessionManager manager = new SessionManager(repository, List::of,
                TestFlowEngineFactory.withHttpClient(req -> { throw new AssertionError("no send"); }),
                new ExtractionService(), CLOCK);
        Set<SessionAction> blocked = manager.actionProblems("std").keySet();
        assertEquals(EnumSet.of(SessionAction.REFRESH, SessionAction.VALIDATE, SessionAction.KEEP_ALIVE,
                SessionAction.LOGIN, SessionAction.AUTO), blocked, "No auth flow configured");
        assertTrue(manager.run("std", SessionAction.EXPIRE_NOW).succeeded());
        assertEquals(61_000, repository.profile("std").orElseThrow().state().expiresAtEpochMillis());
        assertEquals("v", repository.profile("std").orElseThrow().state().values().get("t"));
    }

    @Test
    void authProfileActionsGoThroughTheLinkedSessionProfile() {
        Fixture f = new Fixture(true);
        assertTrue(f.manager.runForAuthProfile("alice", SessionAction.LOGIN).succeeded());
        assertEquals(List.of(AuthFlowPurpose.LOGIN), f.runs);
        assertTrue(f.manager.authProfileActionProblems("alice").isEmpty());
    }

    private static final class Fixture {
        final SessionProfileRepository repository = new SessionProfileRepository();
        final InMemoryAccessRepository access = new InMemoryAccessRepository();
        final List<AuthFlowPurpose> runs = new ArrayList<>();
        final Set<AuthFlowPurpose> failing = EnumSet.noneOf(AuthFlowPurpose.class);
        final SessionManager manager;

        Fixture(boolean allFlows) {
            AuthKeepAliveConfig keepAlive = allFlows ? new AuthKeepAliveConfig("keep", List.of(
                    new AuthSuccessRule("alive", "Alive", true, AuthRuleType.STATUS_CODE, "200", "")), List.of(
                    new AuthFailureRule("expired", "Expired", true, AuthRuleType.STATUS_CODE, "401", "")))
                    : AuthKeepAliveConfig.disabled();
            access.saveAuthProvider(new AuthProvider("provider", "Provider", "", true, "login",
                    allFlows ? "refresh" : "", allFlows ? "validate" : "",
                    List.of(), List.of(), List.of(), AuthFallbackPolicy.VALIDATE_THEN_REFRESH_THEN_LOGIN,
                    AuthRetryPolicy.NO_RETRY, 180L, keepAlive));
            access.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", "provider", Map.of(),
                    new AuthState(Map.of("token", "old"), Map.of(), Map.of(), 1_000_000, 1_000), true));
            repository.saveProfile(new SessionProfile("s", "s", true, false, SessionScope.custom(List.of()),
                    "alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                    new SessionState(Map.of(), 1_000, 1_000_000, 1_000), List.of(), List.of()));
            AuthManager auth = new AuthManager(access, (flowId, actor, provider, env, purpose, mode) -> {
                runs.add(purpose);
                boolean ok = !failing.contains(purpose);
                int status = ok ? 200 : 401;
                Map<String, String> extracted = ok && (purpose == AuthFlowPurpose.LOGIN || purpose == AuthFlowPurpose.REFRESH)
                        ? Map.of("token", purpose.name().toLowerCase() + "-token") : Map.of();
                return AuthFlowRunResult.executed(purpose == AuthFlowPurpose.KEEP_ALIVE || ok, "ran", status, extracted,
                        "HTTP/1.1 " + status + "\r\n\r\n", List.of());
            }, new AuthRuleEvaluator(), CLOCK);
            manager = new SessionManager(repository, List::of,
                    TestFlowEngineFactory.withHttpClient(req -> { throw new AssertionError("No standalone login"); }),
                    new ExtractionService(), CLOCK, access, auth, new AuthInjectionRuleRenderer());
        }

        AuthProfile actor() {
            return access.authProfile("alice").orElseThrow();
        }

        String token() {
            return actor().state().variables().get("token");
        }

        long generation() {
            return manager.authenticationGeneration("s");
        }
    }
}
