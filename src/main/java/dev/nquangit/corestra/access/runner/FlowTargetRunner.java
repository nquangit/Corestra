package dev.nquangit.corestra.access.runner;

import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.runtime.AuthEnsureResult;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.BasicResultEvaluator;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.evaluate.EvaluationResult;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.flow.FlowInjectionOverride;
import dev.nquangit.corestra.access.flow.FlowInjectionOverrideTarget;
import dev.nquangit.corestra.access.flow.FlowTargetRunMode;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.FlowStepEvidence;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.scenario.ScenarioManager;
import dev.nquangit.corestra.access.scenario.ScenarioPreparationResult;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.teardown.TeardownRunResult;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.RenderResult;
import dev.nquangit.corestra.variable.ScopedVariableStore;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.access.runner.RunnerSupport.DryRunScenario;
import dev.nquangit.corestra.access.runner.TargetSender.SentTargetRequest;
import dev.nquangit.corestra.access.runner.PostCheckRunner.PostCheckRunSummary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static dev.nquangit.corestra.access.runner.RunnerSupport.dryRunScenario;
import static dev.nquangit.corestra.access.runner.RunnerSupport.evaluationProfile;
import static dev.nquangit.corestra.access.runner.RunnerSupport.finalVerdict;
import static dev.nquangit.corestra.access.runner.RunnerSupport.isManual;
import static dev.nquangit.corestra.access.runner.RunnerSupport.providerFor;
import static dev.nquangit.corestra.access.runner.RunnerSupport.scenarioVariables;
import static dev.nquangit.corestra.access.runner.RunnerSupport.warnings;

/** Runs (or dry-runs) an Access row whose target is a step of a captured flow. */
final class FlowTargetRunner {
    private final ExtractionService extractionService = new ExtractionService();
    private final InjectionService injectionService = new InjectionService();
    private final AccessScopedVariableStoreFactory storeFactory;
    private final HttpClient httpClient;
    private final BasicResultEvaluator evaluator;
    private final RedactionService redactionService;
    private final ManualAuthApplier authApplier;
    private final StoredRequestHttpRequestAdapter requestAdapter;
    private final AccessIdGenerator idGenerator;
    private final AuthManager authManager;
    private final AuthProviderRequestApplier providerAuthApplier;
    private final ScenarioManager scenarioManager;
    private final TargetSender targetSender;
    private final PostCheckRunner postCheckRunner;
    private final TeardownSteps teardownSteps;

    FlowTargetRunner(AccessScopedVariableStoreFactory storeFactory, HttpClient httpClient, BasicResultEvaluator evaluator,
                     RedactionService redactionService, ManualAuthApplier authApplier,
                     StoredRequestHttpRequestAdapter requestAdapter, AccessIdGenerator idGenerator, AuthManager authManager,
                     AuthProviderRequestApplier providerAuthApplier, ScenarioManager scenarioManager,
                     TargetSender targetSender, PostCheckRunner postCheckRunner, TeardownSteps teardownSteps) {
        this.storeFactory = storeFactory;
        this.httpClient = httpClient;
        this.evaluator = evaluator;
        this.redactionService = redactionService;
        this.authApplier = authApplier;
        this.requestAdapter = requestAdapter;
        this.idGenerator = idGenerator;
        this.authManager = authManager;
        this.providerAuthApplier = providerAuthApplier;
        this.scenarioManager = scenarioManager;
        this.targetSender = targetSender;
        this.postCheckRunner = postCheckRunner;
        this.teardownSteps = teardownSteps;
    }

    AccessRunResult run(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            long startedAt) {
        AccessFlowTarget flowTarget = workspace.flowTargets().get(testCase.flowTargetId());
        if (flowTarget == null) {
            return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                    "Flow target not found (deleted)", startedAt, List.of());
        }
        AuthProfile authProfile = workspace.authProfiles().get(testCase.target().targetAuthProfileId());
        if (authProfile == null) {
            return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                    "Auth profile not found (deleted)", startedAt, List.of());
        }
        DataProfile dataProfile = null;
        if (!testCase.target().dataProfileId().isBlank()) {
            dataProfile = workspace.dataProfiles().get(testCase.target().dataProfileId());
            if (dataProfile == null) {
                return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                        "Data profile not found (deleted)", startedAt, List.of());
            }
        }

        Map<String, String> targetScenario = Objects.requireNonNullElse(scenario, Map.of());
        List<String> scenarioWarnings = List.of();
        if (testCase.setup().mode() != SetupMode.NONE) {
            if (scenarioManager == null) {
                return notSent(testCase, RunStatus.SKIPPED, Verdict.NOT_RUN,
                        "Scenario setup is not configured", startedAt, List.of());
            }
            ScenarioPreparationResult scenarioResult = scenarioManager.prepareScenario(
                    testCase,
                    workspace,
                    Objects.requireNonNullElse(env, Map.of()),
                    Objects.requireNonNullElse(legacy, Map.of()),
                    mode);
            scenarioWarnings = scenarioResult.warnings();
            if (scenarioResult.failed()) {
                return notSent(testCase, RunStatus.FAILED, Verdict.ERROR,
                        "Scenario setup failed: " + scenarioResult.reason(), startedAt, scenarioWarnings);
            }
            targetScenario = scenarioVariables(targetScenario, scenarioResult.scenario());
        }

        boolean setupRan = testCase.setup().mode() != SetupMode.NONE;
        TeardownSteps.Once teardown = teardownSteps.once(testCase, workspace, dataProfile, env, legacy, mode);
        try {
            return sendFlowTarget(testCase, workspace, flowTarget, authProfile, dataProfile, env, targetScenario, legacy,
                    mode, startedAt, scenarioWarnings, setupRan, teardown);
        } catch (RuntimeException failure) {
            // Whatever failed, what the setup or earlier flow steps created must still be cleaned up.
            dev.nquangit.corestra.diagnostics.CorestraLog.error(dev.nquangit.corestra.diagnostics.CorestraLog.Area.ACCESS,
                    testCase.name(), "Row run failed",
                    dev.nquangit.corestra.diagnostics.CorestraLog.describe(failure));
            return RunnerSupport.endedAfterSetup(idGenerator, testCase, RunStatus.FAILED, Verdict.ERROR,
                    "Row failed: " + failure.getMessage(), startedAt, scenarioWarnings,
                    teardown.run(authProfile, targetScenario, RunStatus.FAILED, Verdict.ERROR));
        }
    }

    private AccessRunResult sendFlowTarget(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AccessFlowTarget flowTarget,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> targetScenario,
            Map<String, String> legacy,
            RenderMode mode,
            long startedAt,
            List<String> scenarioWarnings,
            boolean setupRan,
            TeardownSteps.Once teardown) {
        AuthProvider authProvider = providerFor(authProfile, workspace);
        List<String> authWarnings = List.of();
        if (authManager != null && !isManual(authProfile)) {
            AuthEnsureResult ensureResult = authManager.ensureAuth(
                    authProfile.id(),
                    testCase.target().environmentId(),
                    env,
                    mode);
            authWarnings = ensureResult.warnings();
            if (ensureResult.failed()) {
                List<String> failedWarnings = warnings(scenarioWarnings, authWarnings);
                String reason = "Auth ensure failed: " + ensureResult.reason();
                return setupRan
                        ? RunnerSupport.endedAfterSetup(idGenerator, testCase, RunStatus.FAILED, Verdict.ERROR, reason,
                        startedAt, failedWarnings,
                        teardown.run(authProfile, targetScenario, RunStatus.FAILED, Verdict.ERROR))
                        : notSent(testCase, RunStatus.FAILED, Verdict.ERROR, reason, startedAt, failedWarnings);
            }
            authProfile = ensureResult.updatedProfile().orElse(authProfile);
            authProvider = providerFor(authProfile, workspace);
        }

        FlowTargetExecution execution = executeFlowTarget(
                flowTarget,
                authProfile,
                authProvider,
                dataProfile,
                env,
                targetScenario,
                legacy,
                mode,
                false,
                warnings(scenarioWarnings, authWarnings));
        if (!execution.success()) {
            return flowTargetFailed(testCase, workspace, startedAt, execution, authProfile, dataProfile,
                    env, execution.scenario(), legacy, mode, setupRan, teardown);
        }
        SentTargetRequest targetSent = execution.targetSent().orElseThrow();
        List<String> runWarnings = new ArrayList<>(execution.warnings());
        if (targetSender.shouldRetryAuth(authProfile, authProvider, targetSent)) {
            runWarnings.add("Target auth failure detected on flow target; full-flow auth retry is not supported");
        }
        return flowTargetCompleted(testCase, workspace, startedAt, execution, runWarnings,
                authProfile, dataProfile, env, execution.scenario(), legacy, mode, teardown);
    }

    AccessRunResult dryRun(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            long startedAt) {
        AccessFlowTarget flowTarget = workspace.flowTargets().get(testCase.flowTargetId());
        if (flowTarget == null) {
            return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                    "Dry run: flow target not found (deleted)", startedAt, List.of());
        }
        AuthProfile authProfile = workspace.authProfiles().get(testCase.target().targetAuthProfileId());
        if (authProfile == null) {
            return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                    "Dry run: auth profile not found (deleted)", startedAt, List.of());
        }
        DataProfile dataProfile = null;
        if (!testCase.target().dataProfileId().isBlank()) {
            dataProfile = workspace.dataProfiles().get(testCase.target().dataProfileId());
            if (dataProfile == null) {
                return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                        "Dry run: data profile not found (deleted)", startedAt, List.of());
            }
        }

        DryRunScenario dryRunScenario = dryRunScenario(testCase, workspace, scenario);
        if (dryRunScenario.failed()) {
            return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                    dryRunScenario.reason(), startedAt, dryRunScenario.warnings());
        }
        List<String> dryRunWarnings = new ArrayList<>(dryRunScenario.warnings());
        AuthProvider authProvider = providerFor(authProfile, workspace);
        if (!isManual(authProfile)) {
            dryRunWarnings.add("Dry run did not refresh or validate non-manual auth profile: " + authProfile.name());
            if (authProvider == null) {
                dryRunWarnings.add("Dry run could not resolve auth provider (deleted)");
            }
        }

        FlowTargetExecution execution = executeFlowTarget(
                flowTarget,
                authProfile,
                authProvider,
                dataProfile,
                env,
                dryRunScenario.scenario(),
                legacy,
                mode,
                true,
                dryRunWarnings);
        if (!execution.success()) {
            return flowTargetDryRunResult(testCase, startedAt, execution, true);
        }
        return flowTargetDryRunResult(testCase, startedAt, execution, false);
    }

    private FlowTargetExecution executeFlowTarget(
            AccessFlowTarget flowTarget,
            AuthProfile authProfile,
            AuthProvider authProvider,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            boolean dryRun,
            List<String> baseWarnings) {
        ArrayList<String> warnings = new ArrayList<>(Objects.requireNonNullElse(baseWarnings, List.of()));
        ScopedVariableStore store = storeFactory.from(env, authProfile.state(), dataProfile, scenario, legacy);
        FlowDefinition flow = applyFlowOverrides(flowTarget, store, mode, warnings);
        List<FlowStep> steps = stepsForFlowTarget(flow, flowTarget);
        if (steps.isEmpty()) {
            return FlowTargetExecution.failed(
                    "Flow target has no enabled steps through target step: " + flow.stepLabel(flowTarget.targetStepId()),
                    warnings,
                    List.of(),
                    false,
                    Objects.requireNonNullElse(scenario, Map.of()));
        }

        LinkedHashMap<String, String> context = new LinkedHashMap<>(dev.nquangit.corestra.flow.FlowStepEffective.withDefaults(
                flow, initialFlowVariables(env, authProfile, dataProfile, scenario, legacy)));
        Map<String, String> inlineOverrides = Map.of();
        if (flowTarget.inlineTemplates()) {
            addInlineProfileVariables(context, authProfile);
            inlineOverrides = inlineOverrideValues(flowTarget, store, mode, warnings);
        }
        LinkedHashMap<String, String> scenarioVariables = new LinkedHashMap<>(Objects.requireNonNullElse(scenario, Map.of()));
        ArrayList<FlowStepEvidence> evidence = new ArrayList<>();
        SentTargetRequest targetSent = null;
        boolean requestSent = false;
        boolean targetRendered = false;
        boolean fullFlowMode = flowTarget.runMode() == FlowTargetRunMode.FULL_FLOW_EVALUATE_STEP;

        for (FlowStep step : steps) {
            boolean isTarget = step.id().equals(flowTarget.targetStepId());
            long capturedAt = System.currentTimeMillis();
            StepPreparation preparation;
            try {
                preparation = prepareFlowStep(flowTarget.inlineTemplates() ? inlineStep(step, context, inlineOverrides) : step,
                        context, authProfile, authProvider, store, mode, warnings);
            } catch (IllegalArgumentException exception) {
                if (!flowTarget.inlineTemplates()) {
                    throw exception;
                }
                return FlowTargetExecution.failed("Flow step '" + step.name() + "': " + exception.getMessage(),
                        warnings, evidence, requestSent, scenarioVariables);
            }
            String redactedRequest = redactionService.redactHttpMessage(preparation.rawRequest());
            if (dryRun) {
                evidence.add(new FlowStepEvidence(
                        step.id(),
                        step.name(),
                        isTarget,
                        redactedRequest,
                        "",
                        0,
                        true,
                        "Dry run rendered flow step; no HTTP request was sent",
                        Math.max(System.currentTimeMillis(), capturedAt),
                        preparation.rawRequest(),
                        ""));
                if (isTarget) {
                    targetRendered = true;
                    if (!fullFlowMode) {
                        return FlowTargetExecution.success(warnings, evidence, Optional.empty(), false,
                                scenarioVariables, "Dry run rendered flow target through selected target step");
                    }
                }
                continue;
            }

            try {
                HttpResponse response = httpClient.send(requestAdapter.toHttpRequest(preparation.request()), step.sendModeOverride());
                requestSent = true;
                String rawResponse = TargetSender.rawResponse(response);
                SentTargetRequest sent = new SentTargetRequest(
                        preparation.request(),
                        preparation.rawRequest(),
                        response,
                        rawResponse);
                extractFlowVariables(step, preparation.request(), response, rawResponse, context, scenarioVariables);
                evidence.add(new FlowStepEvidence(
                        step.id(),
                        step.name(),
                        isTarget,
                        redactedRequest,
                        redactionService.redactHttpMessage(rawResponse),
                        response.statusCode(),
                        true,
                        "Flow step completed",
                        Math.max(System.currentTimeMillis(), capturedAt),
                        preparation.rawRequest(),
                        rawResponse));
                if (isTarget) {
                    targetSent = sent;
                    if (!fullFlowMode) {
                        break;
                    }
                }
            } catch (RuntimeException exception) {
                evidence.add(new FlowStepEvidence(
                        step.id(),
                        step.name(),
                        isTarget,
                        redactedRequest,
                        "",
                        0,
                        false,
                        "Flow step request failed: " + exception.getMessage(),
                        Math.max(System.currentTimeMillis(), capturedAt),
                        preparation.rawRequest(),
                        ""));
                if (fullFlowMode && targetSent != null && !isTarget) {
                    warnings.add("Post-target flow step '" + step.name() + "' failed after selected target: "
                            + exception.getMessage());
                    break;
                }
                return FlowTargetExecution.failed(
                        "Flow target step '" + step.name() + "' failed: " + exception.getMessage(),
                        warnings,
                        evidence,
                        requestSent,
                        scenarioVariables);
            }
        }

        if (dryRun && targetRendered) {
            return FlowTargetExecution.success(
                    warnings,
                    evidence,
                    Optional.empty(),
                    false,
                    scenarioVariables,
                    fullFlowMode
                            ? "Dry run rendered full flow and selected target step"
                            : "Dry run rendered flow target through selected target step");
        }
        if (targetSent == null) {
            return FlowTargetExecution.failed(
                    "Flow target step was not executed: " + flow.stepLabel(flowTarget.targetStepId()),
                    warnings,
                    evidence,
                    requestSent,
                    scenarioVariables);
        }
        return FlowTargetExecution.success(
                warnings,
                evidence,
                Optional.of(targetSent),
                requestSent,
                scenarioVariables,
                "Flow target completed");
    }

    private FlowDefinition applyFlowOverrides(
            AccessFlowTarget flowTarget,
            ScopedVariableStore store,
            RenderMode mode,
            List<String> warnings) {
        // Flow settings are merged first so overrides can also target shared inject rules.
        FlowDefinition snapshot = dev.nquangit.corestra.flow.FlowStepEffective.materialize(flowTarget.flowSnapshot());
        if (flowTarget.injectionOverrides().stream().noneMatch(FlowInjectionOverride::enabled)) {
            return snapshot;
        }
        ArrayList<FlowStep> steps = new ArrayList<>();
        for (FlowStep step : snapshot.steps()) {
            ArrayList<InjectRule> rules = new ArrayList<>();
            for (InjectRule rule : step.injectRules()) {
                InjectRule current = rule;
                for (FlowInjectionOverride override : flowTarget.injectionOverrides()) {
                    if (!override.enabled() || !matchesOverride(override, current)) {
                        continue;
                    }
                    RenderResult rendered = new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider()))
                            .render(override.valueTemplate(), store, mode);
                    warnings.addAll(rendered.warnings());
                    if (rendered.hasUnresolvedVariables()) {
                        warnings.add("Flow override '" + override.name()
                                + "' has unresolved variables; preserved placeholder text in override value");
                    }
                    current = new InjectRule(
                            current.id(),
                            current.name(),
                            current.enabled(),
                            current.target(),
                            current.targetSelector(),
                            InjectRule.ValueSourceType.STATIC,
                            "",
                            rendered.rendered(),
                            current.writeStrategy(),
                            current.transformChain(),
                            current.ruleType());
                }
                rules.add(current);
            }
            steps.add(step.withInjectRules(rules));
        }
        warnUnmatchedOverrides(flowTarget, warnings);
        return new FlowDefinition(snapshot.id(), snapshot.name(), snapshot.description(), snapshot.enabled(),
                steps, snapshot.rules(), snapshot.aggregation(), snapshot.triggerConfig());
    }

    private boolean matchesOverride(FlowInjectionOverride override, InjectRule rule) {
        if (override.targetType() == FlowInjectionOverrideTarget.RULE_ID) {
            return rule.id().equals(override.targetKey());
        }
        return rule.valueSourceType() == InjectRule.ValueSourceType.VARIABLE
                && rule.valueSourceKey().equals(override.targetKey());
    }

    private void warnUnmatchedOverrides(AccessFlowTarget flowTarget, List<String> warnings) {
        for (FlowInjectionOverride override : flowTarget.injectionOverrides()) {
            if (!override.enabled() || flowTarget.inlineTemplates()
                    && override.targetType() == FlowInjectionOverrideTarget.VALUE_SOURCE_KEY) {
                continue; // inline targets apply key overrides as template variables
            }
            boolean matched = dev.nquangit.corestra.flow.FlowStepEffective.materialize(flowTarget.flowSnapshot()).steps().stream()
                    .flatMap(step -> step.injectRules().stream())
                    .anyMatch(rule -> matchesOverride(override, rule));
            if (!matched) {
                warnings.add("Flow override '" + override.name() + "' did not match any inject rule");
            }
        }
    }

    /** Manual-only names the Manual Testing variables table offers but Access scopes do not. */
    private static void addInlineProfileVariables(Map<String, String> context, AuthProfile authProfile) {
        if (authProfile == null) {
            return;
        }
        authProfile.credentials().forEach((key, value) -> context.putIfAbsent("credentials." + key, Objects.requireNonNullElse(value, "")));
        authProfile.state().headers().forEach((key, value) -> context.putIfAbsent("auth.header." + key, Objects.requireNonNullElse(value, "")));
        authProfile.state().cookies().forEach((key, value) -> context.putIfAbsent("auth.cookie." + key, Objects.requireNonNullElse(value, "")));
    }

    /** Key overrides of an inline target become template variables that win over extracted/profile values. */
    private Map<String, String> inlineOverrideValues(
            AccessFlowTarget flowTarget,
            ScopedVariableStore store,
            RenderMode mode,
            List<String> warnings) {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        for (FlowInjectionOverride override : flowTarget.injectionOverrides()) {
            if (!override.enabled() || override.targetType() != FlowInjectionOverrideTarget.VALUE_SOURCE_KEY) {
                continue;
            }
            RenderResult rendered = new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider()))
                    .render(override.valueTemplate(), store, mode);
            warnings.addAll(rendered.warnings());
            values.put(override.targetKey(), rendered.rendered());
        }
        return Map.copyOf(values);
    }

    /** Mirrors Manual Testing: render inline {{var}} templates; inject rules only when the step opted in. */
    private static FlowStep inlineStep(FlowStep step, Map<String, String> context, Map<String, String> overrides) {
        LinkedHashMap<String, String> variables = new LinkedHashMap<>(context);
        variables.putAll(overrides);
        FlowStep rendered = step.withRequestTemplate(
                dev.nquangit.corestra.manual.ManualRequestTemplate.render(step.requestTemplate(), variables));
        return rendered.manualInjectRulesEnabled() ? rendered : rendered.withInjectRules(List.of());
    }

    private List<FlowStep> stepsThroughTarget(FlowDefinition flow, String targetStepId) {
        ArrayList<FlowStep> steps = new ArrayList<>();
        boolean found = false;
        for (FlowStep step : flow.steps()) {
            if (!step.enabled()) {
                if (step.id().equals(targetStepId)) {
                    found = true;
                    break;
                }
                continue;
            }
            steps.add(step);
            if (step.id().equals(targetStepId)) {
                found = true;
                break;
            }
        }
        return found ? List.copyOf(steps) : List.of();
    }

    private List<FlowStep> stepsForFlowTarget(FlowDefinition flow, AccessFlowTarget flowTarget) {
        if (flowTarget.runMode() == FlowTargetRunMode.FULL_FLOW_EVALUATE_STEP) {
            boolean targetExists = flow.steps().stream()
                    .anyMatch(step -> step.id().equals(flowTarget.targetStepId()) && step.enabled());
            if (!targetExists) {
                return List.of();
            }
            return flow.steps().stream()
                    .filter(FlowStep::enabled)
                    .toList();
        }
        return stepsThroughTarget(flow, flowTarget.targetStepId());
    }

    private StepPreparation prepareFlowStep(
            FlowStep step,
            Map<String, String> context,
            AuthProfile authProfile,
            AuthProvider authProvider,
            ScopedVariableStore store,
            RenderMode mode,
            List<String> warnings) {
        // Strip the browsing user's captured identity before inject rules and actor auth run, so the
        // step is sent strictly as the tested actor (explicit inject rules still apply afterwards).
        StoredRequestTemplate template = dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer.identityScrubber(authProfile,
                isManual(authProfile) && !authProfile.anonymous() ? null : authProvider).scrub(step.requestTemplate());
        InjectionService.MutableHttpRequest mutableRequest = new InjectionService.MutableHttpRequest(
                template.method() + " " + template.pathAndQuery() + " HTTP/1.1",
                template.headerLines(),
                template.body(),
                template.authority());
        RequestMutationResult mutation = injectionService.apply(step.injectRules(), context, mutableRequest);
        warnings.addAll(mutation.diagnostics().stream()
                .map(message -> "Flow step '" + step.name() + "': " + message)
                .toList());
        StoredRequestTemplate request = requestFromMutation(template, mutation);
        if (authProvider != null && !isManual(authProfile)) {
            AuthProviderApplicationResult providerResult = providerAuthApplier.apply(request, authProvider, store, mode);
            request = providerResult.request();
            warnings.addAll(providerResult.warnings());
        }
        request = authApplier.apply(request, authProfile.state(), store, mode);
        AuthProviderApplicationResult signed = providerAuthApplier.sign(
                request, isManual(authProfile) ? null : authProvider, authProfile);
        request = signed.request();
        warnings.addAll(signed.warnings());
        return new StepPreparation(request, requestAdapter.rawRequest(request));
    }

    private StoredRequestTemplate requestFromMutation(StoredRequestTemplate original, RequestMutationResult mutation) {
        String[] parts = mutation.requestLine().split(" ", 3);
        String method = parts.length > 0 && !parts[0].isBlank() ? parts[0] : original.method();
        String pathAndQuery = parts.length > 1 && !parts[1].isBlank() ? parts[1] : original.pathAndQuery();
        return new StoredRequestTemplate(
                method,
                original.scheme(),
                original.host(),
                original.port(),
                pathAndQuery,
                mutation.headers(),
                mutation.body());
    }

    private void extractFlowVariables(
            FlowStep step,
            StoredRequestTemplate request,
            HttpResponse response,
            String rawResponse,
            Map<String, String> context,
            Map<String, String> scenarioVariables) {
        HttpMessageSnapshot requestSnapshot = new HttpMessageSnapshot(
                request.method() + " " + request.pathAndQuery() + " HTTP/1.1",
                request.headerLines(),
                request.body());
        HttpMessageSnapshot responseSnapshot = dev.nquangit.corestra.integration.HttpMessageSnapshots.response(response, step.extractRules());
        for (ExtractRule rule : step.extractRules()) {
            if (!rule.enabled()) {
                continue;
            }
            ExtractionResult result = extractionService.extract(rule, requestSnapshot, responseSnapshot);
            if (result.isSuccess()) {
                addFlowVariable(context, result.targetVariable(), result.value());
                if (result.targetVariable().startsWith("scenario.")) {
                    scenarioVariables.put(result.targetVariable().substring("scenario.".length()), result.value());
                }
            }
        }
    }

    private LinkedHashMap<String, String> initialFlowVariables(
            Map<String, String> env,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> scenario,
            Map<String, String> legacy) {
        LinkedHashMap<String, String> variables = new LinkedHashMap<>();
        addScopedVariables(variables, "env", env);
        if (authProfile != null) {
            addScopedVariables(variables, "auth", authProfile.state().variables());
        }
        if (dataProfile != null) {
            addScopedVariables(variables, "data", dataProfile.values());
        }
        addScopedVariables(variables, "scenario", scenario);
        addScopedVariables(variables, "legacy", legacy);
        return variables;
    }

    private void addScopedVariables(Map<String, String> target, String scope, Map<String, String> values) {
        Objects.requireNonNullElse(values, Map.<String, String>of()).forEach((key, value) -> {
            String normalizedKey = key == null ? "" : key.strip();
            if (normalizedKey.isBlank()) {
                return;
            }
            String normalizedValue = value == null ? "" : value;
            target.put(scope + "." + normalizedKey, normalizedValue);
            target.putIfAbsent(normalizedKey, normalizedValue);
        });
    }

    private void addFlowVariable(Map<String, String> target, String key, String value) {
        String normalizedKey = key == null ? "" : key.strip();
        if (normalizedKey.isBlank()) {
            return;
        }
        String normalizedValue = value == null ? "" : value;
        target.put(normalizedKey, normalizedValue);
        int dot = normalizedKey.indexOf('.');
        if (dot > 0 && dot + 1 < normalizedKey.length()) {
            target.putIfAbsent(normalizedKey.substring(dot + 1), normalizedValue);
        }
    }

    private AccessRunResult flowTargetCompleted(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            long startedAt,
            FlowTargetExecution execution,
            List<String> runWarnings,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            TeardownSteps.Once teardownOnce) {
        SentTargetRequest sent = execution.targetSent().orElseThrow();
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        EvaluationProfile profile = evaluationProfile(testCase, workspace).orElse(null);
        EvaluationResult evaluation = RunnerSupport.sessionChecked(PostCheckAssertions.rowChecked(evaluator.evaluate(
                testCase.expected(),
                sent.response().statusCode(),
                sent.rawResponse(),
                profile), testCase, sent.response().statusCode(), sent.rawResponse()),
                targetSender.deadSession(authProfile, providerFor(authProfile, workspace),
                testCase.expected(), sent));
        PostCheckRunSummary postChecks = postCheckRunner.run(
                testCase,
                workspace,
                authProfile,
                dataProfile,
                env,
                scenario,
                legacy,
                mode);
        Verdict finalVerdict = finalVerdict(evaluation.verdict(), testCase.expected(), postChecks);
        String reason = postChecks.reason().isBlank()
                ? evaluation.reason()
                : evaluation.reason() + " " + postChecks.reason();
        TeardownRunResult teardown = teardownOnce.run(authProfile, scenario, RunStatus.COMPLETED, finalVerdict);
        String resultId = idGenerator.newId("result");
        String redactedRequest = redactionService.redactHttpMessage(sent.rawRequest());
        String redactedResponse = redactionService.redactHttpMessage(sent.rawResponse());
        long finishedAtAfterTeardown = Math.max(System.currentTimeMillis(), finishedAt);
        AccessTestResult result = new AccessTestResult(
                resultId,
                testCase.id(),
                RunStatus.COMPLETED,
                finalVerdict,
                "Flow target completed. " + reason,
                startedAt,
                finishedAtAfterTeardown,
                redactedRequest,
                redactedResponse,
                warnings(runWarnings, evaluation.warnings(), postChecks.warnings(), teardown.warnings()));
        AccessEvidence evidence = new AccessEvidence(
                testCase.id(),
                resultId,
                sent.rawRequest(),
                redactedRequest,
                sent.rawResponse(),
                redactedResponse,
                execution.evidence(),
                postChecks.evidence(),
                TeardownSteps.evidence(teardown),
                finishedAtAfterTeardown);
        return new AccessRunResult(result, Optional.of(evidence), true);
    }

    private AccessRunResult flowTargetFailed(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            long startedAt,
            FlowTargetExecution execution,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            boolean setupRan,
            TeardownSteps.Once teardownOnce) {
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        TeardownRunResult teardown = execution.requestSent() || setupRan
                ? teardownOnce.run(authProfile, scenario, RunStatus.FAILED, Verdict.ERROR)
                : TeardownRunResult.notConfigured();
        long finishedAtAfterTeardown = Math.max(System.currentTimeMillis(), finishedAt);
        AccessTestResult result = new AccessTestResult(
                idGenerator.newId("result"),
                testCase.id(),
                execution.requestSent() ? RunStatus.FAILED : RunStatus.INVALID,
                Verdict.ERROR,
                execution.reason(),
                startedAt,
                finishedAtAfterTeardown,
                targetStepEvidenceSummary(execution.evidence(), true),
                targetStepEvidenceSummary(execution.evidence(), false),
                warnings(execution.warnings(), teardown.warnings()));
        if (!execution.requestSent() && execution.evidence().isEmpty() && teardown.evidence().isEmpty()) {
            return new AccessRunResult(result, Optional.empty(), false);
        }
        AccessEvidence evidence = new AccessEvidence(
                testCase.id(),
                result.id(),
                "",
                targetStepEvidenceSummary(execution.evidence(), true),
                "",
                targetStepEvidenceSummary(execution.evidence(), false),
                execution.evidence(),
                List.of(),
                TeardownSteps.evidence(teardown),
                finishedAtAfterTeardown);
        return new AccessRunResult(result, Optional.of(evidence), execution.requestSent());
    }

    private AccessRunResult flowTargetDryRunResult(
            AccessTestCase testCase,
            long startedAt,
            FlowTargetExecution execution,
            boolean failed) {
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        AccessTestResult result = new AccessTestResult(
                idGenerator.newId("result"),
                testCase.id(),
                failed ? RunStatus.INVALID : RunStatus.COMPLETED,
                failed ? Verdict.ERROR : Verdict.REVIEW,
                failed ? "Dry run flow target failed: " + execution.reason()
                        : "Dry run completed: rendered flow target through selected target step without sending HTTP",
                startedAt,
                finishedAt,
                targetStepEvidenceSummary(execution.evidence(), true),
                "",
                execution.warnings());
        AccessEvidence evidence = new AccessEvidence(
                testCase.id(),
                result.id(),
                "",
                targetStepEvidenceSummary(execution.evidence(), true),
                "",
                "",
                execution.evidence(),
                List.of(),
                List.of(),
                finishedAt);
        return new AccessRunResult(result, Optional.of(evidence), false);
    }

    private String targetStepEvidenceSummary(List<FlowStepEvidence> evidence, boolean request) {
        return evidence.stream()
                .filter(FlowStepEvidence::targetStep)
                .findFirst()
                .map(entry -> request ? entry.redactedRequestRaw() : entry.redactedResponseRaw())
                .orElse("");
    }
    private record StepPreparation(
            StoredRequestTemplate request,
            String rawRequest) {
        private StepPreparation {
            request = Objects.requireNonNull(request, "request");
            rawRequest = Objects.requireNonNull(rawRequest, "rawRequest");
        }
    }

    private record FlowTargetExecution(
            boolean success,
            String reason,
            List<String> warnings,
            List<FlowStepEvidence> evidence,
            Optional<SentTargetRequest> targetSent,
            boolean requestSent,
            Map<String, String> scenario) {
        private FlowTargetExecution {
            reason = Objects.requireNonNullElse(reason, "");
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
            evidence = List.copyOf(Objects.requireNonNullElse(evidence, List.of()));
            targetSent = Objects.requireNonNullElse(targetSent, Optional.empty());
            scenario = Map.copyOf(Objects.requireNonNullElse(scenario, Map.of()));
        }

        private static FlowTargetExecution success(
                List<String> warnings,
                List<FlowStepEvidence> evidence,
                Optional<SentTargetRequest> targetSent,
                boolean requestSent,
                Map<String, String> scenario,
                String reason) {
            return new FlowTargetExecution(true, reason, warnings, evidence, targetSent, requestSent, scenario);
        }

        private static FlowTargetExecution failed(
                String reason,
                List<String> warnings,
                List<FlowStepEvidence> evidence,
                boolean requestSent,
                Map<String, String> scenario) {
            return new FlowTargetExecution(false, reason, warnings, evidence, Optional.empty(), requestSent, scenario);
        }
    }

    private AccessRunResult notSent(AccessTestCase testCase, RunStatus runStatus, Verdict verdict, String reason,
                                    long startedAt, List<String> warnings) {
        return RunnerSupport.notSent(idGenerator, testCase, runStatus, verdict, reason, startedAt, warnings);
    }
}
