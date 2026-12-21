package dev.nquangit.corestra.auth.template;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OidcDiscoveryTest {
    @Test
    void urlAppendsTheWellKnownPathOnce() {
        assertEquals("https://idp/realms/a/.well-known/openid-configuration", OidcDiscovery.url(" https://idp/realms/a/ "));
        assertEquals("https://idp/.well-known/openid-configuration", OidcDiscovery.url("https://idp/.well-known/openid-configuration"));
        assertThrows(IllegalArgumentException.class, () -> OidcDiscovery.url(" "));
    }

    @Test
    void parseReadsTheEndpoints() {
        OidcDiscovery.Endpoints endpoints = OidcDiscovery.parse("{\"issuer\":\"https://idp\",\"token_endpoint\":\"https://idp/token\","
                + "\"authorization_endpoint\":\"https://idp/auth\",\"jwks_uri\":\"x\"}");
        assertEquals(new OidcDiscovery.Endpoints("https://idp", "https://idp/token", "https://idp/auth"), endpoints);
    }

    @Test
    void crossHostEndpointsAreNamedInAWarning() {
        String url = "https://idp.example/.well-known/openid-configuration";
        assertTrue(OidcDiscovery.crossHostWarning(url, new OidcDiscovery.Endpoints("", "https://IDP.example/token",
                "https://idp.example/auth")).isEmpty());
        String warning = OidcDiscovery.crossHostWarning(url, new OidcDiscovery.Endpoints("",
                "https://evil.test/token", "")).orElseThrow();
        assertTrue(warning.contains("idp.example") && warning.contains("evil.test"), warning);
    }

    @Test
    void parseRefusesHtmlAndDocumentsWithoutTokenEndpoint() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> OidcDiscovery.parse("<html>login</html>"))
                .getMessage().contains("not a JSON"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> OidcDiscovery.parse("{\"issuer\":\"x\"}"))
                .getMessage().contains("token_endpoint"));
    }
}
