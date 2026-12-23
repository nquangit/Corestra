package dev.nquangit.corestra.session;

import burp.api.montoya.http.message.responses.HttpResponse;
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
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.inject.InjectionService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LinkedSessionAuthTest {
    @Test
    void aValidActorBehindAnEmptySessionMarkerIsNotReportedAsALogin() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository();
        AuthProvider provider = provider();
        accessRepository.saveAuthProvider(provider);
        accessRepository.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", provider.id(), Map.of(),
                new AuthState(Map.of("accessToken", "imported"), Map.of(), Map.of(), 10_000, 500), true));
        AuthManager authManager = new AuthManager(accessRepository,
                (flowId, profile, p, env, purpose, mode) -> { throw new AssertionError("no login expected"); },
                new AuthRuleEvaluator(), clock);
        SessionProfileRepository sessionRepository = new SessionProfileRepository();
        SessionProfile binding = new SessionProfile("proxy-user", "Proxy user", true, false,
                SessionScope.custom(List.of()), "alice", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of());
        sessionRepository.saveProfile(binding);
        SessionManager manager = manager(sessionRepository, accessRepository, authManager, clock);
        long before = manager.authenticationGeneration(binding.id());

        SessionInjectionPlan plan = manager.prepareInjectionRules(binding, context());

        assertEquals("", plan.notReady());
        assertEquals(before, manager.authenticationGeneration(binding.id()));
        assertTrue(manager.lastAuthChange(binding.id()).isEmpty());
    }

    @Test
    void aUserWhoseAuthProfileOrProviderIsOffIsNeverReadyAndWorksAgainOnceBackOn() {
        for (long expiresAt : new long[]{10_000, 500}) { // stored session still valid, and expired
            for (boolean actorOff : new boolean[]{true, false}) {
                Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
                InMemoryAccessRepository access = new InMemoryAccessRepository();
                AuthProfile actor = new AuthProfile("alice", "Alice", "USER", "provider", Map.of(),
                        new AuthState(Map.of("accessToken", "old"), Map.of(), Map.of(), expiresAt, 100), !actorOff);
                access.saveAuthProvider(provider(actorOff));
                access.saveAuthProfile(actor);
                AtomicInteger logins = new AtomicInteger();
                AuthManager auth = new AuthManager(access, (flowId, profile, p, env, purpose, mode) -> {
                    logins.incrementAndGet();
                    return AuthFlowRunResult.executed(true, "ok", 200, Map.of("accessToken", "new"), "", List.of());
                }, new AuthRuleEvaluator(), clock);
                SessionProfileRepository sessions = new SessionProfileRepository();
                SessionProfile binding = new SessionProfile("s", "Alice", true, false, SessionScope.custom(List.of()),
                        "alice", SessionAuthConfig.defaults(), new SessionSchedulerConfig(true, 60, false),
                        SessionState.empty(), List.of(), List.of());
                sessions.saveProfile(binding);
                SessionManager manager = manager(sessions, access, auth, clock);

                String off = actorOff ? "Auth Profile 'Alice' is off" : "Auth Provider 'Web login' is off";
                for (int request = 0; request < 3; request++) { // the second one used to go out with no session
                    SessionInjectionPlan plan = manager.prepareInjectionRules(binding, context());
                    assertEquals(off, plan.notReady());
                    assertEquals(List.of(), plan.rules());
                }
                assertEquals(off, manager.refreshScheduledProfileWithResult("s").reason());
                assertEquals(0, logins.get());
                assertTrue(manager.health("s").isEmpty());

                access.saveAuthProvider(provider());
                access.saveAuthProfile(new AuthProfile(actor.id(), actor.name(), actor.role(), actor.providerId(),
                        actor.credentials(), actor.state(), true));
                SessionInjectionPlan back = manager.prepareInjectionRules(binding, context());
                assertEquals("", back.notReady());
                assertEquals(1, back.rules().stream().filter(r -> r.staticValue().startsWith("Bearer ")).count());
            }
        }
    }

    @Test
    void sharedStateExpiryInvalidatesOldResponsesEvenWhenSessionMarkerStillLooksFresh() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository();
        AuthProvider provider = provider();
        accessRepository.saveAuthProvider(provider);
        AuthProfile actor = new AuthProfile("alice", "Alice", "USER", provider.id(), Map.of(),
                new AuthState(Map.of("accessToken", "old"), Map.of(), Map.of(), 10_000, 500), true);
        accessRepository.saveAuthProfile(actor);
        AuthManager authManager = new AuthManager(accessRepository,
                (flowId, profile, p, env, purpose, mode) -> AuthFlowRunResult.executed(
                        true, "ok", 200, Map.of("accessToken", "new"), "", List.of()),
                new AuthRuleEvaluator(), clock);
        SessionProfileRepository sessionRepository = new SessionProfileRepository();
        SessionProfile binding = new SessionProfile("proxy-user", "Proxy user", true, false,
                SessionScope.custom(List.of()), "alice", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), new SessionState(Map.of(), 500, 10_000, 500), List.of(),
                List.of(new SessionExtractionRule("extract", true, ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER, "X-Token", "accessToken", List.of("PROXY"))));
        sessionRepository.saveProfile(binding);
        SessionManager manager = manager(sessionRepository, accessRepository, authManager, clock);
        SessionInjectionPlan oldPlan = manager.prepareInjectionRules(binding, context());

        // Shared Authentication can invalidate state without changing the session binding marker.
        accessRepository.saveAuthProfile(new AuthProfile(actor.id(), actor.name(), actor.role(), actor.providerId(),
                actor.credentials(), AuthState.empty(), actor.enabled()));
        SessionInjectionPlan newPlan = manager.prepareInjectionRules(binding, context());
        assertTrue(newPlan.authenticationGeneration() > oldPlan.authenticationGeneration());
        manager.applyExtractionRulesIfCurrent(binding.id(), oldPlan.authenticationGeneration(), context(),
                new HttpMessageSnapshot("GET /api HTTP/1.1", List.of(), ""),
                new HttpMessageSnapshot("HTTP/1.1 200", List.of("X-Token: stale"), ""));
        assertEquals("new", accessRepository.authProfile("alice").orElseThrow().state().variables().get("accessToken"));
    }

    @Test
    void linkedSessionReusesActorCredentialsStateAndProviderInjection() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000L), ZoneOffset.UTC);
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository();
        AuthProvider provider = provider();
        accessRepository.saveAuthProvider(provider);
        accessRepository.saveAuthProfile(new AuthProfile(
                "alice", "Alice", "USER", provider.id(),
                Map.of("username", "alice", "password", "secret"), AuthState.empty(), true));
        AtomicInteger loginRuns = new AtomicInteger();
        AuthManager authManager = new AuthManager(
                accessRepository,
                (flowId, profile, ignoredProvider, env, purpose, mode) -> {
                    loginRuns.incrementAndGet();
                    assertEquals("alice", profile.credentials().get("username"));
                    return AuthFlowRunResult.executed(
                            true, "ok", 200, Map.of("accessToken", "token-alice"), "", List.of());
                },
                new AuthRuleEvaluator(),
                clock);

        SessionProfileRepository sessionRepository = new SessionProfileRepository();
        SessionProfile binding = new SessionProfile(
                "proxy-user", "Proxy user", true, false, SessionScope.custom(List.of()),
                "alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                SessionState.empty(), List.of(), List.of());
        sessionRepository.saveProfile(binding);
        SessionManager manager = manager(sessionRepository, accessRepository, authManager, clock);

        SessionProfile authenticated = manager.ensureAuthenticated(binding, context());
        List<InjectRule> rules = manager.renderedInjectionRules(authenticated, "PROXY");
        manager.ensureAuthenticated(authenticated, context());

        assertEquals(1, loginRuns.get(), "provider TTL should prevent a second login");
        assertEquals(1, rules.size());
        assertEquals(InjectRule.Target.REQUEST_HEADER, rules.getFirst().target());
        assertEquals("Authorization", rules.getFirst().targetSelector());
        assertEquals("Bearer token-alice", rules.getFirst().staticValue());
        assertEquals("token-alice", accessRepository.authProfile("alice").orElseThrow()
                .state().variables().get("accessToken"));
        assertTrue(authenticated.state().values().isEmpty(), "session binding must not duplicate actor secrets");

        SessionAuthenticationResult forced = manager.forceAuthenticateWithResult(binding.id());
        assertEquals(2, loginRuns.get(), "manual/scheduled refresh must bypass the freshness check");
        assertTrue(forced.succeeded());
        assertEquals("ok", forced.reason());
    }

    @Test
    void linkedSessionReturnsProviderFailureDetailsToInteractiveCaller() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000L), ZoneOffset.UTC);
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository();
        AuthProvider provider = provider();
        accessRepository.saveAuthProvider(provider);
        accessRepository.saveAuthProfile(new AuthProfile(
                "alice", "Alice", "USER", provider.id(), Map.of("username", "alice"),
                AuthState.empty(), true));
        AuthManager authManager = new AuthManager(
                accessRepository,
                (flowId, profile, ignoredProvider, env, purpose, mode) -> AuthFlowRunResult.executed(
                        false, "Login endpoint returned HTTP 429", 429, Map.of(), "", List.of("rate limited")),
                new AuthRuleEvaluator(),
                clock);
        SessionProfileRepository sessionRepository = new SessionProfileRepository();
        SessionProfile binding = new SessionProfile(
                "proxy-user", "Proxy user", true, false, SessionScope.custom(List.of()),
                "alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                SessionState.empty(), List.of(), List.of());
        sessionRepository.saveProfile(binding);

        SessionAuthenticationResult result = manager(
                sessionRepository, accessRepository, authManager, clock)
                .forceAuthenticateWithResult(binding.id());

        assertTrue(result.failed());
        assertFalse(result.reason().isBlank());
        assertTrue(result.reason().contains("Login endpoint returned HTTP 429"));
        assertTrue(result.warnings().contains("rate limited"));
    }

    @Test
    void clearingLinkedSessionStatePreservesCredentials() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000L), ZoneOffset.UTC);
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository();
        AuthProvider provider = provider();
        accessRepository.saveAuthProvider(provider);
        accessRepository.saveAuthProfile(new AuthProfile(
                "alice", "Alice", "USER", provider.id(), Map.of("username", "alice"),
                new AuthState(Map.of("accessToken", "token"), Map.of(), Map.of(), 10_000L, 1_000L), true));
        AuthManager authManager = new AuthManager(accessRepository,
                (flowId, profile, ignoredProvider, env, purpose, mode) -> AuthFlowRunResult.executed(
                        true, "ok", 200, Map.of(), "", List.of()), new AuthRuleEvaluator(), clock);
        SessionProfileRepository sessionRepository = new SessionProfileRepository();
        SessionProfile binding = new SessionProfile(
                "proxy-user", "Proxy user", true, false, SessionScope.custom(List.of()),
                "alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                SessionState.empty(), List.of(), List.of());
        sessionRepository.saveProfile(binding);
        SessionManager manager = manager(sessionRepository, accessRepository, authManager, clock);

        manager.clearState(binding.id());

        AuthProfile cleared = accessRepository.authProfile("alice").orElseThrow();
        assertEquals(Map.of("username", "alice"), cleared.credentials());
        assertTrue(cleared.state().variables().isEmpty());
    }

    @Test
    void linkedSessionSuggestsAuthNamespaceBeforeFirstLogin() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000L), ZoneOffset.UTC);
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository();
        AuthProvider provider = provider();
        accessRepository.saveAuthProvider(provider);
        accessRepository.saveAuthProfile(new AuthProfile(
                "alice", "Alice", "USER", provider.id(), Map.of(),
                new AuthState(
                        Map.of("csrfToken", "csrf-value"),
                        Map.of("X-Device", "device-value"),
                        Map.of("SESSION", "cookie-value"),
                        10_000L,
                        1_000L),
                true));
        AuthManager authManager = new AuthManager(accessRepository,
                (flowId, profile, ignoredProvider, env, purpose, mode) -> AuthFlowRunResult.executed(
                        true, "ok", 200, Map.of(), "", List.of()), new AuthRuleEvaluator(), clock);
        SessionProfileRepository sessionRepository = new SessionProfileRepository();
        SessionProfile binding = new SessionProfile(
                "proxy-user", "Proxy user", true, false, SessionScope.custom(List.of()),
                "alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                SessionState.empty(),
                List.of(), List.of());
        sessionRepository.saveProfile(binding);
        FlowDefinition loginFlow = loginFlowWithOutput("accessToken");
        SessionManager manager = manager(
                sessionRepository, accessRepository, authManager, clock, List.of(loginFlow));

        List<String> suggestions = manager.availableInjectionVariableTemplates(binding);

        assertTrue(suggestions.contains("{{auth.accessToken}}"),
                "flow output should be suggested before it exists in runtime state");
        assertTrue(suggestions.contains("{{auth.csrfToken}}"));
        assertTrue(suggestions.contains("{{auth.header.X-Device}}"));
        assertTrue(suggestions.contains("{{auth.cookie.SESSION}}"));
        assertEquals("device-value", manager.displayStateValues(binding).get("auth.header.X-Device"));
        assertEquals("cookie-value", manager.displayStateValues(binding).get("auth.cookie.SESSION"));
    }

    static SessionManager manager(
            SessionProfileRepository sessionRepository,
            InMemoryAccessRepository accessRepository,
            AuthManager authManager,
            Clock clock) {
        ExtractionService extraction = new ExtractionService();
        FlowEngine flowEngine = new FlowEngine(extraction, new InjectionService(), request -> noopResponse());
        return new SessionManager(sessionRepository, List::of, flowEngine, extraction, clock,
                accessRepository, authManager, new AuthInjectionRuleRenderer());
    }

    static SessionManager manager(
            SessionProfileRepository sessionRepository,
            InMemoryAccessRepository accessRepository,
            AuthManager authManager,
            Clock clock,
            List<FlowDefinition> flows) {
        ExtractionService extraction = new ExtractionService();
        FlowEngine flowEngine = new FlowEngine(extraction, new InjectionService(), request -> noopResponse());
        return new SessionManager(sessionRepository, () -> flows, flowEngine, extraction, clock,
                accessRepository, authManager, new AuthInjectionRuleRenderer());
    }

    private static FlowDefinition loginFlowWithOutput(String outputKey) {
        StoredRequestTemplate request = new StoredRequestTemplate(
                "POST", "https", "example.com", 443, "/login", List.of("Host: example.com"), "");
        ExtractRule extractor = new ExtractRule(
                "extract-token", "Extract token", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH, "$.access_token", outputKey, List.of());
        FlowStep step = new FlowStep(
                "login-step", "Login", true, "", request, List.of(extractor),
                List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        return new FlowDefinition(
                "login-flow", "Login flow", "", true, List.of(step), null, null, null);
    }

    static AuthProvider provider() {
        return provider(true);
    }

    static AuthProvider provider(boolean enabled) {
        return new AuthProvider(
                "provider", "Web login", "", enabled, "login-flow", "", "",
                List.of(new AuthInjectionRule(
                        "bearer", "Bearer", true, AuthInjectionLocation.HEADER,
                        "Authorization", "Bearer {{auth.accessToken}}", AuthInjectionMode.OVERRIDE)),
                List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, 300L);
    }

    static SessionTrafficContext context() {
        return new SessionTrafficContext("PROXY", true, "GET", "example.com", "/api", List.of(), "");
    }

    private static HttpResponse noopResponse() {
        return (HttpResponse) Proxy.newProxyInstance(
                HttpResponse.class.getClassLoader(), new Class<?>[]{HttpResponse.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> (short) 200;
                    case "bodyToString" -> "";
                    case "toString" -> "NoopResponse";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
