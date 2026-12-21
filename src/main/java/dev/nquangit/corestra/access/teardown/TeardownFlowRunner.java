package dev.nquangit.corestra.access.teardown;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.runner.ManualAuthApplier;
import dev.nquangit.corestra.access.runner.StoredRequestHttpRequestAdapter;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.ScopedVariableStore;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.integration.HttpBodyBytes;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;
import dev.nquangit.corestra.integration.HttpClient;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Runs or render-validates configured teardown flows after access test execution.
 */
public final class TeardownFlowRunner {
    private final Supplier<List<FlowDefinition>> flowSupplier;
    private final FlowEngine flowEngine;
    private final ExtractionService extractionService;
    private final InjectionService injectionService;
    private final HttpClient httpClient;
    private final StoredRequestHttpRequestAdapter requestAdapter;
    private final RedactionService redactionService;
    private final Clock clock;
    private final AccessScopedVariableStoreFactory storeFactory = new AccessScopedVariableStoreFactory();
    private final ManualAuthApplier manualAuthApplier = new ManualAuthApplier(
            new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider())));
    private final dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer authorizer =
            new dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer(
                    new dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer(
                            new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider()))),
                    storeFactory, manualAuthApplier, new StoredRequestHttpRequestAdapter());
    private final dev.nquangit.corestra.auth.runtime.AuthManager authManager;

    /**
     * Creates a teardown flow runner.
     *
     * @param flowSupplier supplier for available flows
     * @param flowEngine flow engine used for live teardown execution
     * @param injectionService injection service used for dry-run rendering
     * @param redactionService redaction service for evidence
     * @param clock clock used for timestamps
     */
    public TeardownFlowRunner(
            Supplier<List<FlowDefinition>> flowSupplier,
            FlowEngine flowEngine,
            InjectionService injectionService,
            RedactionService redactionService,
            Clock clock) {
        this(
                flowSupplier,
                Objects.requireNonNull(flowEngine, "flowEngine"),
                null,
                injectionService,
                null,
                null,
                redactionService,
                clock,
                null);
    }

    /**
     * Creates a teardown flow runner with an explicit request adapter.
     *
     * <p>This path keeps teardown execution in the access layer's stored-request transport
     * model, which makes teardown evidence and test fakes behave like target request execution
     * without changing the shared flow engine.
     *
     * @param flowSupplier supplier for available flows
     * @param extractionService extraction service used to derive teardown variables
     * @param injectionService injection service used to render teardown requests
     * @param httpClient HTTP client used to send teardown requests
     * @param requestAdapter stored-request to Montoya request adapter
     * @param redactionService redaction service for evidence
     * @param clock clock used for timestamps
     */
    public TeardownFlowRunner(
            Supplier<List<FlowDefinition>> flowSupplier,
            ExtractionService extractionService,
            InjectionService injectionService,
            HttpClient httpClient,
            StoredRequestHttpRequestAdapter requestAdapter,
            RedactionService redactionService,
            Clock clock) {
        this(flowSupplier, extractionService, injectionService, httpClient, requestAdapter, redactionService, clock, null);
    }

    /**
     * Creates a teardown flow runner that re-authenticates its actor before sending.
     *
     * @param flowSupplier supplier for available flows
     * @param extractionService extraction service used to derive teardown variables
     * @param injectionService injection service used to render teardown requests
     * @param httpClient HTTP client used to send teardown requests
     * @param requestAdapter stored-request to Montoya request adapter
     * @param redactionService redaction service for evidence
     * @param clock clock used for timestamps
     * @param authManager ensures a data-owner or fixed teardown actor is logged in, or null
     */
    public TeardownFlowRunner(
            Supplier<List<FlowDefinition>> flowSupplier,
            ExtractionService extractionService,
            InjectionService injectionService,
            HttpClient httpClient,
            StoredRequestHttpRequestAdapter requestAdapter,
            RedactionService redactionService,
            Clock clock,
            dev.nquangit.corestra.auth.runtime.AuthManager authManager) {
        this(
                flowSupplier,
                null,
                Objects.requireNonNull(extractionService, "extractionService"),
                injectionService,
                Objects.requireNonNull(httpClient, "httpClient"),
                Objects.requireNonNull(requestAdapter, "requestAdapter"),
                redactionService,
                clock,
                authManager);
    }

    private TeardownFlowRunner(
            Supplier<List<FlowDefinition>> flowSupplier,
            FlowEngine flowEngine,
            ExtractionService extractionService,
            InjectionService injectionService,
            HttpClient httpClient,
            StoredRequestHttpRequestAdapter requestAdapter,
            RedactionService redactionService,
            Clock clock,
            dev.nquangit.corestra.auth.runtime.AuthManager authManager) {
        this.authManager = authManager;
        this.flowSupplier = Objects.requireNonNull(flowSupplier, "flowSupplier");
        this.flowEngine = flowEngine;
        this.extractionService = extractionService;
        this.injectionService = Objects.requireNonNull(injectionService, "injectionService");
        this.httpClient = httpClient;
        this.requestAdapter = requestAdapter;
        this.redactionService = Objects.requireNonNull(redactionService, "redactionService");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (this.flowEngine == null
                && (this.extractionService == null || this.httpClient == null || this.requestAdapter == null)) {
            throw new IllegalArgumentException("Either flowEngine or direct teardown transport dependencies are required");
        }
    }

    /**
     * Runs a configured teardown flow.
     *
     * @param testCase source test case
     * @param workspace access workspace snapshot
     * @param targetAuthProfile target auth profile
     * @param targetDataProfile target data profile, if any
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param renderMode render mode requested by the access runner
     * @return teardown run result
     */
    public TeardownRunResult run(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode) {
        TeardownPlan plan = plan(testCase, workspace, targetAuthProfile, targetDataProfile);
        if (!plan.success()) {
            return plan.toResult();
        }
        FlowDefinition flow = plan.flow().orElseThrow();
        AuthProfile teardownAuth = plan.authProfile().orElseThrow();
        if (authManager != null && testCase.teardown().authBinding() != TeardownAuthBinding.TARGET_ACTOR) {
            // The workspace snapshot is from plan start; this actor may have logged in or expired since.
            dev.nquangit.corestra.auth.runtime.AuthEnsureResult ensured = authManager.ensureAuth(
                    teardownAuth.id(), testCase.target().environmentId(), env, renderMode);
            if (ensured.failed()) {
                String reason = "Teardown actor auth failed: " + ensured.reason();
                return new TeardownRunResult(true, false, reason, List.of(reason), Optional.empty());
            }
            teardownAuth = ensured.updatedProfile().orElse(teardownAuth);
        }
        AuthProvider provider = providerOf(teardownAuth, workspace);
        Map<String, String> variables = dev.nquangit.corestra.flow.FlowStepEffective.withDefaults(flow,
                initialVariables(teardownAuth, targetDataProfile, env, scenario, legacy));
        if (canRunDirectly()) {
            return runDirect(
                    flow,
                    teardownAuth,
                    provider,
                    targetDataProfile,
                    env,
                    scenario,
                    legacy,
                    renderMode,
                    variables,
                    plan.warnings());
        }
        ExecutionContext context = new ExecutionContext(
                "teardown-" + UUID.randomUUID(),
                flow.id(),
                metadata(testCase, teardownAuth, renderMode),
                variables,
                "",
                Map.of(),
                clock.millis(),
                0L);

        try {
            ExecutionResult execution = flowEngine.execute(flow, context);
            TeardownEvidence evidence = evidence(flow, execution);
            ArrayList<String> warnings = new ArrayList<>(plan.warnings());
            if (!execution.success()) {
                warnings.add("Teardown flow failed: "
                        + Objects.requireNonNullElse(execution.failureMessage(), "unknown failure"));
            }
            return new TeardownRunResult(
                    true,
                    execution.success(),
                    execution.success() ? "Teardown flow executed" : "Teardown flow failed",
                    warnings,
                    Optional.of(evidence));
        } catch (RuntimeException exception) {
            return new TeardownRunResult(
                    true,
                    false,
                    "Teardown flow failed: " + exception.getMessage(),
                    List.of("Teardown flow failed: " + exception.getMessage()),
                    Optional.empty());
        }
    }

    /**
     * Renders a configured teardown flow without sending HTTP traffic.
     *
     * @param testCase source test case
     * @param workspace access workspace snapshot
     * @param targetAuthProfile target auth profile
     * @param targetDataProfile target data profile, if any
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param renderMode render mode requested by the access runner
     * @return dry-run teardown result
     */
    public TeardownRunResult dryRun(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode) {
        TeardownPlan plan = plan(testCase, workspace, targetAuthProfile, targetDataProfile);
        if (!plan.success()) {
            return plan.toResult();
        }
        FlowDefinition flow = plan.flow().orElseThrow();
        AuthProfile teardownAuth = plan.authProfile().orElseThrow();
        AuthProvider provider = providerOf(teardownAuth, workspace);
        Map<String, String> variables = dev.nquangit.corestra.flow.FlowStepEffective.withDefaults(flow,
                initialVariables(teardownAuth, targetDataProfile, env, scenario, legacy));
        ArrayList<TeardownStepEvidence> steps = new ArrayList<>();
        ArrayList<String> warnings = new ArrayList<>(plan.warnings());
        for (FlowStep step : flow.steps()) {
            if (!step.enabled()) {
                continue;
            }
            DryRenderedStep rendered = renderStep(
                    step,
                    teardownAuth,
                    provider,
                    targetDataProfile,
                    env,
                    scenario,
                    legacy,
                    renderMode,
                    variables);
            warnings.addAll(rendered.warnings().stream()
                    .map(warning -> "Teardown dry run step '" + flow.stepLabel(step) + "': " + warning)
                    .toList());
            steps.add(new TeardownStepEvidence(
                    step.id(),
                    redactionService.redactHttpMessage(rendered.rawRequest()),
                    "",
                    0,
                    true,
                    "Dry run rendered teardown step; no HTTP request was sent",
                    clock.millis(),
                    rendered.rawRequest(),
                    ""));
        }
        TeardownEvidence evidence = new TeardownEvidence(
                flow.id(),
                flow.name(),
                true,
                "Dry run rendered teardown flow; no HTTP requests were sent",
                steps,
                clock.millis());
        return new TeardownRunResult(
                true,
                true,
                "Dry run rendered teardown flow",
                warnings,
                Optional.of(evidence));
    }

    private TeardownPlan plan(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile) {
        Objects.requireNonNull(testCase, "testCase");
        Objects.requireNonNull(workspace, "workspace");
        if (testCase.teardown().mode() == TeardownMode.NONE) {
            return TeardownPlan.notConfigured();
        }
        if (testCase.teardown().teardownFlowId().isBlank()) {
            return TeardownPlan.failed("Teardown flow id is required", List.of("Teardown flow id is required"));
        }
        FlowDefinition flow = flow(testCase.teardown().teardownFlowId()).orElse(null);
        if (flow == null) {
            return TeardownPlan.failed(
                    "Teardown flow not found (deleted)",
                    List.of("Teardown flow not found (deleted)"));
        }
        if (!flow.enabled()) {
            return TeardownPlan.failed(
                    "Teardown flow is disabled: " + flow.name(),
                    List.of("Teardown flow is disabled: " + flow.name()));
        }
        AuthProfile authProfile = resolveAuthProfile(testCase, workspace, targetAuthProfile, targetDataProfile)
                .orElse(null);
        if (authProfile == null) {
            return TeardownPlan.failed(
                    "Teardown auth profile could not be resolved",
                    List.of("Teardown auth profile could not be resolved"));
        }
        if (flow.steps().stream().noneMatch(FlowStep::enabled)) {
            return TeardownPlan.failed(
                    "Teardown flow has no enabled steps: " + flow.name(),
                    List.of("Teardown flow has no enabled steps: " + flow.name()));
        }
        return TeardownPlan.ready(flow, authProfile, List.of());
    }

    private Optional<FlowDefinition> flow(String flowId) {
        String normalized = flowId == null ? "" : flowId.strip();
        if (normalized.isBlank()) {
            return Optional.empty();
        }
        return flowSupplier.get().stream()
                .filter(candidate -> candidate.id().equals(normalized))
                .findFirst()
                .map(dev.nquangit.corestra.flow.FlowStepEffective::materialize);
    }

    private Optional<AuthProfile> resolveAuthProfile(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile) {
        return switch (testCase.teardown().authBinding()) {
            case TARGET_ACTOR -> Optional.ofNullable(targetAuthProfile);
            case DATA_OWNER -> targetDataProfile == null || targetDataProfile.ownerAuthProfileId().isBlank()
                    ? Optional.empty()
                    : Optional.ofNullable(workspace.authProfiles().get(targetDataProfile.ownerAuthProfileId()));
            case FIXED_PROFILE -> testCase.teardown().teardownAuthProfileId().isBlank()
                    ? Optional.empty()
                    : Optional.ofNullable(workspace.authProfiles().get(testCase.teardown().teardownAuthProfileId()));
        };
    }

    private Map<String, String> metadata(
            AccessTestCase testCase,
            AuthProfile teardownAuth,
            RenderMode renderMode) {
        LinkedHashMap<String, String> metadata = new LinkedHashMap<>();
        metadata.put("testCaseId", testCase.id());
        metadata.put("teardownAuthProfileId", teardownAuth.id());
        metadata.put("renderMode", Objects.requireNonNullElse(renderMode, RenderMode.STRICT).name());
        return Map.copyOf(metadata);
    }

    private Map<String, String> initialVariables(
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy) {
        LinkedHashMap<String, String> variables = new LinkedHashMap<>();
        addFlatAndPrefixed(variables, "", env);
        addFlatAndPrefixed(variables, "env.", env);
        if (dataProfile != null) {
            addFlatAndPrefixed(variables, "", dataProfile.values());
            addFlatAndPrefixed(variables, "data.", dataProfile.values());
            variables.put("dataProfileId", dataProfile.id());
            variables.put("data.ownerAuthProfileId", dataProfile.ownerAuthProfileId());
        }
        addFlatAndPrefixed(variables, "", scenario);
        addFlatAndPrefixed(variables, "scenario.", scenario);
        addFlatAndPrefixed(variables, "", authProfile.credentials());
        addFlatAndPrefixed(variables, "credentials.", authProfile.credentials());
        addFlatAndPrefixed(variables, "", authProfile.state().variables());
        addFlatAndPrefixed(variables, "auth.", authProfile.state().variables());
        addFlatAndPrefixed(variables, "auth.header.", authProfile.state().headers());
        addFlatAndPrefixed(variables, "auth.cookie.", authProfile.state().cookies());
        addFlatAndPrefixed(variables, "", legacy);
        addFlatAndPrefixed(variables, "legacy.", legacy);
        variables.put("authProfileId", authProfile.id());
        variables.put("authProviderId", authProfile.providerId());
        return Map.copyOf(variables);
    }

    private boolean canRunDirectly() {
        return extractionService != null && httpClient != null && requestAdapter != null;
    }

    private TeardownRunResult runDirect(
            FlowDefinition flow,
            AuthProfile teardownAuth,
            AuthProvider provider,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode,
            Map<String, String> initialVariables,
            List<String> planWarnings) {
        DirectExecution execution = executeDirect(
                flow,
                teardownAuth,
                provider,
                targetDataProfile,
                env,
                scenario,
                legacy,
                renderMode,
                initialVariables);
        ArrayList<String> warnings = new ArrayList<>(planWarnings);
        warnings.addAll(execution.warnings());
        if (!execution.success()) {
            warnings.add("Teardown flow failed: " + execution.reason());
        }
        TeardownEvidence evidence = new TeardownEvidence(
                flow.id(),
                flow.name(),
                execution.success(),
                execution.success() ? "Teardown flow executed" : execution.reason(),
                execution.steps(),
                clock.millis());
        return new TeardownRunResult(
                true,
                execution.success(),
                execution.success() ? "Teardown flow executed" : "Teardown flow failed",
                warnings,
                Optional.of(evidence));
    }

    private DirectExecution executeDirect(
            FlowDefinition flow,
            AuthProfile teardownAuth,
            AuthProvider provider,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode,
            Map<String, String> initialVariables) {
        LinkedHashMap<String, String> variables = new LinkedHashMap<>(initialVariables);
        ArrayList<TeardownStepEvidence> steps = new ArrayList<>();
        ArrayList<String> warnings = new ArrayList<>();
        for (FlowStep step : flow.steps()) {
            if (!step.enabled()) {
                continue;
            }
            DirectStepExecution stepExecution = executeDirectStep(
                    step,
                    teardownAuth,
                    provider,
                    targetDataProfile,
                    env,
                    scenario,
                    legacy,
                    renderMode,
                    variables);
            steps.add(stepExecution.evidence());
            warnings.addAll(stepExecution.warnings());
            variables.putAll(stepExecution.extractedVariables());
            if (!stepExecution.success() && step.errorStrategy() == FlowStep.StepErrorStrategy.FAIL_FLOW) {
                return new DirectExecution(false, stepExecution.reason(), steps, warnings);
            }
        }
        return new DirectExecution(true, "Teardown flow executed", steps, warnings);
    }

    private DirectStepExecution executeDirectStep(
            FlowStep step,
            AuthProfile teardownAuth,
            AuthProvider provider,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode,
            Map<String, String> variables) {
        long startedAt = clock.millis();
        // Cleanup requests are often destructive (DELETE …). Never send one whose inject rules
        // could not resolve their variables: the stale captured value could target another record.
        List<String> missing = dev.nquangit.corestra.flow.execution.FlowInputValidator
                .missingStepVariables(step, variables);
        if (!missing.isEmpty()) {
            String reason = "Not sent: missing variables: " + String.join(", ", missing);
            TeardownStepEvidence evidence = new TeardownStepEvidence(
                    step.id(), "", "", 0, false, reason, Math.max(clock.millis(), startedAt));
            return new DirectStepExecution(false, reason, evidence, Map.of(), List.of());
        }
        StoredRequestTemplate template = teardownAuth == null
                ? step.requestTemplate()
                : dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer.identityScrubber(teardownAuth, provider)
                        .scrub(step.requestTemplate());
        MutableHttpRequest mutableRequest = new MutableHttpRequest(
                template.method() + " " + template.pathAndQuery() + " HTTP/1.1",
                template.headerLines(),
                template.body(),
                template.authority());
        RequestMutationResult mutation;
        try {
            mutation = injectionService.applyRequired(step.injectRules(), variables, mutableRequest);
        } catch (IllegalArgumentException | dev.nquangit.corestra.interaction.InteractionAbortedException failure) {
            String reason = "Not sent: injection failed: " + failure.getMessage();
            TeardownStepEvidence evidence = new TeardownStepEvidence(
                    step.id(), "", "", 0, false, reason, Math.max(clock.millis(), startedAt));
            return new DirectStepExecution(false, reason, evidence, Map.of(), List.of());
        }
        StoredRequestTemplate renderedTemplate = applyManualAuth(
                renderedTemplate(template, mutation),
                teardownAuth,
                provider,
                targetDataProfile,
                env,
                scenario,
                legacy,
                renderMode);
        String rawRequest = requestAdapter.rawRequest(renderedTemplate);

        try {
            HttpResponse response = httpClient.send(requestAdapter.toHttpRequest(renderedTemplate), step.sendModeOverride());
            String rawResponse = rawResponse(response);
            Map<String, String> extractedVariables = extractedVariables(step, renderedTemplate, response);
            TeardownStepEvidence evidence = new TeardownStepEvidence(
                    step.id(),
                    redactionService.redactHttpMessage(rawRequest),
                    redactionService.redactHttpMessage(rawResponse),
                    response.statusCode(),
                    true,
                    "Step executed",
                    Math.max(clock.millis(), startedAt),
                    rawRequest,
                    rawResponse);
            return new DirectStepExecution(
                    true,
                    "Step executed",
                    evidence,
                    extractedVariables,
                    mutation.diagnostics());
        } catch (RuntimeException exception) {
            String reason = "Request failed: " + exception.getMessage();
            TeardownStepEvidence evidence = new TeardownStepEvidence(
                    step.id(),
                    redactionService.redactHttpMessage(rawRequest),
                    "",
                    0,
                    false,
                    reason,
                    Math.max(clock.millis(), startedAt),
                    rawRequest,
                    "");
            return new DirectStepExecution(
                    false,
                    reason,
                    evidence,
                    Map.of(),
                    mutation.diagnostics());
        }
    }

    private Map<String, String> extractedVariables(
            FlowStep step,
            StoredRequestTemplate renderedTemplate,
            HttpResponse response) {
        HttpMessageSnapshot requestSnapshot = new HttpMessageSnapshot(
                renderedTemplate.method() + " " + renderedTemplate.pathAndQuery() + " HTTP/1.1",
                renderedTemplate.headerLines(),
                renderedTemplate.body());
        HttpMessageSnapshot responseSnapshot = dev.nquangit.corestra.integration.HttpMessageSnapshots.response(response, step.extractRules());
        LinkedHashMap<String, String> extracted = new LinkedHashMap<>();
        for (ExtractRule rule : step.extractRules()) {
            if (!rule.enabled()) continue;
            ExtractionResult result = extractionService.extract(rule, requestSnapshot, responseSnapshot);
            if (result.isSuccess()) {
                extracted.put(result.targetVariable(), result.value());
            }
        }
        return Map.copyOf(extracted);
    }

    /** The actor's provider; for Anonymous the provider whose identity it strips; none for manual actors. */
    private static AuthProvider providerOf(AuthProfile actor, AccessWorkspace workspace) {
        if (actor.anonymous()) {
            return workspace.authProviders().get(actor.anonymousOf());
        }
        return actor.manualAuth() ? null : workspace.authProviders().get(actor.providerId());
    }

    private StoredRequestTemplate applyManualAuth(
            StoredRequestTemplate request,
            AuthProfile authProfile,
            AuthProvider provider,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode) {
        if (authProfile == null) {
            return request;
        }
        ScopedVariableStore store = storeFactory.from(env, authProfile.state(), dataProfile, scenario, legacy);
        // Same identity as the row's own requests: provider injection, the actor's state, then SigV4 signing.
        return authorizer.authorize(request, authProfile, provider, store,
                Objects.requireNonNullElse(renderMode, RenderMode.STRICT), new ArrayList<>());
    }

    private StoredRequestTemplate renderedTemplate(
            StoredRequestTemplate source,
            RequestMutationResult mutation) {
        String[] line = mutation.requestLine().split(" ", 3);
        String method = line.length > 0 && !line[0].isBlank() ? line[0] : source.method();
        return new StoredRequestTemplate(
                method,
                source.scheme(),
                source.host(),
                source.port(),
                requestTarget(mutation.requestLine(), source.pathAndQuery()),
                mutation.headers(),
                mutation.body());
    }

    private String requestTarget(String requestLine, String fallback) {
        String[] parts = Objects.requireNonNullElse(requestLine, "").split(" ", 3);
        if (parts.length >= 2 && !parts[1].isBlank()) {
            return parts[1];
        }
        return fallback;
    }

    private String rawResponse(HttpResponse response) {
        StringBuilder raw = new StringBuilder();
        raw.append(statusLine(response)).append('\n');
        for (String header : responseHeaders(response)) {
            raw.append(header).append('\n');
        }
        raw.append('\n');
        raw.append(response.bodyToString());
        return raw.toString();
    }

    private String statusLine(HttpResponse response) {
        return response.httpVersion() + " " + response.statusCode() + " " + response.reasonPhrase();
    }

    private List<String> responseHeaders(HttpResponse response) {
        return response.headers().stream()
                .map(HttpHeader::toString)
                .toList();
    }

    private void addFlatAndPrefixed(Map<String, String> target, String prefix, Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        values.forEach((key, value) -> {
            if (key != null && !key.isBlank()) {
                target.put(prefix + key.strip(), Objects.requireNonNullElse(value, ""));
            }
        });
    }

    private TeardownEvidence evidence(FlowDefinition flow, ExecutionResult execution) {
        List<TeardownStepEvidence> steps = execution.stepRecords().stream()
                .map(this::stepEvidence)
                .toList();
        return new TeardownEvidence(
                flow.id(),
                flow.name(),
                execution.success(),
                execution.success()
                        ? "Teardown flow executed"
                        : Objects.requireNonNullElse(execution.failureMessage(), "Teardown flow failed"),
                steps,
                clock.millis());
    }

    private TeardownStepEvidence stepEvidence(StepExecutionRecord record) {
        return new TeardownStepEvidence(
                record.stepId(),
                redactionService.redactHttpMessage(record.renderedRequest()),
                redactionService.redactHttpMessage(record.receivedResponse()),
                record.responseStatusCode(),
                record.success(),
                record.success() ? "Step executed" : record.errorMessage(),
                record.completedAtEpochMillis(),
                record.renderedRequest(),
                record.receivedResponse());
    }

    private DryRenderedStep renderStep(
            FlowStep step,
            AuthProfile teardownAuth,
            AuthProvider provider,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode,
            Map<String, String> variables) {
        StoredRequestTemplate template = teardownAuth == null
                ? step.requestTemplate()
                : dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer.identityScrubber(teardownAuth, provider)
                        .scrub(step.requestTemplate());
        String requestLine =template.method() + " " + template.pathAndQuery() + " HTTP/1.1";
        RequestMutationResult mutation = injectionService.apply(
                step.injectRules(),
                variables,
                new MutableHttpRequest(requestLine, template.headerLines(), template.body(), template.authority()));
        StoredRequestTemplate renderedTemplate = applyManualAuth(
                renderedTemplate(template, mutation),
                teardownAuth,
                provider,
                targetDataProfile,
                env,
                scenario,
                legacy,
                renderMode);
        return new DryRenderedStep(
                requestAdapter == null
                        ? buildRenderedRequest(
                                renderedTemplate.method() + " " + renderedTemplate.pathAndQuery() + " HTTP/1.1",
                                renderedTemplate.headerLines(),
                                renderedTemplate.body())
                        : requestAdapter.rawRequest(renderedTemplate),
                mutation.diagnostics());
    }

    private String buildRenderedRequest(String requestLine, List<String> headers, String body) {
        StringBuilder raw = new StringBuilder();
        raw.append(requestLine).append("\r\n");
        for (String header : headers) {
            raw.append(header).append("\r\n");
        }
        raw.append("\r\n");
        if (body != null && !body.isEmpty()) {
            raw.append(body);
        }
        return raw.toString();
    }

    private record DryRenderedStep(String rawRequest, List<String> warnings) {
        private DryRenderedStep {
            rawRequest = Objects.requireNonNullElse(rawRequest, "");
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
        }
    }

    private record DirectExecution(
            boolean success,
            String reason,
            List<TeardownStepEvidence> steps,
            List<String> warnings) {
        private DirectExecution {
            reason = Objects.requireNonNullElse(reason, "");
            steps = List.copyOf(Objects.requireNonNullElse(steps, List.of()));
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
        }
    }

    private record DirectStepExecution(
            boolean success,
            String reason,
            TeardownStepEvidence evidence,
            Map<String, String> extractedVariables,
            List<String> warnings) {
        private DirectStepExecution {
            reason = Objects.requireNonNullElse(reason, "");
            evidence = Objects.requireNonNull(evidence, "evidence");
            extractedVariables = Map.copyOf(Objects.requireNonNullElse(extractedVariables, Map.of()));
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
        }
    }

    private record TeardownPlan(
            boolean configured,
            boolean success,
            String reason,
            Optional<FlowDefinition> flow,
            Optional<AuthProfile> authProfile,
            List<String> warnings) {
        private TeardownPlan {
            reason = Objects.requireNonNullElse(reason, "");
            flow = Objects.requireNonNull(flow, "flow");
            authProfile = Objects.requireNonNull(authProfile, "authProfile");
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
        }

        private static TeardownPlan notConfigured() {
            return new TeardownPlan(false, true, "", Optional.empty(), Optional.empty(), List.of());
        }

        private static TeardownPlan ready(FlowDefinition flow, AuthProfile authProfile, List<String> warnings) {
            return new TeardownPlan(true, true, "", Optional.of(flow), Optional.of(authProfile), warnings);
        }

        private static TeardownPlan failed(String reason, List<String> warnings) {
            return new TeardownPlan(true, false, reason, Optional.empty(), Optional.empty(), warnings);
        }

        private TeardownRunResult toResult() {
            if (!configured) {
                return TeardownRunResult.notConfigured();
            }
            return new TeardownRunResult(true, success, reason, warnings, Optional.empty());
        }
    }
}
