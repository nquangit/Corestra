package dev.nquangit.corestra.integration;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.*;
import dev.nquangit.corestra.auth.runtime.*;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.transform.JwtExpiry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** What "Take session from this request" reads, and why it reads nothing. */
class SessionTakeTest {
    private static final long NOW = 1_000_000L;
    private static final AuthInjectionRule SID = rule("sid", AuthInjectionLocation.COOKIE, "sid", "{{auth.sid}}");
    private static final AuthInjectionRule BEARER = rule("bearer", AuthInjectionLocation.HEADER, "Authorization", "Bearer {{auth.token}}");
    private final AuthManager auth = new AuthManager(new InMemoryAccessRepository(), (flow, actor, provider, env, purpose, mode) -> {
        throw new AssertionError("Taking a session sends nothing");
    }, new AuthRuleEvaluator(), Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));

    @AfterEach
    void jwtPlanningBack() {
        JwtExpiry.reset();
    }

    @Test
    void showsEachValueWithTheOneItReplacesAndKeepsTheRest() {
        AuthProfile alice = alice(state(Map.of("sid", "old", "refreshToken", "r1")));
        SessionTake take = take(alice, provider(SID, BEARER), "Cookie: a=1; sid=new", "Authorization: Bearer T");

        assertEquals(List.of(), take.problems());
        assertEquals(List.of(new SessionTake.Value("auth.sid", "new", "old", "cookie sid"),
                new SessionTake.Value("auth.token", "T", "", "header Authorization: Bearer {{auth.token}}")), take.values());
        assertEquals(Map.of("sid", "new", "token", "T"), take.taken().variables());
        assertTrue(take.notes().stream().anyMatch(note -> note.contains("auth.refreshToken")), take.notes().toString());
        assertEquals(0L, take.expiresAt(), "No login: the provider's 300 s TTL is not an expiry");
    }

    @Test
    void namesEveryMissingField() {
        SessionTake take = take(alice(AuthState.empty()), provider(SID, BEARER), "Authorization: Basic x");
        assertEquals(2, take.problems().size(), take.problems().toString());
        assertTrue(take.problems().get(0).contains("cookie sid"));
        assertTrue(take.problems().get(1).contains("Bearer {{auth.token}}"));
    }

    @Test
    void ruleWithoutAWayBackStopsOnlyWhenItsValueIsUnknown() {
        AuthProvider provider = provider(SID, rule("enc", AuthInjectionLocation.HEADER, "X-Key", "{{auth.key | base64Encode}}"));
        SessionTake unknown = take(alice(AuthState.empty()), provider, "Cookie: sid=1", "X-Key: a2V5");
        assertEquals(1, unknown.problems().size(), unknown.problems().toString());
        assertTrue(unknown.problems().getFirst().contains("Rule 'enc'") && unknown.problems().getFirst().contains("State"));

        SessionTake stored = take(alice(state(Map.of("key", "key"))), provider, "Cookie: sid=1", "X-Key: a2V5");
        assertEquals(List.of(), stored.problems());
        assertTrue(stored.warnings().stream().anyMatch(w -> w.contains("auth.key")), stored.warnings().toString());
    }

    @Test
    void rulesWithNothingToTakeAreNamedNotBlocking() {
        SessionTake take = take(alice(AuthState.empty()), provider(SID,
                rule("body", AuthInjectionLocation.BODY_JSON, "$.t", "{{auth.t}}"),
                rule("otp", AuthInjectionLocation.HEADER, "X-Otp", "{{totp:credentials.otp}}"),
                rule("fixed", AuthInjectionLocation.HEADER, "X-App", "web")), "Cookie: sid=1");
        assertEquals(List.of(), take.problems());
        assertTrue(take.notes().stream().anyMatch(note -> note.contains("'body'")));
        assertTrue(take.notes().stream().anyMatch(note -> note.contains("'otp'")));
        assertEquals(1, take.values().size());
    }

    @Test
    void valueOnlyResponsesBringIsNotMissing() {
        AuthProvider provider = provider(SID, rule("csrf", AuthInjectionLocation.HEADER, "X-CSRF", "{{auth.csrf}}"))
                .withLiveExtractRules(List.of(new ExtractRule("c", "csrf", true, ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER, "X-CSRF", "csrf", List.of())));
        SessionTake take = take(alice(state(Map.of("csrf", "old"))), provider, "Cookie: sid=1");
        assertEquals(List.of(), take.problems());
        assertTrue(take.notes().stream().anyMatch(note -> note.contains("X-CSRF")), take.notes().toString());
    }

    @Test
    void twoFieldsThatDisagreeStop() {
        SessionTake take = take(alice(AuthState.empty()), provider(SID,
                rule("copy", AuthInjectionLocation.HEADER, "X-Sid", "{{auth.sid}}")), "Cookie: sid=1", "X-Sid: 2");
        assertEquals(1, take.problems().size());
        assertTrue(take.problems().getFirst().contains("auth.sid"));
    }

    @Test
    void warnsWhenTheValuesAreAnotherUsers() {
        AuthProfile bob = new AuthProfile("bob", "Bob", "USER", "p", Map.of(), state(Map.of("sid", "B", "tenant", "t1")), true);
        AuthProvider provider = provider(SID, rule("tenant", AuthInjectionLocation.HEADER, "X-Tenant", "{{auth.tenant}}"));
        AuthProfile alice = alice(state(Map.of("sid", "A", "tenant", "t1")));
        SessionTake same = read(alice, provider, List.of(alice, bob), "/", "Cookie: sid=B", "X-Tenant: t1");
        assertTrue(same.warnings().stream().anyMatch(w -> w.contains("Bob") && w.contains("logged in as")), same.warnings().toString());
        SessionTake shared = read(alice, provider, List.of(alice, bob), "/", "Cookie: sid=A2", "X-Tenant: t1");
        assertEquals(List.of(), shared.warnings(), "a tenant both users share says nothing");
    }

    @Test
    void sameValuesAgainAreSaid() {
        SessionTake take = take(alice(state(Map.of("sid", "1"))), provider(SID), "Cookie: sid=1");
        assertTrue(take.warnings().getFirst().contains("stored already"), take.warnings().toString());
    }

    @Test
    void expiryComesFromAJwtAndAnExpiredOneIsAWarning() {
        JwtExpiry.setEnabled(true);
        assertEquals(1_970_000L, take(alice(AuthState.empty()), provider(BEARER), "Authorization: Bearer " + jwt(2_000)).expiresAt());
        SessionTake expired = take(alice(AuthState.empty()), provider(BEARER), "Authorization: Bearer " + jwt(500));
        assertEquals(List.of(), expired.problems());
        assertTrue(expired.warnings().getFirst().contains("expired"), expired.warnings().toString());
    }

    @Test
    void saysWhatHappensAfterTheExpiry() {
        JwtExpiry.setEnabled(true);
        AuthProvider manualOnly = withFlow(AuthFallbackPolicy.MANUAL_ONLY, 300L, AuthKeepAliveConfig.disabled());
        assertTrue(take(alice(AuthState.empty()), manualOnly, "Authorization: Bearer " + jwt(2_000)).expiry().contains("still sent"));
        AuthProvider login = withFlow(AuthFallbackPolicy.LOGIN_ONLY, 0L, AuthKeepAliveConfig.disabled());
        assertTrue(take(alice(AuthState.empty()), login, "Authorization: Bearer x").warnings().getFirst().contains("TTL 0"));
        AuthProvider alive = withFlow(AuthFallbackPolicy.LOGIN_ONLY, 0L, new AuthKeepAliveConfig("ping", List.of(), List.of()));
        assertEquals(List.of(), take(alice(AuthState.empty()), alive, "Authorization: Bearer x").warnings(), "keep-alive uses the taken session");
    }

    private static AuthProvider withFlow(AuthFallbackPolicy policy, long ttl, AuthKeepAliveConfig keepAlive) {
        return new AuthProvider("p", "Shop", "", true, "login", "", "", List.of(BEARER), List.of(), List.of(), policy,
                AuthRetryPolicy.NO_RETRY, ttl, keepAlive);
    }

    @Test
    void manualProfileReadsTheHeadersAndCookiesItStores() {
        AuthProfile manual = new AuthProfile("m", "M", "USER", AuthProfile.MANUAL_PROVIDER_ID, Map.of(),
                new AuthState(Map.of(), Map.of("X-Key", "k0"), Map.of("sid", "s0"), 0L, 0L), true);
        SessionTake take = read(manual, null, List.of(manual), "/", "X-Key: k1", "Cookie: b=1", "Cookie: sid=s1");
        assertEquals(List.of(), take.problems());
        assertEquals(Map.of("X-Key", "k1"), take.taken().headers());
        assertEquals(Map.of("sid", "s1"), take.taken().cookies());

        assertTrue(read(manual, null, List.of(manual), "/", "X-Key: k1").problems().getFirst().contains("cookie sid"));
        AuthProfile empty = new AuthProfile("m", "M", "USER", AuthProfile.MANUAL_PROVIDER_ID, Map.of(), AuthState.empty(), true);
        assertEquals(1, read(empty, null, List.of(empty), "/", "X-Key: k1").problems().size());
    }

    @Test
    void readsAQueryParameterAndEveryCookieLine() {
        SessionTake take = read(alice(AuthState.empty()), provider(rule("q", AuthInjectionLocation.QUERY, "k", "{{auth.k}}"),
                rule("all", AuthInjectionLocation.HEADER, "Cookie", "{{auth.jar}}")), List.of(), "/a?k=v%201", "Cookie: a=1", "cookie: b=2");
        assertEquals(Map.of("k", "v 1", "jar", "a=1; b=2"), take.taken().variables());
    }

    private SessionTake take(AuthProfile profile, AuthProvider provider, String... headers) {
        return read(profile, provider, List.of(profile), "/", headers);
    }

    private SessionTake read(AuthProfile profile, AuthProvider provider, List<AuthProfile> all, String path, String... headers) {
        return SessionTake.read(profile, provider, all, Set.of(), auth, path, Arrays.asList(headers), NOW);
    }

    private static AuthProfile alice(AuthState state) {
        return new AuthProfile("alice", "Alice", "USER", "p", Map.of(), state, true);
    }

    private static AuthState state(Map<String, String> variables) {
        return new AuthState(variables, Map.of(), Map.of(), 0L, 1L);
    }

    private static AuthProvider provider(AuthInjectionRule... rules) {
        return new AuthProvider("p", "Shop", "", true, "", "", "", List.of(rules), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 300L);
    }

    private static AuthInjectionRule rule(String name, AuthInjectionLocation location, String target, String template) {
        return new AuthInjectionRule(name, name, true, location, target, template, AuthInjectionMode.OVERRIDE);
    }

    private static String jwt(long exp) {
        var url = Base64.getUrlEncoder().withoutPadding();
        return url.encodeToString("{\"alg\":\"HS256\"}".getBytes()) + "." + url.encodeToString(("{\"exp\":" + exp + "}").getBytes()) + ".s";
    }
}
