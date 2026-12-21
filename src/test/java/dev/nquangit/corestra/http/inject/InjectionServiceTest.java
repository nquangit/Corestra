package dev.nquangit.corestra.http.inject;

import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.InjectRule.Target;
import dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType;
import dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link InjectionService} and its component injectors.
 */
class InjectionServiceTest {

    private InjectionService service;

    @BeforeEach
    void setUp() {
        service = new InjectionService();
    }

    @Test
    void injectsBearerTemplateAndAppliesTransformsToCompleteValue() {
        InjectRule rule = new InjectRule("bearer", "Bearer", true, Target.REQUEST_HEADER, "Authorization",
                ValueSourceType.TEMPLATE, "", "Bearer {{auth.refreshToken}}", WriteStrategy.OVERWRITE,
                List.of("suffix:-done"));
        RequestMutationResult result = service.apply(List.of(rule), Map.of("auth.refreshToken", "new-token"),
                request("POST /refresh HTTP/1.1", List.of("Authorization: Bearer old-token"), ""));
        assertEquals(List.of("Authorization: Bearer new-token-done"), result.headers());
    }

    @Test
    void missingTemplateVariablePreservesRequestInsteadOfInjectingPartialValue() {
        InjectRule rule = new InjectRule("bearer", "Bearer", true, Target.REQUEST_HEADER, "Authorization",
                ValueSourceType.TEMPLATE, "", "Bearer {{auth.refreshToken}}/{{missing}}", WriteStrategy.OVERWRITE);
        RequestMutationResult result = service.apply(List.of(rule), Map.of("auth.refreshToken", "secret"),
                request("POST /refresh HTTP/1.1", List.of("Authorization: Bearer old-token"), ""));
        assertEquals(List.of("Authorization: Bearer old-token"), result.headers());
        assertTrue(result.diagnostics().stream().anyMatch(message -> message.contains("missing")));
        assertTrue(result.diagnostics().stream().noneMatch(message -> message.contains("secret")));
    }

    @Test
    void staticSourceKeepsPlaceholderTextLiteralForCompatibility() {
        InjectRule rule = staticRule("static", Target.REQUEST_HEADER, "X-Value", "{{token}}", WriteStrategy.OVERWRITE);
        RequestMutationResult result = service.apply(List.of(rule), Map.of("token", "resolved"),
                request("GET / HTTP/1.1", List.of(), ""));
        assertEquals(List.of("X-Value: {{token}}"), result.headers());
    }

    @Test
    void runtimeValueIsSharedByTemplateAndVariableRulesForOneRequest() {
        InjectRule template = rule("template", Target.REQUEST_HEADER, "X-Template", ValueSourceType.TEMPLATE,
                "", "{{runtime.uuid}}", WriteStrategy.OVERWRITE);
        InjectRule variable = variableRule("variable", Target.REQUEST_HEADER, "X-Variable",
                "runtime.uuid", WriteStrategy.OVERWRITE);

        RequestMutationResult result = service.applyRequired(List.of(template, variable), Map.of(),
                request("GET / HTTP/1.1", List.of(), ""));

        String generated = result.headers().get(0).substring("X-Template: ".length());
        assertTrue(generated.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"));
        assertEquals("X-Variable: " + generated, result.headers().get(1));
    }

    @Test
    void resolvesTemplateVariablesInsideTransformArguments() {
        InjectRule rule = new InjectRule("signed", "Signed", true, Target.REQUEST_HEADER, "X-Signature",
                ValueSourceType.VARIABLE, "message", "", WriteStrategy.OVERWRITE,
                List.of("hmac:sha256:{{credentials.api_secret}}"));

        RequestMutationResult result = service.applyRequired(List.of(rule),
                Map.of("message", "what do ya want for nothing?", "credentials.api_secret", "Jefe"),
                request("GET / HTTP/1.1", List.of(), ""));

        assertEquals(List.of("X-Signature: 5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"),
                result.headers());
    }

    @Test
    void missingTransformArgumentVariableSkipsOptionalRuleAndRejectsRequiredRule() {
        InjectRule rule = new InjectRule("signed", "Signed", true, Target.REQUEST_HEADER, "X-Signature",
                ValueSourceType.STATIC, "", "message", WriteStrategy.OVERWRITE,
                List.of("hmac:sha256:{{credentials.api_secret}}"));
        InjectionService.MutableHttpRequest request = request("GET / HTTP/1.1", List.of("X-Signature: old"), "");

        RequestMutationResult optional = service.apply(List.of(rule), Map.of(), request);

        assertEquals(List.of("X-Signature: old"), optional.headers());
        assertTrue(optional.diagnostics().stream().anyMatch(message -> message.contains("credentials.api_secret")));
        IllegalArgumentException required = assertThrows(IllegalArgumentException.class,
                () -> service.applyRequired(List.of(rule), Map.of(), request));
        assertTrue(required.getMessage().contains("credentials.api_secret"), required::getMessage);
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    @Test
    void problemsListOnlyRulesThatDidNotChangeTheRequest() {
        var result = service.apply(List.of(
                staticRule("Auth", Target.REQUEST_HEADER, "Authorization", "Bearer x", WriteStrategy.OVERWRITE),
                variableRule("Csrf", Target.REQUEST_HEADER, "X-Csrf", "csrf", WriteStrategy.OVERWRITE),
                staticRule("Swap", Target.REQUEST_REGEX_REPLACEMENT, "nomatch", "y", WriteStrategy.OVERWRITE),
                staticRule("Page", Target.REQUEST_QUERY_PARAMETER, "page", "2", WriteStrategy.SKIP_IF_PRESENT)),
                Map.of(), request("GET /a?page=1 HTTP/1.1", List.of(), "body"));

        assertEquals(2, result.problems().size(), result.diagnostics().toString());
        assertTrue(result.problems().get(0).contains("Csrf") && result.problems().get(0).contains("not found"));
        assertTrue(result.problems().get(1).contains("Swap") && result.problems().get(1).contains("did not match"),
                result.problems().toString());
    }

    @Test
    void stripIdentityRuleRemovesJsonBodyToken() {
        InjectRule rule = staticRule("Anonymous", Target.REQUEST_STRIP_IDENTITY, "", "", WriteStrategy.OVERWRITE);

        RequestMutationResult result = service.apply(List.of(rule), Map.of(), request("POST /graphql HTTP/1.1",
                List.of("Content-Type: application/json"),
                "{\"access_token\":\"captured\",\"query\":\"query Viewer { viewer { id } }\"}"));

        assertEquals("{\"query\":\"query Viewer { viewer { id } }\"}", result.body());
    }

    @Test
    void requiredHeaderAndCookieRulesRejectLineBreaksWithoutEchoingTheValue() {
        for (Target target : List.of(Target.REQUEST_HEADER, Target.REQUEST_COOKIE)) {
            InjectRule rule = staticRule("unsafe", target, "credential", "secret\r\nX-Injected: yes",
                    WriteStrategy.OVERWRITE);

            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> service.applyRequired(List.of(rule), Map.of(),
                            request("GET / HTTP/1.1", List.of("Host: example.test"), "")));

            assertEquals("Rule 'unsafe': value contains a line break; header not injected", failure.getMessage());
            assertFalse(failure.getMessage().contains("secret"));
        }
    }

    @Test
    void interactiveHeaderRuleAbortsWhenTheFinalValueContainsALineBreak() {
        InjectionService interactive = new InjectionService((name, config) ->
                java.util.Optional.of("secret\nX-Injected: yes"));
        InjectRule rule = rule("unsafe", Target.REQUEST_HEADER, "Authorization", ValueSourceType.INTERACTIVE,
                "", "", WriteStrategy.OVERWRITE);

        assertThrows(dev.nquangit.corestra.interaction.InteractionAbortedException.class,
                () -> interactive.apply(List.of(rule), Map.of(), request("GET / HTTP/1.1", List.of(), "")));
    }

    @Test
    void componentInjectorsRejectLineBreaksInNamesAndValues() {
        HeaderInjector headers = new HeaderInjector();
        CookieInjector cookies = new CookieInjector();

        assertThrows(IllegalArgumentException.class,
                () -> headers.inject(List.of(), "X-Test\nInjected", "safe", WriteStrategy.OVERWRITE));
        assertThrows(IllegalArgumentException.class,
                () -> headers.inject(List.of(), "X-Test", "secret\rInjected", WriteStrategy.OVERWRITE));
        assertThrows(IllegalArgumentException.class,
                () -> cookies.inject(List.of(), "sid\rInjected", "safe", WriteStrategy.OVERWRITE));
        assertThrows(IllegalArgumentException.class,
                () -> cookies.inject(List.of(), "sid", "secret\nInjected", WriteStrategy.OVERWRITE));
    }

    private static InjectRule rule(
            String name,
            Target target,
            String selector,
            ValueSourceType sourceType,
            String sourceKey,
            String staticValue,
            WriteStrategy strategy) {
        return new InjectRule("id-" + name, name, true, target, selector, sourceType, sourceKey, staticValue, strategy);
    }

    private static InjectRule staticRule(String name, Target target, String selector, String value, WriteStrategy strategy) {
        return rule(name, target, selector, ValueSourceType.STATIC, "", value, strategy);
    }

    private static InjectRule variableRule(String name, Target target, String selector, String varKey, WriteStrategy strategy) {
        return rule(name, target, selector, ValueSourceType.VARIABLE, varKey, "", strategy);
    }

    private static InjectRule disabledRule(String name, Target target, String selector) {
        return new InjectRule("id-" + name, name, false, target, selector, ValueSourceType.STATIC, "", "ignored", WriteStrategy.OVERWRITE);
    }

    private static InjectionService.MutableHttpRequest request(String requestLine, List<String> headers, String body) {
        return new InjectionService.MutableHttpRequest(requestLine, headers, body);
    }

    // -----------------------------------------------------------------------
    // REQUEST_HEADER injection
    // -----------------------------------------------------------------------

    @Nested
    class HeaderInjection {

        @Test
        void lineBreakInValueSkipsHeaderAndReportsAProblem() {
            InjectRule rule = new InjectRule("id-unsafe-header", "unsafe-header", true,
                    Target.REQUEST_HEADER, "Authorization", ValueSourceType.STATIC, "", "secret",
                    WriteStrategy.OVERWRITE, List.of("suffix:\r\nX-Injected: yes"));
            InjectionService.MutableHttpRequest request = request("GET / HTTP/1.1",
                    List.of("Host: example.test", "Authorization: old"), "");

            RequestMutationResult result = service.apply(List.of(rule), Map.of(), request);

            assertEquals(request.requestLine(), result.requestLine());
            assertEquals(request.headers(), result.headers());
            assertEquals(request.body(), result.body());
            assertEquals(List.of("Rule 'unsafe-header': skipped — value contains a line break"), result.problems());
        }

        @Test
        void injectsNewHeader() {
            InjectRule r = staticRule("r1", Target.REQUEST_HEADER, "X-Custom", "hello", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of("Host: example.com"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.headers().stream().anyMatch(h -> h.equalsIgnoreCase("X-Custom: hello")));
        }

        @Test
        void overwritesExistingHeader() {
            InjectRule r = staticRule("r1", Target.REQUEST_HEADER, "Authorization", "Bearer new", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1",
                    List.of("Host: example.com", "Authorization: Bearer old"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            long count = result.headers().stream()
                    .filter(h -> h.toLowerCase().startsWith("authorization:"))
                    .count();
            assertEquals(1, count, "Should have exactly one Authorization header after OVERWRITE");
            assertTrue(result.headers().stream().anyMatch(h -> h.contains("Bearer new")));
        }

        @Test
        void appendAddsHeaderEvenIfPresent() {
            InjectRule r = staticRule("r1", Target.REQUEST_HEADER, "X-Token", "second", WriteStrategy.APPEND);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1",
                    List.of("X-Token: first"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            long count = result.headers().stream()
                    .filter(h -> h.toLowerCase().startsWith("x-token:"))
                    .count();
            assertEquals(2, count, "APPEND should add a second X-Token header");
        }

        @Test
        void skipsDisabledRule() {
            InjectRule disabled = disabledRule("r1", Target.REQUEST_HEADER, "X-Never");
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of("Host: example.com"), "");

            RequestMutationResult result = service.apply(List.of(disabled), Map.of(), req);

            assertTrue(result.headers().stream().noneMatch(h -> h.toLowerCase().startsWith("x-never:")));
        }

        @Test
        void resolvesValueFromContextVariable() {
            InjectRule r = variableRule("r1", Target.REQUEST_HEADER, "X-Token", "tokenVar", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of("tokenVar", "ctx-value"), req);

            assertTrue(result.headers().stream().anyMatch(h -> h.contains("ctx-value")));
        }

        @Test
        void transformsVariableBeforeInjection() {
            InjectRule r = new InjectRule(
                    "id-r1", "r1", true,
                    Target.REQUEST_HEADER, "Authorization",
                    ValueSourceType.VARIABLE, "tokenVar", "",
                    WriteStrategy.OVERWRITE,
                    List.of("trim", "stripPrefix:Bearer", "trim", "prefix:Token "));
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(
                    List.of(r), Map.of("tokenVar", "  Bearer abc123  "), req);

            assertTrue(result.headers().contains("Authorization: Token abc123"));
        }

        @Test
        void invalidTransformSkipsInjectionAndReportsDiagnostic() {
            InjectRule r = new InjectRule(
                    "id-r1", "r1", true,
                    Target.REQUEST_HEADER, "X-Value",
                    ValueSourceType.STATIC, "", "short",
                    WriteStrategy.OVERWRITE,
                    List.of("substring:50"));

            RequestMutationResult result = service.apply(
                    List.of(r), Map.of(), request("GET / HTTP/1.1", List.of(), ""));

            assertTrue(result.headers().isEmpty());
            assertTrue(result.diagnostics().stream().anyMatch(message ->
                    message.contains("substring:50") && message.contains("transform failed")));
        }

        @Test
        void skipsRuleWhenContextVariableMissing() {
            InjectRule r = variableRule("r1", Target.REQUEST_HEADER, "X-Token", "missingVar", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.headers().stream().noneMatch(h -> h.toLowerCase().startsWith("x-token:")));
            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("missingVar")));
        }

        @Test
        void skipIfPresentLeavesHeaderUnchangedWhenAlreadyPresent() {
            InjectRule r = staticRule("r1", Target.REQUEST_HEADER, "Authorization", "Bearer new", WriteStrategy.SKIP_IF_PRESENT);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1",
                    List.of("Host: example.com", "Authorization: Bearer old"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            // The existing Authorization header must not be replaced
            assertTrue(result.headers().stream().anyMatch(h -> h.contains("Bearer old")),
                    "SKIP_IF_PRESENT must not overwrite an existing header");
            assertFalse(result.headers().stream().anyMatch(h -> h.contains("Bearer new")),
                    "SKIP_IF_PRESENT must not inject a new value when header is already present");
        }

        @Test
        void skipIfPresentInjectsHeaderWhenAbsent() {
            InjectRule r = staticRule("r1", Target.REQUEST_HEADER, "X-New", "value", WriteStrategy.SKIP_IF_PRESENT);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of("Host: example.com"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.headers().stream().anyMatch(h -> h.contains("X-New: value")),
                    "SKIP_IF_PRESENT must inject the header when it is absent");
        }
    }

    // -----------------------------------------------------------------------
    // REQUEST_COOKIE injection
    // -----------------------------------------------------------------------

    @Nested
    class CookieInjection {

        @Test
        void lineBreakInValueSkipsCookieAndReportsAProblem() {
            InjectRule rule = staticRule("unsafe-cookie", Target.REQUEST_COOKIE, "sid",
                    "secret\nadmin=true", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest request = request("GET / HTTP/1.1",
                    List.of("Host: example.test", "Cookie: sid=old; theme=dark"), "");

            RequestMutationResult result = service.apply(List.of(rule), Map.of(), request);

            assertEquals(request.requestLine(), result.requestLine());
            assertEquals(request.headers(), result.headers());
            assertEquals(request.body(), result.body());
            assertEquals(List.of("Rule 'unsafe-cookie': skipped — value contains a line break"), result.problems());
        }

        @Test
        void injectsNewCookieWhenNoCookieHeaderExists() {
            InjectRule r = staticRule("r1", Target.REQUEST_COOKIE, "session", "abc123", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of("Host: example.com"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.headers().stream().anyMatch(h -> h.contains("session=abc123")));
        }

        @Test
        void overwritesExistingCookie() {
            InjectRule r = staticRule("r1", Target.REQUEST_COOKIE, "session", "new-val", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1",
                    List.of("Cookie: session=old-val; csrf=token"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.headers().stream().anyMatch(h -> h.contains("session=new-val")));
            assertFalse(result.headers().stream().anyMatch(h -> h.contains("session=old-val")));
        }

        @Test
        void appendAddsDuplicateCookie() {
            InjectRule r = staticRule("r1", Target.REQUEST_COOKIE, "session", "extra", WriteStrategy.APPEND);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1",
                    List.of("Cookie: session=original"), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            String cookieLine = result.headers().stream()
                    .filter(h -> h.toLowerCase().startsWith("cookie:"))
                    .findFirst().orElse("");
            // Strip the "Cookie: " prefix before splitting on ';' to get pure cookie pairs
            String cookieValue = cookieLine.contains(":") ? cookieLine.substring(cookieLine.indexOf(':') + 1).strip() : cookieLine;
            long sessionCount = java.util.Arrays.stream(cookieValue.split(";"))
                    .map(String::strip)
                    .filter(p -> p.startsWith("session="))
                    .count();
            assertEquals(2, sessionCount, "APPEND should result in two session cookies");
        }

        @Test
        void overwriteEditsOnlyTheTargetPairAndKeepsOtherCookieHeaders() {
            InjectRule r = staticRule("r1", Target.REQUEST_COOKIE, "session", "new", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(r), Map.of(), request("GET / HTTP/1.1", List.of(
                    "Host: a.test", "Cookie: flag; b= 1 ;session=old;dup=1; dup=2", "cookie: later=x; dup=3"), ""));
            assertEquals(List.of("Host: a.test", "Cookie: flag; b= 1 ;session=new;dup=1; dup=2", "cookie: later=x; dup=3"),
                    result.headers());
        }

        @Test
        void overwriteFindsThePairInALaterCookieHeader() {
            InjectRule r = staticRule("r1", Target.REQUEST_COOKIE, "session", "new", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(r), Map.of(), request("GET / HTTP/1.1",
                    List.of("Cookie: a=1", "Cookie: session=old; z"), ""));
            assertEquals(List.of("Cookie: a=1", "Cookie: session=new; z"), result.headers());
        }

        @Test
        void missingCookieIsAddedToTheFirstCookieHeaderOnly() {
            InjectRule r = staticRule("r1", Target.REQUEST_COOKIE, "session", "new", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(r), Map.of(), request("GET / HTTP/1.1",
                    List.of("Cookie: a", "X: y", "Cookie: b=2"), ""));
            assertEquals(List.of("Cookie: a; session=new", "X: y", "Cookie: b=2"), result.headers());
        }

        @Test
        void appendAndSkipLookAtEveryCookieHeader() {
            List<String> headers = List.of("Cookie: a=1", "Cookie: session=old");
            var skipped = service.apply(List.of(staticRule("s", Target.REQUEST_COOKIE, "session", "new",
                    WriteStrategy.SKIP_IF_PRESENT)), Map.of(), request("GET / HTTP/1.1", headers, ""));
            assertEquals(headers, skipped.headers());
            var appended = service.apply(List.of(staticRule("a", Target.REQUEST_COOKIE, "session", "new",
                    WriteStrategy.APPEND)), Map.of(), request("GET / HTTP/1.1", headers, ""));
            assertEquals(List.of("Cookie: a=1; session=new", "Cookie: session=old"), appended.headers());
        }
    }

    // -----------------------------------------------------------------------
    // REQUEST_QUERY_PARAMETER injection
    // -----------------------------------------------------------------------

    @Nested
    class QueryParamInjection {

        @Test
        void literalPlusInSelectedNameDoesNotMatchSpaceEncodedAsPlus() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "a+b", "X", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(r), Map.of(), request(
                    "GET /api?a+b=space&a%2Bb=literal&path=/login.php HTTP/1.1", List.of(), ""));
            assertEquals("GET /api?a+b=space&a%2Bb=X&path=/login.php HTTP/1.1", result.requestLine());
        }

        @Test
        void consecutiveQueryRulesPreserveUnrelatedValuesAndEncodeUnicodeOnlyInInjectedValues() {
            InjectRule first = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "one", "a/b", WriteStrategy.OVERWRITE);
            InjectRule second = staticRule("r2", Target.REQUEST_QUERY_PARAMETER, "two", "Việt", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(first, second), Map.of(), request(
                    "GET /api?one=old&path=/login.php&two=old&escape=%2f%20 HTTP/1.1", List.of(), ""));
            assertEquals("GET /api?one=a%2Fb&path=/login.php&two=Vi%E1%BB%87t&escape=%2f%20 HTTP/1.1",
                    result.requestLine());
        }

        @Test
        void overwritingOneParameterPreservesOtherRawValues() {
            InjectRule r = variableRule("r1", Target.REQUEST_QUERY_PARAMETER, "param1", "X", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(r), Map.of("X", "new/value &+"),
                    request("GET /api?param1=replace_me&path=/login.php HTTP/1.1", List.of(), ""));
            assertEquals("GET /api?param1=new%2Fvalue+%26%2B&path=/login.php HTTP/1.1", result.requestLine());
        }

        @Test
        void preservesUntouchedEscapesDuplicatesFlagsAndEmptyPairs() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "param1", "X", WriteStrategy.OVERWRITE);
            String raw = "path=/login.php&esc=%2f%2F%20&plus=a+b&literal=a/b:c?d=e&dup=1&dup=2&flag&empty=&bad=%ZZ&&";
            var result = service.apply(List.of(r), Map.of(),
                    request("POST /api?param1=replace_me&" + raw + " HTTP/2", List.of(), ""));
            assertEquals("POST /api?param1=X&" + raw + " HTTP/2", result.requestLine());
        }

        @Test
        void matchesEncodedNamesAndOverwritesEveryOccurrenceWithoutCollapsingOtherDuplicates() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "param1", "X", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(r), Map.of(), request(
                    "GET /api?param%31=old&dup=1&param1=older&dup=2&path=/login.php HTTP/1.1", List.of(), ""));
            assertEquals("GET /api?param%31=X&dup=1&param1=X&dup=2&path=/login.php HTTP/1.1", result.requestLine());
        }

        @Test
        void appendKeepsExistingOccurrencesAndOnlyEncodesNewPair() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "tag", "new/value", WriteStrategy.APPEND);
            var result = service.apply(List.of(r), Map.of(),
                    request("GET /api?tag=old&path=/login.php HTTP/1.1", List.of(), ""));
            assertEquals("GET /api?tag=old&path=/login.php&tag=new%2Fvalue HTTP/1.1", result.requestLine());
        }

        @Test
        void skipMatchesEncodedNameWithoutNormalizingAnything() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "param1", "X", WriteStrategy.SKIP_IF_PRESENT);
            String original = "GET /api?param%31&path=/login.php&invalid%ZZ=bad% HTTP/1.1";
            assertEquals(original, service.apply(List.of(r), Map.of(), request(original, List.of(), "")).requestLine());
        }

        @Test
        void addingMissingParameterPreservesMalformedAndEmptyQuerySegments() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "token name", "a&b=+", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(r), Map.of(), request(
                    "GET https://example.test/api?path=/login.php&broken%ZZ=raw%&flag&& HTTP/1.1", List.of(), ""));
            assertEquals("GET https://example.test/api?path=/login.php&broken%ZZ=raw%&flag&&&token+name=a%26b%3D%2B HTTP/1.1",
                    result.requestLine());
        }

        @Test
        void injectsQueryParamIntoRequestLine() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "token", "abc", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET /search HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("token")));
        }

        @Test
        void overwritesExistingQueryParam() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "page", "2", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET /list?page=1&size=10 HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("page")));
        }

        @Test
        void appendAddsQueryParamAlongsideExisting() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "tag", "new", WriteStrategy.APPEND);
            InjectionService.MutableHttpRequest req = request("GET /list?tag=old HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("tag")));
        }

        @Test
        void mutatedRequestLineIsReflectedInResult() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "token", "abc123", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET /search HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.requestLine().contains("token=abc123"),
                    "RequestMutationResult.requestLine() must contain the injected query parameter; got: " + result.requestLine());
        }

        @Test
        void overwriteQueryParamUpdatesRequestLine() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "page", "2", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET /list?page=1&size=10 HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.requestLine().contains("page=2"),
                    "Overwritten query param must appear in result requestLine; got: " + result.requestLine());
            assertFalse(result.requestLine().contains("page=1"),
                    "Old query param value must not remain in result requestLine; got: " + result.requestLine());
        }

        @Test
        void skipIfPresentQueryParamLeavesRequestLineUnchanged() {
            InjectRule r = staticRule("r1", Target.REQUEST_QUERY_PARAMETER, "page", "99", WriteStrategy.SKIP_IF_PRESENT);
            InjectionService.MutableHttpRequest req = request("GET /list?page=1 HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals("GET /list?page=1 HTTP/1.1", result.requestLine(),
                    "SKIP_IF_PRESENT must not modify the request line when query param already exists");
        }
    }

    // -----------------------------------------------------------------------
    // REQUEST_FORM_FIELD injection
    // -----------------------------------------------------------------------

    @Nested
    class FormFieldInjection {

        @Test
        void injectsFormFieldIntoEmptyBody() {
            InjectRule r = staticRule("r1", Target.REQUEST_FORM_FIELD, "username", "alice", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /login HTTP/1.1", List.of(), "");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("username=alice"));
        }

        @Test
        void overwritesExistingFormField() {
            InjectRule r = staticRule("r1", Target.REQUEST_FORM_FIELD, "username", "bob", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /login HTTP/1.1", List.of(),
                    "username=alice&password=secret");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("username=bob"));
            assertFalse(result.body().contains("username=alice"));
        }

        @Test
        void appendAddsFormFieldAlongsideExisting() {
            InjectRule r = staticRule("r1", Target.REQUEST_FORM_FIELD, "tag", "extra", WriteStrategy.APPEND);
            InjectionService.MutableHttpRequest req = request("POST /submit HTTP/1.1", List.of(), "tag=original");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("tag=extra"));
        }

        @Test
        void addsNewFormFieldWhenNotPresent() {
            InjectRule r = staticRule("r1", Target.REQUEST_FORM_FIELD, "csrf", "token123", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /login HTTP/1.1", List.of(), "username=alice");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("csrf=token123"));
        }

        @Test
        void overwriteEditsOnlyTheTargetPairAndKeepsOtherRawBytes() {
            InjectRule r = staticRule("r1", Target.REQUEST_FORM_FIELD, "csrf", "a b/c", WriteStrategy.OVERWRITE);
            String rest = "dup=1&dup=2&sp=a%20b&tilde=~x&lat=%E9&flag&empty=&&";
            var result = service.apply(List.of(r), Map.of(), request("POST /f HTTP/1.1",
                    List.of("Content-Type: application/x-www-form-urlencoded; charset=ISO-8859-1"), "csrf=old&" + rest));
            assertEquals("csrf=a+b%2Fc&" + rest, result.body());
            assertEquals(List.of(), result.problems());
        }

        @Test
        void appendKeepsTheExistingOccurrence() {
            InjectRule r = staticRule("r1", Target.REQUEST_FORM_FIELD, "tag", "new", WriteStrategy.APPEND);
            var result = service.apply(List.of(r), Map.of(), request("POST /f HTTP/1.1", List.of(), "tag=old&x=%7E"));
            assertEquals("tag=old&x=%7E&tag=new", result.body());
        }

        @Test
        void nonUrlencodedBodiesAreRefusedWithAProblem() {
            InjectRule r = staticRule("r1", Target.REQUEST_FORM_FIELD, "csrf", "x", WriteStrategy.OVERWRITE);
            String multipart = "--b\r\nContent-Disposition: form-data; name=\"csrf\"\r\n\r\nold\r\n--b--\r\n";
            var multi = request("POST /f HTTP/1.1", List.of("Content-Type: multipart/form-data; boundary=b"), multipart);
            var result = service.apply(List.of(r), Map.of(), multi);
            assertEquals(multipart, result.body());
            assertEquals(1, result.problems().size(), result.diagnostics()::toString);
            assertTrue(result.problems().getFirst().contains("multipart/form-data"), result.problems()::toString);
            assertFalse(result.problems().getFirst().contains("boundary"), result.problems()::toString);
            assertThrows(IllegalArgumentException.class, () -> service.applyRequired(List.of(r), Map.of(), multi));

            var json = service.apply(List.of(r), Map.of(), request("POST /f HTTP/1.1", List.of(), "{\"csrf\":\"old\"}"));
            assertEquals("{\"csrf\":\"old\"}", json.body());
            assertEquals(1, json.problems().size(), json.diagnostics()::toString);
        }
    }

    // -----------------------------------------------------------------------
    // REQUEST_JSON_PATH injection
    // -----------------------------------------------------------------------

    @Nested
    class JsonPathInjection {

        @Test
        void injectsTopLevelJsonField() {
            InjectRule r = staticRule("r1", Target.REQUEST_JSON_PATH, "token", "jwt-value", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "{\"user\":\"alice\"}");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("\"token\":\"jwt-value\""));
        }

        @Test
        void jsonPathQueriesWriteEveryExistingMatch() {
            InjectRule deep = staticRule("d", Target.REQUEST_JSON_PATH, "$..token", "new", WriteStrategy.OVERWRITE);
            InjectRule filter = staticRule("f", Target.REQUEST_JSON_PATH, "$.items[?(@.role=='admin')].id", "9",
                    WriteStrategy.OVERWRITE);
            InjectRule dotted = staticRule("k", Target.REQUEST_JSON_PATH, "$['a.b']", "x", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(),
                    "{\"token\":\"t1\",\"inner\":{\"token\":\"t2\"},\"items\":[{\"role\":\"user\",\"id\":1},"
                            + "{\"role\":\"admin\",\"id\":2}],\"a.b\":\"old\"}");

            RequestMutationResult result = service.apply(List.of(deep, filter, dotted), Map.of(), req);

            assertEquals("{\"token\":\"new\",\"inner\":{\"token\":\"new\"},\"items\":[{\"role\":\"user\",\"id\":1},"
                    + "{\"role\":\"admin\",\"id\":9}],\"a.b\":\"x\"}", result.body());
        }

        @Test
        void injectsNestedJsonField() {
            InjectRule r = staticRule("r1", Target.REQUEST_JSON_PATH, "data.user.id", "42", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "{\"data\":{\"user\":{}}}");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("\"id\":\"42\""));
        }

        @Test
        void overwritePreservesExistingNumberAndBooleanTypes() {
            InjectRule id = staticRule("id", Target.REQUEST_JSON_PATH, "accountId", "456", WriteStrategy.OVERWRITE);
            InjectRule amount = staticRule("amount", Target.REQUEST_JSON_PATH, "amount", "12.50", WriteStrategy.OVERWRITE);
            InjectRule flag = staticRule("flag", Target.REQUEST_JSON_PATH, "admin", "true", WriteStrategy.OVERWRITE);
            InjectRule name = staticRule("name", Target.REQUEST_JSON_PATH, "name", "123", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(),
                    "{\"accountId\":123,\"amount\":1.5,\"admin\":false,\"name\":\"bob\"}");

            RequestMutationResult result = service.apply(List.of(id, amount, flag, name), Map.of(), req);

            assertEquals("{\"accountId\":456,\"amount\":12.50,\"admin\":true,\"name\":\"123\"}", result.body());
        }

        @Test
        void nonNumericValueForNumericFieldIsWrittenAsString() {
            InjectRule id = staticRule("id", Target.REQUEST_JSON_PATH, "accountId", "abc", WriteStrategy.OVERWRITE);

            RequestMutationResult result = service.apply(List.of(id), Map.of(),
                    request("POST /api HTTP/1.1", List.of(), "{\"accountId\":123}"));

            assertEquals("{\"accountId\":\"abc\"}", result.body());
        }

        @Test
        void arrayIndexesAndDollarPrefixAreSupported() {
            InjectRule first = staticRule("first", Target.REQUEST_JSON_PATH, "$.items[1].id", "9", WriteStrategy.OVERWRITE);
            InjectRule dotted = staticRule("dotted", Target.REQUEST_JSON_PATH, "items.0.id", "8", WriteStrategy.OVERWRITE);

            RequestMutationResult result = service.apply(List.of(first, dotted), Map.of(),
                    request("POST /api HTTP/1.1", List.of(), "{\"items\":[{\"id\":1},{\"id\":2}]}"));

            assertEquals("{\"items\":[{\"id\":8},{\"id\":9}]}", result.body());
        }

        @Test
        void dottedNumericSegmentIsAnObjectKeyUnlessTheNodeIsAnArray() {
            InjectRule key = staticRule("k", Target.REQUEST_JSON_PATH, "scores.2024", "6", WriteStrategy.OVERWRITE);
            InjectRule zeros = staticRule("z", Target.REQUEST_JSON_PATH, "code", "007", WriteStrategy.OVERWRITE);

            RequestMutationResult result = service.apply(List.of(key, zeros), Map.of(),
                    request("POST /api HTTP/1.1", List.of(), "{\"scores\":{\"2024\":5},\"code\":1}"));

            assertEquals("{\"scores\":{\"2024\":6},\"code\":\"007\"}", result.body());
        }

        @Test
        void outOfRangeArrayIndexIsReportedInsteadOfGrowingTheArray() {
            InjectRule rule = staticRule("r", Target.REQUEST_JSON_PATH, "items[3].id", "9", WriteStrategy.OVERWRITE);

            RequestMutationResult result = service.apply(List.of(rule), Map.of(),
                    request("POST /api HTTP/1.1", List.of(), "{\"items\":[{\"id\":1}]}"));

            assertEquals("{\"items\":[{\"id\":1}]}", result.body());
            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("index 3")), result.diagnostics()::toString);
        }

        @Test
        void skipJsonInjectionWhenBodyIsInvalidJson() {
            InjectRule r = staticRule("r1", Target.REQUEST_JSON_PATH, "token", "val", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "not-json");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals("not-json", result.body(), "Body should be unchanged when JSON is invalid");
            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("Invalid JSON")));
        }

        @Test
        void requiredJsonInjectionExplainsWhyTheBodyCannotBeMutated() {
            InjectRule r = staticRule("r1", Target.REQUEST_JSON_PATH, "token", "val", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "not-json");

            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> service.applyRequired(List.of(r), Map.of(), req));

            assertTrue(failure.getMessage().contains("Invalid JSON body"), failure::getMessage);
        }

        @Test
        void appendStrategySkipsWhenFieldAlreadyPresent() {
            InjectRule r = staticRule("r1", Target.REQUEST_JSON_PATH, "token", "new", WriteStrategy.APPEND);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "{\"token\":\"existing\"}");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("\"token\":\"existing\""),
                    "APPEND should not overwrite existing JSON value");
        }

        @Test
        void requiredJsonRulesTreatIntentionalSkipsAsSuccessAndContinueOtherRules() {
            for (WriteStrategy strategy : List.of(WriteStrategy.APPEND, WriteStrategy.SKIP_IF_PRESENT)) {
                var rule = staticRule("keep", Target.REQUEST_JSON_PATH, "cifId", "new", strategy);
                var next = staticRule("next", Target.REQUEST_HEADER, "X-Next", "applied", WriteStrategy.OVERWRITE);
                String body = "{ \"cifId\" : \"existing\", \"payload\":\"probe\" }";
                var result = service.applyRequired(List.of(rule, next), Map.of(),
                        request("POST /api HTTP/1.1", List.of(), body));
                assertEquals(body, result.body(), strategy.toString());
                assertEquals(List.of("X-Next: applied"), result.headers());
                assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("skipped")));
            }
        }

        @Test
        void requiredOverwriteRejectsMalformedAndUnsupportedBodiesWithoutLeakingTheirValues() {
            var rule = staticRule("overwrite", Target.REQUEST_JSON_PATH, "cifId", "fresh", WriteStrategy.OVERWRITE);
            for (String body : List.of("", "[]", "null", "SENSITIVE_CREDENTIAL", "{\"secret\": SENSITIVE_CREDENTIAL}",
                    "{\"cifId\":\"old\"} SENSITIVE_CREDENTIAL")) {
                var error = assertThrows(IllegalArgumentException.class, () -> service.applyRequired(List.of(rule), Map.of(),
                        request("POST /api HTTP/1.1", List.of(), body)));
                assertFalse(error.getMessage().contains("SENSITIVE_CREDENTIAL"), error::getMessage);
            }
        }

        @Test
        void requiredOverwriteReplacesCifIdAndRetainsOtherPayloadFields() {
            var rule = staticRule("overwrite", Target.REQUEST_JSON_PATH, "cifId", "fresh", WriteStrategy.OVERWRITE);
            var result = service.applyRequired(List.of(rule), Map.of(), request("POST /api HTTP/1.1", List.of(),
                    "{\"cifId\":\"old\",\"probe\":\"' OR 1=1 --\"}"));
            assertEquals("{\"cifId\":\"fresh\",\"probe\":\"' OR 1=1 --\"}", result.body());
        }

        @Test
        void overwriteSplicesOnlyTheTargetValueKeepingFormattingEscapesAndDuplicates() {
            String before = "{\n  \"a\" : \"x\\u003c\\/y\",\n  \"dup\": 1, \"dup\": 2,\n  \"n\": 1.0e2,\n  \"token\":\t\"old\"\n}";
            var token = staticRule("t", Target.REQUEST_JSON_PATH, "token", "new\"v", WriteStrategy.OVERWRITE);
            var dup = staticRule("d", Target.REQUEST_JSON_PATH, "$.dup", "7", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(token, dup), Map.of(), request("POST /api HTTP/1.1", List.of(), before));
            assertEquals(before.replace("\"old\"", "\"new\\\"v\"").replace("\"dup\": 2", "\"dup\": 7"), result.body());
            assertEquals(List.of(), result.problems());
        }

        @Test
        void queriesSpliceEveryMatchInPlace() {
            String before = "[ {\"token\" : \"t1\", \"keep\": \"\\/\"},\n  {\"inner\": {\"token\": \"t2\"}} ]";
            var rule = staticRule("q", Target.REQUEST_JSON_PATH, "$..token", "new", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(rule), Map.of(), request("POST /api HTTP/1.1", List.of(), before));
            assertEquals(before.replace("\"t1\"", "\"new\"").replace("\"t2\"", "\"new\""), result.body());
        }

        @Test
        void newFieldsAreInsertedAfterTheLastMemberWithoutTouchingTheRest() {
            var rule = staticRule("n", Target.REQUEST_JSON_PATH, "b.c", "v", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(rule), Map.of(), request("POST /api HTTP/1.1", List.of(),
                    "{\n  \"a\": \"\\/\",\n  \"x\": null\n}"));
            assertEquals("{\n  \"a\": \"\\/\",\n  \"x\": null,\"b\":{\"c\":\"v\"}\n}", result.body());

            var intoNull = staticRule("x", Target.REQUEST_JSON_PATH, "x.y", "1", WriteStrategy.OVERWRITE);
            var empty = staticRule("e", Target.REQUEST_JSON_PATH, "o.k", "1", WriteStrategy.OVERWRITE);
            var second = service.apply(List.of(intoNull, empty), Map.of(), request("POST /api HTTP/1.1", List.of(),
                    "{ \"x\" : null, \"o\" : { } }"));
            assertEquals("{ \"x\" : {\"y\":\"1\"}, \"o\" : {\"k\":\"1\" } }", second.body());
        }

        @Test
        void overlappingQueryMatchesFallBackToReserialisingAndSaySo() {
            var rule = staticRule("o", Target.REQUEST_JSON_PATH, "$..a", "v", WriteStrategy.OVERWRITE);
            var result = service.apply(List.of(rule), Map.of(), request("POST /api HTTP/1.1", List.of(),
                    "{ \"a\" : { \"a\" : 1 } }"));
            assertEquals("{\"a\":\"v\"}", result.body());
            assertTrue(result.diagnostics().getFirst().contains("reserialised"), result.diagnostics()::toString);
        }

        @Test
        void castsStillFixTheWrittenTypeWhenSplicing() {
            var outcome = new JsonBodyInjector().inject("{ \"id\" : \"1\",\n \"u\": \"\\u00e9\" }", "id", "42",
                    WriteStrategy.OVERWRITE, "number");
            assertEquals("{ \"id\" : 42,\n \"u\": \"\\u00e9\" }", outcome.body());
        }
    }

    // -----------------------------------------------------------------------
    // REQUEST_REGEX_REPLACEMENT injection
    // -----------------------------------------------------------------------

    @Nested
    class RegexReplacementInjection {

        @Test
        void replacesPatternInBody() {
            InjectRule r = staticRule("r1", Target.REQUEST_REGEX_REPLACEMENT, "token=\\w+", "token=replaced", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "token=old-value&other=x");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.body().contains("token=replaced"));
        }

        @Test
        void bodyUnchangedWhenRegexHasNoMatches() {
            InjectRule r = staticRule("r1", Target.REQUEST_REGEX_REPLACEMENT, "NOTFOUND", "replacement", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "some body content");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals("some body content", result.body());
        }

        @Test
        void diagnosticAddedForInvalidRegex() {
            InjectRule r = staticRule("r1", Target.REQUEST_REGEX_REPLACEMENT, "[invalid", "x", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "body");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("Invalid regex")));
        }
    }

    @Nested
    class FullRequestRegexReplacementInjection {

        @Test
        void replacesInRequestLineHeadersAndBody() {
            InjectRule r = staticRule("full", Target.REQUEST_FULL_REGEX_REPLACEMENT, "old-token", "new-token", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET /api?t=old-token HTTP/1.1",
                    List.of("Host: a.test", "X-Token: old-token"), "t=old-token");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals("GET /api?t=new-token HTTP/1.1", result.requestLine());
            assertEquals(List.of("Host: a.test", "X-Token: new-token"), result.headers());
            assertEquals("t=new-token", result.body());
        }

        @Test
        void supportsCaptureGroupReferencesInHeaders() {
            InjectRule r = staticRule("csrf", Target.REQUEST_FULL_REGEX_REPLACEMENT,
                    "(X-Csrf: )[^\\r\\n]+", "$1fresh", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /x HTTP/1.1", List.of("X-Csrf: stale"), "body");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals(List.of("X-Csrf: fresh"), result.headers());
            assertEquals("body", result.body());
        }

        @Test
        void requiredRuleFailsWhenPatternDoesNotMatchAnywhere() {
            InjectRule r = staticRule("full", Target.REQUEST_FULL_REGEX_REPLACEMENT, "absent", "x", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of("Host: a"), "");

            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> service.applyRequired(List.of(r), Map.of(), req));
            assertTrue(failure.getMessage().contains("full request"));
        }

        @Test
        void rejectsReplacementThatRemovesTheHeaderBodySeparator() {
            InjectRule r = staticRule("full", Target.REQUEST_FULL_REGEX_REPLACEMENT, "\\r\\n\\r\\n", "", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST / HTTP/1.1", List.of("Host: a"), "body");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals("POST / HTTP/1.1", result.requestLine());
            assertEquals(List.of("Host: a"), result.headers());
            assertEquals("body", result.body());
            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("separator")));
        }

        @Test
        void invalidRegexIsReportedAsDiagnostic() {
            InjectRule r = staticRule("full", Target.REQUEST_FULL_REGEX_REPLACEMENT, "[bad", "x", WriteStrategy.OVERWRITE);

            RequestMutationResult result = service.apply(List.of(r), Map.of(),
                    request("GET / HTTP/1.1", List.of(), ""));

            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("Invalid regex")));
        }

        @Test
        void variableValuesAreInsertedLiterallyEvenWithDollarSigns() {
            InjectRule r = variableRule("pw", Target.REQUEST_REGEX_REPLACEMENT, "pw=[^&]*", "password", WriteStrategy.OVERWRITE);

            RequestMutationResult result = service.apply(List.of(r), Map.of("password", "p@$1\\x"),
                    request("POST / HTTP/1.1", List.of(), "pw=old&x=1"));

            assertEquals("p@$1\\x&x=1", result.body());
        }

        @Test
        void staticReplacementWithMissingGroupIsReportedNotThrown() {
            InjectRule r = staticRule("bad", Target.REQUEST_REGEX_REPLACEMENT, "a", "$9", WriteStrategy.OVERWRITE);

            RequestMutationResult result = service.apply(List.of(r), Map.of(), request("POST / HTTP/1.1", List.of(), "abc"));

            assertEquals("abc", result.body());
            assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("invalid replacement")));
        }

        @Test
        void requiredBodyRegexWithInvalidPatternFailsCleanly() {
            InjectRule r = staticRule("body", Target.REQUEST_REGEX_REPLACEMENT, "[bad", "x", WriteStrategy.OVERWRITE);

            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> service.applyRequired(List.of(r), Map.of(), request("POST / HTTP/1.1", List.of(), "body")));
            assertTrue(failure.getMessage().contains("Invalid regex"));
        }
    }

    // -----------------------------------------------------------------------
    // REQUEST_RAW_BODY_APPEND / REQUEST_RAW_BODY_REPLACE
    // -----------------------------------------------------------------------

    @Nested
    class RawBodyInjection {

        @Test
        void appendsToBody() {
            InjectRule r = new InjectRule("id-1", "r1", true,
                    Target.REQUEST_RAW_BODY_APPEND, "",
                    ValueSourceType.STATIC, "", "&extra=1", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "base=val");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals("base=val&extra=1", result.body());
        }

        @Test
        void replacesBodyCompletely() {
            InjectRule r = new InjectRule("id-1", "r1", true,
                    Target.REQUEST_RAW_BODY_REPLACE, "",
                    ValueSourceType.STATIC, "", "brand-new-body", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("POST /api HTTP/1.1", List.of(), "old-body");

            RequestMutationResult result = service.apply(List.of(r), Map.of(), req);

            assertEquals("brand-new-body", result.body());
        }
    }

    // -----------------------------------------------------------------------
    // RequestMutationResult factory tests
    // -----------------------------------------------------------------------

    @Nested
    class RequestMutationResultTests {

        @Test
        void factoryCreatesImmutableResult() {
            RequestMutationResult r = RequestMutationResult.of(
                    "GET / HTTP/1.1", List.of("Host: example.com"), "body", List.of("diag"));

            assertEquals("GET / HTTP/1.1", r.requestLine());
            assertEquals(List.of("Host: example.com"), r.headers());
            assertEquals("body", r.body());
            assertEquals(List.of("diag"), r.diagnostics());
            assertThrows(UnsupportedOperationException.class, () -> r.headers().add("extra"));
        }

        @Test
        void factoryRejectsNullRequestLine() {
            assertThrows(NullPointerException.class,
                    () -> RequestMutationResult.of(null, List.of(), "body", List.of()));
        }

        @Test
        void factoryRejectsNullHeaders() {
            assertThrows(NullPointerException.class,
                    () -> RequestMutationResult.of("GET / HTTP/1.1", null, "body", List.of()));
        }

        @Test
        void factoryRejectsNullBody() {
            assertThrows(NullPointerException.class,
                    () -> RequestMutationResult.of("GET / HTTP/1.1", List.of(), null, List.of()));
        }

        @Test
        void factoryRejectsNullDiagnostics() {
            assertThrows(NullPointerException.class,
                    () -> RequestMutationResult.of("GET / HTTP/1.1", List.of(), "body", null));
        }
    }

    // -----------------------------------------------------------------------
    // Multiple rules applied in order
    // -----------------------------------------------------------------------

    @Nested
    class MultipleRules {

        @Test
        void appliesMultipleRulesSequentially() {
            InjectRule r1 = staticRule("header-rule", Target.REQUEST_HEADER, "X-Step", "one", WriteStrategy.OVERWRITE);
            InjectRule r2 = staticRule("body-rule", Target.REQUEST_RAW_BODY_REPLACE, "", "new-body", WriteStrategy.OVERWRITE);
            InjectionService.MutableHttpRequest req = request("GET / HTTP/1.1", List.of(), "old-body");

            RequestMutationResult result = service.apply(List.of(r1, r2), Map.of(), req);

            assertTrue(result.headers().stream().anyMatch(h -> h.contains("X-Step: one")));
            assertEquals("new-body", result.body());
            assertEquals(2, result.diagnostics().size());
        }
    }
}
