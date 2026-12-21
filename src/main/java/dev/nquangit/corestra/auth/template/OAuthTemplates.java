package dev.nquangit.corestra.auth.template;

import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.RuleType;
import dev.nquangit.corestra.interaction.InteractiveInputConfig;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Builds a ready Auth Provider and its Flowise login/refresh flows for a common OAuth 2.0 / OIDC grant. Everything
 * generated is ordinary, editable data: the token requests are flow steps whose values come from inject rules, the
 * provider's own values (client id/secret, scope, audience, redirect URI) are the flows' default variables, and an
 * Auth Profile credential with the same name ({@code client_id}, …) overrides them for that actor.
 */
public final class OAuthTemplates {
    /** Auth State key of the access token. */
    public static final String ACCESS_TOKEN = "accessToken";
    /** Auth State key of the refresh token (also the credential that seeds the refresh-token grant). */
    public static final String REFRESH_TOKEN = "refreshToken";
    /** Auth State key of the OIDC id token. */
    public static final String ID_TOKEN = "idToken";
    /** Auth State key of the token lifetime in seconds (read by the auth runtime as the state's expiry). */
    public static final String EXPIRES_IN = "expiresIn";
    /** Variable holding the IdP session cookie the authorization request is sent with (Cookie mode). */
    public static final String IDP_COOKIE = "idpCookie";

    /** OAuth 2.0 grants with a template. */
    public enum Grant {
        CLIENT_CREDENTIALS("Client credentials"),
        PASSWORD("Resource owner password"),
        REFRESH_TOKEN("Refresh token (rotating)"),
        AUTHORIZATION_CODE_PKCE("Authorization code + PKCE");
        private final String label;
        Grant(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    /** How the client authenticates to the token endpoint. */
    public enum ClientAuth {
        BASIC("HTTP Basic header"), BODY("Client id/secret in the body");
        private final String label;
        ClientAuth(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    /** How the authorization code is obtained. */
    public enum CodeMode {
        COOKIE("IdP session cookie: send the authorize request, read the code from Location"),
        PASTE("Ask me: open the authorize URL in a browser, paste the redirect URL");
        private final String label;
        CodeMode(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    /** What the user filled in; null text is empty, everything is stripped. */
    public record Inputs(String name, Grant grant, String tokenUrl, String clientId, String clientSecret,
                         String scope, String audience, ClientAuth clientAuth,
                         String authorizeUrl, String redirectUri, CodeMode codeMode,
                         boolean sessionLostOn403) {
        /** Inputs with 401 as the only "session lost" status (403 is usually a correct denial). */
        public Inputs(String name, Grant grant, String tokenUrl, String clientId, String clientSecret, String scope,
                      String audience, ClientAuth clientAuth, String authorizeUrl, String redirectUri, CodeMode codeMode) {
            this(name, grant, tokenUrl, clientId, clientSecret, scope, audience, clientAuth, authorizeUrl, redirectUri,
                    codeMode, false);
        }

        public Inputs {
            name = text(name);
            grant = Objects.requireNonNullElse(grant, Grant.CLIENT_CREDENTIALS);
            tokenUrl = text(tokenUrl);
            clientId = text(clientId);
            clientSecret = text(clientSecret);
            scope = text(scope);
            audience = text(audience);
            clientAuth = Objects.requireNonNullElse(clientAuth, ClientAuth.BASIC);
            authorizeUrl = text(authorizeUrl);
            redirectUri = text(redirectUri);
            codeMode = Objects.requireNonNullElse(codeMode, CodeMode.COOKIE);
        }
    }

    /** The provider and the flows it references (add the flows to Flowise before saving the provider). */
    public record Result(AuthProvider provider, List<FlowDefinition> flows) { }

    private OAuthTemplates() { }

    /**
     * Generates the provider and its flows.
     *
     * @throws IllegalArgumentException naming the first input that is missing or invalid
     */
    public static Result generate(Inputs in, Supplier<String> ids) {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(ids, "ids");
        if (in.name().isEmpty()) throw new IllegalArgumentException("Name is required");
        Endpoint token = Endpoint.parse(in.tokenUrl(), "Token endpoint");
        Endpoint authorize = null;
        if (in.grant() == Grant.AUTHORIZATION_CODE_PKCE) {
            authorize = Endpoint.parse(in.authorizeUrl(), "Authorization endpoint");
            if (in.redirectUri().isEmpty()) throw new IllegalArgumentException("Redirect URI is required");
            if (in.clientId().isEmpty()) throw new IllegalArgumentException("Client id is required");
        }
        Generator generator = new Generator(in, ids);
        List<FlowDefinition> flows = new ArrayList<>();
        FlowDefinition login = switch (in.grant()) {
            case CLIENT_CREDENTIALS -> generator.flow("Login (client credentials)",
                    generator.tokenStep("Token (client credentials)", token, "client_credentials", List.of()));
            case PASSWORD -> generator.flow("Login (password)",
                    generator.tokenStep("Token (password)", token, "password", List.of(
                            generator.form("username", "{{credentials.username}}"),
                            generator.form("password", "{{credentials.password}}"))));
            // The Auth State value (newest, rotated) wins over the credential of the same name: see AuthFlowExecutor.
            case REFRESH_TOKEN -> generator.flow("Login (refresh token)", generator.refreshStep(token, "{{" + REFRESH_TOKEN + "}}"));
            case AUTHORIZATION_CODE_PKCE -> generator.pkceFlow(token, authorize);
        };
        flows.add(login);
        String refreshId = "";
        if (in.grant() == Grant.PASSWORD || in.grant() == Grant.AUTHORIZATION_CODE_PKCE) {
            FlowDefinition refresh = generator.flow("Refresh", generator.refreshStep(token, "{{auth." + REFRESH_TOKEN + "}}"));
            flows.add(refresh);
            refreshId = refresh.id();
        }
        boolean refreshes = !refreshId.isEmpty();
        AuthProvider provider = new AuthProvider(ids.get(), in.name(),
                "OAuth 2.0 " + in.grant().toString().toLowerCase(Locale.ROOT) + " · " + in.tokenUrl(), true,
                login.id(), refreshId, "",
                List.of(new AuthInjectionRule(ids.get(), "Bearer token", true, AuthInjectionLocation.HEADER,
                        "Authorization", "Bearer {{auth." + ACCESS_TOKEN + "}}", AuthInjectionMode.OVERRIDE)),
                List.of(new AuthSuccessRule(ids.get(), "Access token extracted", true, AuthRuleType.VARIABLE,
                        ACCESS_TOKEN, "")),
                failureRules(in, ids),
                refreshes ? AuthFallbackPolicy.REFRESH_THEN_LOGIN : AuthFallbackPolicy.LOGIN_ONLY,
                refreshes ? AuthRetryPolicy.REFRESH_THEN_LOGIN_AND_RETRY_ONCE : AuthRetryPolicy.LOGIN_AND_RETRY_ONCE,
                AuthProvider.DEFAULT_STATE_TTL_SECONDS);
        return new Result(provider, List.copyOf(flows));
    }

    /** 401 = session lost; 403 only when asked (on most apps it is a correct denial, which would re-login and resend). */
    private static List<AuthFailureRule> failureRules(Inputs in, Supplier<String> ids) {
        List<AuthFailureRule> rules = new ArrayList<>();
        rules.add(new AuthFailureRule(ids.get(), "Status 401", true, AuthRuleType.STATUS_CODE, "401", ""));
        if (in.sessionLostOn403()) {
            rules.add(new AuthFailureRule(ids.get(), "Status 403", true, AuthRuleType.STATUS_CODE, "403", ""));
        }
        return List.copyOf(rules);
    }

    private static final class Generator {
        private final Inputs in;
        private final Supplier<String> ids;
        private final Map<String, String> defaults = new LinkedHashMap<>();

        Generator(Inputs in, Supplier<String> ids) {
            this.in = in;
            this.ids = ids;
            put("client_id", in.clientId());
            put("client_secret", in.clientSecret());
            put("scope", in.scope());
            put("audience", in.audience());
            put("redirect_uri", in.redirectUri());
        }

        private void put(String key, String value) {
            if (!value.isEmpty()) defaults.put(key, value);
        }

        FlowDefinition flow(String suffix, FlowStep... steps) {
            return new FlowDefinition(ids.get(), in.name() + " · " + suffix, "Generated by the "
                    + in.grant() + " Auth Provider template", true, List.of(steps),
                    new FlowRuleSet(List.of(), List.of(), null, defaults), null, null);
        }

        FlowDefinition pkceFlow(Endpoint token, Endpoint authorize) {
            List<InjectRule> code = new ArrayList<>();
            code.add(form("redirect_uri", "{{redirect_uri}}"));
            code.add(form("code_verifier", "{{pkce.verifier}}"));
            if (in.codeMode() == CodeMode.PASTE) {
                code.add(0, new InjectRule(ids.get(), "Authorization code", true, InjectRule.Target.REQUEST_FORM_FIELD,
                        "code", InjectRule.ValueSourceType.INTERACTIVE, "", "", InjectRule.WriteStrategy.OVERWRITE,
                        // A pasted redirect URL keeps only its code; a pasted bare code is left as it is.
                        List.of("replaceRegex:^.*[?&]code=([^&#]*).*$=>$1", "urlDecode"), RuleType.INJECT,
                        new InteractiveInputConfig("Open this URL in a browser, sign in, then paste the address you "
                                + "were redirected to (or just the code):\n" + authorizeUrl(authorize), false, 300)));
                return flow("Login (authorization code + PKCE)",
                        tokenStep("Token (authorization code)", token, "authorization_code", code));
            }
            code.add(0, form("code", "{{code}}"));
            return flow("Login (authorization code + PKCE)", authorizeStep(authorize),
                    tokenStep("Token (authorization code)", token, "authorization_code", code));
        }

        /** The authorize URL a browser opens, with this run's PKCE challenge (rendered into the prompt at send time). */
        private String authorizeUrl(Endpoint authorize) {
            StringBuilder url = new StringBuilder(authorize.url()).append(authorize.url().contains("?") ? '&' : '?')
                    .append("response_type=code&client_id={{client_id|urlEncode}}&redirect_uri={{redirect_uri|urlEncode}}");
            if (!in.scope().isEmpty()) url.append("&scope={{scope|urlEncode}}");
            return url.append("&state={{runtime.nonce}}&code_challenge={{pkce.challenge}}&code_challenge_method=S256")
                    .toString();
        }

        private FlowStep authorizeStep(Endpoint authorize) {
            String path = authorize.pathAndQuery() + (authorize.pathAndQuery().contains("?") ? "&" : "?")
                    + "response_type=code";
            List<InjectRule> rules = new ArrayList<>();
            rules.add(query("client_id", "{{client_id}}"));
            rules.add(query("redirect_uri", "{{redirect_uri}}"));
            if (!in.scope().isEmpty()) rules.add(query("scope", "{{scope}}"));
            rules.add(query("state", "{{runtime.nonce}}"));
            rules.add(query("code_challenge", "{{pkce.challenge}}"));
            rules.add(query("code_challenge_method", "S256"));
            rules.add(template(InjectRule.Target.REQUEST_HEADER, "Cookie", "{{" + IDP_COOKIE + "}}", List.of()));
            ExtractRule code = new ExtractRule(ids.get(), "Code from Location", true, ExtractRule.SourceSide.RESPONSE,
                    ExtractRule.ExtractorType.REGEX, "(?im)^location:.*?[?&]code=([^&#\\s]+)", "code",
                    List.of("urlDecode"), ExtractRule.RegexSource.HEADERS, 1);
            return step("Authorize (IdP session cookie)", new StoredRequestTemplate("GET", authorize.scheme(),
                    authorize.host(), authorize.port(), path, List.of("Accept: text/html"), ""), List.of(code), rules);
        }

        FlowStep refreshStep(Endpoint token, String refreshToken) {
            return tokenStep("Token (refresh)", token, "refresh_token", List.of(form("refresh_token", refreshToken)));
        }

        FlowStep tokenStep(String name, Endpoint token, String grantType, List<InjectRule> grantRules) {
            List<InjectRule> rules = new ArrayList<>(grantRules);
            boolean secret = !in.clientSecret().isEmpty() || in.grant() == Grant.CLIENT_CREDENTIALS;
            if (secret && in.clientAuth() == ClientAuth.BASIC) {
                // RFC 6749 2.3.1: id and secret are form-encoded (urlEncode), then joined and Base64-encoded.
                rules.add(template(InjectRule.Target.REQUEST_HEADER, "Authorization",
                        "{{client_id|urlEncode}}:{{client_secret|urlEncode}}",
                        List.of("base64Encode", "prefix:Basic ")));
            } else {
                rules.add(form("client_id", "{{client_id}}"));
                if (secret) rules.add(form("client_secret", "{{client_secret}}"));
            }
            if (!in.scope().isEmpty()) rules.add(form("scope", "{{scope}}"));
            if (!in.audience().isEmpty()) rules.add(form("audience", "{{audience}}"));
            List<ExtractRule> extract = List.of(
                    json("access_token", ACCESS_TOKEN),
                    json("refresh_token", REFRESH_TOKEN),
                    json("id_token", ID_TOKEN),
                    json("expires_in", EXPIRES_IN));
            return step(name, new StoredRequestTemplate("POST", token.scheme(), token.host(), token.port(),
                    token.pathAndQuery(), List.of("Content-Type: application/x-www-form-urlencoded",
                    "Accept: application/json"), "grant_type=" + grantType), extract, rules);
        }

        private FlowStep step(String name, StoredRequestTemplate request, List<ExtractRule> extract, List<InjectRule> inject) {
            return new FlowStep(ids.get(), name, true, "", request, extract, inject, List.of(),
                    FlowStep.StepErrorStrategy.FAIL_FLOW);
        }

        private ExtractRule json(String field, String variable) {
            return new ExtractRule(ids.get(), variable, true, ExtractRule.SourceSide.RESPONSE,
                    ExtractRule.ExtractorType.JSON_PATH, field, variable, List.of());
        }

        InjectRule form(String field, String value) {
            return template(InjectRule.Target.REQUEST_FORM_FIELD, field, value, List.of());
        }

        private InjectRule query(String name, String value) {
            return template(InjectRule.Target.REQUEST_QUERY_PARAMETER, name, value, List.of());
        }

        private InjectRule template(InjectRule.Target target, String selector, String value, List<String> transforms) {
            return new InjectRule(ids.get(), selector, true, target, selector, value.contains("{{")
                    ? InjectRule.ValueSourceType.TEMPLATE : InjectRule.ValueSourceType.STATIC, "", value,
                    InjectRule.WriteStrategy.OVERWRITE, transforms, RuleType.INJECT);
        }
    }

    /** An absolute http(s) endpoint split the way {@link StoredRequestTemplate} stores it. */
    record Endpoint(String url, String scheme, String host, int port, String pathAndQuery) {
        static Endpoint parse(String url, String label) {
            if (url == null || url.isBlank()) throw new IllegalArgumentException(label + " is required");
            try {
                URI uri = new URI(url.strip());
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
                if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
                    throw new IllegalArgumentException(label + " must be an absolute http(s) URL");
                }
                int port = uri.getPort() > 0 ? uri.getPort() : scheme.equals("https") ? 443 : 80;
                String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
                String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
                return new Endpoint(url.strip(), scheme, uri.getHost(), port, path + query);
            } catch (URISyntaxException exception) {
                throw new IllegalArgumentException(label + " is not a valid URL");
            }
        }
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }
}
