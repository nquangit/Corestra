package dev.nquangit.corestra.shadow;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ShadowDeciderTest {
    private static final String URL = "https://app.test/api/users/1";

    private static ShadowConfig on() {
        return ShadowConfig.defaults().withEnabled(true);
    }

    private static ShadowConfig config(List<String> tools, ShadowConfig.Scope scope, List<String> hosts, List<String> methods) {
        return new ShadowConfig(true, List.of("alice"), tools, scope, hosts, methods, null, null, List.of(), 60, 200, 2, 0);
    }

    private static ShadowDecider.Traffic get(String path, String contentType) {
        return new ShadowDecider.Traffic("PROXY", "GET", "app.test", path, contentType);
    }

    @Test
    void defaultsAreOffProxyOnlySafeMethodsAndBurpScope() {
        ShadowConfig defaults = ShadowConfig.defaults();
        assertFalse(defaults.enabled());
        assertEquals(List.of("PROXY"), defaults.tools());
        assertEquals(List.of("GET", "HEAD", "OPTIONS"), defaults.methods());
        assertEquals(ShadowConfig.Scope.BURP, defaults.scope());
        assertEquals("Shadow replay is off", ShadowDecider.skipReason(defaults, get("/a", null), url -> true, URL));
        assertEquals("no actors chosen", ShadowDecider.skipReason(on(), get("/a", null), url -> true, URL));
    }

    @Test
    void replaysOnlyChosenToolsAndMethods() {
        ShadowConfig config = config(null, ShadowConfig.Scope.BURP, List.of(), null);
        assertNull(ShadowDecider.skipReason(config, get("/api/users/1", "application/json"), url -> true, URL));
        assertTrue(ShadowDecider.takesTool(config, "Proxy".toUpperCase()));
        assertFalse(ShadowDecider.takesTool(config, "REPEATER"));
        assertEquals("tool REPEATER not chosen", ShadowDecider.skipReason(config,
                new ShadowDecider.Traffic("REPEATER", "GET", "app.test", "/a", null), url -> true, URL));
        assertEquals("method POST not chosen", ShadowDecider.skipReason(config,
                new ShadowDecider.Traffic("PROXY", "POST", "app.test", "/a", null), url -> true, URL));
        ShadowConfig withPost = config(List.of("proxy", "repeater"), ShadowConfig.Scope.BURP, List.of(), List.of("get", "post"));
        assertEquals(List.of("POST"), withPost.unsafeMethods());
        assertNull(ShadowDecider.skipReason(withPost,
                new ShadowDecider.Traffic("REPEATER", "POST", "app.test", "/a", null), url -> true, URL));
    }

    @Test
    void scopeIsBurpScopeOrTheHostList() {
        ShadowConfig burp = config(null, ShadowConfig.Scope.BURP, List.of(), null);
        assertEquals("out of scope", ShadowDecider.skipReason(burp, get("/a", null), url -> false, URL));
        ShadowConfig hosts = config(null, ShadowConfig.Scope.HOSTS, List.of("*.example.com", "App.Test"), null);
        assertNull(ShadowDecider.skipReason(hosts, get("/a", null), url -> false, URL), "host list ignores Burp scope");
        assertTrue(ShadowDecider.hostMatches(hosts.hosts(), "api.example.com"));
        assertTrue(ShadowDecider.hostMatches(hosts.hosts(), "example.com"));
        assertFalse(ShadowDecider.hostMatches(hosts.hosts(), "badexample.com"));
        assertEquals("out of scope", ShadowDecider.skipReason(hosts,
                new ShadowDecider.Traffic("PROXY", "GET", "other.test", "/a", null), url -> true, URL));
    }

    @Test
    void skipsStaticAssetsByExtensionAndContentType() {
        ShadowConfig config = config(null, ShadowConfig.Scope.BURP, List.of(), null);
        assertEquals("static asset (.js)", ShadowDecider.skipReason(config, get("/static/app.JS?v=3", null), url -> true, URL));
        assertEquals("static content (image/)", ShadowDecider.skipReason(config, get("/avatar", "image/png"), url -> true, URL));
        assertNull(ShadowDecider.skipReason(config, get("/v1.2/users", "application/json; charset=utf-8"), url -> true, URL));
    }

    @Test
    void pathTemplateHidesIdsAndQueryValues() {
        assertEquals("/users/{id}/orders?a&b", ShadowDecider.pathTemplate("/users/42/orders?b=1&a=2"));
        assertEquals("/doc/{id}", ShadowDecider.pathTemplate("/doc/123e4567-e89b-12d3-a456-426614174000"));
        assertEquals("/", ShadowDecider.pathTemplate("/"));
        assertEquals(ShadowDecider.dedupeKey("GET", "App.test", "/users/1", null),
                ShadowDecider.dedupeKey("GET", "app.test", "/users/2", new byte[0]));
        assertNotEquals(ShadowDecider.dedupeKey("POST", "app.test", "/users/1", "a".getBytes(StandardCharsets.UTF_8)),
                ShadowDecider.dedupeKey("POST", "app.test", "/users/1", "b".getBytes(StandardCharsets.UTF_8)));
        assertNotEquals(ShadowDecider.dedupeKey("GET", "a.test", "/x", null), ShadowDecider.dedupeKey("GET", "b.test", "/x", null));
    }

    @Test
    void deduperTakesAKeyOncePerWindowAndStaysBounded() {
        ShadowDecider.Deduper deduper = new ShadowDecider.Deduper();
        assertTrue(deduper.first("k", 1_000, 60_000));
        assertFalse(deduper.first("k", 30_000, 60_000));
        assertTrue(deduper.first("k", 61_001, 60_000));
        assertTrue(deduper.first("x", 0, 0), "window 0 = off");
        assertTrue(deduper.first("x", 0, 0));
        for (int i = 0; i < ShadowDecider.Deduper.MAX_KEYS + 50; i++) deduper.first("key" + i, 100_000, 60_000);
        assertEquals(ShadowDecider.Deduper.MAX_KEYS, deduper.size());
        assertTrue(deduper.first("late", 500_000, 60_000));
        assertEquals(1, deduper.size(), "expired keys are forgotten");
    }
}
