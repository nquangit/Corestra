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
import java.util.List;
import java.util.Map;

import static dev.nquangit.corestra.session.StateEntry.Bucket.*;
import static org.junit.jupiter.api.Assertions.*;

class SessionStateEditTest {
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(61_000), ZoneOffset.UTC);

    @Test
    void standaloneEditReplacesValuesAndExpiryAndKeepsLoginTime() {
        Fixture f = new Fixture();
        StateSnapshot before = f.manager.stateSnapshot("std").orElseThrow();
        assertEquals(List.of(new StateEntry(VALUE, "t", "v")), before.entries());
        long generation = f.manager.authenticationGeneration("std");

        SessionAuthenticationResult result = f.manager.replaceState("std",
                List.of(new StateEntry(VALUE, "t", "edited"), new StateEntry(VALUE, "csrf", "abc")), 0L, before.updatedAt());

        assertTrue(result.succeeded(), result.reason());
        SessionState state = f.repository.profile("std").orElseThrow().state();
        assertEquals(Map.of("t", "edited", "csrf", "abc"), state.values());
        assertEquals(0L, state.expiresAtEpochMillis(), "0 = never expires");
        assertEquals(1_000, state.lastAuthenticatedAtEpochMillis());
        assertTrue(f.manager.authenticationGeneration("std") > generation);
    }

    @Test
    void linkedEditKeepsEachValueInItsOwnBucket() {
        Fixture f = new Fixture();
        StateSnapshot before = f.manager.stateSnapshot("linked").orElseThrow();
        assertTrue(before.entries().contains(new StateEntry(VARIABLE, "header.x", "var")));
        assertTrue(before.entries().contains(new StateEntry(HEADER, "x", "hdr")));

        SessionAuthenticationResult result = f.manager.replaceState("linked", List.of(
                new StateEntry(VARIABLE, "header.x", "var2"), new StateEntry(HEADER, "x", "hdr"),
                new StateEntry(COOKIE, "sid", "c1")), 90_000L, before.updatedAt());

        assertTrue(result.succeeded(), result.reason());
        AuthState state = f.access.authProfile("alice").orElseThrow().state();
        assertEquals(Map.of("header.x", "var2"), state.variables());
        assertEquals(Map.of("x", "hdr"), state.headers());
        assertEquals(Map.of("sid", "c1"), state.cookies());
        assertEquals(90_000L, state.expiresAtEpochMillis());
    }

    @Test
    void staleEditIsRefusedAndChangesNothing() {
        Fixture f = new Fixture();
        SessionAuthenticationResult result = f.manager.replaceState("linked",
                List.of(new StateEntry(VARIABLE, "token", "mine")), 0L, 999L);
        assertEquals(SessionAuthenticationResult.Outcome.FAILED, result.outcome());
        assertTrue(result.reason().contains("changed"), result.reason());
        assertEquals("var", f.access.authProfile("alice").orElseThrow().state().variables().get("header.x"));
    }

    @Test
    void blankOrDuplicateKeysAreRefused() {
        Fixture f = new Fixture();
        long at = f.manager.stateSnapshot("std").orElseThrow().updatedAt();
        assertFalse(f.manager.replaceState("std", List.of(new StateEntry(VALUE, " ", "x")), 0L, at).succeeded());
        assertFalse(f.manager.replaceState("std", List.of(new StateEntry(VALUE, "a", "1"),
                new StateEntry(VALUE, "a", "2")), 0L, at).succeeded());
        assertFalse(f.manager.replaceState("std", List.of(new StateEntry(HEADER, "a", "1")), 0L, at).succeeded(),
                "A standalone profile has plain values only");
        assertEquals(Map.of("t", "v"), f.repository.profile("std").orElseThrow().state().values());
    }

    @Test
    void placeholdersFollowTheBucket() {
        assertEquals("{{session.t}}", new StateEntry(VALUE, "t", "").placeholder());
        assertEquals("{{auth.token}}", new StateEntry(VARIABLE, "token", "").placeholder());
        assertEquals("{{auth.header.X}}", new StateEntry(HEADER, "X", "").placeholder());
        assertEquals("{{auth.cookie.sid}}", new StateEntry(COOKIE, "sid", "").placeholder());
    }

    private static final class Fixture {
        final SessionProfileRepository repository = new SessionProfileRepository();
        final InMemoryAccessRepository access = new InMemoryAccessRepository();
        final SessionManager manager;

        Fixture() {
            access.saveAuthProvider(new AuthProvider("provider", "Provider", "", true, "login", "", "",
                    List.of(), List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, 180L,
                    AuthKeepAliveConfig.disabled()));
            access.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", "provider", Map.of(),
                    new AuthState(Map.of("header.x", "var"), Map.of("x", "hdr"), Map.of(), 1_000_000, 1_000), true));
            repository.saveProfile(new SessionProfile("linked", "linked", true, false, SessionScope.custom(List.of()),
                    "alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                    new SessionState(Map.of(), 1_000, 1_000_000, 1_000), List.of(), List.of()));
            repository.saveProfile(new SessionProfile("std", "std", true, false, SessionScope.custom(List.of()),
                    "", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                    new SessionState(Map.of("t", "v"), 1_000, 1_000_000, 1_000), List.of(), List.of()));
            AuthManager auth = new AuthManager(access, (flowId, actor, provider, env, purpose, mode) -> {
                throw new AssertionError("Editing state sends nothing");
            }, new AuthRuleEvaluator(), CLOCK);
            manager = new SessionManager(repository, List::of,
                    TestFlowEngineFactory.withHttpClient(req -> { throw new AssertionError("no send"); }),
                    new ExtractionService(), CLOCK, access, auth, new AuthInjectionRuleRenderer());
        }
    }
}
