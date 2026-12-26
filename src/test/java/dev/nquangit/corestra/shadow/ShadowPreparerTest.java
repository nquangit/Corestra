package dev.nquangit.corestra.shadow;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.AuthStore;
import dev.nquangit.corestra.auth.runtime.AuthEnsureResult;
import dev.nquangit.corestra.auth.runtime.AuthEnsureStatus;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.http.inject.InjectionService;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class ShadowPreparerTest {
    private static final AuthProvider PROVIDER = new AuthProvider("p1", "App", "", true, "login", "", "",
            List.of(new AuthInjectionRule("r1", "Bearer", true, AuthInjectionLocation.HEADER, "Authorization",
                            "Bearer {{auth.token}}", AuthInjectionMode.OVERRIDE),
                    new AuthInjectionRule("r2", "Session cookie", true, AuthInjectionLocation.COOKIE, "sid",
                            "{{auth.sid}}", AuthInjectionMode.SKIP_IF_PRESENT)),
            List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY);

    private final Map<String, AuthProfile> profiles = new LinkedHashMap<>();
    private final List<String> ensured = new ArrayList<>();

    private final AuthStore store = new AuthStore() {
        @Override public Optional<AuthProvider> authProvider(String id) { return "p1".equals(id) ? Optional.of(PROVIDER) : Optional.empty(); }
        @Override public List<AuthProfile> authProfiles() { return List.copyOf(profiles.values()); }
        @Override public Optional<AuthProfile> authProfile(String id) { return Optional.ofNullable(profiles.get(id)); }
        @Override public void saveAuthProfile(AuthProfile profile) { profiles.put(profile.id(), profile); }
    };

    private ShadowPreparer preparer(Function<String, AuthEnsureResult> ensure) {
        return new ShadowPreparer(store, id -> { ensured.add(id); return ensure.apply(id); }, new InjectionService(),
                new AuthInjectionRuleRenderer());
    }

    private static AuthProfile user(String id, String name, Map<String, String> state, boolean enabled) {
        return new AuthProfile(id, name, "user", "p1", Map.of(), new AuthState(state, Map.of(), Map.of(), 0, 0), enabled);
    }

    private static ShadowRequest captured() {
        return ShadowRequest.parse(true, "app.test", 8443, ("GET /api/me HTTP/1.1\r\nHost: app.test:8443\r\n"
                + "Authorization: Bearer ALICE\r\nCookie: sid=alice-sid; theme=dark\r\nX-Corestra-User: alice\r\n"
                + "X-Api-Key: captured\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    void appliesTheActorsAuthAfterStrippingTheCapturedIdentity() {
        AuthProfile bob = user("bob", "Bob", Map.of(), true);
        profiles.put("bob", bob);
        AuthProfile loggedIn = user("bob", "Bob", Map.of("token", "BOB", "sid", "bob-sid"), true);
        ShadowRequest prepared = preparer(id -> AuthEnsureResult.success(id, AuthEnsureStatus.REFRESHED, "", loggedIn, List.of()))
                .prepare("bob", captured());

        assertEquals(List.of("bob"), ensured, "logs the actor in first (AuthManager.ensureAuth)");
        assertEquals("Bearer BOB", prepared.header("Authorization"));
        assertEquals("theme=dark; sid=bob-sid", prepared.header("Cookie"), "captured sid stripped, other cookies kept");
        assertNull(prepared.header("X-Corestra-User"));
        assertNull(prepared.header("X-Api-Key"), "well-known identity names are scrubbed");
        assertEquals("app.test:8443", prepared.header("Host"));
        assertEquals("GET /api/me HTTP/1.1", prepared.requestLine());
        assertEquals("app.test", prepared.host());
        assertEquals(8443, prepared.port());
    }

    @Test
    void anonymousOnlyRemovesAuthAndNeverLogsIn() {
        profiles.put("anon", AuthProfile.anonymous("anon", "Anonymous - App", "p1"));
        ShadowRequest prepared = preparer(id -> { throw new AssertionError("no login"); }).prepare("anon", captured());
        assertNull(prepared.header("Authorization"));
        assertEquals("theme=dark", prepared.header("Cookie"));
        assertTrue(ensured.isEmpty());
    }

    @Test
    void refusesDeletedDisabledAndFailedLoginActors() {
        profiles.put("off", user("off", "Off", Map.of("token", "x"), false));
        profiles.put("bad", user("bad", "Bad", Map.of(), true));
        ShadowPreparer preparer = preparer(id -> AuthEnsureResult.failed(id, "wrong password", Optional.empty(), List.of()));
        assertEquals("Auth Profile was deleted",
                assertThrows(IllegalStateException.class, () -> preparer.prepare("gone", captured())).getMessage());
        assertEquals("'Off' is disabled",
                assertThrows(IllegalStateException.class, () -> preparer.prepare("off", captured())).getMessage());
        assertEquals("login failed: wrong password",
                assertThrows(IllegalStateException.class, () -> preparer.prepare("bad", captured())).getMessage());
    }

    @Test
    void aScrubbedBodyGetsItsContentLengthRecomputedAndPwnFoxIsStripped() {
        profiles.put("anon", AuthProfile.anonymous("anon", "Anonymous - App", "p1"));
        String body = "access_token=ALICE&x=1";
        ShadowRequest original = ShadowRequest.parse(true, "app.test", 443, ("POST /api HTTP/1.1\r\nHost: app.test\r\n"
                + "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: " + body.length() + "\r\n"
                + "X-PwnFox-Color: green\r\n\r\n" + body).getBytes(StandardCharsets.ISO_8859_1));
        ShadowRequest prepared = preparer(id -> { throw new AssertionError("no login"); }).prepare("anon", original);
        assertEquals("x=1", prepared.body());
        assertEquals("3", prepared.header("Content-Length"));
        assertNull(prepared.header("X-PwnFox-Color"), "a PwnFox colour must not reach the replay or an actor socket");
    }

    @Test
    void requestRoundTripsItsBytes() {
        byte[] raw = "POST /x?y=1 HTTP/2\r\nHost: a\r\nContent-Type: application/octet-stream\r\n\r\n\u00ff\u0000\u00e9"
                .getBytes(StandardCharsets.ISO_8859_1);
        ShadowRequest request = ShadowRequest.parse(false, "a", 80, raw);
        assertArrayEquals(raw, request.raw());
        assertEquals("POST", request.method());
        assertEquals("/x?y=1", request.path());
        assertEquals("http://a/x?y=1", request.url());
    }

    @Test
    void aVietnameseValueGoesOutAsUtf8() {
        AuthProfile bob = user("bob", "Bob", Map.of("token", "Qu\u1ebf", "sid", "s"), true);
        profiles.put("bob", bob);
        ShadowRequest prepared = preparer(id -> AuthEnsureResult.success(id, AuthEnsureStatus.REFRESHED, "", bob, List.of())).prepare("bob", captured());
        assertTrue(new String(prepared.raw(), StandardCharsets.UTF_8).contains("Authorization: Bearer Qu\u1ebf\r\n"));
    }
}
