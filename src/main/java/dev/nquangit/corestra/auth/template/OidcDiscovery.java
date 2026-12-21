package dev.nquangit.corestra.auth.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Reads the endpoints of an OpenID Provider configuration document ({@code /.well-known/openid-configuration}). */
public final class OidcDiscovery {
    private static final String WELL_KNOWN = "/.well-known/openid-configuration";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The endpoints a template can prefill; empty text when the document has none. */
    public record Endpoints(String issuer, String tokenEndpoint, String authorizationEndpoint) { }

    private OidcDiscovery() { }

    /** The configuration URL of an issuer (or the URL itself when it already is one). */
    public static String url(String issuerOrUrl) {
        String value = issuerOrUrl == null ? "" : issuerOrUrl.strip();
        if (value.isEmpty()) throw new IllegalArgumentException("Enter the issuer URL first");
        if (value.endsWith(WELL_KNOWN)) return value;
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value + WELL_KNOWN;
    }

    /**
     * Parses a configuration document.
     *
     * @throws IllegalArgumentException when it is not JSON or names no token endpoint
     */
    public static Endpoints parse(String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json == null ? "" : json);
        } catch (java.io.IOException exception) {
            throw new IllegalArgumentException("The response is not a JSON OpenID configuration");
        }
        if (root == null || !root.isObject()) throw new IllegalArgumentException("The response is not a JSON OpenID configuration");
        Endpoints endpoints = new Endpoints(root.path("issuer").asText(""), root.path("token_endpoint").asText(""),
                root.path("authorization_endpoint").asText(""));
        if (endpoints.tokenEndpoint().isBlank()) throw new IllegalArgumentException("The configuration has no token_endpoint");
        return endpoints;
    }
}
