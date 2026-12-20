package dev.nquangit.corestra.session;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.inject.InjectionService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** An Auth Provider's Anonymous profile on live traffic: removes the provider's auth, never logs in. */
class AnonymousSessionTest {
    private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository sessions = new SessionProfileRepository();
    private final AtomicInteger logins = new AtomicInteger();

    private SessionManager setup(boolean providerEnabled) {
        AuthProvider base = LinkedSessionAuthTest.provider();
        List<AuthInjectionRule> rules = new ArrayList<>(base.injectionRules());
        rules.add(new AuthInjectionRule("tenant", "Tenant", true, AuthInjectionLocation.HEADER, "X-Tenant-Token",
                "{{auth.tenant}}", AuthInjectionMode.OVERRIDE));
        rules.add(new AuthInjectionRule("sid", "Sid", true, AuthInjectionLocation.COOKIE, "app_state", "{{auth.sid}}",
                AuthInjectionMode.OVERRIDE));
        rules.add(new AuthInjectionRule("key", "Key", true, AuthInjectionLocation.QUERY, "k", "{{auth.k}}",
                AuthInjectionMode.OVERRIDE));
        access.saveAuthProvider(new AuthProvider(base.id(), base.name(), base.description(), providerEnabled, base.loginFlowId(),
                base.refreshFlowId(), base.validateFlowId(), rules, base.successRules(), base.failureRules(),
                base.fallbackPolicy(), base.targetRetryPolicy(), base.stateTtlSeconds()));
        access.saveAuthProfile(AuthProfile.anonymous("anon", "Anonymous - Web login", base.id(), true));
        AuthManager authManager = new AuthManager(access, (flowId, profile, p, env, purpose, mode) -> {
            logins.incrementAndGet();
            return AuthFlowRunResult.executed(true, "ok", 200, Map.of(), "", List.of());
        }, new AuthRuleEvaluator(), clock);
        SessionManager manager = LinkedSessionAuthTest.manager(sessions, access, authManager, clock);
        manager.createLinkedProfile("anon", "Anonymous - Web login", true).orElseThrow();
        return manager;
    }

    private SessionProfile anonymousSession(SessionManager manager) {
        return manager.profiles().stream().filter(p -> p.linkedAuthProfileId().equals("anon")).findFirst().orElseThrow();
    }

    @Test
    void anonymousProfileModelMarksTheProviderAndNeverLogsIn() {
        AuthProfile anon = AuthProfile.anonymous("a", "Anonymous - P", "p1", true);
        assertTrue(anon.anonymous());
        assertEquals("p1", anon.anonymousOf());
        assertTrue(anon.manualAuth());
        assertEquals("anonymous", anon.role());
        AuthProfile copy = new AuthProfile(anon.id(), "Renamed", anon.role(), anon.providerId(), anon.credentials(),
                anon.state(), false, anon.totpReuse());
        assertTrue(copy.anonymous(), "every copy keeps the marker");
        AuthProfile normal = new AuthProfile("b", "Bob", "user", "p1", Map.of(), null, true);
        assertFalse(normal.anonymous());
        assertFalse(normal.manualAuth());
        assertEquals("", normal.anonymousOf());
    }

    @Test
    void anonymousSessionNamesItsProvider() {
        SessionManager manager = setup(true);
        assertEquals(LinkedSessionAuthTest.provider().name(), manager.linkedAuthProviderName("anon"));
    }

    @Test
    void liveRequestsLoseTheProvidersAuthWithoutAnyLogin() {
        SessionManager manager = setup(true);
        SessionInjectionPlan plan = manager.prepareInjectionRules(anonymousSession(manager), LinkedSessionAuthTest.context());

        assertEquals(List.of(InjectRule.Target.REQUEST_STRIP_IDENTITY), plan.rules().stream().map(InjectRule::target).toList());
        var result = new InjectionService().apply(plan.rules(), Map.of(), new InjectionService.MutableHttpRequest(
                "GET /api?k=1&page=2 HTTP/1.1",
                List.of("Host: example.com", "Authorization: Bearer t", "X-Tenant-Token: x",
                        "Cookie: app_state=s; theme=dark; JSESSIONID=j", "Accept: */*"), ""));
        assertEquals("GET /api?page=2 HTTP/1.1", result.requestLine());
        assertEquals(List.of("Host: example.com", "Cookie: theme=dark", "Accept: */*"), result.headers());
        assertTrue(result.problems().isEmpty(), result.problems().toString());
        assertEquals(0, logins.get());
    }

    @Test
    void worksWhileTheProviderIsDisabled() {
        SessionManager manager = setup(false);
        SessionInjectionPlan plan = manager.prepareInjectionRules(anonymousSession(manager), LinkedSessionAuthTest.context());
        assertEquals(1, plan.rules().size());
        assertTrue(plan.rules().getFirst().staticValue().contains("x-tenant-token"));
    }

    @Test
    void theSessionProfileIsReadOnlyButForEnabledAndCannotBeDeletedOrCopied() {
        SessionManager manager = setup(true);
        SessionProfile session = anonymousSession(manager);
        assertTrue(session.enabled());
        assertTrue(manager.anonymousManaged(session));

        SessionProfile edited = manager.saveProfile(session.withConfig("Mine", SessionScope.burpTargetScope(),
                session.authConfig(), session.scheduler(), List.of(), List.of()).withEnabled(false));
        assertEquals(session.name(), edited.name());
        assertEquals(session.scope(), edited.scope());
        assertFalse(edited.enabled(), "Enabled is the one thing that changes");

        assertThrows(IllegalArgumentException.class, () -> manager.deleteProfile(session.id()));
        assertThrows(IllegalArgumentException.class, () -> manager.duplicateProfile(session.id()));
        access.deleteAuthProfile("anon"); // the provider (and its Anonymous profile) went away
        assertEquals(1, manager.deleteLinkedProfiles("anon"));
    }
}
