package dev.nquangit.corestra.access.security;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedactionServiceTest {
    @Test
    void redactsAuthorizationCookieAndAccessToken() {
        RedactionService service = new RedactionService();

        assertEquals("<redacted>", service.redactHeader("Authorization", "Bearer abc"));
        assertEquals("<redacted>", service.redactHeader("Cookie", "SESSION=abc"));
        assertEquals("<redacted>", service.redactValue("accessToken", "abc"));
    }

    @Test
    void doesNotRedactNonSensitiveKeys() {
        RedactionService service = new RedactionService();

        assertEquals("Alice", service.redactValue("displayName", "Alice"));
    }

    @Test
    void matchingIsCaseInsensitive() {
        DefaultSensitiveKeyMatcher matcher = new DefaultSensitiveKeyMatcher();

        assertTrue(matcher.isSensitive("authorization"));
        assertTrue(matcher.isSensitive("AUTHORIZATION"));
        assertTrue(matcher.isSensitive("x-csrf-token"));
        assertTrue(matcher.isSensitive("X-CSRF-TOKEN"));
        assertTrue(matcher.isSensitive("Refresh_Token"));
    }

    @Test
    void redactMapReturnsDefensiveUnmodifiableResult() {
        RedactionService service = new RedactionService();
        Map<String, String> values = new LinkedHashMap<>();
        values.put("accessToken", "abc");
        values.put("displayName", "Alice");

        Map<String, String> redacted = service.redactMap(values);
        values.put("displayName", "Changed");

        assertEquals("<redacted>", redacted.get("accessToken"));
        assertEquals("Alice", redacted.get("displayName"));
        assertThrows(UnsupportedOperationException.class, () -> redacted.put("password", "secret"));
    }

    @Test
    void redactHeadersRedactsSensitiveHeaderLines() {
        RedactionService service = new RedactionService();

        List<String> redacted = service.redactHeaders(List.of(
                "Authorization: Bearer abc",
                "X-Display-Name: Alice",
                "Set-Cookie: SESSION=abc"));

        assertEquals(List.of(
                "Authorization: <redacted>",
                "X-Display-Name: Alice",
                "Set-Cookie: <redacted>"), redacted);
    }

    @Test
    void commonTokenAndKeyNamesAreSensitive() {
        DefaultSensitiveKeyMatcher matcher = new DefaultSensitiveKeyMatcher();

        for (String key : List.of("X-API-Key", "x-auth-token", "api_key", "apikey", "client_secret",
                "access_token", "refresh_token", "id_token", "auth_token", "Proxy-Authorization", "private_key")) {
            assertTrue(matcher.isSensitive(key), key);
        }
        assertFalse(matcher.isSensitive("page"));
        assertFalse(matcher.isSensitive("tokenizer"));
    }

    @Test
    void redactHttpMessageRedactsQueryStringSecretsSnakeCaseBodyFieldsAndBareJwts() {
        RedactionService service = new RedactionService();
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.c2lnbmF0dXJlLXZhbHVl";

        String redacted = service.redactHttpMessage("GET /cb?page=2&access_token=qtok&api_key=qkey HTTP/1.1\n"
                + "X-API-Key: hkey\n"
                + "X-Debug: trace " + jwt + "\n"
                + "\n"
                + "{\"access_token\":\"btok\",\"client_secret\":\"bsec\",\"note\":\"" + jwt + "\"}\n"
                + "refresh_token=ftok&name=alice");

        assertTrue(redacted.startsWith("GET /cb?page=2&access_token=<redacted>&api_key=<redacted> HTTP/1.1"), redacted);
        assertTrue(redacted.contains("X-API-Key: <redacted>"));
        assertTrue(redacted.contains("X-Debug: trace <redacted>"));
        assertFalse(redacted.contains("qtok"));
        assertFalse(redacted.contains("btok"));
        assertFalse(redacted.contains("bsec"));
        assertFalse(redacted.contains("ftok"));
        assertFalse(redacted.contains(jwt));
        assertTrue(redacted.contains("name=alice"));
    }

    @Test
    void redactHttpMessageRedactsSensitiveHeadersAndInlineSecrets() {
        RedactionService service = new RedactionService();

        String redacted = service.redactHttpMessage("""
                GET / HTTP/1.1
                Authorization: Bearer abc
                Cookie: SESSION=abc
                X-Display-Name: Alice

                {"accessToken":"secret","displayName":"Alice"}""");

        assertTrue(redacted.contains("Authorization: <redacted>"));
        assertTrue(redacted.contains("Cookie: <redacted>"));
        assertTrue(redacted.contains("X-Display-Name: Alice"));
        assertTrue(redacted.contains("\"accessToken\":\"<redacted>\""));
        assertTrue(redacted.contains("\"displayName\":\"Alice\""));
    }

    @Test
    void redactsTotpSeedsWhateverTheKeyIsNamed() {
        RedactionService service = new RedactionService();

        assertEquals("<redacted>", service.redactValue("mfa", "otpauth://totp/x?secret=GEZDGNBVGY3TQOJQ"));
        assertEquals("<redacted>", service.redactValue("otp_secret", "GEZDGNBVGY3TQOJQ"));
        assertEquals("<redacted>", service.redactValue("totp", "GEZDGNBVGY3TQOJQ"));
        assertEquals("alice", service.redactValue("username", "alice"));
    }

    @Test
    void sessionTokenSecretAndJwtNamesAreSensitiveIncludingSuffixes() {
        RedactionService exports = new RedactionService();
        RedactionService evidence = new RedactionService(DefaultSensitiveKeyMatcher.forEvidence(java.util.Set::of), null);

        for (String name : List.of("X-Session-Token", "X-Amz-Security-Token", "token", "secret", "jwt", "client_secret")) {
            assertTrue(exports.isSensitiveKey(name), name);
            assertTrue(evidence.isSensitiveKey(name), name);
        }
        for (String name : List.of("X-Tenant-Token", "webhook-secret", "PHP-Session", "my_session", "confirmToken")) {
            assertTrue(evidence.isSensitiveKey(name), name);
            assertFalse(exports.isSensitiveKey(name), "exports keep scenario values: " + name);
        }
        RedactionService service = evidence;
        for (String name : List.of("Accept", "Content-Type", "tokens", "session-count", "x-request-id")) {
            assertFalse(service.isSensitiveKey(name), name);
        }
    }

    @Test
    void bodyFieldsEndingInTokenOrSecretAndJwtFieldsAreRedacted() {
        String redacted = new RedactionService().redactHttpMessage(
                "HTTP/1.1 200 OK\n\n{\"token\":\"t-1\",\"page_token\":\"p-2\",\"webhook_secret\":\"s-3\",\"jwt\":\"j-4\","
                        + "\"tokenType\":\"Bearer\"}");

        assertFalse(redacted.contains("t-1"));
        assertFalse(redacted.contains("p-2"));
        assertFalse(redacted.contains("s-3"));
        assertFalse(redacted.contains("j-4"));
        assertTrue(redacted.contains("\"tokenType\":\"Bearer\""));
    }

    @Test
    void namesTheProjectsAuthProvidersInjectAreRedacted() {
        dev.nquangit.corestra.auth.AuthProvider provider = new dev.nquangit.corestra.auth.AuthProvider("p", "Shop", "",
                true, "login", "", "", List.of(
                rule("h", dev.nquangit.corestra.auth.AuthInjectionLocation.HEADER, "X-Tenant-Key"),
                rule("c", dev.nquangit.corestra.auth.AuthInjectionLocation.COOKIE, "shopper"),
                rule("q", dev.nquangit.corestra.auth.AuthInjectionLocation.QUERY, "k")),
                List.of(), List.of(), dev.nquangit.corestra.auth.AuthFallbackPolicy.LOGIN_ONLY,
                dev.nquangit.corestra.auth.AuthRetryPolicy.NO_RETRY, 0L);
        ProviderInjectedNames names = new ProviderInjectedNames(() -> List.of(provider));
        RedactionService service = new RedactionService(DefaultSensitiveKeyMatcher.forEvidence(names), null);

        assertEquals(java.util.Set.of("x-tenant-key", "shopper", "k"), names.get());
        String redacted = service.redactHttpMessage("GET /a?k=v-1&page=2 HTTP/1.1\nX-Tenant-Key: v-2\nAccept: */*\n\n");
        assertFalse(redacted.contains("v-1"));
        assertFalse(redacted.contains("v-2"));
        assertTrue(redacted.contains("page=2"));
        assertTrue(redacted.contains("Accept: */*"));
        assertFalse(new RedactionService().isSensitiveKey("X-Tenant-Key"));
    }

    private static dev.nquangit.corestra.auth.AuthInjectionRule rule(String id,
            dev.nquangit.corestra.auth.AuthInjectionLocation location, String target) {
        return new dev.nquangit.corestra.auth.AuthInjectionRule(id, id, true, location, target, "{{auth.v}}",
                dev.nquangit.corestra.auth.AuthInjectionMode.OVERRIDE);
    }
}
