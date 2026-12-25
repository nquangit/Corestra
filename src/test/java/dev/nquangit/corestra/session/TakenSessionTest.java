package dev.nquangit.corestra.session;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.*;
import dev.nquangit.corestra.auth.runtime.*;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.transform.JwtExpiry;
import dev.nquangit.corestra.variable.RenderMode;
import org.junit.jupiter.api.AfterEach;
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

    @AfterEach
    void noLog() {
        CorestraLog.install(null);
    }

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
    void endedJwtSaysToTakeItAgain() {
        setup("", AuthFallbackPolicy.LOGIN_ONLY);
        access.saveAuthProfile(alice(new AuthState(Map.of("sid", jwt(now / 1_000 - 1)), Map.of(), Map.of(), now - 1, 1L)));

        assertTrue(ensure().failed());
        assertTrue(ensure().reason().contains("Take session for"), ensure().reason());
        assertTrue(plan().notReady().contains("Take session for"), plan().notReady());
        assertTrue(manager.health("s").isEmpty(), "no login was tried, so nothing backs off");
        SessionBindingException refused = assertThrows(SessionBindingException.class,
                () -> manager.prepareBoundSession("s", LinkedSessionAuthTest.context()));
        assertTrue(refused.getMessage().contains("Take session for"), refused.getMessage());
    }

    @Test
    void pastExpiryThatIsNoJwtsIsSentWithAWarning() {
        // what v0.56.1 stored: the TTL of a validation or a login, nothing says the session itself ended
        for (AuthFallbackPolicy policy : AuthFallbackPolicy.values()) {
            for (String sid : List.of("typed", jwt(now / 1_000 + 60))) {
                now += 1_000; // another expiry than the last one warned about
                CorestraLog log = new CorestraLog();
                CorestraLog.install(log);
                setup("", policy);
                access.saveAuthProfile(alice(new AuthState(Map.of("sid", sid), Map.of(), Map.of(), now - 1, 1L)));
                assertUsed(sid, policy.name());
                List<String> warnings = log.snapshot().stream().filter(e -> e.level() == CorestraLog.Level.WARN)
                        .map(e -> e.message()).toList();
                if (sid.equals("typed")) {
                    assertEquals(1, warnings.size(), "once, not per request: " + warnings);
                    assertTrue(warnings.getFirst().contains("Take session for") && warnings.getFirst().contains("Never"), warnings.toString());
                } else {
                    assertEquals(List.of(), warnings, "its JWT is still valid");
                }
            }
        }
    }

    @Test
    void manualProfileWithAnOldExpiryIsSentUntilItsJwtEnds() {
        setup("", AuthFallbackPolicy.MANUAL_ONLY);
        access.saveAuthProfile(manual(new AuthState(Map.of(), Map.of("Authorization", "Bearer pasted"), Map.of(), now - 1, 1L)));
        assertUsed("Bearer pasted", "manual");
        access.saveAuthProfile(manual(new AuthState(Map.of(), Map.of("Authorization", "Bearer " + jwt(now / 1_000 - 1)), Map.of(), now - 1, 1L)));
        assertTrue(plan().notReady().contains("Take session for"), plan().notReady());
    }

    /** Live traffic, Access and Flowise, and a pinned or scoped Manual actor all send {@code value}. */
    private void assertUsed(String value, String why) {
        for (int i = 0; i < 2; i++) {
            SessionInjectionPlan live = plan();
            assertEquals("", live.notReady(), why);
            assertEquals(List.of(value), live.rules().stream().map(rule -> rule.staticValue()).toList(), why);
            assertFalse(ensure().failed(), why + ": " + ensure().reason());
            assertEquals(1, manager.prepareScopedSession("s", LinkedSessionAuthTest.context()).rules().size(), why);
            assertEquals(1, manager.prepareBoundSession("s", LinkedSessionAuthTest.context()).rules().size(), why);
        }
        assertTrue(manager.health("s").isEmpty(), why);
    }

    @Test
    void failedReloginDoesNotStopASessionThatIsUsedUntilReplaced() {
        setup("login", "", AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        access.saveAuthProfile(alice(new AuthState(Map.of("sid", "typed"), Map.of(), Map.of(), 0L, 1L)));
        plan();
        assertEquals(LiveAuthRecovery.Outcome.FAILED, refused(manager.authenticationGeneration("s")).outcome());
        assertTrue(manager.health("s").isPresent(), "the failing login is still shown");
        assertEquals("", plan().notReady(), "one 401 may be a correct denial");

        setup("login", "", AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE);
        assertFalse(plan().notReady().isEmpty(), "a provider that logs in by itself still stops");
    }

    @Test
    void schedulerTickThatRunsNothingKeepsTheGeneration() {
        for (AuthFallbackPolicy policy : AuthFallbackPolicy.values()) {
            setup("", policy);
            SessionProfile s = repository.profile("s").orElseThrow();
            repository.saveProfile(s.withConfig(s.name(), s.scope(), s.authConfig(),
                    new SessionSchedulerConfig(true, 60, false), List.of(), List.of()));
            take("s1");
            plan();
            long generation = manager.authenticationGeneration("s"), epoch = auth.authenticationEpoch("alice");
            now += 61_000;
            assertEquals(SessionAuthenticationResult.Outcome.SKIPPED, manager.refreshScheduledProfileWithResult("s").outcome(), policy.name());
            SessionAuthenticationResult byHand = manager.run("s", SessionAction.AUTO);
            assertEquals(SessionAuthenticationResult.Outcome.SKIPPED, byHand.outcome(), policy.name());
            assertEquals(generation, manager.authenticationGeneration("s"), policy.name());
            assertEquals(epoch, auth.authenticationEpoch("alice"), policy.name());
        }
    }

    @Test
    void valuesTypedInTheAuthProfileAreAnotherSession() {
        setup("", AuthFallbackPolicy.MANUAL_ONLY);
        long generation = manager.authenticationGeneration("s");
        manager.linkedStateEdited("alice");
        assertEquals(generation + 1, manager.authenticationGeneration("s"), "CSRF tokens are kept per generation");
        manager.linkedStateEdited("nobody");
    }

    @Test
    void pastedValueDoesNotKeepTheOldValuesExpiry() {
        JwtExpiry.setEnabled(true);
        try {
            setup("", AuthFallbackPolicy.MANUAL_ONLY);
            access.saveAuthProfile(alice(new AuthState(Map.of("sid", jwt(now / 1_000 - 1)), Map.of(), Map.of(), now - 1, 1L)));
            assertFalse(plan().notReady().isEmpty());
            assertEquals(0L, paste("opaque", null), "nothing says when it ends");
            assertEquals("", plan().notReady());
            assertEquals((now / 1_000 + 600) * 1_000 - 30_000, paste(jwt(now / 1_000 + 600), null));
            assertEquals(now + 5_000, paste("other", now + 5_000), "an expiry set by hand is kept");
            long exp = now / 1_000 + 5;
            assertEquals(exp * 1_000, paste(jwt(exp), null), "too short to plan a login, but its end is known");
            assertEquals(0L, paste(jwt(exp), 0L), "Never is kept");
            assertEquals(0L, paste(jwt(now / 1_000 - 500), null), "an ended JWT pasted on purpose is sent: does the server check exp?");
            assertTrue(manager.endedJwtNote(manager.profiles().stream().filter(p -> p.id().equals("s")).findFirst().orElseThrow()).orElse("").startsWith("a JWT in it ended at "));
            assertEquals("", plan().notReady());
            assertTrue(AuthManager.endedJwtNote(new AuthState(Map.of(), Map.of(), Map.of("access", jwt(500), "refresh", jwt(9_000)), now + 60_000, 1L), null, now).isPresent(),
                    "a live refresh token next to it does not hide the ended one");
            assertTrue(AuthManager.endedJwtNote(new AuthState(Map.of(), Map.of(), Map.of("access", jwt(500)), 500_000L, 1L), null, now).isEmpty(), "stopped, not sent");

            setup("login", AuthFallbackPolicy.LOGIN_ONLY);
            access.saveAuthProfile(alice(new AuthState(Map.of("sid", "old"), Map.of(), Map.of(), now + 9_000, 1L)));
            assertEquals(now + 9_000, paste("other", null), "a login renews it: the expiry still says when");
        } finally {
            JwtExpiry.reset();
        }
    }

    @Test
    void endedJwtStaysStoppedWhenAnotherValueChanges() {
        JwtExpiry.setEnabled(true);
        try {
            setup("", AuthFallbackPolicy.MANUAL_ONLY);
            String dead = jwt(now / 1_000 - 1);
            AuthProvider provider = access.authProvider("p").orElseThrow();
            for (long expiry : new long[]{now - 1, 0L}) {
                access.saveAuthProfile(alice(new AuthState(Map.of("sid", dead, "csrf", "a"), Map.of(), Map.of(), expiry, now)));
                StateSnapshot before = manager.stateSnapshot("s").orElseThrow();
                assertTrue(manager.replaceState("s", List.of(new StateEntry(StateEntry.Bucket.VARIABLE, "sid", dead),
                        new StateEntry(StateEntry.Bucket.VARIABLE, "csrf", "b")), before.expiresAt(), before.updatedAt()).succeeded());
                assertEquals(expiry, access.authProfile("alice").orElseThrow().state().expiresAtEpochMillis(), "stopped stays stopped, Never stays Never");
                now++;
            }
            // live extraction works the expiry out again from the merged values
            assertEquals((now / 1_000 + 8) * 1_000, auth.takenExpiry(new AuthState(Map.of("sid", jwt(now / 1_000 + 8)), Map.of(), Map.of(), 0L, 0L), provider));
            assertEquals((now / 1_000 - 9) * 1_000, auth.takenExpiry(new AuthState(Map.of("sid", jwt(now / 1_000 - 9)), Map.of(), Map.of(), 0L, 0L), provider));
            assertEquals(0L, take(dead).state().expiresAtEpochMillis(), "the dialog said it is sent anyway");
            assertEquals("", plan().notReady());
        } finally {
            JwtExpiry.reset();
        }
    }

    @Test
    void policyWithNothingToRunUsesTheTakenSessionEveryTime() {
        setup("", "refresh", AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY);
        take("s1");
        for (int i = 0; i < 4; i++) {
            assertEquals("", plan().notReady());
            assertFalse(ensure().failed(), ensure().reason());
            now += 20_000;
        }
    }

    @Test
    void expireNowSaysWhatHappensNext() {
        setup("", AuthFallbackPolicy.MANUAL_ONLY);
        take("opaque");
        assertTrue(manager.run("s", SessionAction.EXPIRE_NOW).reason().contains("still sent"));
        assertTrue(manager.sentPastExpiry(repository.profile("s").orElseThrow()));
        take(jwt(now / 1_000 - 1));
        assertTrue(manager.run("s", SessionAction.EXPIRE_NOW).reason().contains("stop"));
        assertFalse(manager.sentPastExpiry(repository.profile("s").orElseThrow()));
    }

    /** Edits sid in Session Handler > State; {@code expiry} null = left as it was. Returns the stored expiry. */
    private long paste(String sid, Long expiry) {
        StateSnapshot before = manager.stateSnapshot("s").orElseThrow();
        SessionAuthenticationResult saved = manager.replaceState("s", List.of(new StateEntry(StateEntry.Bucket.VARIABLE, "sid", sid)),
                expiry == null ? before.expiresAt() : expiry, before.updatedAt());
        assertTrue(saved.succeeded(), saved.reason());
        long stored = access.authProfile("alice").orElseThrow().state().expiresAtEpochMillis();
        assertEquals(stored, saved.profile().orElseThrow().state().expiresAtEpochMillis(), "the Session profile shows the same");
        now++;
        return stored;
    }

    @Test
    void namesTheOtherUserARequestAsksFor() {
        setup("", AuthFallbackPolicy.MANUAL_ONLY);
        access.saveAuthProfile(new AuthProfile("bob", "Bob", "USER", "p", Map.of(), AuthState.empty(), true));
        manager.setPwnFoxColours(() -> Map.of("red", "bob", "blue", "alice"));
        assertTrue(manager.otherUserNamed("alice", List.of("x-corestra-user: Bob")).orElseThrow().contains("'Bob'"));
        assertTrue(manager.otherUserNamed("alice", List.of("X-PwnFox-Color: red")).orElseThrow().contains("'Bob'"));
        for (String own : List.of("X-Corestra-User: Alice", "X-PwnFox-Color: blue", "X-PwnFox-Color: green", "Accept: */*")) {
            assertEquals(java.util.Optional.empty(), manager.otherUserNamed("alice", List.of(own)), own);
        }
        assertEquals(java.util.Optional.empty(), manager.otherUserNamed("alice", List.of("X-PwnFox-Color: red", "X-Corestra-User: Alice")),
                "the explicit header wins");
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

    private static AuthProfile manual(AuthState state) {
        return new AuthProfile("alice", "Alice", "USER", AuthProfile.MANUAL_PROVIDER_ID, Map.of(), state, true);
    }

    private static String jwt(long expSeconds) {
        var url = java.util.Base64.getUrlEncoder().withoutPadding();
        return url.encodeToString("{\"alg\":\"HS256\"}".getBytes()) + "."
                + url.encodeToString(("{\"exp\":" + expSeconds + "}").getBytes()) + ".s";
    }

    private Clock clock() {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now); }
        };
    }
}
