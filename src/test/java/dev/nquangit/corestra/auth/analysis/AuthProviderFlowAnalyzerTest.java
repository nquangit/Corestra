package dev.nquangit.corestra.auth.analysis;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.AuthProviderFlowAnalysis;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.Severity;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthProviderFlowAnalyzerTest {
    private final AuthProviderFlowAnalyzer analyzer = new AuthProviderFlowAnalyzer();

    @Test
    void keepAliveContractRecognizesTemplateInputsAndWarnsAboutMissingLoginOutput() {
        AuthProvider p = withKeepAlive(provider("login", List.of()), new AuthKeepAliveConfig("keep",
                List.of(new AuthSuccessRule("ok", "OK", true, AuthRuleType.BODY_CONTAINS, "alive", "")), List.of()));
        InjectRule rule = new InjectRule("template", "Template", true, InjectRule.Target.REQUEST_HEADER,
                "Authorization", InjectRule.ValueSourceType.TEMPLATE, "",
                "Bearer {{auth.refreshToken}}", InjectRule.WriteStrategy.OVERWRITE);
        FlowDefinition login = flow("login", true, List.of(step(List.of(), List.of())));
        FlowDefinition keep = flow("keep", true, List.of(step(List.of(), List.of(rule))));
        var analysis = analyzer.analyze(p, List.of(login, keep));
        assertTrue(analysis.requiredInputs().contains("auth.refreshToken"));
        assertTrue(analysis.issues().stream().anyMatch(issue -> issue.title().contains("Keep-alive input")));
        login = flow("login", true, List.of(step(List.of(extract("token", ExtractRule.ExtractorType.HEADER,
                "X-Token", "refreshToken")), List.of())));
        assertFalse(analyzer.analyze(p, List.of(login, keep)).issues().stream()
                .anyMatch(issue -> issue.title().contains("Keep-alive input")));
    }

    @Test
    void optionalKeepAliveMustReferenceEnabledFlowAndHaveIndependentSuccessRules() {
        AuthProvider original = provider("login", List.of());
        AuthKeepAliveConfig config = new AuthKeepAliveConfig("keep", List.of(), List.of());
        AuthProvider provider = withKeepAlive(original, config);
        FlowDefinition login = flow("login", true, List.of(step(List.of(), List.of())));
        AuthProviderFlowAnalysis missing = analyzer.analyze(provider, List.of(login));
        assertTrue(missing.hasErrors());
        assertTrue(missing.issues().stream().anyMatch(issue -> issue.title().equals("Keep-alive Flow is missing")));
        assertTrue(missing.issues().stream().anyMatch(issue -> issue.title().contains("success rule")));

        config = new AuthKeepAliveConfig("keep", List.of(new AuthSuccessRule("alive", "Alive", true,
                AuthRuleType.BODY_CONTAINS, "alive", "")), List.of());
        provider = withKeepAlive(original, config);
        FlowDefinition disabled = flow("keep", false, List.of(step(List.of(), List.of())));
        assertTrue(analyzer.analyze(provider, List.of(login, disabled)).hasErrors());
        FlowDefinition enabled = flow("keep", true, List.of(step(List.of(), List.of(variableInject("auth.token")))));
        AuthProviderFlowAnalysis valid = analyzer.analyze(provider, List.of(login, enabled));
        assertFalse(valid.hasErrors());
        assertTrue(valid.requiredInputs().contains("auth.token"));
        assertTrue(valid.issues().stream().anyMatch(issue -> issue.title().contains("Keep-alive input")));
    }

    @Test
    void nestedJsonBodyIsNotAMalformedPlaceholder() {
        FlowStep login = step(List.of(extract("token", ExtractRule.ExtractorType.HEADER, "X-Token", "token")), List.of())
                .withRequestTemplate(new StoredRequestTemplate("POST", "https", "example.test", 443, "/sign-in",
                        List.of("Content-Type: application/json"),
                        "{\"user\":{\"email\":\"{{auth.username}}\",\"meta\":{\"os\":\"web\"}}}"));
        AuthProviderFlowAnalysis analysis = analyzer.analyze(provider("login", List.of()),
                List.of(flow("login", true, List.of(login))));
        assertFalse(analysis.issues().stream().anyMatch(issue -> issue.title().equals("Malformed flow placeholder")), analysis.issues().toString());
        assertTrue(analysis.requiredInputs().contains("auth.username"));
    }

    @Test
    void warnsWhenTargetRetryMayReplayStateChangingLiveRequests() {
        FlowDefinition login = flow("login", true, List.of(step(List.of(), List.of())));
        AuthProvider retry = new AuthProvider("provider", "Provider", "", true, "login", "", "", List.of(),
                List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, 300L);
        AuthProvider noRetry = provider("login", List.of());
        LiveResendPolicy post = new LiveResendPolicy(List.of("GET", "post"), null);
        LiveResendPolicy any = new LiveResendPolicy(List.of("*"), null);
        LiveResendPolicy noIgnore = new LiveResendPolicy(null, " ");

        assertFalse(warnsLiveResend(retry, login));
        assertFalse(warnsLiveResend(retry.withLiveResend(new LiveResendPolicy(List.of("HEAD"), null)), login));
        assertTrue(warnsLiveResend(retry.withLiveResend(post), login));
        assertTrue(warnsLiveResend(retry.withLiveResend(any), login));
        assertTrue(warnsLiveResend(retry.withLiveResend(noIgnore), login));
        assertFalse(warnsLiveResend(noRetry.withLiveResend(any), login));
        assertTrue(AuthProviderFlowAnalyzer.liveResendRisk(AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, post)
                .orElseThrow().contains("POST"));
        assertTrue(AuthProviderFlowAnalyzer.liveResendRisk(AuthRetryPolicy.NO_RETRY, post).isEmpty());
    }

    @Test
    void warnsWhenReloginIsOnWithoutARuleThatCouldStartIt() {
        FlowDefinition login = flow("login", true, List.of(step(List.of(), List.of())));
        AuthProvider retry = new AuthProvider("provider", "Provider", "", true, "login", "", "", List.of(),
                List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, 300L);
        assertTrue(neverTriggers(retry, login));
        assertFalse(neverTriggers(retry.withFailureRules(dev.nquangit.corestra.auth.AuthFailureRule.defaultSessionLost()), login));
        assertFalse(neverTriggers(provider("login", List.of()), login), "retry is off");
    }

    private boolean neverTriggers(AuthProvider provider, FlowDefinition login) {
        return analyzer.analyze(provider, List.of(login)).issues().stream()
                .anyMatch(issue -> issue.title().startsWith("Re-login never triggers"));
    }

    private boolean warnsLiveResend(AuthProvider provider, FlowDefinition login) {
        return analyzer.analyze(provider, List.of(login)).issues().stream()
                .anyMatch(issue -> issue.severity() == Severity.WARNING
                        && issue.detail().contains("can replay state-changing requests such as logout"));
    }

    private static AuthProvider withKeepAlive(AuthProvider p, AuthKeepAliveConfig config) {
        return new AuthProvider(p.id(), p.name(), p.description(), p.enabled(), p.loginFlowId(), p.refreshFlowId(),
                p.validateFlowId(), p.injectionRules(), p.successRules(), p.failureRules(), p.fallbackPolicy(),
                p.targetRetryPolicy(), p.stateTtlSeconds(), config);
    }

    @Test
    void derivesCanonicalOutputsInputsAndInjectionSuggestions() {
        FlowDefinition login = flow("login", true, List.of(step(
                List.of(
                        extract("token", ExtractRule.ExtractorType.JSON_PATH, "$.access_token", "auth.accessToken"),
                        extract("cookie", ExtractRule.ExtractorType.COOKIE, "SESSION", "sessionId"),
                        extract("expiry", ExtractRule.ExtractorType.JSON_PATH, "$.expires_in", "expiresIn")),
                List.of(variableInject("credentials.username")))));

        AuthProviderFlowAnalysis analysis = analyzer.analyze(provider("login", List.of()), List.of(login));

        assertEquals(List.of("accessToken", "sessionId", "expiresIn"), analysis.outputKeys());
        assertEquals(List.of("credentials.username"), analysis.requiredInputs());
        assertTrue(analysis.issues().stream().anyMatch(issue -> issue.title().contains("Legacy auth prefix")));
        assertTrue(analysis.suggestions().stream().anyMatch(suggestion ->
                suggestion.location() == AuthInjectionLocation.HEADER
                        && suggestion.valueTemplate().equals("Bearer {{auth.accessToken}}")));
        assertTrue(analysis.suggestions().stream().anyMatch(suggestion ->
                suggestion.location() == AuthInjectionLocation.COOKIE
                        && suggestion.target().equals("SESSION")));
        assertFalse(analysis.hasErrors());
    }

    @Test
    void reportsMissingRequiredFlowAndUnknownAuthTemplateReference() {
        AuthInjectionRule rule = new AuthInjectionRule(
                "rule", "Bearer", true, AuthInjectionLocation.HEADER, "Authorization",
                "Bearer {{auth.missingToken}}", AuthInjectionMode.OVERRIDE);

        AuthProviderFlowAnalysis analysis = analyzer.analyze(provider("missing", List.of(rule)), List.of());

        assertTrue(analysis.hasErrors());
        assertTrue(analysis.issues().stream().anyMatch(issue ->
                issue.severity() == Severity.ERROR && issue.title().contains("missing")));
        assertTrue(analysis.issues().stream().anyMatch(issue ->
                issue.severity() == Severity.WARNING && issue.title().contains("not produced")));
    }

    @Test
    void reportsDisabledFlowDuplicateOutputsAndZeroTtlWithoutExpiry() {
        FlowDefinition login = flow("login", false, List.of(step(
                List.of(
                        extract("one", ExtractRule.ExtractorType.BODY_TEXT, "", "token"),
                        extract("two", ExtractRule.ExtractorType.HEADER, "X-Token", "token")),
                List.of())));
        AuthProvider provider = new AuthProvider(
                "provider", "Provider", "", true, "login", "", "", List.of(), List.of(), List.of(),
                AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, 0L);

        AuthProviderFlowAnalysis analysis = analyzer.analyze(provider, List.of(login));

        assertTrue(analysis.hasErrors());
        assertTrue(analysis.issues().stream().anyMatch(issue -> issue.title().contains("disabled")));
        assertTrue(analysis.issues().stream().anyMatch(issue -> issue.title().contains("Duplicate")));
        assertTrue(analysis.issues().stream().anyMatch(issue -> issue.title().contains("reuse window")));
    }

    private static AuthProvider provider(String loginFlowId, List<AuthInjectionRule> rules) {
        return new AuthProvider(
                "provider", "Provider", "", true, loginFlowId, "", "", rules, List.of(), List.of(),
                AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, 300L);
    }

    private static FlowDefinition flow(String id, boolean enabled, List<FlowStep> steps) {
        return new FlowDefinition(
                id, "Login", "", enabled, steps, FlowRuleSet.empty(), AggregationPlan.disabled(),
                FlowTriggerConfig.none());
    }

    private static FlowStep step(List<ExtractRule> extracts, List<InjectRule> injects) {
        return new FlowStep(
                "step", "Login request", true, "",
                new StoredRequestTemplate("POST", "https", "example.test", 443, "/login", List.of(), ""),
                extracts, injects, List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static ExtractRule extract(
            String id,
            ExtractRule.ExtractorType type,
            String selector,
            String target) {
        return new ExtractRule(
                id, id, true, ExtractRule.SourceSide.RESPONSE, type, selector, target, List.of());
    }

    private static InjectRule variableInject(String key) {
        return new InjectRule(
                "inject", "Credential", true, InjectRule.Target.REQUEST_HEADER, "X-Credential",
                InjectRule.ValueSourceType.VARIABLE, key, "", InjectRule.WriteStrategy.OVERWRITE);
    }

    private static final AuthInjectionRule ALL_COOKIES = new AuthInjectionRule("all", "All cookies", true, AuthInjectionLocation.COOKIE_JAR,
            "", "{{auth.cookieJar}}", AuthInjectionMode.OVERRIDE);

    private static FlowStep answered(FlowStep step, String... headers) {
        String raw = "HTTP/1.1 200 OK\r\n" + String.join("\r\n", headers) + "\r\n\r\n";
        return step.withLastResponseRaw(java.util.Base64.getEncoder().encodeToString(raw.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
    }

    @Test
    void aLoginThatSetsSeveralCookiesSuggestsAllOfThem() {
        FlowStep login = step(List.of(extract("sid", ExtractRule.ExtractorType.COOKIE, "sid", "sid")), List.of());
        var two = analyzer.analyze(provider("login", List.of()), List.of(flow("login", true, List.of(
                answered(login, "Set-Cookie: sid=1; Path=/; Expires=Wed, 01 Jan 2020 00:00:00 GMT", "Set-Cookie: pre=2; Path=/")))));
        assertEquals(List.of(AuthInjectionLocation.COOKIE_JAR), two.suggestions().stream().map(s -> s.location()).toList());
        var one = analyzer.analyze(provider("login", List.of()), List.of(flow("login", true, List.of(
                answered(login, "Set-Cookie: sid=1; Path=/", "Set-Cookie: pre=; Max-Age=0; Path=/")))));
        assertEquals(List.of(AuthInjectionLocation.COOKIE), one.suggestions().stream().map(s -> s.location()).toList());
    }

    @Test
    void allCookiesIsNotSuggestedForBotProtectionOrBesideACookieRule() {
        FlowStep login = step(List.of(extract("sid", ExtractRule.ExtractorType.COOKIE, "sid", "sid")), List.of());
        var api = analyzer.analyze(provider("login", List.of()), List.of(flow("login", true, List.of(answered(login,
                "Set-Cookie: __cf_bm=1; Path=/", "Set-Cookie: _cfuvid=2; Path=/", "Set-Cookie: AWSALBCORS=3; Path=/", "Set-Cookie: sid=4; Path=/")))));
        assertEquals(List.of(AuthInjectionLocation.COOKIE), api.suggestions().stream().map(s -> s.location()).toList());
        AuthInjectionRule own = new AuthInjectionRule("s", "sid", true, AuthInjectionLocation.COOKIE, "sid", "{{auth.sid}}", AuthInjectionMode.OVERRIDE);
        var chosen = analyzer.analyze(provider("login", List.of(own)), List.of(flow("login", true, List.of(
                answered(login, "Set-Cookie: sid=1; Path=/", "Set-Cookie: pre=2; Path=/")))));
        assertFalse(chosen.suggestions().stream().anyMatch(s -> s.location() == AuthInjectionLocation.COOKIE_JAR), chosen.suggestions().toString());
    }

    @Test
    void allCookiesNamesTheRuleItMakesPointlessAndALoginThatSetsNone() {
        AuthInjectionRule sid = new AuthInjectionRule("s", "Injection sid", true, AuthInjectionLocation.COOKIE, "sid", "{{auth.sid}}", AuthInjectionMode.OVERRIDE);
        FlowStep login = step(List.of(extract("sid", ExtractRule.ExtractorType.COOKIE, "sid", "sid")), List.of());
        var none = analyzer.analyze(provider("login", List.of(ALL_COOKIES, sid)), List.of(flow("login", true, List.of(answered(login, "X: 1")))));
        assertFalse(none.hasErrors());
        assertTrue(none.issues().stream().anyMatch(issue -> issue.title().equals("Cookie sid has its own rule")), none.issues().toString());
        assertTrue(none.issues().stream().anyMatch(issue -> issue.title().equals("The captured login sets no cookie")), none.issues().toString());
        var fine = analyzer.analyze(provider("login", List.of(ALL_COOKIES)), List.of(flow("login", true, List.of(step(List.of(), List.of())))));
        assertFalse(fine.issues().stream().anyMatch(issue -> issue.title().contains("cookie") || issue.title().contains("Auth State")), fine.issues().toString());
    }

    private static InjectRule template(String value, String... transforms) {
        return new InjectRule("t", "Template", true, InjectRule.Target.REQUEST_HEADER, "X", InjectRule.ValueSourceType.TEMPLATE, "",
                value, InjectRule.WriteStrategy.OVERWRITE, List.of(transforms));
    }

    private static FlowStep triggering(FlowStep step, String flowId) {
        return step.withConditionActionRules(List.of(new dev.nquangit.corestra.flow.control.StepConditionActionRule("r", "Then", true,
                dev.nquangit.corestra.flow.control.ConditionMatchPolicy.ALL, List.of(), List.of(new dev.nquangit.corestra.flow.control.StepAction(
                        "a", "Run", true, dev.nquangit.corestra.flow.control.StepActionType.TRIGGER_FLOW, java.util.Map.of("flowId", flowId))))));
    }

    @Test
    void credentialInputsAreWhatTheUserHasToBring() {
        FlowStep first = step(List.of(extract("csrf", ExtractRule.ExtractorType.HEADER, "X", "csrf")),
                List.of(variableInject("credentials.username"), template("{{credentials.password|sha256}}-{{runtime.uuid}}-{{pkce.challenge}}")));
        FlowStep second = triggering(step(List.of(extract("token", ExtractRule.ExtractorType.HEADER, "X", "auth.token")),
                List.of(variableInject("csrf"), variableInject("deviceId"), variableInject("env.base"), variableInject("credentials.clientId"),
                        template("{{totp:credentials.otp}}"), template("{{profile.bob.credentials.username}}"))), "child");
        second = new FlowStep("second", second.name(), true, "", second.requestTemplate(), second.extractRules(), second.injectRules(), List.of(),
                FlowStep.StepErrorStrategy.FAIL_FLOW).withConditionActionRules(second.conditionActionRules());
        FlowDefinition login = flow("login", true, List.of(first, second));
        login = new FlowDefinition(login.id(), login.name(), "", true, login.steps(),
                FlowRuleSet.empty().withDefaultVariables(java.util.Map.of("credentials.clientId", "web")), AggregationPlan.disabled(), FlowTriggerConfig.none());
        FlowDefinition child = flow("child", true, List.of(triggering(step(List.of(),
                List.of(variableInject("credentials.pin"), variableInject("credentials.clientId"), variableInject("auth.token"))), "login")));
        AuthProvider provider = provider("login", List.of(new AuthInjectionRule("key", "Key", true, AuthInjectionLocation.HEADER, "X-Api-Key",
                "{{credentials.apiKey}} {{auth.token}}", AuthInjectionMode.OVERRIDE), ALL_COOKIES,
                new AuthInjectionRule("aws", "AWS", true, AuthInjectionLocation.AWS_SIGV4, "", "secretKey={{credentials.awsSecret}}", AuthInjectionMode.OVERRIDE)));

        java.util.Map<String, Boolean> needed = AuthProviderFlowAnalyzer.credentialInputs(provider, List.of(login, child));

        assertEquals(List.of("username", "password", "deviceId", "otp", "pin", "apiKey", "awsSecret"), List.copyOf(needed.keySet()));
        assertEquals(List.of("otp"), needed.keySet().stream().filter(needed::get).toList());
        assertEquals(java.util.Map.of(), AuthProviderFlowAnalyzer.credentialInputs(provider("deleted", List.of()), List.of(login)));
    }
}
