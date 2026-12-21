package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.persistence.PersistedObject;
import burp.api.montoya.persistence.Persistence;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer;
import dev.nquangit.corestra.auth.runtime.AuthEnsureResult;
import dev.nquangit.corestra.auth.runtime.AuthFlowExecutor;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.auth.template.OAuthTemplates;
import dev.nquangit.corestra.auth.template.OAuthTemplates.ClientAuth;
import dev.nquangit.corestra.auth.template.OAuthTemplates.CodeMode;
import dev.nquangit.corestra.auth.template.OAuthTemplates.Grant;
import dev.nquangit.corestra.auth.template.OAuthTemplates.Inputs;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.control.StepConditionEvaluator;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.interaction.InteractiveInputConfig;
import dev.nquangit.corestra.interaction.InteractiveInputPrompt;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.variable.RenderMode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Renders each OAuth template and runs it through the auth runtime against a fake authorization server. */
class OAuthTemplatesFlowTest {
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC);
    private static final String TOKEN = "https://idp.example/oauth/token";
    private static final String AUTHORIZE = "https://idp.example/authorize";

    @Test
    void clientCredentialsSendsBasicAuthScopeAudienceAndStoresTokenWithExpiry() {
        Server server = new Server(new Inputs("API", Grant.CLIENT_CREDENTIALS, TOKEN, "app", "s3cret", "read write",
                "https://api", ClientAuth.BASIC, "", "", null), Map.of(), null);

        AuthEnsureResult result = server.ensure();

        assertFalse(result.failed(), result.reason());
        Sent token = server.sent.get(0);
        assertEquals("POST /oauth/token HTTP/1.1", token.line());
        assertTrue(token.headers().contains("Authorization: Basic "
                + Base64.getEncoder().encodeToString("app:s3cret".getBytes(StandardCharsets.UTF_8))), token.headers().toString());
        assertEquals("grant_type=client_credentials&scope=read+write&audience=https%3A%2F%2Fapi", token.body());
        AuthState state = result.updatedProfile().orElseThrow().state();
        assertEquals("cc-token", state.variables().get("accessToken"));
        assertEquals(CLOCK.millis() + 3_600_000L, state.expiresAtEpochMillis());
        var contract = new AuthProviderFlowAnalyzer().analyze(server.result.provider(), server.result.flows());
        assertFalse(contract.hasErrors());
        assertEquals(List.of(), contract.requiredInputs(), "the provider's own values are flow defaults, not inputs");
    }

    @Test
    void basicClientAuthFormEncodesIdAndSecretBeforeBase64() {
        // RFC 6749 2.3.1: client id and secret are application/x-www-form-urlencoded, then Base64.
        Server server = new Server(new Inputs("API", Grant.CLIENT_CREDENTIALS, TOKEN, "my app", "s:e/c%", "", "",
                ClientAuth.BASIC, "", "", null), Map.of(), null);

        assertFalse(server.ensure().failed());

        assertTrue(server.sent.get(0).headers().contains("Authorization: Basic " + Base64.getEncoder().encodeToString(
                "my+app:s%3Ae%2Fc%25".getBytes(StandardCharsets.UTF_8))), server.sent.get(0).headers().toString());
    }

    @Test
    void credentialOverridesTheProvidersClientIdInTheBody() {
        Server server = new Server(new Inputs("API", Grant.CLIENT_CREDENTIALS, TOKEN, "app", "s3cret", "", "",
                ClientAuth.BODY, "", "", null), Map.of("client_id", "tenant-b", "client_secret", "b-secret"), null);

        assertFalse(server.ensure().failed());

        assertEquals("grant_type=client_credentials&client_id=tenant-b&client_secret=b-secret", server.sent.get(0).body());
    }

    @Test
    void passwordLogsInThenRefreshesAndKeepsTheRotatedRefreshToken() {
        Server server = new Server(new Inputs("App", Grant.PASSWORD, TOKEN, "spa", "", "openid", "",
                ClientAuth.BASIC, "", "", null), Map.of("username", "alice", "password", "p&ss"), null);

        AuthEnsureResult login = server.ensure();
        assertFalse(login.failed(), login.reason());
        assertEquals("grant_type=password&username=alice&password=p%26ss&client_id=spa&scope=openid", server.sent.get(0).body());
        assertEquals("id.token.sig", login.updatedProfile().orElseThrow().state().variables().get("idToken"));

        AuthEnsureResult refreshed = server.manager.forceAuth("alice", "", Map.of(), RenderMode.STRICT);

        assertFalse(refreshed.failed(), refreshed.reason());
        assertEquals("grant_type=refresh_token&refresh_token=rt-1&client_id=spa&scope=openid", server.sent.get(1).body());
        assertEquals("rt-2", refreshed.updatedProfile().orElseThrow().state().variables().get("refreshToken"));
        assertEquals("access-2", refreshed.updatedProfile().orElseThrow().state().variables().get("accessToken"));
    }

    @Test
    void refreshTokenTemplateStartsFromTheCredentialThenUsesTheNewestToken() {
        Server server = new Server(new Inputs("App", Grant.REFRESH_TOKEN, TOKEN, "spa", "", "", "",
                ClientAuth.BODY, "", "", null), Map.of("refreshToken", "rt-0"), null);

        assertFalse(server.ensure().failed());
        AuthEnsureResult second = server.manager.forceAuth("alice", "", Map.of(), RenderMode.STRICT);

        assertFalse(second.failed(), second.reason());
        assertTrue(server.sent.get(0).body().contains("refresh_token=rt-0"), server.sent.get(0).body());
        assertTrue(server.sent.get(1).body().contains("refresh_token=rt-1"), server.sent.get(1).body());
        assertEquals("rt-2", second.updatedProfile().orElseThrow().state().variables().get("refreshToken"));
    }

    @Test
    void authorizationCodeWithCookieFollowsTheRedirectCodeAndProvesPkce() {
        Server server = new Server(new Inputs("Web", Grant.AUTHORIZATION_CODE_PKCE, TOKEN, "web", "", "openid profile", "",
                ClientAuth.BODY, AUTHORIZE, "https://app.example/cb", CodeMode.COOKIE), Map.of("idpCookie", "sid=42"), null);

        AuthEnsureResult result = server.ensure();

        assertFalse(result.failed(), result.reason());
        Sent authorize = server.sent.get(0);
        assertTrue(authorize.line().startsWith("GET /authorize?response_type=code&client_id=web&redirect_uri=https%3A%2F%2Fapp.example%2Fcb"),
                authorize.line());
        assertTrue(authorize.line().contains("code_challenge_method=S256"));
        assertTrue(authorize.headers().contains("Cookie: sid=42"), authorize.headers().toString());
        Map<String, String> token = form(server.sent.get(1).body());
        assertEquals("authorization_code", token.get("grant_type"));
        assertEquals("abc/1", token.get("code"));
        assertEquals(param(authorize.line(), "code_challenge"), s256(token.get("code_verifier")));
        assertEquals("code-token", result.updatedProfile().orElseThrow().state().variables().get("accessToken"));
        assertFalse(new AuthProviderFlowAnalyzer().analyze(server.result.provider(), server.result.flows()).hasErrors());
    }

    @Test
    void authorizationCodePasteModePromptsWithThisRunsAuthorizeUrl() {
        List<String> prompts = new ArrayList<>();
        InteractiveInputPrompt prompt = new InteractiveInputPrompt() {
            @Override public Optional<String> ask(String ruleName, InteractiveInputConfig config) {
                prompts.add(config.prompt());
                return Optional.of("https://app.example/cb?code=pasted%2B1&state=x");
            }
        };
        Server server = new Server(new Inputs("Web", Grant.AUTHORIZATION_CODE_PKCE, TOKEN, "web", "", "", "",
                ClientAuth.BODY, AUTHORIZE, "https://app.example/cb", CodeMode.PASTE), Map.of(), prompt);

        AuthEnsureResult result = server.ensure();

        assertFalse(result.failed(), result.reason());
        assertEquals(1, server.sent.size());
        Map<String, String> token = form(server.sent.get(0).body());
        assertEquals("pasted+1", token.get("code"));
        String url = prompts.get(0).substring(prompts.get(0).indexOf("https://idp.example/authorize?"));
        assertEquals(s256(token.get("code_verifier")), param(url, "code_challenge"));
        assertTrue(url.contains("redirect_uri=https%3A%2F%2Fapp.example%2Fcb"), url);
        assertFalse(url.contains("{{"), url);
    }

    @Test
    void invalidInputsAreNamed() {
        AtomicInteger ids = new AtomicInteger();
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> OAuthTemplates.generate(
                new Inputs("X", Grant.CLIENT_CREDENTIALS, "idp/token", "", "", "", "", null, "", "", null),
                () -> "id-" + ids.incrementAndGet()));
        assertTrue(error.getMessage().contains("Token endpoint"));
        error = assertThrows(IllegalArgumentException.class, () -> OAuthTemplates.generate(
                new Inputs("X", Grant.AUTHORIZATION_CODE_PKCE, TOKEN, "web", "", "", "", null, AUTHORIZE, "", null),
                () -> "id-" + ids.incrementAndGet()));
        assertTrue(error.getMessage().contains("Redirect URI"));
    }

    private record Sent(String line, List<String> headers, String body) { }

    /** A fake authorization server behind the real flow engine and auth manager. */
    private static final class Server {
        final List<Sent> sent = new ArrayList<>();
        final OAuthTemplates.Result result;
        final AuthManager manager;
        final InMemoryAccessRepository access = new InMemoryAccessRepository();
        private final Map<String, String> credentials;

        Server(Inputs inputs, Map<String, String> credentials, InteractiveInputPrompt prompt) {
            AtomicInteger ids = new AtomicInteger();
            this.result = OAuthTemplates.generate(inputs, () -> "id-" + ids.incrementAndGet());
            this.credentials = credentials;
            Map<String, String> storage = new HashMap<>();
            PersistedObject data = proxy(PersistedObject.class, (method, args) -> switch (method) {
                case "getString" -> storage.get(args[0]);
                case "setString" -> { storage.put((String) args[0], (String) args[1]); yield null; }
                case "deleteString" -> { storage.remove(args[0]); yield null; }
                default -> null;
            });
            FlowRepository repository = new FlowRepository(proxy(Persistence.class, (method, args) -> data),
                    new FlowSerializer(), new PersistenceMigrationService());
            repository.saveAll(result.flows());
            InjectionService injection = prompt == null ? new InjectionService() : new InjectionService(prompt);
            StepExecutor executor = new StepExecutor(new ExtractionService(), injection) {
                @Override
                HttpRequest buildMontoyaRequest(StoredRequestTemplate template, String line, List<String> headers, String body) {
                    sent.add(new Sent(line, headers, body));
                    return TestFlowEngineFactory.storedRequest(template, line, headers, body);
                }
            };
            FlowEngine engine = new FlowEngine(executor, request -> respond(sent.get(sent.size() - 1)),
                    id -> result.flows().stream().filter(flow -> flow.id().equals(id)).findFirst(),
                    new ThreadSleeper(), new StepConditionEvaluator());
            manager = new AuthManager(access, new AuthFlowExecutor(repository, engine, CLOCK), new AuthRuleEvaluator(), CLOCK);
            access.saveAuthProvider(result.provider());
        }

        AuthEnsureResult ensure() {
            access.saveAuthProfile(new AuthProfile("alice", "Alice", "USER", result.provider().id(), credentials,
                    AuthState.empty(), true));
            return manager.ensureAuth("alice", "", Map.of(), RenderMode.STRICT);
        }

        private HttpResponse respond(Sent request) {
            if (request.line().startsWith("GET /authorize")) {
                if (!request.headers().contains("Cookie: sid=42")) return response(302, "Location: /login", "");
                return response(302, "Location: https://app.example/cb?code=abc%2F1&state=s", "");
            }
            Map<String, String> form = form(request.body());
            return switch (form.getOrDefault("grant_type", "")) {
                case "client_credentials" -> json("{\"access_token\":\"cc-token\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
                case "password" -> json("{\"access_token\":\"access-1\",\"refresh_token\":\"rt-1\",\"id_token\":\"id.token.sig\"}");
                case "refresh_token" -> {
                    int next = Integer.parseInt(form.get("refresh_token").substring(3)) + 1;
                    yield json("{\"access_token\":\"access-" + next + "\",\"refresh_token\":\"rt-" + next + "\"}");
                }
                case "authorization_code" -> form.containsKey("code_verifier")
                        ? json("{\"access_token\":\"code-token\"}") : response(400, "Content-Type: application/json", "{}");
                default -> response(400, "Content-Type: application/json", "{\"error\":\"unsupported_grant_type\"}");
            };
        }
    }

    private static HttpResponse json(String body) {
        return response(200, "Content-Type: application/json", body);
    }

    private static HttpResponse response(int status, String header, String body) {
        String[] parts = header.split(": ", 2);
        HttpHeader httpHeader = proxy(HttpHeader.class, (method, args) -> switch (method) {
            case "name" -> parts[0];
            case "value" -> parts[1];
            case "toString" -> header;
            default -> null;
        });
        return proxy(HttpResponse.class, (method, args) -> switch (method) {
            case "statusCode" -> (short) status;
            case "httpVersion" -> "HTTP/1.1";
            case "reasonPhrase" -> "";
            case "headers" -> List.of(httpHeader);
            case "bodyToString" -> body;
            case "toString" -> "HTTP/1.1 " + status + "\r\n" + header + "\r\n\r\n" + body;
            default -> null;
        });
    }

    private static Map<String, String> form(String body) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) values.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return values;
    }

    private static String param(String text, String name) {
        Matcher matcher = Pattern.compile("[?&]" + name + "=([^&\\s]+)").matcher(text);
        assertTrue(matcher.find(), name + " in " + text);
        return URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
    }

    private static String s256(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (object, method, args) -> invocation.invoke(method.getName(), args)));
    }

    @FunctionalInterface
    private interface Invocation {
        Object invoke(String method, Object[] args);
    }
}
