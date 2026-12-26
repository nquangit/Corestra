package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.auth.runtime.TargetAuthFailureDetector;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;
import dev.nquangit.corestra.auth.runtime.AuthEnsureResult;
import dev.nquangit.corestra.auth.runtime.AuthEnsureStatus;
import dev.nquangit.corestra.auth.runtime.AuthFlowPurpose;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.BasicResultEvaluator;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.evaluate.EvaluationResult;
import dev.nquangit.corestra.access.flow.AccessTargetType;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.id.UuidAccessIdGenerator;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.scenario.ScenarioManager;
import dev.nquangit.corestra.access.scenario.ScenarioPreparationResult;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.teardown.TeardownFlowRunner;
import dev.nquangit.corestra.access.teardown.TeardownRunResult;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.access.runner.RunnerSupport.DryRunScenario;
import dev.nquangit.corestra.access.runner.TargetSender.SentTargetRequest;
import dev.nquangit.corestra.access.runner.PostCheckRunner.PostCheckRunSummary;
import dev.nquangit.corestra.access.runner.PostCheckRunner.DryRunPostCheckSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

/**
 * Executes one manually configured access test case.
 */
public final class SingleAccessTestRunner {
    private final AccessRequestTemplateRenderer templateRenderer;
    private final AccessScopedVariableStoreFactory storeFactory;
    private final HttpClient httpClient;
    private final BasicResultEvaluator evaluator;
    private final RedactionService redactionService;
    private final ManualAuthApplier authApplier;
    private final StoredRequestHttpRequestAdapter requestAdapter;
    private final AccessIdGenerator idGenerator;
    private final AuthManager authManager;
    private final AuthProviderRequestApplier providerAuthApplier;
    private final TargetAuthFailureDetector targetAuthFailureDetector;
    private final ScenarioManager scenarioManager;
    private final TeardownFlowRunner teardownFlowRunner;
    private final AccessTargetRequestPreparer preparer;
    private final TargetSender targetSender;
    private final PostCheckRunner postCheckRunner;
    private final TeardownSteps teardownSteps;
    private final FlowTargetRunner flowTargetRunner;

    /**
     * Creates a manual single access test runner.
     *
     * @param templateRenderer access request template renderer
     * @param storeFactory scoped variable store factory
     * @param httpClient HTTP client abstraction
     * @param evaluator basic result evaluator
     * @param redactionService redaction service
     * @param authApplier manual auth applier
     * @param requestAdapter stored request to Montoya adapter
     */
    public SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter) {
        this(templateRenderer, storeFactory, httpClient, evaluator, redactionService,
                authApplier, requestAdapter, new UuidAccessIdGenerator());
    }

    /**
     * Creates a manual single access test runner.
     *
     * @param templateRenderer access request template renderer
     * @param storeFactory scoped variable store factory
     * @param httpClient HTTP client abstraction
     * @param evaluator basic result evaluator
     * @param redactionService redaction service
     * @param authApplier manual auth applier
     * @param requestAdapter stored request to Montoya adapter
     * @param idGenerator result ID generator
     */
    public SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter,
            AccessIdGenerator idGenerator) {
        this(templateRenderer, storeFactory, httpClient, evaluator, redactionService,
                authApplier, requestAdapter, idGenerator, null);
    }

    /**
     * Creates a manual single access test runner.
     *
     * @param templateRenderer access request template renderer
     * @param storeFactory scoped variable store factory
     * @param httpClient HTTP client abstraction
     * @param evaluator basic result evaluator
     * @param redactionService redaction service
     * @param authApplier manual auth applier
     * @param requestAdapter stored request to Montoya adapter
     * @param idGenerator result ID generator
     * @param authManager optional auth manager for configured providers
     */
    public SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter,
            AccessIdGenerator idGenerator,
            AuthManager authManager) {
        this(templateRenderer, storeFactory, httpClient, evaluator, redactionService, authApplier, requestAdapter,
                idGenerator, authManager, defaultProviderAuthApplier(), new TargetAuthFailureDetector(), null);
    }

    /**
     * Creates a manual single access test runner.
     *
     * @param templateRenderer access request template renderer
     * @param storeFactory scoped variable store factory
     * @param httpClient HTTP client abstraction
     * @param evaluator basic result evaluator
     * @param redactionService redaction service
     * @param authApplier manual auth applier
     * @param requestAdapter stored request to Montoya adapter
     * @param idGenerator result ID generator
     * @param authManager optional auth manager for configured providers
     * @param scenarioManager optional scenario manager for setup execution
     */
    public SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter,
            AccessIdGenerator idGenerator,
            AuthManager authManager,
            ScenarioManager scenarioManager) {
        this(templateRenderer, storeFactory, httpClient, evaluator, redactionService, authApplier, requestAdapter,
                idGenerator, authManager, defaultProviderAuthApplier(), new TargetAuthFailureDetector(), scenarioManager);
    }

    /**
     * Creates a manual single access test runner.
     *
     * @param templateRenderer access request template renderer
     * @param storeFactory scoped variable store factory
     * @param httpClient HTTP client abstraction
     * @param evaluator basic result evaluator
     * @param redactionService redaction service
     * @param authApplier manual auth applier
     * @param requestAdapter stored request to Montoya adapter
     * @param idGenerator result ID generator
     * @param authManager optional auth manager for configured providers
     * @param scenarioManager optional scenario manager for setup execution
     * @param teardownFlowRunner optional teardown flow runner
     */
    public SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter,
            AccessIdGenerator idGenerator,
            AuthManager authManager,
            ScenarioManager scenarioManager,
            TeardownFlowRunner teardownFlowRunner) {
        this(templateRenderer, storeFactory, httpClient, evaluator, redactionService, authApplier, requestAdapter,
                idGenerator, authManager, defaultProviderAuthApplier(), new TargetAuthFailureDetector(),
                scenarioManager, teardownFlowRunner);
    }

    SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter,
            AccessIdGenerator idGenerator,
            AuthManager authManager,
            AuthProviderRequestApplier providerAuthApplier,
            TargetAuthFailureDetector targetAuthFailureDetector) {
        this(templateRenderer, storeFactory, httpClient, evaluator, redactionService, authApplier, requestAdapter,
                idGenerator, authManager, providerAuthApplier, targetAuthFailureDetector, null, null);
    }

    SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter,
            AccessIdGenerator idGenerator,
            AuthManager authManager,
            AuthProviderRequestApplier providerAuthApplier,
            TargetAuthFailureDetector targetAuthFailureDetector,
            ScenarioManager scenarioManager) {
        this(templateRenderer, storeFactory, httpClient, evaluator, redactionService, authApplier, requestAdapter,
                idGenerator, authManager, providerAuthApplier, targetAuthFailureDetector, scenarioManager, null);
    }

    SingleAccessTestRunner(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            ManualAuthApplier authApplier,
            StoredRequestHttpRequestAdapter requestAdapter,
            AccessIdGenerator idGenerator,
            AuthManager authManager,
            AuthProviderRequestApplier providerAuthApplier,
            TargetAuthFailureDetector targetAuthFailureDetector,
            ScenarioManager scenarioManager,
            TeardownFlowRunner teardownFlowRunner) {
        this.templateRenderer = Objects.requireNonNull(templateRenderer, "templateRenderer");
        this.storeFactory = Objects.requireNonNull(storeFactory, "storeFactory");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.redactionService = Objects.requireNonNull(redactionService, "redactionService");
        this.authApplier = Objects.requireNonNull(authApplier, "authApplier");
        this.requestAdapter = Objects.requireNonNull(requestAdapter, "requestAdapter");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.authManager = authManager;
        this.providerAuthApplier = Objects.requireNonNull(providerAuthApplier, "providerAuthApplier");
        this.targetAuthFailureDetector = Objects.requireNonNull(targetAuthFailureDetector, "targetAuthFailureDetector");
        this.scenarioManager = scenarioManager;
        this.teardownFlowRunner = teardownFlowRunner;
        this.preparer = new AccessTargetRequestPreparer(
                templateRenderer, storeFactory, authApplier, providerAuthApplier, requestAdapter);
        this.targetSender = new TargetSender(httpClient, requestAdapter, authManager, targetAuthFailureDetector);
        this.postCheckRunner = new PostCheckRunner(preparer, targetSender, redactionService, authManager);
        this.teardownSteps = new TeardownSteps(teardownFlowRunner);
        this.flowTargetRunner = new FlowTargetRunner(storeFactory, httpClient, evaluator, redactionService,
                authApplier, requestAdapter, idGenerator, authManager, providerAuthApplier, scenarioManager,
                targetSender, postCheckRunner, teardownSteps);
    }

    /**
     * Runs one access test case.
     *
     * @param testCase test case to run
     * @param workspace workspace snapshot containing referenced objects
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param renderMode render mode
     * @return run result
     */
    public AccessRunResult run(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode) {
        return logged(testCase, workspace, false,
                () -> runRow(testCase, workspace, env, scenario, legacy, renderMode));
    }

    private AccessRunResult runRow(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode) {
        Objects.requireNonNull(testCase, "testCase");
        Objects.requireNonNull(workspace, "workspace");
        RenderMode mode = Objects.requireNonNullElse(renderMode, RenderMode.STRICT);
        long startedAt = System.currentTimeMillis();

        String archived = workspace.archivedReason(testCase.target().targetAuthProfileId());
        if (!archived.isEmpty()) {
            return notSent(testCase, RunStatus.SKIPPED, Verdict.NOT_RUN, "Not run: " + archived, startedAt, List.of());
        }
        if (testCase.targetType() == AccessTargetType.FLOW_TARGET) {
            return flowTargetRunner.run(testCase, workspace, env, scenario, legacy, mode, startedAt);
        }

        AccessRequestTemplate template = workspace.templates().get(testCase.templateId());
        if (template == null) {
            return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                    "Template not found (deleted)", startedAt, List.of());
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
        AuthProfile actor = authProfile;
        try {
            return sendRow(testCase, workspace, template, authProfile, dataProfile, env, targetScenario, legacy, mode,
                    startedAt, scenarioWarnings, setupRan, teardown);
        } catch (RuntimeException failure) {
            // Whatever failed, what the setup created must still be cleaned up.
            CorestraLog.error(CorestraLog.Area.ACCESS, testCase.name(), "Row run failed", CorestraLog.describe(failure));
            return RunnerSupport.endedAfterSetup(idGenerator, testCase, RunStatus.FAILED, Verdict.ERROR,
                    "Row failed: " + failure.getMessage(), startedAt, scenarioWarnings,
                    teardown.run(actor, targetScenario, RunStatus.FAILED, Verdict.ERROR));
        }
    }

    private AccessRunResult sendRow(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AccessRequestTemplate template,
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
                return endedAfterSetup(testCase, setupRan, teardown, authProfile, targetScenario,
                        RunStatus.FAILED, Verdict.ERROR, "Auth ensure failed: " + ensureResult.reason(), startedAt,
                        warnings(scenarioWarnings, authWarnings));
            }
            authProfile = ensureResult.updatedProfile().orElse(authProfile);
            authProvider = providerFor(authProfile, workspace);
        }

        PreparedAccessRequest prepared = preparer.prepare(
                template,
                authProfile,
                authProvider,
                dataProfile,
                env,
                targetScenario,
                legacy,
                mode,
                warnings(scenarioWarnings, authWarnings));
        if (!prepared.success()) {
            return endedAfterSetup(testCase, setupRan, teardown, authProfile, targetScenario,
                    RunStatus.INVALID, Verdict.NOT_RUN, prepared.reason(), startedAt, prepared.warnings());
        }

        try {
            SentTargetRequest sent = targetSender.send(prepared.request().orElseThrow(), prepared.rawRequest());
            if (targetSender.shouldRetryAuth(authProfile, authProvider, sent)) {
                TargetSender.logAuthRetry(authProfile, authProvider, sent);
                AuthEnsureResult retryResult = authManager.retryAuth(
                        authProfile.id(),
                        testCase.target().environmentId(),
                        env,
                        mode,
                        authProvider.targetRetryPolicy());
                List<String> retryWarnings = warnings(
                        prepared.warnings(),
                        retryResult.warnings(),
                        List.of("Target auth failure detected; auth retry policy executed"));
                if (retryResult.failed()) {
                    return sentFailure(testCase, workspace, startedAt, sent,
                            "Auth retry failed: " + retryResult.reason(), retryWarnings,
                            authProfile, dataProfile, env, targetScenario, legacy, mode, teardown);
                }

                authProfile = retryResult.updatedProfile().orElse(authProfile);
                PreparedAccessRequest retryPrepared = preparer.prepare(
                        template,
                        authProfile,
                        authProvider,
                        dataProfile,
                        env,
                        targetScenario,
                        legacy,
                        mode,
                        retryWarnings);
                if (!retryPrepared.success()) {
                    return sentFailure(testCase, workspace, startedAt, sent,
                            "Auth retry request render failed: " + retryPrepared.reason(),
                            retryPrepared.warnings(),
                            authProfile, dataProfile, env, targetScenario, legacy, mode, teardown);
                }
                sent = targetSender.send(retryPrepared.request().orElseThrow(), retryPrepared.rawRequest());
                return completed(testCase, workspace, startedAt, sent, retryPrepared.warnings(),
                        authProfile, dataProfile, env, targetScenario, legacy, mode, teardown);
            }
            return completed(testCase, workspace, startedAt, sent, prepared.warnings(),
                    authProfile, dataProfile, env, targetScenario, legacy, mode, teardown);
        } catch (RuntimeException exception) {
            return requestFailed(testCase, workspace, startedAt, prepared.rawRequest(), prepared.warnings(), exception,
                    authProfile, dataProfile, env, targetScenario, legacy, mode, teardown);
        }
    }

    /**
     * Renders target and post-check requests without sending HTTP traffic.
     *
     * @param testCase test case to render
     * @param workspace workspace snapshot containing referenced objects
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param renderMode render mode
     * @return dry-run result
     */
    public AccessRunResult dryRun(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode) {
        return logged(testCase, workspace, true,
                () -> dryRunRow(testCase, workspace, env, scenario, legacy, renderMode));
    }

    /** Runs one row under an Access trace (kept when a plan run opened one) and logs its outcome. */
    private static AccessRunResult logged(AccessTestCase testCase, AccessWorkspace workspace, boolean dryRun,
                                          java.util.function.Supplier<AccessRunResult> row) {
        try (LogTrace.Scope trace = LogTrace.openIfAbsent(LogTrace.ACCESS)) {
            String source = testCase == null ? "" : testCase.name();
            try {
                AccessRunResult result = row.get();
                logRow(source, actorName(testCase, workspace), dryRun, result);
                return result;
            } catch (RuntimeException failure) {
                CorestraLog.error(CorestraLog.Area.ACCESS, source, "Row run failed", CorestraLog.describe(failure));
                throw failure;
            }
        }
    }

    private static void logRow(String source, String actor, boolean dryRun, AccessRunResult run) {
        try {
            AccessTestResult result = run.result();
            boolean failed = result.runStatus() == RunStatus.FAILED;
            CorestraLog.report(failed ? CorestraLog.Level.ERROR : CorestraLog.Level.INFO, CorestraLog.Area.ACCESS, source,
                    (dryRun ? "Dry run " : "Row ") + result.runStatus().name().toLowerCase(java.util.Locale.ROOT)
                            + ": " + result.verdict() + (result.reason() == null || result.reason().isBlank()
                            ? "" : " - " + result.reason()),
                    CorestraLog.details("actor", actor, "request sent", run.requestSent() ? "yes" : "no",
                            "warnings", String.join("; ", result.warnings())));
        } catch (RuntimeException ignored) {
            // Logging must never change a run result.
        }
    }

    private static String actorName(AccessTestCase testCase, AccessWorkspace workspace) {
        try {
            AuthProfile profile = workspace.authProfiles().get(testCase.target().targetAuthProfileId());
            return profile == null ? "(deleted)" : profile.name();
        } catch (RuntimeException unknown) {
            return "";
        }
    }

    private AccessRunResult dryRunRow(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode) {
        Objects.requireNonNull(testCase, "testCase");
        Objects.requireNonNull(workspace, "workspace");
        RenderMode mode = Objects.requireNonNullElse(renderMode, RenderMode.STRICT);
        long startedAt = System.currentTimeMillis();

        if (testCase.targetType() == AccessTargetType.FLOW_TARGET) {
            return flowTargetRunner.dryRun(testCase, workspace, env, scenario, legacy, mode, startedAt);
        }

        AccessRequestTemplate template = workspace.templates().get(testCase.templateId());
        if (template == null) {
            return notSent(testCase, RunStatus.INVALID, Verdict.ERROR,
                    "Dry run: template not found (deleted)", startedAt, List.of());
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

        PreparedAccessRequest prepared = preparer.prepare(
                template,
                authProfile,
                authProvider,
                dataProfile,
                env,
                dryRunScenario.scenario(),
                legacy,
                mode,
                dryRunWarnings);
        if (!prepared.success()) {
            return notSent(testCase, RunStatus.INVALID, Verdict.NOT_RUN,
                    "Dry run render failed: " + prepared.reason(), startedAt, prepared.warnings());
        }

        DryRunPostCheckSummary postChecks = postCheckRunner.dryRun(
                testCase,
                workspace,
                authProfile,
                dataProfile,
                env,
                dryRunScenario.scenario(),
                legacy,
                mode);
        TeardownRunResult teardown = teardownSteps.dryRun(
                testCase,
                workspace,
                authProfile,
                dataProfile,
                env,
                dryRunScenario.scenario(),
                legacy,
                mode);
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        String resultId = idGenerator.newId("result");
        String redactedRequest = redactionService.redactHttpMessage(prepared.rawRequest());
        boolean failed = postChecks.failed() || TeardownSteps.failed(teardown);
        RunStatus status = failed ? RunStatus.INVALID : RunStatus.COMPLETED;
        Verdict verdict = failed ? Verdict.ERROR : Verdict.REVIEW;
        String reason = failed
                ? "Dry run completed target render but dependent render validation failed"
                : "Dry run completed: rendered target, post-check, and teardown requests without sending HTTP";
        AccessTestResult result = new AccessTestResult(
                resultId,
                testCase.id(),
                status,
                verdict,
                reason,
                startedAt,
                finishedAt,
                redactedRequest,
                "",
                warnings(prepared.warnings(), postChecks.warnings(), teardown.warnings()));
        AccessEvidence evidence = new AccessEvidence(
                testCase.id(),
                resultId,
                prepared.rawRequest(),
                redactedRequest,
                "",
                "",
                postChecks.evidence(),
                TeardownSteps.evidence(teardown),
                finishedAt);
        return new AccessRunResult(result, Optional.of(evidence), false);
    }

    /**
     * Runs post-check and teardown hooks after a caller-managed target batch.
     *
     * <p>This method intentionally does not send the target request. It exists for orchestrators such as the
     * race runner that own target-request timing but still need the established post-check and teardown paths.</p>
     *
     * @param testCase test case whose hooks should run
     * @param workspace workspace snapshot containing referenced objects
     * @param targetAuthProfile target auth profile prepared for the target request
     * @param targetDataProfile target data profile, or null
     * @param env environment variables
     * @param scenario scenario variables from target preparation
     * @param legacy legacy variables
     * @param renderMode render mode
     * @param runPostChecks whether to run enabled post-checks
     * @param runTeardown whether to run teardown
     * @param batchRunStatus target batch status
     * @param batchVerdict target batch verdict
     * @return result and evidence for after-batch hooks
     */
    public AccessRunResult runAfterBatchHooks(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode renderMode,
            boolean runPostChecks,
            boolean runTeardown,
            RunStatus batchRunStatus,
            Verdict batchVerdict) {
        Objects.requireNonNull(testCase, "testCase");
        Objects.requireNonNull(workspace, "workspace");
        long startedAt = System.currentTimeMillis();
        RenderMode mode = Objects.requireNonNullElse(renderMode, RenderMode.STRICT);
        PostCheckRunSummary postChecks = runPostChecks
                ? postCheckRunner.run(
                        testCase,
                        workspace,
                        targetAuthProfile,
                        targetDataProfile,
                        env,
                        scenario,
                        legacy,
                        mode)
                : PostCheckRunSummary.empty();
        TeardownRunResult teardown = runTeardown
                ? teardownSteps.run(
                        testCase,
                        workspace,
                        targetAuthProfile,
                        targetDataProfile,
                        env,
                        scenario,
                        legacy,
                        mode,
                        Objects.requireNonNullElse(batchRunStatus, RunStatus.COMPLETED),
                        Objects.requireNonNullElse(batchVerdict, Verdict.REVIEW))
                : TeardownRunResult.notConfigured();
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        Verdict verdict = afterBatchVerdict(postChecks, teardown);
        RunStatus status = TeardownSteps.failed(teardown) ? RunStatus.FAILED : RunStatus.COMPLETED;
        String reason = afterBatchReason(postChecks, teardown);
        AccessTestResult result = new AccessTestResult(
                idGenerator.newId("result"),
                testCase.id(),
                status,
                verdict,
                reason,
                startedAt,
                finishedAt,
                "",
                "",
                warnings(postChecks.warnings(), teardown.warnings()));
        AccessEvidence evidence = new AccessEvidence(
                testCase.id(),
                result.id(),
                "",
                "",
                "",
                "",
                postChecks.evidence(),
                TeardownSteps.evidence(teardown),
                finishedAt);
        boolean hookSent = !postChecks.evidence().isEmpty() || teardown.executed();
        return new AccessRunResult(result, Optional.of(evidence), hookSent);
    }

    private AccessRunResult completed(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            long startedAt,
            SentTargetRequest sent,
            List<String> runWarnings,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            TeardownSteps.Once teardownOnce) {
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        EvaluationProfile profile = evaluationProfile(testCase, workspace).orElse(null);
        EvaluationResult evaluation = RunnerSupport.sessionChecked(PostCheckAssertions.rowChecked(evaluator.evaluate(
                testCase.expected(),
                sent.response().statusCode(),
                sent.rawResponse(),
                profile), testCase, sent.response().statusCode(), sent.rawResponse()),
                targetSender.deadSession(authProfile, providerFor(authProfile, workspace), testCase.expected(), sent));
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
        TeardownRunResult teardown = teardownOnce.run(authProfile, scenario, RunStatus.COMPLETED,
                finalVerdict);
        String resultId = idGenerator.newId("result");
        String redactedRequest = redactionService.redactHttpMessage(sent.rawRequest());
        String redactedResponse = redactionService.redactHttpMessage(sent.rawResponse());
        long finishedAtAfterTeardown = Math.max(System.currentTimeMillis(), finishedAt);
        AccessTestResult result = new AccessTestResult(
                resultId,
                testCase.id(),
                RunStatus.COMPLETED,
                finalVerdict,
                reason,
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
                postChecks.evidence(),
                TeardownSteps.evidence(teardown),
                finishedAtAfterTeardown);
        return new AccessRunResult(result, Optional.of(evidence), true);
    }

    private Verdict afterBatchVerdict(PostCheckRunSummary postChecks, TeardownRunResult teardown) {
        if (TeardownSteps.failed(teardown)) {
            return Verdict.ERROR;
        }
        if (postChecks.assertionFailure()) {
            return Verdict.SUSPICIOUS;
        }
        if (postChecks.reviewOrError()) {
            return Verdict.REVIEW;
        }
        return Verdict.OK;
    }

    private String afterBatchReason(PostCheckRunSummary postChecks, TeardownRunResult teardown) {
        if (TeardownSteps.failed(teardown)) {
            return "After-batch teardown failed: " + teardown.reason();
        }
        if (!postChecks.reason().isBlank()) {
            return "After-batch hooks completed. " + postChecks.reason();
        }
        if (teardown.executed()) {
            return "After-batch hooks completed; teardown " + (teardown.success() ? "succeeded" : "requires review");
        }
        return "After-batch hooks completed";
    }

    private AccessRunResult sentFailure(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            long startedAt,
            SentTargetRequest sent,
            String reason,
            List<String> runWarnings,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            TeardownSteps.Once teardownOnce) {
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        TeardownRunResult teardown = teardownOnce.run(authProfile, scenario, RunStatus.FAILED,
                Verdict.ERROR);
        long finishedAtAfterTeardown = Math.max(System.currentTimeMillis(), finishedAt);
        String resultId = idGenerator.newId("result");
        String redactedRequest = redactionService.redactHttpMessage(sent.rawRequest());
        String redactedResponse = redactionService.redactHttpMessage(sent.rawResponse());
        AccessTestResult result = new AccessTestResult(
                resultId,
                testCase.id(),
                RunStatus.FAILED,
                Verdict.ERROR,
                reason,
                startedAt,
                finishedAtAfterTeardown,
                redactedRequest,
                redactedResponse,
                warnings(runWarnings, teardown.warnings()));
        AccessEvidence evidence = new AccessEvidence(
                testCase.id(),
                resultId,
                sent.rawRequest(),
                redactedRequest,
                sent.rawResponse(),
                redactedResponse,
                List.of(),
                TeardownSteps.evidence(teardown),
                finishedAtAfterTeardown);
        return new AccessRunResult(result, Optional.of(evidence), true);
    }

    private AccessRunResult requestFailed(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            long startedAt,
            String rawRequest,
            List<String> runWarnings,
            RuntimeException exception,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            TeardownSteps.Once teardownOnce) {
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        TeardownRunResult teardown = teardownOnce.run(authProfile, scenario, RunStatus.FAILED,
                Verdict.ERROR);
        long finishedAtAfterTeardown = Math.max(System.currentTimeMillis(), finishedAt);
        AccessTestResult result = new AccessTestResult(
                idGenerator.newId("result"),
                testCase.id(),
                RunStatus.FAILED,
                Verdict.ERROR,
                "Request failed: " + exception.getMessage(),
                startedAt,
                finishedAtAfterTeardown,
                redactionService.redactHttpMessage(rawRequest),
                "",
                warnings(runWarnings, teardown.warnings()));
        if (teardown.evidence().isEmpty()) {
            return new AccessRunResult(result, Optional.empty(), true);
        }
        AccessEvidence evidence = new AccessEvidence(
                testCase.id(),
                result.id(),
                rawRequest,
                redactionService.redactHttpMessage(rawRequest),
                "",
                "",
                List.of(),
                TeardownSteps.evidence(teardown),
                finishedAtAfterTeardown);
        return new AccessRunResult(result, Optional.of(evidence), true);
    }

    private static AuthProviderRequestApplier defaultProviderAuthApplier() {
        return new AuthProviderRequestApplier(
                new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider())));
    }

    /** A row that stops before its target request; what its setup created is still torn down. */
    private AccessRunResult endedAfterSetup(AccessTestCase testCase, boolean setupRan, TeardownSteps.Once teardown,
                                            AuthProfile actor, Map<String, String> scenario, RunStatus runStatus,
                                            Verdict verdict, String reason, long startedAt, List<String> warnings) {
        if (!setupRan) {
            return notSent(testCase, runStatus, verdict, reason, startedAt, warnings);
        }
        return RunnerSupport.endedAfterSetup(idGenerator, testCase, runStatus, verdict, reason, startedAt, warnings,
                teardown.run(actor, scenario, RunStatus.FAILED, Verdict.ERROR));
    }

    /**
     * Checks each actor of {@code rows} once before a plan: logs in when needed (the same ensure a row does), then
     * runs the provider's validate flow when it has one, logging in again once when validation fails. Anonymous and
     * manual actors are not checked, nor anything when this runner has no auth manager.
     *
     * @param stopped ends the check before the next actor, so a stopped plan logs nobody else in
     * @return actor id → why it cannot be used, in row order; empty when every checked actor is usable
     */
    public Map<String, String> unusableActors(
            List<AccessTestCase> rows,
            AccessWorkspace workspace,
            Map<String, String> env,
            RenderMode renderMode,
            java.util.function.BooleanSupplier stopped) {
        Map<String, String> unusable = new java.util.LinkedHashMap<>();
        if (authManager == null) {
            return unusable;
        }
        RenderMode mode = Objects.requireNonNullElse(renderMode, RenderMode.STRICT);
        Map<String, String> environmentByActor = new java.util.LinkedHashMap<>();
        rows.forEach(row -> environmentByActor.putIfAbsent(row.target().targetAuthProfileId(), row.target().environmentId()));
        environmentByActor.forEach((actorId, environmentId) -> {
            AuthProfile actor = workspace.authProfiles().get(actorId);
            if (!stopped.getAsBoolean() && actor != null && !actor.manualAuth() && workspace.archivedReason(actorId).isEmpty()) {
                actorProblem(actor, RunnerSupport.providerFor(actor, workspace), environmentId,
                        Objects.requireNonNullElse(env, Map.of()), mode)
                        .ifPresent(problem -> unusable.put(actorId, problem));
            }
        });
        return unusable;
    }

    /** A whoami check's outcome: passed, HTTP status (0 = not sent), why, and the start of the response body. */
    public record WhoamiResult(boolean ok, int status, String reason, String bodySnippet) { }

    private static final int WHOAMI_SNIPPET = 600;

    /**
     * Sends {@code provider}'s whoami request as {@code actor} without logging in: passes when a success rule (or AND
     * group) matches, or on any 2xx status when it has no enabled rule.
     */
    public WhoamiResult whoami(AuthProfile actor, AuthProvider provider, Map<String, String> env, RenderMode mode) {
        if (provider == null || provider.whoami() == null) return new WhoamiResult(false, 0, "the provider has no whoami request", "");
        dev.nquangit.corestra.auth.AuthWhoami check = provider.whoami();
        try {
            PreparedAccessRequest prepared = preparer.prepare(new AccessRequestTemplate("whoami", "Whoami", check.request(),
                            null, null, "", "", "", true), actor, provider, null, Objects.requireNonNullElse(env, Map.of()),
                    Map.of(), Map.of(), Objects.requireNonNullElse(mode, RenderMode.STRICT), List.of());
            if (!prepared.success()) return new WhoamiResult(false, 0, "whoami request not ready: " + prepared.reason(), "");
            TargetSender.SentTargetRequest sent = targetSender.send(prepared.request().orElseThrow(), prepared.rawRequest());
            if (sent.response() == null) return new WhoamiResult(false, 0, "whoami got no response", "");
            int status = sent.response().statusCode();
            String body = Objects.requireNonNullElse(sent.response().bodyToString(), "");
            String snippet = body.length() > WHOAMI_SNIPPET ? body.substring(0, WHOAMI_SNIPPET) + "…" : body;
            boolean rules = check.successRules().stream().anyMatch(dev.nquangit.corestra.auth.AuthSuccessRule::enabled);
            if (!rules) {
                boolean ok = status >= 200 && status < 300;
                return new WhoamiResult(ok, status, "HTTP " + status + (ok ? "" : " (expected 2xx)"), snippet);
            }
            Optional<String> matched = dev.nquangit.corestra.auth.runtime.AuthRuleMatcher.firstMatch(
                    dev.nquangit.corestra.auth.runtime.AuthRuleMatcher.Rule.of(check.successRules()),
                    dev.nquangit.corestra.auth.AuthRuleScope.ANY,
                    new dev.nquangit.corestra.auth.runtime.AuthRuleMatcher.Subject(status, sent.rawResponse(),
                            actor.state().variables()), new ArrayList<>());
            return matched.map(name -> new WhoamiResult(true, status, "HTTP " + status + ", rule '" + name + "' matched", snippet))
                    .orElseGet(() -> new WhoamiResult(false, status, "HTTP " + status + ", no whoami success rule matched", snippet));
        } catch (RuntimeException failure) {
            return new WhoamiResult(false, 0, "whoami failed: " + failure.getMessage(), "");
        }
    }

    /** "Check now": logs {@code actorId} in when needed, then sends {@code provider}'s whoami request as that actor. */
    public WhoamiResult checkWhoami(String actorId, AuthProvider provider, AccessWorkspace workspace, Map<String, String> env) {
        AuthProfile actor = workspace.authProfiles().get(actorId);
        if (actor == null) return new WhoamiResult(false, 0, "the Auth Profile no longer exists", "");
        String archived = workspace.archivedReason(actorId);
        if (!archived.isEmpty()) return new WhoamiResult(false, 0, archived, "");
        if (authManager != null && !actor.manualAuth()) {
            AuthEnsureResult ensured = authManager.ensureAuth(actorId, "", Objects.requireNonNullElse(env, Map.of()), RenderMode.STRICT);
            if (ensured.failed()) return new WhoamiResult(false, 0, "login failed: " + ensured.reason(), "");
            actor = ensured.updatedProfile().orElse(actor);
        }
        return whoami(actor, provider, env, RenderMode.STRICT);
    }

    /** Why {@code relogin} ran no login, or empty when one ran. */
    private Optional<String> noLogin(String actorId, AuthEnsureResult relogin) {
        if (relogin.status() == AuthEnsureStatus.MANUAL) return Optional.of(authManager.takeAgainHint(actorId).orElse(relogin.reason()));
        return relogin.status() == AuthEnsureStatus.SKIPPED ? Optional.of(relogin.reason()) : Optional.empty();
    }

    /** {@code ensured} may have logged in already; then {@code relogin} can be a validate flow that passed. */
    private static String afterRelogin(AuthEnsureResult ensured, AuthEnsureResult relogin) {
        return java.util.stream.Stream.of(ensured, relogin).map(AuthEnsureResult::status)
                .anyMatch(status -> status == AuthEnsureStatus.LOGGED_IN || status == AuthEnsureStatus.REFRESHED)
                ? "after a fresh login" : "though the validate flow passed (so no login ran)";
    }

    private Optional<String> actorProblem(AuthProfile actor, AuthProvider provider, String environmentId,
                                          Map<String, String> env, RenderMode mode) {
        String actorId = actor.id();
        try {
            AuthEnsureResult ensured = authManager.ensureAuth(actorId, environmentId, env, mode);
            if (ensured.failed()) {
                return Optional.of("login failed: " + ensured.reason());
            }
            if (provider != null && provider.whoami() != null) {
                WhoamiResult first = whoami(ensured.updatedProfile().orElse(actor), provider, env, mode);
                if (first.ok()) return Optional.empty();
                AuthEnsureResult relogin = authManager.forceAuth(actorId, environmentId, env, mode);
                if (relogin.failed()) {
                    return Optional.of("whoami failed (" + first.reason() + ") and logging in again failed: " + relogin.reason());
                }
                Optional<String> noLogin = noLogin(actorId, relogin);
                if (noLogin.isPresent()) return Optional.of("whoami failed: " + first.reason() + ". " + noLogin.get());
                WhoamiResult again = whoami(relogin.updatedProfile().orElse(actor), provider, env, mode);
                return again.ok() ? Optional.empty() : Optional.of("whoami failed even " + afterRelogin(ensured, relogin) + ": " + again.reason());
            }
            if (authManager.runProblem(actorId, AuthFlowPurpose.VALIDATE).isPresent()
                    || !authManager.run(actorId, AuthFlowPurpose.VALIDATE).failed()) {
                return Optional.empty();
            }
            AuthEnsureResult relogin = authManager.forceAuth(actorId, environmentId, env, mode);
            if (relogin.failed()) {
                return Optional.of("validation failed and logging in again failed: " + relogin.reason());
            }
            Optional<String> noLogin = noLogin(actorId, relogin);
            if (noLogin.isPresent()) return Optional.of("validation failed. " + noLogin.get());
            AuthEnsureResult validated = authManager.run(actorId, AuthFlowPurpose.VALIDATE);
            return validated.failed()
                    ? Optional.of("validation failed even " + afterRelogin(ensured, relogin) + ": " + validated.reason())
                    : Optional.empty();
        } catch (RuntimeException failure) {
            return Optional.of("check failed: " + failure.getMessage());
        }
    }

    /**
     * A row left unsent: SKIPPED / NOT_RUN with the reason.
     *
     * @param testCase matrix row
     * @param reason why it was not run
     * @return run result with no request sent
     */
    public AccessRunResult notRun(AccessTestCase testCase, String reason) {
        return notSent(testCase, RunStatus.SKIPPED, Verdict.NOT_RUN, reason, System.currentTimeMillis(), List.of());
    }

    private AccessRunResult notSent(AccessTestCase testCase, RunStatus runStatus, Verdict verdict, String reason,
                                    long startedAt, List<String> warnings) {
        return RunnerSupport.notSent(idGenerator, testCase, runStatus, verdict, reason, startedAt, warnings);
    }
}
