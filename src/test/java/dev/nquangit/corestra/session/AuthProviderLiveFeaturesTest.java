package dev.nquangit.corestra.session;

import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Per-user AWS SigV4 and live extraction declared on the Auth Provider (linked Session Handler traffic). */
class AuthProviderLiveFeaturesTest {
    private static final String SIGV4 = "accessKey={{credentials.ak}}\nsecretKey={{credentials.sk}}\n"
            + "sessionToken={{auth.stsToken}}\nregion=us-east-1\nservice=execute-api";

    private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();

    @Test
    void sigV4RuleRendersEachActorsCredentialsIntoASigningRule() {
        SessionManager manager = setup(provider(List.of(sigV4Rule()), List.of()),
                Map.of("ak", "AKIAALICE", "sk", "secret-alice"), Map.of("stsToken", "sts-alice"));

        List<InjectRule> rules = manager.renderedInjectionRules(binding(manager), "PROXY");

        InjectRule sign = rules.stream().filter(r -> r.target() == InjectRule.Target.REQUEST_AWS_SIGV4)
                .findFirst().orElseThrow();
        assertEquals("accessKey=AKIAALICE\nsecretKey=secret-alice\nsessionToken=sts-alice\n"
                + "region=us-east-1\nservice=execute-api", sign.staticValue());
        assertEquals(InjectRule.WriteStrategy.OVERWRITE, sign.writeStrategy());
    }

    @Test
    void sigV4RuleWithMissingCredentialIsOmitted() {
        SessionManager manager = setup(provider(List.of(sigV4Rule()), List.of()),
                Map.of("ak", "AKIAALICE"), Map.of("stsToken", "sts"));

        assertTrue(manager.renderedInjectionRules(binding(manager), "PROXY").stream()
                .noneMatch(r -> r.target() == InjectRule.Target.REQUEST_AWS_SIGV4));
    }

    @Test
    void sigV4RuleWithBlankTargetAndCredentialPlaceholdersPassesProviderAnalysis() {
        var issues = new dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer()
                .analyze(provider(List.of(sigV4Rule()), List.of()), List.of()).issues();

        assertTrue(issues.stream().noneMatch(issue -> issue.detail().contains("'Sign'")
                && issue.severity() == dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.Severity.ERROR), issues.toString());
    }

    @Test
    void liveExtractRulesUpdateTheLinkedActorsStateOnlyForTheCurrentGeneration() {
        ExtractRule rotate = new ExtractRule("rot", "Rotated token", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.HEADER, "X-Token", "accessToken", List.of());
        SessionManager manager = setup(provider(List.of(), List.of(rotate)), Map.of(), Map.of("accessToken", "old"));
        SessionProfile binding = binding(manager);
        long generation = manager.prepareInjectionRules(binding, LinkedSessionAuthTest.context()).authenticationGeneration();

        manager.applyExtractionRulesIfCurrent(binding.id(), generation - 1, LinkedSessionAuthTest.context(),
                request(), response("stale"));
        assertEquals("old", actorVariable("accessToken"));

        manager.applyExtractionRulesIfCurrent(binding.id(), generation, LinkedSessionAuthTest.context(),
                request(), response("rotated"));
        assertEquals("rotated", actorVariable("accessToken"));
    }

    @Test
    void liveExtractIgnoresEmptyMatchesAndDisabledRules() {
        ExtractRule disabled = new ExtractRule("off", "Off", false, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.HEADER, "X-Token", "accessToken", List.of());
        ExtractRule missing = new ExtractRule("miss", "Missing", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.HEADER, "X-Absent", "accessToken", List.of());
        SessionManager manager = setup(provider(List.of(), List.of(disabled, missing)), Map.of(),
                Map.of("accessToken", "old"));
        SessionProfile binding = binding(manager);
        long generation = manager.prepareInjectionRules(binding, LinkedSessionAuthTest.context()).authenticationGeneration();

        manager.applyExtractionRulesIfCurrent(binding.id(), generation, LinkedSessionAuthTest.context(),
                request(), response("rotated"));

        assertEquals("old", actorVariable("accessToken"));
    }

    @Test
    void oldBodyAndPathRulesDoNotBlockBoundScopedOrExistingSessions() {
        List<AuthInjectionRule> old = List.of(
                new AuthInjectionRule("j", "Json", true, AuthInjectionLocation.BODY_JSON, "t", "{{auth.accessToken}}", AuthInjectionMode.OVERRIDE),
                new AuthInjectionRule("f", "Form", true, AuthInjectionLocation.BODY_FORM, "t", "{{auth.accessToken}}", AuthInjectionMode.OVERRIDE),
                new AuthInjectionRule("p", "Path", true, AuthInjectionLocation.PATH, "t", "{{auth.accessToken}}", AuthInjectionMode.OVERRIDE));
        SessionManager manager = setup(provider(old, List.of()), Map.of(), Map.of("accessToken", "alice"));
        SessionTrafficContext context = LinkedSessionAuthTest.context();

        List<InjectRule> live = manager.prepareInjectionRules(binding(manager), context).rules();
        assertEquals(1, live.size(), "only the provider's header/cookie rule");
        assertEquals(live, manager.prepareBoundSession("proxy-user", context).rules());
        assertEquals(live, manager.prepareScopedSession("proxy-user", context).rules());
        assertEquals(live, manager.prepareExistingSession("proxy-user", context).rules());
    }

    @Test
    void aProviderWithOnlyOldRulesNeverSendsAStrippedRequestAsThatUser() {
        AuthProvider base = LinkedSessionAuthTest.provider();
        AuthProvider onlyOld = new AuthProvider(base.id(), base.name(), "", true, base.loginFlowId(), "", "", List.of(
                new AuthInjectionRule("j", "Json", true, AuthInjectionLocation.BODY_JSON, "t", "{{auth.accessToken}}", AuthInjectionMode.OVERRIDE)),
                List.of(), List.of(), base.fallbackPolicy(), base.targetRetryPolicy(), base.stateTtlSeconds());
        SessionManager manager = setup(onlyOld.withLiveResend(onlyOld.liveResend().withStripCapturedIdentity(true)),
                Map.of(), Map.of("accessToken", "alice"));

        assertTrue(org.junit.jupiter.api.Assertions.assertThrows(SessionBindingException.class, () ->
                manager.prepareBoundSession("proxy-user", LinkedSessionAuthTest.context())).getMessage().contains("no injection rule"));
    }

    @Test
    void aLiveRuleWithoutValueStillBlocksABoundSession() {
        AuthInjectionRule missing = new AuthInjectionRule("h", "Header", true, AuthInjectionLocation.HEADER, "X-T",
                "{{auth.absent}}", AuthInjectionMode.OVERRIDE);
        SessionManager manager = setup(provider(List.of(missing), List.of()), Map.of(), Map.of("accessToken", "alice"));

        assertTrue(org.junit.jupiter.api.Assertions.assertThrows(SessionBindingException.class, () ->
                manager.prepareBoundSession("proxy-user", LinkedSessionAuthTest.context())).getMessage().contains("incomplete"));
    }

    private SessionManager setup(AuthProvider provider, Map<String, String> credentials, Map<String, String> state) {
        access.saveAuthProvider(provider);
        access.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", provider.id(), credentials,
                new AuthState(state, Map.of(), Map.of(), 0, 500), true));
        AuthManager authManager = new AuthManager(access, (flowId, profile, p, env, purpose, mode) ->
                AuthFlowRunResult.executed(true, "ok", 200, state, "", List.of()), new AuthRuleEvaluator(), clock);
        SessionProfileRepository sessions = new SessionProfileRepository();
        sessions.saveProfile(new SessionProfile("proxy-user", "Proxy user", true, false,
                SessionScope.custom(List.of()), "alice", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        this.sessions = sessions;
        return LinkedSessionAuthTest.manager(sessions, access, authManager, clock);
    }

    private SessionProfileRepository sessions;

    private SessionProfile binding(SessionManager manager) {
        return sessions.profile("proxy-user").orElseThrow();
    }

    private String actorVariable(String key) {
        return access.authProfile("alice").orElseThrow().state().variables().get(key);
    }

    private static AuthInjectionRule sigV4Rule() {
        return new AuthInjectionRule("sign", "Sign", true, AuthInjectionLocation.AWS_SIGV4, "", SIGV4,
                AuthInjectionMode.OVERRIDE);
    }

    private static AuthProvider provider(List<AuthInjectionRule> injection, List<ExtractRule> live) {
        AuthProvider base = LinkedSessionAuthTest.provider();
        List<AuthInjectionRule> rules = new ArrayList<>(base.injectionRules());
        rules.addAll(injection);
        return new AuthProvider(base.id(), base.name(), base.description(), base.enabled(), base.loginFlowId(),
                base.refreshFlowId(), base.validateFlowId(), rules, base.successRules(), base.failureRules(),
                base.fallbackPolicy(), base.targetRetryPolicy(), base.stateTtlSeconds(), base.keepAlive(), live);
    }

    private static HttpMessageSnapshot request() {
        return new HttpMessageSnapshot("GET /api HTTP/1.1", List.of(), "");
    }

    private static HttpMessageSnapshot response(String token) {
        return new HttpMessageSnapshot("HTTP/1.1 200", List.of("X-Token: " + token), "");
    }
}
