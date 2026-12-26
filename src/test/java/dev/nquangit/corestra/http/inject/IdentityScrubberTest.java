package dev.nquangit.corestra.http.inject;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class IdentityScrubberTest {
    private final IdentityScrubber scrubber = new IdentityScrubber();

    @Test
    void removesCapturedCookiesAndAuthorizationButKeepsOtherHeaders() {
        StoredRequestTemplate scrubbed = scrubber.scrub(request("/orders/7", List.of(
                "Host: example.test",
                "Authorization: Bearer admin-token",
                "Cookie: session=admin; remember_me=admin-remember",
                "X-Trace: one"), ""));

        assertEquals(List.of("Host: example.test", "X-Trace: one"), scrubbed.headerLines());
    }

    @Test
    void keepsTemplatedIdentityAndNonIdentityCookies() {
        StoredRequestTemplate scrubbed = scrubber.scrub(request("/orders/7", List.of(
                "Authorization: Bearer {{auth.accessToken}}",
                "Cookie: session=admin; token={{auth.t}}; theme=dark; XSRF-TOKEN=x1; __cf_bm=cf; JSESSIONID=j;"
                        + " connect.sid=c; laravel_session=l; access_token=a; lang=en"), ""));

        assertEquals(List.of(
                "Authorization: Bearer {{auth.accessToken}}",
                "Cookie: token={{auth.t}}; theme=dark; XSRF-TOKEN=x1; __cf_bm=cf; lang=en"), scrubbed.headerLines());
    }

    @Test
    void actorScrubberAlsoRemovesNamesTheActorsAuthWillSet() {
        dev.nquangit.corestra.auth.AuthProfile actor = new dev.nquangit.corestra.auth.AuthProfile(
                "a1", "Alice", "user", "manual", java.util.Map.of(),
                new dev.nquangit.corestra.auth.AuthState(java.util.Map.of(),
                        java.util.Map.of("X-Tenant-Auth", "{{auth.t}}"), java.util.Map.of("prefs_id", "p"), 0, 0),
                true);

        StoredRequestTemplate scrubbed = dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer.identityScrubber(actor, null).scrub(request("/a",
                List.of("X-Tenant-Auth: captured", "Cookie: prefs_id=captured; theme=dark"), ""));

        assertEquals(List.of("Cookie: theme=dark"), scrubbed.headerLines());
    }

    @Test
    void removesWellKnownTokenHeadersCaseInsensitively() {
        StoredRequestTemplate scrubbed = scrubber.scrub(request("/", List.of(
                "x-api-key: k1",
                "X-Auth-Token: t1",
                "X-Access-Token: t2",
                "Proxy-Authorization: Basic keep",
                "Accept: */*"), ""));

        assertEquals(List.of("Proxy-Authorization: Basic keep", "Accept: */*"), scrubbed.headerLines());
    }

    @Test
    void removesCapturedTokenQueryParametersOnly() {
        StoredRequestTemplate scrubbed = scrubber.scrub(request(
                "/api/items?page=2&access_token=abc&api_key=k&id={{data.id}}&token={{auth.t}}",
                List.of(), ""));

        assertEquals("/api/items?page=2&id={{data.id}}&token={{auth.t}}", scrubbed.pathAndQuery());
    }

    @Test
    void dropsQuestionMarkWhenEveryParameterIsRemoved() {
        StoredRequestTemplate scrubbed = scrubber.scrub(request("/api/items?access_token=abc", List.of(), ""));

        assertEquals("/api/items", scrubbed.pathAndQuery());
    }

    @Test
    void extraHeaderAndQueryNamesFromProvidersAreScrubbed() {
        IdentityScrubber custom = new IdentityScrubber(
                java.util.Set.of("X-Tenant-Session"), java.util.Set.of("sid"), java.util.Set.of());
        StoredRequestTemplate scrubbed = custom.scrub(request("/a?sid=1&q=2",
                List.of("X-Tenant-Session: s", "Accept: */*"), "body"));

        assertEquals(List.of("Accept: */*"), scrubbed.headerLines());
        assertEquals("/a?q=2", scrubbed.pathAndQuery());
        assertEquals("body", scrubbed.body());
    }

    @Test
    void removesFormBodyIdentityPairsWithoutRewritingTheOthers() {
        IdentityScrubber custom = new IdentityScrubber(
                java.util.Set.of(), java.util.Set.of("tenant_token"), java.util.Set.of());
        String body = "keep=%2f+X&access%5Ftoken=secret&&tenant_token=gone&flag"
                + "&api_key={{auth.key}}&tail=x%26y";

        StoredRequestTemplate scrubbed = custom.scrub(request("/",
                List.of("Content-Type: application/x-www-form-urlencoded; charset=UTF-8"), body));

        assertEquals("keep=%2f+X&&flag&api_key={{auth.key}}&tail=x%26y", scrubbed.body());
    }

    @Test
    void removesJsonIdentityFieldsAtTheTopLevelAndInGraphqlVariables() {
        String body = " \n {\"ACCESS_TOKEN\":\"captured\",\"keep\":1,\"variables\":"
                + "{\"id_token\":\"captured\",\"name\":\"alice\"},\"nested\":{\"token\":\"keep\"}}";

        var scrubbed = scrubber.scrub("POST /graphql HTTP/1.1", List.of(), body);

        assertEquals("{\"keep\":1,\"variables\":{\"name\":\"alice\"},\"nested\":{\"token\":\"keep\"}}",
                scrubbed.body());
    }

    @Test
    void keepsJsonIdentityFieldsWhoseValuesContainPlaceholders() {
        String body = "{\"access_token\":\"{{auth.access}}\",\"variables\":"
                + "{\"token\":\"pre-{{auth.token}}-post\",\"refresh_token\":\"captured\"}}";

        var scrubbed = scrubber.scrub("POST /graphql HTTP/1.1", List.of("Content-Type: application/graphql+json"), body);

        assertEquals("{\"access_token\":\"{{auth.access}}\",\"variables\":"
                + "{\"token\":\"pre-{{auth.token}}-post\"}}", scrubbed.body());
    }

    @Test
    void leavesJsonLookingBodyAloneForAnUnrelatedContentType() {
        String body = "{\"access_token\":\"captured\"}";

        var scrubbed = scrubber.scrub("POST / HTTP/1.1", List.of("Content-Type: text/plain"), body);

        assertEquals(body, scrubbed.body());
        assertFalse(scrubbed.changed());
    }

    @Test
    void returnsSameInstanceWhenNothingToScrub() {
        StoredRequestTemplate original = request("/a?q=1",
                List.of("Accept: */*", "Content-Type: application/json"), "{\"name\":\"alice\"}");

        assertSame(original, scrubber.scrub(original));
    }

    @Test
    void descriptionListsBodyFields() {
        assertTrue(scrubber.describe().stream().anyMatch(line -> line.startsWith("Body fields: ")
                && line.contains("access_token") && line.contains("refresh_token")));
    }

    @Test
    void liveScrubEditsOnlyTheIdentityPartsAndLeavesOtherCookieHeadersByteForByte() {
        IdentityScrubber live = IdentityScrubber.fromConfig(new IdentityScrubber(
                java.util.Set.of("X-Tenant"), java.util.Set.of("k"), java.util.Set.of("app_state")).config());
        var scrubbed = live.scrub("GET /a?k=1&q=2 HTTP/1.1", List.of(
                "Host: h", "X-Tenant: t", "Cookie: theme=dark;lang=en", "Cookie: app_state=s; x=1"));
        assertEquals("GET /a?q=2 HTTP/1.1", scrubbed.requestLine());
        assertEquals(List.of("Host: h", "Cookie: theme=dark;lang=en", "Cookie: x=1"), scrubbed.headers());
        assertTrue(scrubbed.changed());
        assertFalse(live.scrub("GET / HTTP/1.1", List.of("Accept: */*")).changed());
        assertEquals("header=x-tenant\nquery=k\ncookie=app_state", live.config());
        assertEquals(new IdentityScrubber().config(), IdentityScrubber.fromConfig("").config(), "blank = defaults only");
    }

    @Test
    void providerSigV4AddsTheSigningHeaders() {
        dev.nquangit.corestra.auth.AuthProvider provider = new dev.nquangit.corestra.auth.AuthProvider("p", "AWS", "", true,
                "", "", "", List.of(new dev.nquangit.corestra.auth.AuthInjectionRule("s", "Sign", true,
                dev.nquangit.corestra.auth.AuthInjectionLocation.AWS_SIGV4, "", "region=x",
                dev.nquangit.corestra.auth.AuthInjectionMode.OVERRIDE)), List.of(), List.of(),
                dev.nquangit.corestra.auth.AuthFallbackPolicy.MANUAL_ONLY, dev.nquangit.corestra.auth.AuthRetryPolicy.NO_RETRY, 0L);
        IdentityScrubber scrubber = dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer.identityScrubber(null, provider);
        assertEquals(List.of("Host: h"), scrubber.scrub("GET / HTTP/1.1", List.of("Host: h", "X-Amz-Date: d",
                "X-Amz-Security-Token: t", "X-Amz-Content-Sha256: c", "Authorization: AWS4-HMAC-SHA256 x")).headers());
    }

    @Test
    void removesLoginCookiesOfCommonPlatforms() {
        for (String name : List.of(".ASPXAUTH", ".AspNetCore.Cookies", ".AspNetCore.CookiesC1", ".AspNetCore.CookiesC2",
                ".AspNet.ApplicationCookie", "FedAuth", "FedAuth1", "rtFa", "LtpaToken", "LtpaToken2", "MYSAPSSO2",
                "wordpress_logged_in_5c016e8f0f95f039102cbe8366c5c7f3", "wordpress_sec_5c016e8f0f95f039102cbe8366c5c7f3")) {
            assertTrue(scrubber.isIdentityCookie(name), name);
        }
    }

    @Test
    void keepsAntiforgeryLoadBalancerWafAndPreferenceCookies() {
        for (String name : List.of("XSRF-TOKEN", "csrftoken", "__RequestVerificationToken", ".AspNetCore.Antiforgery.cdV5uW_Ejgc",
                ".AspNetCore.Culture", ".AspNetCore.Mvc.CookieTempDataProvider", "AWSALB", "AWSALBCORS", "ARRAffinity",
                "ARRAffinitySameSite", "BIGipServerpool_web", "ROUTEID", "__cf_bm", "cf_clearance", "_abck", "ak_bmsc",
                "visid_incap_123", "datadome", "wordpress_test_cookie", "wp-settings-1", "wp-settings-time-1", "sap-usercontext",
                "theme", "lang", "MyFedAuthor", "x.aspxauth")) {
            assertFalse(scrubber.isIdentityCookie(name), name);
        }
    }

    private static StoredRequestTemplate request(String pathAndQuery, List<String> headers, String body) {
        return new StoredRequestTemplate("GET", "https", "example.test", 443, pathAndQuery, headers, body);
    }
}
