package dev.nquangit.corestra.auth.analysis;

import dev.nquangit.corestra.http.cookie.CookieJar;
import dev.nquangit.corestra.http.inject.IdentityScrubber;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.auth.runtime.AuthFlowPurpose;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.ScopedVariableRef;
import dev.nquangit.corestra.variable.ScopedVariableStore;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableErrorType;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.variable.VariableScope;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.execution.FlowCookies;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.InjectValueTemplate;
import dev.nquangit.corestra.http.transform.DynamicValues;
import dev.nquangit.corestra.http.transform.PkceValues;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.http.transform.ValueTransformService;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Derives and validates the variable contract between Flowise auth flows and an AuthProvider.
 */
public final class AuthProviderFlowAnalyzer {
    private static final Set<String> EXPIRY_KEYS = Set.of("expiresAt", "expiresIn", "expires_in");
    private final TemplateRenderer templateRenderer = new TemplateRenderer(
            new VariableResolver(new DefaultRuntimeValueProvider()));

    /**
     * Analyzes selected flows and provider injection rules without executing network requests.
     *
     * @param provider provider being edited or validated
     * @param flows available Flowise definitions
     * @return derived flow contract and diagnostics
     */
    public AuthProviderFlowAnalysis analyze(AuthProvider provider, List<FlowDefinition> flows) {
        Objects.requireNonNull(provider, "provider");
        Map<String, FlowDefinition> byId = new LinkedHashMap<>();
        if (flows != null) {
            for (FlowDefinition flow : flows) {
                if (flow != null) {
                    byId.put(flow.id(), dev.nquangit.corestra.flow.FlowStepEffective.materialize(flow));
                }
            }
        }

        ArrayList<AuthFlowOutput> outputs = new ArrayList<>();
        LinkedHashSet<String> requiredInputs = new LinkedHashSet<>();
        ArrayList<AuthProviderFlowIssue> issues = new ArrayList<>();
        EnumMap<AuthFlowPurpose, FlowDefinition> selected = new EnumMap<>(AuthFlowPurpose.class);

        resolveFlow(provider.loginFlowId(), AuthFlowPurpose.LOGIN, requiresLogin(provider), byId, selected, issues);
        resolveFlow(provider.refreshFlowId(), AuthFlowPurpose.REFRESH, requiresRefresh(provider), byId, selected, issues);
        resolveFlow(provider.validateFlowId(), AuthFlowPurpose.VALIDATE, requiresValidate(provider), byId, selected, issues);
        resolveFlow(provider.keepAlive().flowId(), AuthFlowPurpose.KEEP_ALIVE, false, byId, selected, issues);
        if (provider.keepAlive().enabled()) {
            if (provider.keepAlive().successRules().stream().noneMatch(rule -> rule.enabled())) {
                issues.add(new AuthProviderFlowIssue(Severity.ERROR, "Keep-alive success rule is required",
                        "Add a rule that confirms the existing session is alive. Login success rules are separate."));
            }
            if (provider.keepAlive().expiredRules().stream().noneMatch(rule -> rule.enabled())) {
                issues.add(new AuthProviderFlowIssue(Severity.WARNING, "Keep-alive will not re-authenticate on failure",
                        "No session-expired rule is enabled. Unconfirmed responses only retry with backoff."));
            }
            provider.keepAlive().successRules().stream().filter(rule -> rule.enabled()).forEach(rule ->
                    validateKeepAliveRule(rule.type(), rule.expression(), rule.expectedValue(), issues));
            provider.keepAlive().expiredRules().stream().filter(rule -> rule.enabled()).forEach(rule ->
                    validateKeepAliveRule(rule.type(), rule.expression(), rule.expectedValue(), issues));
        }

        for (Map.Entry<AuthFlowPurpose, FlowDefinition> entry : selected.entrySet()) {
            analyzeFlow(entry.getKey(), entry.getValue(), provider.keepsCookies(), outputs, requiredInputs, issues);
        }

        LinkedHashSet<String> producedKeys = new LinkedHashSet<>();
        outputs.forEach(output -> producedKeys.add(output.key()));
        validateInjectionRules(provider.injectionRules(), producedKeys, issues);
        validateRefreshInputs(selected, outputs, issues);
        if (provider.stateTtlSeconds() == 0L
                && producedKeys.stream().noneMatch(EXPIRY_KEYS::contains)
                && (requiresLogin(provider) || requiresRefresh(provider))) {
            issues.add(new AuthProviderFlowIssue(
                    Severity.WARNING,
                    "Auth state has no reuse window",
                    "TTL is 0 and the selected auth flows do not extract expiresAt, expiresIn, or expires_in. "
                            + "Authentication will run again whenever state is required."));
        }

        liveResendRisk(provider.targetRetryPolicy(), provider.liveResend()).ifPresent(detail ->
                issues.add(new AuthProviderFlowIssue(Severity.WARNING, LIVE_RESEND_RISK_TITLE, detail)));

        if (reloginNeverTriggers(provider.targetRetryPolicy(), provider.failureRules())) {
            issues.add(new AuthProviderFlowIssue(Severity.WARNING, "Re-login never triggers: no failure rule",
                    "Target retry is on, but no enabled failure rule says what a lost session looks like. "
                            + "Add one under Failure & retry; Status 401 is the usual one."));
        }

        FlowDefinition login = selected.get(AuthFlowPurpose.LOGIN);
        List<FlowStep> loginSteps = login == null ? List.of() : withTriggered(login, byId);
        if (provider.keepsCookies()) cookieIssues(provider, login, loginSteps, outputs, issues);
        // a provider that names its cookies has made its choice
        boolean ownCookies = provider.injectionRules().stream().anyMatch(rule -> rule.enabled() && rule.location() == AuthInjectionLocation.COOKIE);
        List<AuthInjectionSuggestion> suggestions = suggestions(outputs, provider.keepsCookies() || !ownCookies && cookiesAfter(loginSteps) > 1);
        return new AuthProviderFlowAnalysis(outputs, List.copyOf(requiredInputs), suggestions, issues);
    }

    /** State keys (without {@code auth.}) the provider's login and refresh flows extract, flows they trigger included. */
    public static Set<String> loginOutputs(AuthProvider provider, List<FlowDefinition> flows) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        if (provider.keepsCookies()) keys.add(CookieJar.KEY);
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<String> open = new java.util.ArrayDeque<>(List.of(provider.loginFlowId(), provider.refreshFlowId()));
        while (!open.isEmpty()) {
            String id = open.pop().strip();
            if (id.isEmpty() || !seen.add(id)) continue;
            flows.stream().filter(flow -> flow.id().equals(id)).findFirst()
                    .map(dev.nquangit.corestra.flow.FlowStepEffective::materialize).ifPresent(flow -> flow.steps().stream()
                            .filter(FlowStep::enabled).forEach(step -> {
                                step.extractRules().stream().filter(ExtractRule::enabled)
                                        .forEach(rule -> keys.addAll(AuthState.normalizeVariables(
                                                Map.of(rule.targetVariableName(), "")).keySet()));
                                step.conditionActionRules().stream().filter(rule -> rule.enabled())
                                        .flatMap(rule -> rule.actions().stream())
                                        .filter(action -> action.enabled() && action.type() == StepActionType.TRIGGER_FLOW)
                                        .forEach(action -> open.add(action.parameters().getOrDefault("flowId", "")));
                            }));
        }
        return keys;
    }

    /** Re-login is on, but no enabled failure rule judges target responses, so nothing ever starts it. */
    public static boolean reloginNeverTriggers(AuthRetryPolicy retry, List<dev.nquangit.corestra.auth.AuthFailureRule> rules) {
        return retry != null && retry != AuthRetryPolicy.NO_RETRY && rules.stream().noneMatch(rule -> rule.enabled()
                && rule.options().appliesTo() != dev.nquangit.corestra.auth.AuthRuleScope.AUTH_FLOW);
    }

    /**
     * Why a live re-login with {@code retry} and {@code policy} may replay a state-changing request, or empty when
     * it cannot: retry is off, or only GET/HEAD/OPTIONS are resent and logout-like paths are ignored.
     */
    public static Optional<String> liveResendRisk(AuthRetryPolicy retry, LiveResendPolicy policy) {
        if (retry == null || retry == AuthRetryPolicy.NO_RETRY || policy == null) return Optional.empty();
        ArrayList<String> reasons = new ArrayList<>();
        List<String> unsafe = policy.methods().stream()
                .filter(method -> !LiveResendPolicy.DEFAULT_METHODS.contains(method)).toList();
        if (!unsafe.isEmpty()) {
            reasons.add("resends " + (unsafe.contains(LiveResendPolicy.ANY_METHOD) ? "every method (*)" : String.join(", ", unsafe)));
        }
        if (policy.ignorePathRegex().isBlank()) reasons.add("has no never re-login / resend path regex");
        if (reasons.isEmpty()) return Optional.empty();
        return Optional.of("Target retry " + retry + " re-logs in on live traffic and Live resend "
                + String.join(" and ", reasons) + ": this can replay state-changing requests such as logout.");
    }

    private void validateKeepAliveRule(dev.nquangit.corestra.auth.AuthRuleType type,
                                      String expression, String expectedValue,
                                      List<AuthProviderFlowIssue> issues) {
        String text = expectedValue.isBlank() ? expression : expectedValue;
        boolean valid = !text.isBlank();
        switch (type) {
            case STATUS_CODE -> {
                try {
                    int code = Integer.parseInt(text.strip());
                    valid = code >= 100 && code <= 599;
                } catch (NumberFormatException ignored) { valid = false; }
            }
            case HEADER_EXISTS -> valid = !expression.isBlank();
            case JSON_PATH -> valid = !expression.isBlank()
                    && dev.nquangit.corestra.http.json.JsonPathSelector.validate(expression).isEmpty();
            case CUSTOM -> valid = false;
            case BODY_CONTAINS, BODY_NOT_CONTAINS -> { }
        }
        if (!valid) {
            issues.add(new AuthProviderFlowIssue(Severity.ERROR, "Invalid keep-alive outcome rule",
                    "Use a supported rule type with a non-empty expression; status codes must be 100–599."));
        }
    }

    /**
     * The credentials a user of {@code provider} has to bring, without {@code credentials.}, in the order the flows read them
     * (login, refresh, validate, keep-alive, each with the flows it triggers), then those of its session rules. Left out: what
     * a flow has a default for or an extractor gives. A value captured in a request that no rule replaces cannot be seen here.
     *
     * @return key → whether it holds a TOTP secret
     */
    public static Map<String, Boolean> credentialInputs(AuthProvider provider, List<FlowDefinition> flows) {
        LinkedHashMap<String, FlowDefinition> byId = new LinkedHashMap<>();
        flows.forEach(flow -> byId.put(flow.id(), flow));
        LinkedHashMap<String, Boolean> read = new LinkedHashMap<>();
        LinkedHashSet<String> given = new LinkedHashSet<>();
        provider.liveExtractRules().stream().filter(ExtractRule::enabled).forEach(rule -> given.add(canonicalOutputKey(rule.targetVariableName().strip())));
        for (String id : List.of(provider.loginFlowId(), provider.refreshFlowId(), provider.validateFlowId(), provider.keepAlive().flowId())) {
            readKeys(byId.get(id.strip()), Set.of(), byId, new LinkedHashSet<>(), read, given);
        }
        LinkedHashMap<String, Boolean> needed = new LinkedHashMap<>();
        read.forEach((key, totp) -> {
            boolean named = key.startsWith("credentials.");
            // A name without a scope is the user's credential too, unless a flow extracts it.
            if (!given.contains(key) && (named || !key.startsWith("auth.") && !hasNonAuthScope(key))) {
                needed.merge(named ? key.substring("credentials.".length()) : key, totp, Boolean::logicalOr);
            }
        });
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (!rule.enabled()) continue;
            LinkedHashMap<String, Boolean> ofRule = new LinkedHashMap<>();
            addTemplate(rule.valueTemplate(), ofRule);
            ofRule.forEach((key, totp) -> {
                if (key.startsWith("credentials.")) needed.merge(key.substring("credentials.".length()), totp, Boolean::logicalOr);
            });
        }
        needed.remove("");
        return needed;
    }

    private static void readKeys(FlowDefinition stored, Set<String> inherited, Map<String, FlowDefinition> byId, Set<String> open,
                                 Map<String, Boolean> read, Set<String> given) {
        if (stored == null || !open.add(stored.id())) return;
        FlowDefinition flow = dev.nquangit.corestra.flow.FlowStepEffective.materialize(stored);
        LinkedHashSet<String> defaults = new LinkedHashSet<>(inherited);
        flow.rules().defaultVariables().forEach((key, value) -> { if (value != null && !value.isBlank()) defaults.add(key); });
        for (FlowStep step : flow.steps()) {
            if (!step.enabled()) continue;
            LinkedHashMap<String, Boolean> ofStep = new LinkedHashMap<>();
            step.injectRules().stream().filter(InjectRule::enabled).forEach(rule -> {
                boolean totp = ValueTransformService.sendTimeOnlyError(rule.transformChain()).isPresent();
                rule.referencedVariableKeys().forEach(key -> ofStep.merge(key, totp, Boolean::logicalOr));
                if (rule.valueSourceType() == InjectRule.ValueSourceType.TEMPLATE) addTemplate(rule.staticValue(), ofStep);
                rule.transformChain().forEach(transform -> addTemplate(transform, ofStep));
            });
            if (step.targetRule() != null && step.targetRule().enabled()) {
                step.targetRule().variableKeys().forEach(key -> ofStep.putIfAbsent(key, false));
            }
            ofStep.forEach((key, totp) -> { if (!defaults.contains(key)) read.merge(key, totp, Boolean::logicalOr); });
            step.extractRules().stream().filter(ExtractRule::enabled).forEach(rule -> given.add(canonicalOutputKey(rule.targetVariableName().strip())));
            FlowCookies.triggered(step).forEach(id -> readKeys(byId.get(id), defaults, byId, open, read, given));
        }
    }

    private static void addTemplate(String template, Map<String, Boolean> keys) {
        try {
            InjectValueTemplate.variableKeys(template).stream().filter(key -> !DynamicValues.isRuntimeKey(key)
                    && !PkceValues.isPkceKey(key) && !ProfileValues.isProfileKey(key)).forEach(key -> keys.putIfAbsent(key, false));
            InjectValueTemplate.totpKeys(template).forEach(key -> keys.replace(key, true));
        } catch (IllegalArgumentException malformed) {
            // the provider's own check names it
        }
    }

    private void resolveFlow(
            String flowId,
            AuthFlowPurpose purpose,
            boolean required,
            Map<String, FlowDefinition> byId,
            Map<AuthFlowPurpose, FlowDefinition> selected,
            List<AuthProviderFlowIssue> issues) {
        String normalized = flowId == null ? "" : flowId.strip();
        if (normalized.isBlank()) {
            if (required) {
                issues.add(new AuthProviderFlowIssue(
                        Severity.ERROR,
                        label(purpose) + " Flow is required",
                        "The selected fallback or retry policy requires a " + label(purpose).toLowerCase(Locale.ROOT)
                                + " flow." + (purpose != AuthFlowPurpose.LOGIN ? "" : " Pick one under Flows. If you log in by hand and take the"
                                + " session from a request, set Fallback to 'Manual only' there and Failure & retry to 'No retry'.")));
            }
            return;
        }
        FlowDefinition flow = byId.get(normalized);
        if (flow == null) {
            issues.add(new AuthProviderFlowIssue(
                    Severity.ERROR,
                    label(purpose) + " Flow is missing",
                    "Flow '" + normalized + "' does not exist in Flowise."));
            return;
        }
        selected.put(purpose, flow);
        if (!flow.enabled()) {
            issues.add(new AuthProviderFlowIssue(
                    Severity.ERROR,
                    label(purpose) + " Flow is disabled",
                    "Flow '" + flow.name() + "' must be enabled before this provider can use it."));
        }
    }

    private void analyzeFlow(
            AuthFlowPurpose purpose,
            FlowDefinition flow,
            boolean keepsCookies,
            List<AuthFlowOutput> outputs,
            Set<String> requiredInputs,
            List<AuthProviderFlowIssue> issues) {
        // The flow's default variables are inputs it brings itself (an actor's value of the same name still wins).
        LinkedHashSet<String> availableInsideFlow = new LinkedHashSet<>(flow.rules().defaultVariables().keySet());
        LinkedHashMap<String, AuthFlowOutput> producedInFlow = new LinkedHashMap<>();
        for (FlowStep step : flow.steps()) {
            if (!step.enabled()) {
                continue;
            }
            collectStepInputs(step, availableInsideFlow, requiredInputs, issues, flow);
            for (ExtractRule rule : step.extractRules()) {
                if (!rule.enabled()) {
                    continue;
                }
                String originalKey = rule.targetVariableName().strip();
                if (originalKey.equals("auth.")) {
                    issues.add(new AuthProviderFlowIssue(
                            Severity.ERROR,
                            "Invalid Auth State extractor key",
                            "Flow '" + flow.name() + "', step '" + step.name()
                                    + "' uses 'auth.' without a variable name."));
                    continue;
                }
                String key = canonicalOutputKey(originalKey);
                if (originalKey.startsWith("auth.")) {
                    issues.add(new AuthProviderFlowIssue(
                            Severity.WARNING,
                            "Legacy auth prefix in extractor",
                            "Flow '" + flow.name() + "', step '" + step.name() + "' extracts '" + originalKey
                                    + "'. Prefer '" + key + "'; consume it later as {{auth." + key + "}}."));
                } else if (hasNonAuthScope(originalKey)) {
                    issues.add(new AuthProviderFlowIssue(
                            Severity.WARNING,
                            "Scoped extractor is not Auth State",
                            "Flow '" + flow.name() + "', step '" + step.name() + "' extracts '" + originalKey
                                    + "'. Auth State outputs should use an unscoped key such as 'accessToken'."));
                    availableInsideFlow.add(originalKey);
                    continue;
                }
                AuthFlowOutput output = new AuthFlowOutput(
                        purpose,
                        flow.id(),
                        flow.name(),
                        step.id(),
                        step.name(),
                        rule.id(),
                        rule.name(),
                        key,
                        originalKey,
                        rule.extractorType(),
                        rule.sourceSelector());
                AuthFlowOutput previous = producedInFlow.put(key, output);
                if (previous != null) {
                    issues.add(new AuthProviderFlowIssue(
                            Severity.WARNING,
                            "Duplicate auth output",
                            "Flow '" + flow.name() + "' extracts '" + key + "' more than once. The later value from step '"
                                    + step.name() + "' overwrites the earlier value from step '" + previous.stepName() + "'."));
                    outputs.remove(previous);
                }
                outputs.add(output);
                availableInsideFlow.add(originalKey);
                availableInsideFlow.add(key);
                availableInsideFlow.add("auth." + key);
            }
        }
        if ((purpose == AuthFlowPurpose.LOGIN || purpose == AuthFlowPurpose.REFRESH) && producedInFlow.isEmpty() && !keepsCookies) {
            issues.add(new AuthProviderFlowIssue(
                    Severity.WARNING,
                    label(purpose) + " Flow produces no Auth State",
                    "Flow '" + flow.name() + "' has no enabled unscoped/auth-prefixed extractors."));
        }
    }

    private void collectStepInputs(
            FlowStep step,
            Set<String> availableInsideFlow,
            Set<String> requiredInputs,
            List<AuthProviderFlowIssue> issues,
            FlowDefinition flow) {
        for (InjectRule rule : step.injectRules()) {
            if (!rule.enabled()) {
                continue;
            }
            for (String key : rule.referencedVariableKeys()) {
                if (!availableInsideFlow.contains(key)) {
                    requiredInputs.add(key);
                }
            }
        }
        StoredRequestTemplate request = step.requestTemplate();
        ArrayList<String> templates = new ArrayList<>();
        templates.add(request.pathAndQuery());
        templates.addAll(request.headerLines());
        templates.add(request.body());
        for (String template : templates) {
            templateRenderer.findVariableRefs(template, RenderMode.STRICT).stream()
                    .map(ScopedVariableRef::scopedKey)
                    .filter(key -> !availableInsideFlow.contains(key))
                    .forEach(requiredInputs::add);
            templateRenderer.render(template, ScopedVariableStore.empty(), RenderMode.STRICT)
                    .unresolvedVariables().stream()
                    .filter(unresolved -> unresolved.errorType() != VariableErrorType.MISSING_VARIABLE)
                    .forEach(unresolved -> issues.add(new AuthProviderFlowIssue(
                            Severity.ERROR,
                            "Malformed flow placeholder",
                            "Flow '" + flow.name() + "', step '" + step.name() + "': " + unresolved.message() + ".")));
        }
    }

    private void validateInjectionRules(
            List<AuthInjectionRule> rules,
            Set<String> producedKeys,
            List<AuthProviderFlowIssue> issues) {
        for (AuthInjectionRule rule : rules) {
            if (!rule.enabled()) {
                continue;
            }
            if (rule.location() == AuthInjectionLocation.COOKIE_JAR) continue; // needs no target, value or extractor
            if (rule.target().isBlank() && rule.location() != AuthInjectionLocation.AWS_SIGV4) {
                issues.add(new AuthProviderFlowIssue(Severity.ERROR, "Injection target is blank",
                        "Rule '" + rule.name() + "' needs a header, cookie, or query target."));
            }
            if (rule.valueTemplate().isBlank()) {
                issues.add(new AuthProviderFlowIssue(Severity.ERROR, "Injection value is blank",
                        "Rule '" + rule.name() + "' needs a value template."));
                continue;
            }
            String valueTemplate = AuthInjectionRuleRenderer.checkableValueTemplate(rule);
            templateRenderer.render(valueTemplate, ScopedVariableStore.empty(), RenderMode.STRICT)
                    .unresolvedVariables().stream()
                    .filter(unresolved -> unresolved.errorType() != VariableErrorType.MISSING_VARIABLE)
                    .forEach(unresolved -> issues.add(new AuthProviderFlowIssue(
                            Severity.ERROR,
                            "Invalid injection template",
                            "Rule '" + rule.name() + "': " + unresolved.message() + ".")));
            for (ScopedVariableRef ref : templateRenderer.findVariableRefs(valueTemplate, RenderMode.STRICT)) {
                if (ref.scope() == VariableScope.AUTH && !producedKeys.contains(ref.key())) {
                    issues.add(new AuthProviderFlowIssue(
                            Severity.WARNING,
                            "Auth variable is not produced by selected flows",
                            "Rule '" + rule.name() + "' uses {{" + ref.scopedKey() + "}}, but no selected flow extracts '"
                                    + ref.key() + "'. It must be supplied by existing/manual Auth State."));
                }
            }
        }
    }

    private void validateRefreshInputs(
            Map<AuthFlowPurpose, FlowDefinition> selected,
            List<AuthFlowOutput> outputs,
            List<AuthProviderFlowIssue> issues) {
        validateStateInputs(AuthFlowPurpose.REFRESH, selected, outputs, issues);
        validateStateInputs(AuthFlowPurpose.KEEP_ALIVE, selected, outputs, issues);
    }

    private void validateStateInputs(AuthFlowPurpose purpose, Map<AuthFlowPurpose, FlowDefinition> selected,
                                    List<AuthFlowOutput> outputs, List<AuthProviderFlowIssue> issues) {
        FlowDefinition refresh = selected.get(purpose);
        if (refresh == null) {
            return;
        }
        Set<String> loginOutputs = outputs.stream()
                .filter(output -> output.purpose() == AuthFlowPurpose.LOGIN)
                .map(AuthFlowOutput::key)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        LinkedHashSet<String> refreshInputs = new LinkedHashSet<>();
        LinkedHashSet<String> producedInsideRefresh = new LinkedHashSet<>();
        for (FlowStep step : refresh.steps()) {
            if (!step.enabled()) continue;
            step.injectRules().stream()
                    .filter(InjectRule::enabled)
                    .flatMap(rule -> rule.referencedVariableKeys().stream())
                    .filter(key -> key.startsWith("auth."))
                    .map(key -> key.substring("auth.".length()))
                    .filter(key -> !producedInsideRefresh.contains(key))
                    .forEach(refreshInputs::add);
            step.extractRules().stream()
                    .filter(ExtractRule::enabled)
                    .map(ExtractRule::targetVariableName)
                    .filter(key -> !hasNonAuthScope(key))
                    .map(AuthProviderFlowAnalyzer::canonicalOutputKey)
                    .forEach(producedInsideRefresh::add);
        }
        for (String key : refreshInputs) {
            if (!loginOutputs.contains(key)) {
                issues.add(new AuthProviderFlowIssue(
                        Severity.WARNING,
                        label(purpose) + " input is not produced by Login Flow",
                        label(purpose) + " Flow requires auth." + key + ", but Login Flow does not extract '" + key
                                + "'. Existing/manual Auth State must provide it."));
            }
        }
    }

    /** What "All cookies" makes pointless, or cannot do with this login. */
    private static void cookieIssues(AuthProvider provider, FlowDefinition login, List<FlowStep> steps, List<AuthFlowOutput> outputs,
                                     List<AuthProviderFlowIssue> issues) {
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (rule.enabled() && rule.location() == AuthInjectionLocation.COOKIE && outputs.stream().anyMatch(output ->
                    output.extractorType() == ExtractRule.ExtractorType.COOKIE && output.sourceSelector().equals(rule.target())
                            && rule.valueTemplate().strip().equals("{{auth." + output.key() + "}}"))) {
                issues.add(new AuthProviderFlowIssue(Severity.WARNING, "Cookie " + rule.target() + " has its own rule",
                        "'All cookies' sends it already, with the newest value. Rule '" + rule.name() + "' wins over that and sends the value"
                                + " read at login, also after the server changed the cookie: turn it off or remove it."));
            }
        }
        if (login == null) return;
        List<List<String>> answers = steps.stream().map(step -> FlowCookies.capturedHeaders(step.lastResponseRaw())).filter(headers -> !headers.isEmpty()).toList();
        if (!answers.isEmpty() && answers.stream().noneMatch(CookieJar::sets)) {
            issues.add(new AuthProviderFlowIssue(Severity.WARNING, "The captured login sets no cookie",
                    "'All cookies' sends what the login's answers set, and no captured answer of flow '" + login.name()
                            + "' has a Set-Cookie header. If the browser was logged in already, capture the login again in a private window;"
                            + " if the session is a token, use a header rule."));
        }
    }

    /** The enabled steps of {@code login}, then those of the flows it triggers. */
    private static List<FlowStep> withTriggered(FlowDefinition login, Map<String, FlowDefinition> byId) {
        LinkedHashSet<FlowDefinition> flows = new LinkedHashSet<>(List.of(login));
        java.util.ArrayDeque<FlowDefinition> open = new java.util.ArrayDeque<>(flows);
        while (!open.isEmpty()) {
            FlowCookies.triggered(open.pop()).stream().map(byId::get).filter(flow -> flow != null && flows.add(flow)).forEach(open::add);
        }
        return flows.stream().flatMap(flow -> flow.steps().stream()).filter(FlowStep::enabled).toList();
    }

    /** How many cookies of the application a browser holds after the captured login; bot protection and load balancers set theirs for everybody. */
    private static long cookiesAfter(List<FlowStep> steps) {
        CookieJar jar = CookieJar.EMPTY;
        for (FlowStep step : steps) {
            StoredRequestTemplate request = step.requestTemplate();
            // 2000-01-01: the capture may be old, its cookies had not ended then; a deletion is dated 1970
            jar = jar.received(request.host(), request.pathAndQuery(), FlowCookies.capturedHeaders(step.lastResponseRaw()), 946_684_800_000L);
        }
        return jar.text().lines().filter(line -> !line.endsWith("; Removed")).map(line -> line.substring(0, line.indexOf('=')))
                .filter(name -> !IdentityScrubber.isBotProtection(name) && !name.startsWith("AWSALB")).count();
    }

    private List<AuthInjectionSuggestion> suggestions(List<AuthFlowOutput> outputs, boolean allCookies) {
        LinkedHashMap<String, AuthInjectionSuggestion> suggestions = new LinkedHashMap<>();
        if (allCookies) {
            suggestions.put("", new AuthInjectionSuggestion(AuthInjectionLocation.COOKIE_JAR, "", "{{auth." + CookieJar.KEY + "}}",
                    "Every cookie the login sets"));
        }
        for (AuthFlowOutput output : outputs) {
            if (allCookies && output.extractorType() == ExtractRule.ExtractorType.COOKIE) continue;
            String lower = output.key().toLowerCase(Locale.ROOT);
            AuthInjectionSuggestion suggestion = null;
            if (output.extractorType() == ExtractRule.ExtractorType.COOKIE && !output.sourceSelector().isBlank()) {
                suggestion = new AuthInjectionSuggestion(
                        AuthInjectionLocation.COOKIE,
                        output.sourceSelector(),
                        "{{auth." + output.key() + "}}",
                        "Cookie extracted by " + output.flowName() + " / " + output.stepName());
            } else if (lower.contains("csrf") || lower.contains("xsrf")) {
                suggestion = new AuthInjectionSuggestion(
                        AuthInjectionLocation.HEADER,
                        "X-CSRF-Token",
                        "{{auth." + output.key() + "}}",
                        "CSRF-like output '" + output.key() + "'");
            } else if (lower.equals("accesstoken") || lower.equals("token") || lower.contains("jwt")) {
                suggestion = new AuthInjectionSuggestion(
                        AuthInjectionLocation.HEADER,
                        "Authorization",
                        "Bearer {{auth." + output.key() + "}}",
                        "Bearer-token-like output '" + output.key() + "'");
            }
            if (suggestion != null) {
                suggestions.put(suggestion.location() + "\n" + suggestion.target(), suggestion);
            }
        }
        return List.copyOf(suggestions.values());
    }

    private static String canonicalOutputKey(String key) {
        return AuthState.normalizeVariables(Map.of(key, "")).keySet().iterator().next();
    }

    private static boolean hasNonAuthScope(String key) {
        int separator = key.indexOf('.');
        if (separator <= 0) {
            return false;
        }
        String prefix = key.substring(0, separator);
        return VariableScope.fromPrefix(prefix).filter(scope -> scope != VariableScope.AUTH).isPresent();
    }

    private static boolean requiresLogin(AuthProvider provider) {
        return provider.fallbackPolicy() == AuthFallbackPolicy.LOGIN_ONLY
                || provider.fallbackPolicy() == AuthFallbackPolicy.REFRESH_THEN_LOGIN
                || provider.fallbackPolicy() == AuthFallbackPolicy.VALIDATE_THEN_REFRESH_THEN_LOGIN
                || provider.targetRetryPolicy() == AuthRetryPolicy.LOGIN_AND_RETRY_ONCE
                || provider.targetRetryPolicy() == AuthRetryPolicy.REFRESH_THEN_LOGIN_AND_RETRY_ONCE;
    }

    private static boolean requiresRefresh(AuthProvider provider) {
        return provider.fallbackPolicy() == AuthFallbackPolicy.REFRESH_THEN_LOGIN
                || provider.fallbackPolicy() == AuthFallbackPolicy.VALIDATE_THEN_REFRESH_THEN_LOGIN
                || provider.targetRetryPolicy() == AuthRetryPolicy.REFRESH_AND_RETRY_ONCE
                || provider.targetRetryPolicy() == AuthRetryPolicy.REFRESH_THEN_LOGIN_AND_RETRY_ONCE;
    }

    private static boolean requiresValidate(AuthProvider provider) {
        return provider.fallbackPolicy() == AuthFallbackPolicy.VALIDATE_THEN_REFRESH_THEN_LOGIN;
    }

    private static String label(AuthFlowPurpose purpose) {
        if (purpose == AuthFlowPurpose.KEEP_ALIVE) return "Keep-alive";
        String lower = purpose.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    /** Title of the live resend risk warning. */
    public static final String LIVE_RESEND_RISK_TITLE = "Live resend may replay state-changing requests";

    /** Severity of an AuthProvider flow-contract diagnostic. */
    public enum Severity { ERROR, WARNING }

    /** One variable produced by an enabled extractor in a selected auth flow. */
    public record AuthFlowOutput(
            AuthFlowPurpose purpose,
            String flowId,
            String flowName,
            String stepId,
            String stepName,
            String ruleId,
            String ruleName,
            String key,
            String originalKey,
            ExtractRule.ExtractorType extractorType,
            String sourceSelector) {
        /** Creates an immutable output description. */
        public AuthFlowOutput {
            Objects.requireNonNull(purpose, "purpose");
            Objects.requireNonNull(flowId, "flowId");
            Objects.requireNonNull(flowName, "flowName");
            Objects.requireNonNull(stepId, "stepId");
            Objects.requireNonNull(stepName, "stepName");
            Objects.requireNonNull(ruleId, "ruleId");
            Objects.requireNonNull(ruleName, "ruleName");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(originalKey, "originalKey");
            Objects.requireNonNull(extractorType, "extractorType");
            sourceSelector = Objects.requireNonNullElse(sourceSelector, "");
        }
    }

    /** Suggested target injection derived from extractor metadata and conventional variable names. */
    public record AuthInjectionSuggestion(
            AuthInjectionLocation location,
            String target,
            String valueTemplate,
            String reason) {
        /** Creates an immutable suggestion. */
        public AuthInjectionSuggestion {
            Objects.requireNonNull(location, "location");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(valueTemplate, "valueTemplate");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** One actionable contract diagnostic. */
    public record AuthProviderFlowIssue(Severity severity, String title, String detail) {
        /** Creates an immutable diagnostic. */
        public AuthProviderFlowIssue {
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /** Complete read-only analysis for one AuthProvider configuration. */
    public record AuthProviderFlowAnalysis(
            List<AuthFlowOutput> outputs,
            List<String> requiredInputs,
            List<AuthInjectionSuggestion> suggestions,
            List<AuthProviderFlowIssue> issues) {
        /** Creates an immutable analysis. */
        public AuthProviderFlowAnalysis {
            outputs = List.copyOf(outputs);
            requiredInputs = List.copyOf(requiredInputs);
            suggestions = List.copyOf(suggestions);
            issues = List.copyOf(issues);
        }

        /** Returns whether at least one blocking error exists. */
        public boolean hasErrors() {
            return issues.stream().anyMatch(issue -> issue.severity() == Severity.ERROR);
        }

        /** Returns unique canonical Auth State keys in flow order. */
        public List<String> outputKeys() {
            return outputs.stream().map(AuthFlowOutput::key).distinct().toList();
        }
    }
}
