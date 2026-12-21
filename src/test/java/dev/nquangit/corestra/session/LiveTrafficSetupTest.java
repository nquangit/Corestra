package dev.nquangit.corestra.session;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveTrafficSetupTest {
    private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository sessions = new SessionProfileRepository();
    private final SessionManager manager;

    LiveTrafficSetupTest() {
        access.saveAuthProvider(LinkedSessionAuthTest.provider());
        access.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", "provider", Map.of(), AuthState.empty(), true));
        AuthManager auth = new AuthManager(access, (flowId, profile, p, env, purpose, mode) -> null, new AuthRuleEvaluator(), clock);
        manager = LinkedSessionAuthTest.manager(sessions, access, auth, clock);
    }

    private static SessionTrafficContext request(String host, boolean inScope, String... headers) {
        return new SessionTrafficContext("PROXY", inScope, "GET", host, "/", List.of(headers), "", "https", 443);
    }

    @Test
    void enablesTheLinkedProfileWithTheChosenScopeAndKeepsItsSources() {
        SessionProfile created = manager.createLinkedProfile("alice", "Alice").orElseThrow();
        SessionToolSources onlyRepeater = new SessionToolSources(false, List.of("REPEATER"), false);
        manager.saveProfile(created.withConfig(created.name(), created.scope().withTools(onlyRepeater), created.authConfig(),
                created.scheduler(), List.of(), List.of()));

        SessionProfile hosts = manager.useForLiveTraffic("alice", LiveTrafficScope.LOGIN_FLOW_HOSTS, List.of("api.example", "a.b"));
        assertEquals(created.id(), hosts.id(), "the existing linked profile is reused");
        assertTrue(hosts.enabled());
        assertEquals(onlyRepeater, hosts.scope().tools());
        assertTrue(hosts.scope().matches(request("API.example", false)), "hosts compare case-insensitively");
        assertTrue(hosts.scope().matches(request("a.b", false)));
        assertFalse(hosts.scope().matches(request("axb", false)));

        SessionProfile target = manager.useForLiveTraffic("alice", LiveTrafficScope.BURP_TARGET_SCOPE, List.of());
        assertEquals(SessionScopeMode.BURP_TARGET_SCOPE, target.scope().mode());

        SessionProfile header = manager.useForLiveTraffic("alice", LiveTrafficScope.ACTOR_HEADER, List.of());
        assertTrue(header.scope().matches(request("x", false, "X-Corestra-User: Alice")));
        assertFalse(header.scope().matches(request("x", true)));
    }

    @Test
    void createsTheLinkedProfileWhenMissing() {
        SessionProfile used = manager.useForLiveTraffic("alice", LiveTrafficScope.BURP_TARGET_SCOPE, List.of());
        assertEquals("alice", used.linkedAuthProfileId());
        assertTrue(used.enabled());
        assertEquals(1, sessions.loadProfiles().stream().filter(p -> "alice".equals(p.linkedAuthProfileId())).count());
    }

    @Test
    void defaultSessionLostRuleIs401Only() {
        List<AuthFailureRule> rules = AuthFailureRule.defaultSessionLost();
        assertEquals(List.of("401"), rules.stream().map(AuthFailureRule::expression).toList(), "403 is opt-in");
        assertTrue(rules.stream().allMatch(rule -> rule.enabled() && rule.type() == AuthRuleType.STATUS_CODE));
        assertEquals(rules, LinkedSessionAuthTest.provider().withFailureRules(rules).failureRules());
    }

    @Test
    void aRequestNamingAnActorIsServedOnlyByThatActorsProfile() {
        access.saveAuthProfile(new AuthProfile("bob", "Bob", "USER", "provider", Map.of(), AuthState.empty(), true));
        SessionProfile alice = manager.useForLiveTraffic("alice", LiveTrafficScope.BURP_TARGET_SCOPE, List.of());
        // "Bob" is taken by another profile, so Bob's linked profile is "Bob (2)": the header names the Auth Profile.
        sessions.saveProfile(new SessionProfile("taken", "Bob", false, false, SessionScope.custom(List.of()), "",
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), new SessionState(Map.of(), 0, 0, 0),
                List.of(), List.of()));
        SessionProfile bob = manager.useForLiveTraffic("bob", LiveTrafficScope.BURP_TARGET_SCOPE, List.of());

        assertEquals(alice.id(), manager.selectLiveProfile(request("app", true)).profile().orElseThrow().id());
        assertEquals(bob.id(), manager.selectLiveProfile(request("app", true, "X-Corestra-User: Bob")).profile().orElseThrow().id());
        assertEquals(alice.id(), manager.selectLiveProfile(request("app", true, "X-Corestra-User: Alice")).profile().orElseThrow().id());
        assertTrue(manager.selectLiveProfile(request("app", true, "X-Corestra-User: Carol")).profile().isEmpty(),
                "never Alice's or General's session for another user");
        assertTrue(manager.unmatchedActorProblem(request("app", true, "X-Corestra-User: Carol")).isPresent());
    }
}
