package dev.nquangit.corestra.access.race;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.runtime.AuthEnsureResult;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.BasicResultEvaluator;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.evaluate.EvaluationResult;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.id.UuidAccessIdGenerator;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.postcheck.PostCheckEvidence;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.FlowStepEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.runner.AccessRunResult;
import dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer;
import dev.nquangit.corestra.access.runner.PreparedAccessRequest;
import dev.nquangit.corestra.access.runner.SingleAccessTestRunner;
import dev.nquangit.corestra.access.runner.StoredRequestHttpRequestAdapter;
import dev.nquangit.corestra.access.scenario.ScenarioInstance;
import dev.nquangit.corestra.access.scenario.ScenarioManager;
import dev.nquangit.corestra.access.scenario.ScenarioPreparationResult;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.teardown.TeardownEvidence;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationType;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.integration.HttpClient;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs explicitly requested access-test race batches with a synchronization gate.
 */
public final class RaceRunner implements AutoCloseable {
    private final InMemoryAccessRepository repository;
    private final AccessTargetRequestPreparer requestPreparer;
    private final StoredRequestHttpRequestAdapter requestAdapter;
    private final HttpClient httpClient;
    private final BasicResultEvaluator evaluator;
    private final RedactionService redactionService;
    private final AccessIdGenerator idGenerator;
    private final AfterBatchHooks hooks;
    private final AuthManager authManager;
    private final ScenarioPreparer scenarios;
    private final Clock clock;
    private final ExecutorService executorService;
    private final java.util.Set<Future<RaceWorkerResult>> activeFutures = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile RaceBatchSender batchSender;
    /** Per-host concurrency limit of the request throttle (0 = none); a smaller limit cannot go as one batch. */
    private volatile java.util.function.IntSupplier throttleConcurrency = () -> 0;

    /**
     * Creates a race runner.
     *
     * @param repository access repository
     * @param requestPreparer target request preparer
     * @param requestAdapter request adapter
     * @param httpClient HTTP transport
     * @param evaluator result evaluator
     * @param redactionService redaction service
     * @param idGenerator id generator
     * @param singleRunner optional single runner for after-batch hooks
     * @param authManager optional auth manager
     * @param scenarioManager optional scenario manager
     * @param clock clock
     * @param executorService executor service
     */
    public RaceRunner(
            InMemoryAccessRepository repository,
            AccessTargetRequestPreparer requestPreparer,
            StoredRequestHttpRequestAdapter requestAdapter,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            AccessIdGenerator idGenerator,
            SingleAccessTestRunner singleRunner,
            AuthManager authManager,
            ScenarioManager scenarioManager,
            Clock clock,
            ExecutorService executorService) {
        this(repository, requestPreparer, requestAdapter, httpClient, evaluator, redactionService, idGenerator,
                singleRunner == null ? null : singleRunner::runAfterBatchHooks, authManager,
                scenarioManager == null ? null : scenarioManager::prepareScenario, clock, executorService);
    }

    /** Prepares one scenario before the race gate (seam over {@link ScenarioManager#prepareScenario}). */
    interface ScenarioPreparer {
        ScenarioPreparationResult prepare(AccessTestCase testCase, AccessWorkspace workspace, Map<String, String> env,
                                          Map<String, String> legacy, RenderMode mode);
    }

    /** Runs post-checks and/or teardown once (seam over {@link SingleAccessTestRunner#runAfterBatchHooks}). */
    interface AfterBatchHooks {
        AccessRunResult run(AccessTestCase testCase, AccessWorkspace workspace, AuthProfile authProfile,
                            DataProfile dataProfile, Map<String, String> env, Map<String, String> scenario,
                            Map<String, String> legacy, RenderMode mode, boolean runPostChecks, boolean runTeardown,
                            RunStatus batchStatus, Verdict batchVerdict);
    }

    RaceRunner(
            InMemoryAccessRepository repository,
            AccessTargetRequestPreparer requestPreparer,
            StoredRequestHttpRequestAdapter requestAdapter,
            HttpClient httpClient,
            BasicResultEvaluator evaluator,
            RedactionService redactionService,
            AccessIdGenerator idGenerator,
            AfterBatchHooks hooks,
            AuthManager authManager,
            ScenarioPreparer scenarios,
            Clock clock,
            ExecutorService executorService) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.requestPreparer = Objects.requireNonNull(requestPreparer, "requestPreparer");
        this.requestAdapter = Objects.requireNonNull(requestAdapter, "requestAdapter");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.redactionService = Objects.requireNonNull(redactionService, "redactionService");
        this.idGenerator = Objects.requireNonNullElseGet(idGenerator, UuidAccessIdGenerator::new);
        this.hooks = hooks;
        this.authManager = authManager;
        this.scenarios = scenarios;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.executorService = Objects.requireNonNullElseGet(executorService,
                () -> Executors.newFixedThreadPool(RaceRunConfig.MAX_CONCURRENCY));
    }

    /**
     * Runs or dry-runs one race configuration.
     *
     * @param config race configuration
     * @param env environment variables
     * @param legacy legacy variables
     * @param renderMode render mode
     * @return race run result
     */
    public RaceRunResult run(
            RaceRunConfig config,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode renderMode) {
        try (LogTrace.Scope trace = LogTrace.openIfAbsent(LogTrace.ACCESS)) {
            RaceRunResult result = runRace(config, env, legacy, renderMode);
            try {
                CorestraLog.report(result.status() == RaceRunStatus.INVALID ? CorestraLog.Level.WARN : CorestraLog.Level.INFO,
                        CorestraLog.Area.ACCESS, "Race", "Race " + result.status().name().toLowerCase(java.util.Locale.ROOT)
                                + ": " + result.workerResults().size() + " request(s), " + result.concurrency()
                                + " concurrent x " + result.iterations() + " iteration(s)",
                        CorestraLog.details("2xx", result.twoXxCount(), "4xx", result.fourXxCount(), "5xx", result.fiveXxCount(),
                                "warnings", String.join("; ", result.warnings())));
            } catch (RuntimeException ignored) {
                // Logging must never change a race result.
            }
            return result;
        } catch (RuntimeException failure) {
            CorestraLog.error(CorestraLog.Area.ACCESS, "Race", "Race run failed", CorestraLog.describe(failure));
            throw failure;
        }
    }

    private RaceRunResult runRace(
            RaceRunConfig config,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode renderMode) {
        RaceRunConfig runConfig = Objects.requireNonNull(config, "config");
        RenderMode mode = Objects.requireNonNullElse(renderMode, RenderMode.STRICT);
        Map<String, String> runEnv = Map.copyOf(Objects.requireNonNullElse(env, Map.of()));
        Map<String, String> runLegacy = Map.copyOf(Objects.requireNonNullElse(legacy, Map.of()));
        long startedAt = clock.millis();
        if (closed.get()) {
            return invalid(runConfig, startedAt, List.of("Race runner is closed"));
        }
        AccessWorkspace snapshot = repository.snapshot();
        ResolvedTarget target = resolveTarget(runConfig, snapshot, startedAt).orElse(null);
        if (target == null) {
            return invalid(runConfig, startedAt, List.of("Selected matrix row or referenced target objects are missing"));
        }

        ArrayList<String> warnings = new ArrayList<>(safetyWarnings(runConfig, target));
        if (runConfig.dryRun()) {
            return dryRun(runConfig, target, runEnv, runLegacy, mode, warnings, startedAt);
        }

        AuthProfile authProfile = ensureAuthBeforeGate(runConfig, target, runEnv, mode, warnings).orElse(null);
        if (authProfile == null) {
            return invalid(runConfig, startedAt, warnings);
        }
        AuthProvider authProvider = providerFor(authProfile, snapshot);
        if (authProvider != null && !isManual(authProfile) && authProvider.targetRetryPolicy() != AuthRetryPolicy.NO_RETRY) {
            warnings.add("Target auth retry is disabled during race runs to preserve gate timing.");
        }

        // Every scenario set up for this race, so each one is torn down whatever way the race ends.
        ArrayList<Map<String, String>> created = new ArrayList<>();
        ArrayList<RaceWorkerResult> workerResults = new ArrayList<>();
        RaceRunStatus status = null;
        Map<String, String> firstScenario = Map.of();
        ScenarioPlan sharedScenario = sharedScenario(runConfig, target, runEnv, runLegacy, mode, warnings, created)
                .orElse(null);
        if (sharedScenario == null) {
            status = RaceRunStatus.INVALID;
        } else {
            firstScenario = sharedScenario.scenario();
            for (int iteration = 1; iteration <= runConfig.iterations(); iteration++) {
                ScenarioPlan iterationPlan = scenariosForIteration(runConfig, target, runEnv, runLegacy, mode,
                        sharedScenario, iteration, warnings, created).orElse(null);
                if (iterationPlan == null) {
                    status = RaceRunStatus.INVALID;
                    break;
                }
                if (workerResults.isEmpty() && !iterationPlan.workerScenarios().isEmpty()) {
                    firstScenario = iterationPlan.workerScenarios().getFirst();
                }
                IterationOutcome outcome = runSinglePacketIteration(runConfig, target, authProfile, authProvider,
                        iterationPlan.workerScenarios(), runEnv, runLegacy, mode, iteration);
                workerResults.addAll(outcome.results());
                outcome.warnings().forEach(warning -> {
                    if (!warnings.contains(warning)) warnings.add(warning);
                });
                if (outcome.invalid()) {
                    status = RaceRunStatus.INVALID;
                    break;
                }
                if (runConfig.stopOnFirstError() && outcome.failed()) {
                    warnings.add("Race stopped after first worker error because stopOnFirstError is enabled.");
                    break;
                }
                delay(runConfig.betweenIterationDelayMillis(), warnings);
            }
        }

        RaceVerdict raceVerdict = RaceVerdict.of(workerResults, runConfig.maxSuccesses());
        HookOutcome hookOutcome = status == RaceRunStatus.INVALID
                ? teardownCreated(runConfig, target, authProfile, created, 0, runEnv, runLegacy, mode,
                        workerResults, raceVerdict.verdict(), warnings, new HookOutcome())
                : runAfterBatchHooks(runConfig, target, authProfile, firstScenario, created, runEnv, runLegacy, mode,
                        workerResults, raceVerdict.verdict(), warnings);
        if (status == null) {
            status = statusFor(workerResults);
        }
        if (hookOutcome.failed && status == RaceRunStatus.COMPLETED) {
            status = RaceRunStatus.FAILED;
        }
        Verdict verdict = RaceVerdict.worse(raceVerdict.verdict(), hookOutcome.verdict);
        if (!workerResults.isEmpty()) {
            saveAggregate(runConfig, target, status, verdict, raceVerdict, hookOutcome, workerResults, startedAt);
        }
        return new RaceRunResult(idGenerator.newId("race"), runConfig.testCaseId(), status, runConfig.concurrency(),
                runConfig.iterations(), workerResults, warnings, startedAt, Math.max(clock.millis(), startedAt),
                workerResults.isEmpty() ? "" : target.resultId(), verdict);
    }

    /** Saves the whole race as one result: aggregate verdict, one evidence part per worker, then the hooks' evidence. */
    private void saveAggregate(
            RaceRunConfig config,
            ResolvedTarget target,
            RaceRunStatus status,
            Verdict verdict,
            RaceVerdict raceVerdict,
            HookOutcome hookOutcome,
            List<RaceWorkerResult> workerResults,
            long startedAt) {
        List<FlowStepEvidence> parts = target.workerEvidence().stream()
                .sorted(Comparator.comparing(FlowStepEvidence::stepId))
                .toList();
        FlowStepEvidence shown = parts.stream().filter(part -> part.responseStatusCode() > 0).findFirst()
                .orElse(parts.isEmpty() ? null : parts.getFirst());
        long finishedAt = Math.max(clock.millis(), startedAt);
        StringBuilder reason = new StringBuilder("Race of ").append(workerResults.size()).append(" request(s) (")
                .append(config.concurrency()).append(" concurrent x ").append(config.iterations()).append("): ")
                .append(raceVerdict.reason());
        if (!hookOutcome.reason.isBlank()) {
            reason.append(" After batch: ").append(hookOutcome.reason);
        }
        ArrayList<String> resultWarnings = new ArrayList<>(hookOutcome.warnings);
        workerResults.forEach(worker -> worker.warnings().forEach(warning -> {
            if (!resultWarnings.contains(warning)) resultWarnings.add(warning);
        }));
        RunStatus runStatus = switch (status) {
            case INVALID -> RunStatus.INVALID;
            case FAILED -> RunStatus.FAILED;
            default -> RunStatus.COMPLETED;
        };
        repository.saveResult(new AccessTestResult(
                target.resultId(),
                target.testCase().id(),
                runStatus,
                verdict,
                reason.toString(),
                startedAt,
                finishedAt,
                shown == null ? "" : shown.redactedRequestRaw(),
                shown == null ? "" : shown.redactedResponseRaw(),
                resultWarnings));
        repository.saveEvidence(new AccessEvidence(
                target.testCase().id(),
                target.resultId(),
                shown == null ? "" : shown.renderedRequestRaw(),
                shown == null ? "" : shown.redactedRequestRaw(),
                shown == null ? "" : shown.responseRaw(),
                shown == null ? "" : shown.redactedResponseRaw(),
                parts,
                hookOutcome.postChecks,
                hookOutcome.teardowns,
                finishedAt));
    }

    private RaceRunResult dryRun(
            RaceRunConfig config,
            ResolvedTarget target,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            List<String> warnings,
            long startedAt) {
        ArrayList<String> runWarnings = new ArrayList<>(warnings);
        ScenarioPlan dryScenario = dryRunScenario(config, target, runWarnings);
        ArrayList<RaceWorkerResult> results = new ArrayList<>();
        AuthProvider authProvider = providerFor(target.authProfile(), target.workspace());
        if (!isManual(target.authProfile()) && config.authMode() == RaceAuthMode.ENSURE_AUTH_BEFORE_GATE) {
            runWarnings.add("Dry run did not execute auth flows before the race gate.");
        }
        for (int iteration = 1; iteration <= config.iterations(); iteration++) {
            for (int worker = 0; worker < config.concurrency(); worker++) {
                long workerStarted = clock.millis();
                PreparedAccessRequest prepared = requestPreparer.prepare(
                        target.template(),
                        target.authProfile(),
                        authProvider,
                        target.dataProfile().orElse(null),
                        env,
                        dryScenario.scenario(),
                        legacy,
                        mode,
                        runWarnings);
                RunStatus status = prepared.success() ? RunStatus.COMPLETED : RunStatus.INVALID;
                Verdict verdict = prepared.success() ? Verdict.REVIEW : Verdict.ERROR;
                String reason = prepared.success()
                        ? "Dry run rendered race target request; no HTTP request was sent"
                        : "Dry run render failed: " + prepared.reason();
                results.add(new RaceWorkerResult(
                        worker,
                        iteration,
                        status,
                        verdict,
                        0,
                        reason,
                        "",
                        workerStarted,
                        workerStarted,
                        Math.max(clock.millis(), workerStarted),
                        prepared.warnings()));
            }
        }
        RaceRunStatus status = results.stream().anyMatch(result -> result.runStatus() == RunStatus.INVALID)
                ? RaceRunStatus.INVALID
                : RaceRunStatus.COMPLETED;
        return new RaceRunResult(
                idGenerator.newId("race"),
                config.testCaseId(),
                status,
                config.concurrency(),
                config.iterations(),
                results,
                runWarnings,
                startedAt,
                Math.max(clock.millis(), startedAt));
    }

    /**
     * Sets the sender used for single-packet iterations; without one every race uses worker threads.
     *
     * @param sender parallel batch sender, or null
     */
    public void useBatchSender(RaceBatchSender sender) {
        batchSender = sender;
    }

    /**
     * Sets the request throttle's per-host concurrency limit, read at each iteration; workers beyond it wait for a
     * slot in the throttled sender, so such races use worker threads instead of one batch.
     *
     * @param maxConcurrent current limit, 0 = none
     */
    public void useThrottle(java.util.function.IntSupplier maxConcurrent) {
        throttleConcurrency = maxConcurrent == null ? () -> 0 : maxConcurrent;
    }

    /**
     * Sends one iteration as a single parallel batch when the config, the transport and the requests allow it,
     * otherwise through the thread/latch path ({@link #runIteration}).
     */
    private IterationOutcome runSinglePacketIteration(
            RaceRunConfig config,
            ResolvedTarget target,
            AuthProfile authProfile,
            AuthProvider authProvider,
            List<Map<String, String>> workerScenarios,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            int iteration) {
        RaceBatchSender sender = batchSender;
        if (config.sendMode() != RaceSendMode.SINGLE_PACKET || sender == null) {
            return runIteration(config, target, authProfile, authProvider, workerScenarios, env, legacy, mode, iteration);
        }
        String fallback = !config.synchronizeStart() ? "the start is not synchronized"
                : sender.unavailableReason().orElse(null);
        int throttled = throttleConcurrency.getAsInt();
        if (fallback == null && throttled > 0 && throttled < config.concurrency()) {
            fallback = "the request throttle allows " + throttled + " concurrent request(s) per host";
        }
        long iterationStarted = clock.millis();
        ArrayList<PreparedAccessRequest> prepared = new ArrayList<>();
        if (fallback == null) {
            for (int worker = 0; worker < config.concurrency(); worker++) {
                prepared.add(requestPreparer.prepare(target.template(), authProfile, authProvider,
                        target.dataProfile().orElse(null), env, workerScenarios.get(worker), legacy, mode, List.of()));
            }
            if (prepared.stream().allMatch(PreparedAccessRequest::success)
                    && !sameTarget(prepared.stream().map(request -> request.request().orElseThrow()).toList())) {
                fallback = "the workers' requests go to different hosts";
            }
        }
        if (fallback != null) {
            IterationOutcome threads = runIteration(config, target, authProfile, authProvider, workerScenarios, env,
                    legacy, mode, iteration);
            ArrayList<String> warnings = new ArrayList<>(threads.warnings());
            warnings.add("Single-packet send not used (" + fallback + "); workers were released by a start gate.");
            return new IterationOutcome(threads.results(), warnings, threads.invalid(), threads.failed());
        }
        ArrayList<RaceWorkerResult> results = new ArrayList<>();
        if (!prepared.stream().allMatch(PreparedAccessRequest::success)) {
            for (int worker = 0; worker < prepared.size(); worker++) {
                PreparedAccessRequest request = prepared.get(worker);
                long now = Math.max(clock.millis(), iterationStarted);
                results.add(request.success()
                        ? new RaceWorkerResult(worker, iteration, RunStatus.SKIPPED, Verdict.NOT_RUN, 0,
                                "Race worker was not sent because another worker's request could not be rendered.",
                                "", iterationStarted, 0L, now, request.warnings())
                        : new RaceWorkerResult(worker, iteration, RunStatus.INVALID, Verdict.ERROR, 0,
                                "Race target render failed: " + request.reason(), "", iterationStarted, 0L, now,
                                request.warnings()));
            }
            return new IterationOutcome(results, List.of(), true, false);
        }
        ConcurrentLinkedQueue<String> warnings = new ConcurrentLinkedQueue<>();
        warnings.add("Each iteration was sent as one parallel batch through Burp (single packet on HTTP/2).");
        delay(config.preGateDelayMillis(), warnings);
        List<burp.api.montoya.http.message.requests.HttpRequest> requests = prepared.stream()
                .map(request -> requestAdapter.toHttpRequest(request.request().orElseThrow())).toList();
        long releasedAt = clock.millis();
        List<HttpResponse> responses;
        RuntimeException failure = null;
        Future<List<HttpResponse>> batch = null;
        try {
            batch = executorService.submit(() -> sender.sendAll(requests));
            responses = batch.get(config.completionTimeoutMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            batch.cancel(true);
            warnings.add("Race batch exceeded the completion timeout and was cancelled.");
            failure = new IllegalStateException("timed out and was cancelled");
            responses = List.of();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (batch != null) batch.cancel(true);
            failure = new IllegalStateException("race coordinator was interrupted");
            responses = List.of();
        } catch (java.util.concurrent.ExecutionException | RejectedExecutionException exception) {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            failure = new IllegalStateException(cause.getMessage(), cause);
            responses = List.of();
        }
        for (int worker = 0; worker < prepared.size(); worker++) {
            RuntimeException error = failure;
            HttpResponse response = worker < responses.size() ? responses.get(worker) : null;
            results.add(sendWorker(target, prepared.get(worker), worker, iteration, iterationStarted, releasedAt,
                    warnings, () -> {
                        if (error != null) throw error;
                        return response;
                    }));
        }
        boolean failed = results.stream().anyMatch(result -> result.runStatus() == RunStatus.FAILED);
        return new IterationOutcome(results, List.copyOf(warnings), false, failed);
    }

    /** True when every request goes to the same scheme, host and port: one connection can carry them all. */
    static boolean sameTarget(List<StoredRequestTemplate> requests) {
        return requests.stream().map(request -> request.scheme().toLowerCase(java.util.Locale.ROOT) + "://"
                + request.host().toLowerCase(java.util.Locale.ROOT) + ":" + request.port()).distinct().count() <= 1;
    }

    /**
     * Cancels queued workers and interrupts active workers when the extension unloads.
     */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            activeFutures.forEach(future -> future.cancel(true));
            activeFutures.clear();
            executorService.shutdownNow();
        }
    }

    private IterationOutcome runIteration(
            RaceRunConfig config,
            ResolvedTarget target,
            AuthProfile authProfile,
            AuthProvider authProvider,
            List<Map<String, String>> workerScenarios,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            int iteration) {
        CountDownLatch readyLatch = new CountDownLatch(config.concurrency());
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicBoolean abort = new AtomicBoolean(false);
        ConcurrentLinkedQueue<String> warnings = new ConcurrentLinkedQueue<>();
        ArrayList<Future<RaceWorkerResult>> futures = new ArrayList<>();
        for (int worker = 0; worker < config.concurrency(); worker++) {
            int workerIndex = worker;
            Map<String, String> scenario = workerScenarios.get(worker);
            Future<RaceWorkerResult> future;
            try {
                future = executorService.submit(traced(workerTask(
                        config, target, authProfile, authProvider, scenario, env, legacy, mode,
                        iteration, workerIndex, readyLatch, startGate, abort, warnings)));
            } catch (RejectedExecutionException exception) {
                abort.set(true);
                startGate.countDown();
                cancelFutures(futures);
                futures.forEach(activeFutures::remove);
                warnings.add("Race runner closed while workers were being submitted.");
                return new IterationOutcome(List.of(), List.copyOf(warnings), true, true);
            }
            futures.add(future);
            activeFutures.add(future);
        }

        boolean ready;
        try {
            ready = readyLatch.await(config.preparationTimeoutMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            ready = false;
        }
        if (!ready) {
            warnings.add("Race preparation timed out before all workers were ready; no partial race was released.");
            abort.set(true);
        }
        if (!abort.get()) {
            delay(config.preGateDelayMillis(), warnings);
        }
        startGate.countDown();

        ArrayList<RaceWorkerResult> results = new ArrayList<>();
        long completionStartedNanos = System.nanoTime();
        long completionTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(config.completionTimeoutMillis());
        for (int workerIndex = 0; workerIndex < futures.size(); workerIndex++) {
            Future<RaceWorkerResult> future = futures.get(workerIndex);
            try {
                long remainingNanos = completionTimeoutNanos
                        - (System.nanoTime() - completionStartedNanos);
                if (remainingNanos <= 0L) {
                    throw new TimeoutException("race completion deadline elapsed");
                }
                results.add(future.get(remainingNanos, TimeUnit.NANOSECONDS));
            } catch (TimeoutException exception) {
                abort.set(true);
                cancelFutures(futures);
                warnings.add("Race workers exceeded the completion timeout and were cancelled.");
                long now = clock.millis();
                for (int pendingWorker = workerIndex; pendingWorker < futures.size(); pendingWorker++) {
                    results.add(timedOutWorker(pendingWorker, iteration, now));
                }
                break;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                abort.set(true);
                cancelFutures(futures);
                warnings.add("Race coordinator was interrupted; unfinished workers were cancelled.");
                long now = clock.millis();
                for (int pendingWorker = workerIndex; pendingWorker < futures.size(); pendingWorker++) {
                    results.add(timedOutWorker(pendingWorker, iteration, now));
                }
                break;
            } catch (Exception exception) {
                long now = clock.millis();
                results.add(new RaceWorkerResult(
                        -1,
                        iteration,
                        RunStatus.FAILED,
                        Verdict.ERROR,
                        0,
                        "Race worker failed: " + exception.getMessage(),
                        "",
                        now,
                        now,
                        now,
                        List.of()));
            } finally {
                activeFutures.remove(future);
            }
        }
        futures.forEach(activeFutures::remove);
        results.sort(Comparator.comparingInt(RaceWorkerResult::workerIndex));
        boolean invalid = !ready || results.stream().anyMatch(result -> result.runStatus() == RunStatus.INVALID);
        boolean failed = results.stream().anyMatch(result -> result.runStatus() == RunStatus.FAILED);
        return new IterationOutcome(results, List.copyOf(warnings), invalid, failed);
    }

    private void cancelFutures(List<Future<RaceWorkerResult>> futures) {
        futures.forEach(future -> future.cancel(true));
    }

    private RaceWorkerResult timedOutWorker(int workerIndex, int iteration, long now) {
        return new RaceWorkerResult(
                workerIndex,
                iteration,
                RunStatus.FAILED,
                Verdict.ERROR,
                0,
                "Race worker timed out and was cancelled.",
                "",
                now,
                now,
                now,
                List.of());
    }

    /** Carries the run's trace into a worker thread. */
    private static Callable<RaceWorkerResult> traced(Callable<RaceWorkerResult> task) {
        String trace = LogTrace.current();
        return () -> {
            try (LogTrace.Scope scope = LogTrace.open(trace)) {
                return task.call();
            }
        };
    }

    private Callable<RaceWorkerResult> workerTask(
            RaceRunConfig config,
            ResolvedTarget target,
            AuthProfile authProfile,
            AuthProvider authProvider,
            Map<String, String> scenario,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            int iteration,
            int workerIndex,
            CountDownLatch readyLatch,
            CountDownLatch startGate,
            AtomicBoolean abort,
            ConcurrentLinkedQueue<String> runWarnings) {
        return () -> {
            long workerStarted = clock.millis();
            PreparedAccessRequest prepared = requestPreparer.prepare(
                    target.template(),
                    authProfile,
                    authProvider,
                    target.dataProfile().orElse(null),
                    env,
                    scenario,
                    legacy,
                    mode,
                    List.of());
            if (!prepared.success()) {
                abort.set(true);
                readyLatch.countDown();
                long finishedAt = Math.max(clock.millis(), workerStarted);
                return new RaceWorkerResult(
                        workerIndex,
                        iteration,
                        RunStatus.INVALID,
                        Verdict.ERROR,
                        0,
                        "Race target render failed: " + prepared.reason(),
                        "",
                        workerStarted,
                        0L,
                        finishedAt,
                        prepared.warnings());
            }
            readyLatch.countDown();
            if (config.synchronizeStart()) {
                startGate.await();
            }
            long releasedAt = clock.millis();
            if (abort.get()) {
                long finishedAt = Math.max(clock.millis(), workerStarted);
                return new RaceWorkerResult(
                        workerIndex,
                        iteration,
                        RunStatus.SKIPPED,
                        Verdict.NOT_RUN,
                        0,
                        "Race worker was not sent because the batch was aborted before release.",
                        "",
                        workerStarted,
                        releasedAt,
                        finishedAt,
                        prepared.warnings());
            }
            return sendWorker(target, prepared, workerIndex, iteration, workerStarted, releasedAt, runWarnings,
                    () -> httpClient.send(requestAdapter.toHttpRequest(prepared.request().orElseThrow())));
        };
    }

    private RaceWorkerResult sendWorker(
            ResolvedTarget target,
            PreparedAccessRequest prepared,
            int workerIndex,
            int iteration,
            long workerStarted,
            long releasedAt,
            ConcurrentLinkedQueue<String> runWarnings,
            java.util.function.Supplier<HttpResponse> send) {
        try {
            HttpResponse response = send.get();
            if (response == null) {
                throw new IllegalStateException("HTTP client returned no response");
            }
            String rawResponse = rawResponse(response);
            int statusCode = response.statusCode();
            EvaluationResult evaluation = evaluator.evaluate(
                    target.testCase().expected(),
                    statusCode,
                    rawResponse,
                    evaluationProfile(target.testCase(), target.workspace()).orElse(null));
            long finishedAt = Math.max(clock.millis(), workerStarted);
            List<String> resultWarnings = warnings(prepared.warnings(), evaluation.warnings());
            target.workerEvidence().add(workerEvidence(prepared.rawRequest(), rawResponse, statusCode, true,
                    evaluation.verdict() + " - " + evaluation.reason(), workerIndex, iteration, finishedAt));
            return new RaceWorkerResult(
                    workerIndex,
                    iteration,
                    RunStatus.COMPLETED,
                    evaluation.verdict(),
                    statusCode,
                    evaluation.reason(),
                    target.resultId(),
                    workerStarted,
                    releasedAt,
                    finishedAt,
                    resultWarnings);
        } catch (RuntimeException exception) {
            long finishedAt = Math.max(clock.millis(), workerStarted);
            String reason = "Race worker request failed: " + exception.getMessage();
            CorestraLog.warn(CorestraLog.Area.ACCESS, target.testCase().name(), "Race worker " + (workerIndex + 1)
                    + " (iteration " + iteration + ") request failed", CorestraLog.describe(exception));
            target.workerEvidence().add(workerEvidence(prepared.rawRequest(), "", 0, false, reason,
                    workerIndex, iteration, finishedAt));
            runWarnings.add(reason);
            return new RaceWorkerResult(
                    workerIndex,
                    iteration,
                    RunStatus.FAILED,
                    Verdict.ERROR,
                    0,
                    reason,
                    target.resultId(),
                    workerStarted,
                    releasedAt,
                    finishedAt,
                    prepared.warnings());
        }
    }

    /** One worker's request/response as an evidence part; ids sort by iteration, then worker. */
    private FlowStepEvidence workerEvidence(String rawRequest, String rawResponse, int statusCode, boolean success,
                                            String reason, int workerIndex, int iteration, long capturedAt) {
        return new FlowStepEvidence(
                String.format(java.util.Locale.ROOT, "race-%03d-%03d", iteration, workerIndex),
                "Worker " + (workerIndex + 1) + " · iteration " + iteration,
                true,
                redactionService.redactHttpMessage(rawRequest),
                rawResponse.isEmpty() ? "" : redactionService.redactHttpMessage(rawResponse),
                statusCode,
                success,
                reason,
                capturedAt,
                rawRequest,
                rawResponse);
    }

    private Optional<ResolvedTarget> resolveTarget(RaceRunConfig config, AccessWorkspace snapshot, long startedAt) {
        AccessTestCase testCase = snapshot.testCases().get(config.testCaseId());
        if (testCase == null) {
            return Optional.empty();
        }
        AccessRequestTemplate template = snapshot.templates().get(testCase.templateId());
        AuthProfile authProfile = snapshot.authProfiles().get(testCase.target().targetAuthProfileId());
        DataProfile dataProfile = testCase.target().dataProfileId().isBlank()
                ? null
                : snapshot.dataProfiles().get(testCase.target().dataProfileId());
        String archived = snapshot.archivedReason(testCase.target().targetAuthProfileId());
        if (template == null || authProfile == null || !archived.isEmpty()
                || (!testCase.target().dataProfileId().isBlank() && dataProfile == null)) {
            AccessTestResult result = new AccessTestResult(
                    idGenerator.newId("result"),
                    testCase.id(),
                    RunStatus.INVALID,
                    Verdict.ERROR,
                    !archived.isEmpty() ? "Not run: " + archived : "Race run could not resolve template, auth profile, or data profile.",
                    startedAt,
                    Math.max(clock.millis(), startedAt),
                    "",
                    "",
                    List.of());
            repository.saveResult(result);
            return Optional.empty();
        }
        return Optional.of(new ResolvedTarget(snapshot, testCase, template, authProfile, Optional.ofNullable(dataProfile),
                idGenerator.newId("result"), new ConcurrentLinkedQueue<>()));
    }

    private Optional<AuthProfile> ensureAuthBeforeGate(
            RaceRunConfig config,
            ResolvedTarget target,
            Map<String, String> env,
            RenderMode mode,
            List<String> warnings) {
        AuthProfile authProfile = target.authProfile();
        if (config.authMode() == RaceAuthMode.SHARED_AUTH_PROFILE_STATE || isManual(authProfile)) {
            return Optional.of(authProfile);
        }
        if (authManager == null) {
            warnings.add("Auth manager is not configured; race used the current auth profile state.");
            return Optional.of(authProfile);
        }
        AuthEnsureResult ensureResult = authManager.ensureAuth(
                authProfile.id(),
                target.testCase().target().environmentId(),
                env,
                mode);
        warnings.addAll(ensureResult.warnings());
        if (ensureResult.failed()) {
            warnings.add("Auth ensure failed before race gate: " + ensureResult.reason());
            return Optional.empty();
        }
        return ensureResult.updatedProfile().or(() -> Optional.of(authProfile));
    }

    private Optional<ScenarioPlan> sharedScenario(
            RaceRunConfig config,
            ResolvedTarget target,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            List<String> warnings,
            List<Map<String, String>> created) {
        if (config.scenarioMode() != RaceScenarioMode.REUSE_SINGLE_SCENARIO) {
            return Optional.of(new ScenarioPlan(Map.of(), List.of()));
        }
        ScenarioPrepare prepare = prepareScenario(target, env, legacy, mode, warnings, created);
        if (prepare.failedFlag()) {
            return Optional.empty();
        }
        return Optional.of(new ScenarioPlan(prepare.scenario(), repeatScenario(prepare.scenario(), config.concurrency())));
    }

    private Optional<ScenarioPlan> scenariosForIteration(
            RaceRunConfig config,
            ResolvedTarget target,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            ScenarioPlan sharedScenario,
            int iteration,
            List<String> warnings,
            List<Map<String, String>> created) {
        if (config.scenarioMode() == RaceScenarioMode.REUSE_SINGLE_SCENARIO) {
            return Optional.of(sharedScenario);
        }
        ArrayList<Map<String, String>> workerScenarios = new ArrayList<>();
        for (int worker = 0; worker < config.concurrency(); worker++) {
            ScenarioPrepare prepare = prepareScenario(target, env, legacy, mode, warnings, created);
            if (prepare.failedFlag()) {
                return Optional.empty();
            }
            workerScenarios.add(prepare.scenario());
        }
        if (config.scenarioMode() == RaceScenarioMode.FRESH_SCENARIO_PER_WORKER && iteration > 1) {
            warnings.add("FRESH_SCENARIO_PER_WORKER currently prepares scenarios at each iteration boundary.");
        }
        return Optional.of(new ScenarioPlan(workerScenarios.getFirst(), List.copyOf(workerScenarios)));
    }

    private ScenarioPrepare prepareScenario(
            ResolvedTarget target,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            List<String> warnings,
            List<Map<String, String>> created) {
        AccessTestCase testCase = target.testCase();
        if (testCase.setup().mode() == SetupMode.NONE) {
            if (testCase.target().scenarioInstanceId().isBlank()) {
                return ScenarioPrepare.success(Map.of());
            }
            ScenarioInstance instance = target.workspace().scenarios().get(testCase.target().scenarioInstanceId());
            if (instance == null) {
                warnings.add("Race scenario not found: " + testCase.target().scenarioInstanceId());
                return ScenarioPrepare.failed();
            }
            return ScenarioPrepare.success(instance.toVariableMap());
        }
        if (scenarios == null) {
            warnings.add("Scenario setup is required but ScenarioManager is not configured; no race requests were sent.");
            return ScenarioPrepare.failed();
        }
        ScenarioPreparationResult result = scenarios.prepare(testCase, target.workspace(), env, legacy, mode);
        warnings.addAll(result.warnings());
        if (result.failed()) {
            warnings.add("Scenario preparation failed before race gate: " + result.reason());
            return ScenarioPrepare.failed();
        }
        Map<String, String> scenario = result.scenario().map(ScenarioInstance::toVariableMap).orElseGet(Map::of);
        created.add(scenario);
        return ScenarioPrepare.success(scenario);
    }

    private ScenarioPlan dryRunScenario(RaceRunConfig config, ResolvedTarget target, List<String> warnings) {
        AccessTestCase testCase = target.testCase();
        if (testCase.setup().mode() == SetupMode.NONE && !testCase.target().scenarioInstanceId().isBlank()) {
            ScenarioInstance instance = target.workspace().scenarios().get(testCase.target().scenarioInstanceId());
            if (instance == null) {
                warnings.add("Dry run could not find reusable scenario: " + testCase.target().scenarioInstanceId());
                return new ScenarioPlan(Map.of(), repeatScenario(Map.of(), config.concurrency()));
            }
            return new ScenarioPlan(instance.toVariableMap(), repeatScenario(instance.toVariableMap(), config.concurrency()));
        }
        if (testCase.setup().mode() == SetupMode.REUSE_SCENARIO) {
            ScenarioInstance instance = target.workspace().scenarios().get(testCase.target().scenarioInstanceId());
            if (instance == null) {
                warnings.add("Dry run requires a reusable scenario; setup was not executed.");
                return new ScenarioPlan(Map.of(), repeatScenario(Map.of(), config.concurrency()));
            }
            return new ScenarioPlan(instance.toVariableMap(), repeatScenario(instance.toVariableMap(), config.concurrency()));
        }
        if (testCase.setup().mode() != SetupMode.NONE) {
            warnings.add("Setup execution is required to produce scenario variables; dry-run did not execute setup.");
        }
        return new ScenarioPlan(Map.of(), repeatScenario(Map.of(), config.concurrency()));
    }

    private HookOutcome runAfterBatchHooks(
            RaceRunConfig config,
            ResolvedTarget target,
            AuthProfile authProfile,
            Map<String, String> firstScenario,
            List<Map<String, String>> created,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            List<RaceWorkerResult> workerResults,
            Verdict batchVerdict,
            List<String> warnings) {
        HookOutcome outcome = new HookOutcome();
        boolean runPostChecks = config.runPostChecksAfterBatch()
                && target.testCase().postChecks().stream().anyMatch(dev.nquangit.corestra.access.postcheck.PostCheckRequest::enabled);
        boolean runTeardown = teardownRequested(config, target);
        if (!runPostChecks && !runTeardown) {
            return outcome;
        }
        if (hooks == null) {
            warnings.add("After-batch hooks were requested but SingleAccessTestRunner is not configured.");
            return outcome;
        }
        runHook(target, authProfile, firstScenario, runPostChecks, runTeardown, env, legacy, mode, workerResults,
                batchVerdict, warnings, outcome);
        // The first created scenario is firstScenario (handled above); FRESH modes created one per worker.
        return teardownCreated(config, target, authProfile, created, 1, env, legacy, mode, workerResults,
                batchVerdict, warnings, outcome);
    }

    /** Tears down created scenarios from index {@code from} on, without post-checks. */
    private HookOutcome teardownCreated(
            RaceRunConfig config,
            ResolvedTarget target,
            AuthProfile authProfile,
            List<Map<String, String>> created,
            int from,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            List<RaceWorkerResult> workerResults,
            Verdict batchVerdict,
            List<String> warnings,
            HookOutcome outcome) {
        if (!teardownRequested(config, target) || created.size() <= from) {
            return outcome;
        }
        if (hooks == null) {
            warnings.add("Teardown was requested but SingleAccessTestRunner is not configured; "
                    + (created.size() - from) + " scenario(s) were not torn down.");
            return outcome;
        }
        for (int index = from; index < created.size(); index++) {
            runHook(target, authProfile, created.get(index), false, true, env, legacy, mode, workerResults,
                    batchVerdict, warnings, outcome);
        }
        return outcome;
    }

    private static boolean teardownRequested(RaceRunConfig config, ResolvedTarget target) {
        return config.runTeardownAfterBatch()
                && target.testCase().teardown().mode() != dev.nquangit.corestra.access.teardown.TeardownMode.NONE;
    }

    private void runHook(
            ResolvedTarget target,
            AuthProfile authProfile,
            Map<String, String> scenario,
            boolean runPostChecks,
            boolean runTeardown,
            Map<String, String> env,
            Map<String, String> legacy,
            RenderMode mode,
            List<RaceWorkerResult> workerResults,
            Verdict batchVerdict,
            List<String> warnings,
            HookOutcome outcome) {
        AccessRunResult hookResult;
        try {
            hookResult = hooks.run(target.testCase(), target.workspace(), authProfile,
                    target.dataProfile().orElse(null), env, scenario, legacy, mode, runPostChecks, runTeardown,
                    workerResults.stream().anyMatch(result -> result.runStatus() == RunStatus.FAILED)
                            ? RunStatus.FAILED
                            : RunStatus.COMPLETED,
                    batchVerdict);
        } catch (RuntimeException failure) {
            // One failing teardown must not stop the other scenarios from being torn down.
            CorestraLog.warn(CorestraLog.Area.ACCESS, target.testCase().name(), "Race after-batch hooks failed",
                    CorestraLog.describe(failure));
            warnings.add("After-batch hooks failed: " + failure.getMessage());
            outcome.failed = true;
            outcome.verdict = RaceVerdict.worse(outcome.verdict, Verdict.ERROR);
            return;
        }
        AccessTestResult result = hookResult.result();
        outcome.verdict = RaceVerdict.worse(outcome.verdict, result.verdict());
        outcome.failed |= result.runStatus() == RunStatus.FAILED;
        if (!result.reason().isBlank()) {
            outcome.reason = outcome.reason.isBlank() ? result.reason() : outcome.reason + "; " + result.reason();
        }
        outcome.warnings.addAll(result.warnings());
        hookResult.evidence().ifPresent(evidence -> {
            outcome.postChecks.addAll(evidence.postCheckEvidence());
            outcome.teardowns.addAll(evidence.teardownEvidence());
        });
        warnings.add("After-batch hooks result: " + result.runStatus()
                + " / " + result.verdict() + " - " + result.reason());
        warnings.addAll(result.warnings());
    }

    /** What the post-check and teardown runs of one race added up to. */
    private static final class HookOutcome {
        private Verdict verdict = Verdict.NOT_RUN;
        private boolean failed;
        private String reason = "";
        private final List<String> warnings = new ArrayList<>();
        private final List<PostCheckEvidence> postChecks = new ArrayList<>();
        private final List<TeardownEvidence> teardowns = new ArrayList<>();
    }

    private List<String> safetyWarnings(RaceRunConfig config, ResolvedTarget target) {
        ArrayList<String> warnings = new ArrayList<>();
        if (target.template().operationMetadata().stateChanging()
                || target.template().operationMetadata().operationType() == OperationType.STATE_CHANGING) {
            warnings.add("Race target is marked state-changing; use only in authorized environments.");
        }
        if (target.template().operationMetadata().consumable()
                || target.template().operationMetadata().operationType() == OperationType.CONSUMABLE) {
            warnings.add("Race target is marked consumable; shared scenario values may be one-time-use.");
        }
        if (config.scenarioMode() == RaceScenarioMode.REUSE_SINGLE_SCENARIO
                && target.testCase().setup().mode() != SetupMode.NONE) {
            warnings.add("All workers will share one prepared scenario.");
        }
        if (target.testCase().teardown().mode() == dev.nquangit.corestra.access.teardown.TeardownMode.NONE) {
            warnings.add("Selected row has no teardown configured.");
        }
        if (target.testCase().postChecks().stream().noneMatch(dev.nquangit.corestra.access.postcheck.PostCheckRequest::enabled)) {
            warnings.add("Selected row has no enabled post-checks.");
        }
        if (config.concurrency() >= 5) {
            warnings.add("Concurrency is high for the conservative PR 20 race helper.");
        }
        return warnings;
    }

    private RaceRunResult invalid(RaceRunConfig config, long startedAt, List<String> warnings) {
        return new RaceRunResult(
                idGenerator.newId("race"),
                config.testCaseId(),
                RaceRunStatus.INVALID,
                config.concurrency(),
                config.iterations(),
                List.of(),
                warnings,
                startedAt,
                Math.max(clock.millis(), startedAt));
    }

    private RaceRunStatus statusFor(List<RaceWorkerResult> results) {
        if (results.stream().anyMatch(result -> result.runStatus() == RunStatus.FAILED)) {
            return RaceRunStatus.FAILED;
        }
        if (results.stream().anyMatch(result -> result.runStatus() == RunStatus.INVALID)) {
            return RaceRunStatus.INVALID;
        }
        return RaceRunStatus.COMPLETED;
    }

    private AuthProvider providerFor(AuthProfile authProfile, AccessWorkspace workspace) {
        if (authProfile != null && authProfile.anonymous()) return workspace.authProviders().get(authProfile.anonymousOf());
        if (authProfile == null || isManual(authProfile)) {
            return null;
        }
        return workspace.authProviders().get(authProfile.providerId());
    }

    private Optional<EvaluationProfile> evaluationProfile(AccessTestCase testCase, AccessWorkspace workspace) {
        return testCase.evaluationProfileId().isBlank()
                ? Optional.empty()
                : Optional.ofNullable(workspace.evaluationProfiles().get(testCase.evaluationProfileId()));
    }

    private void delay(long millis, ConcurrentLinkedQueue<String> warnings) {
        if (millis <= 0L) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            warnings.add("Race delay was interrupted.");
        }
    }

    private void delay(long millis, List<String> warnings) {
        if (millis <= 0L) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            warnings.add("Race delay was interrupted.");
        }
    }

    private static List<Map<String, String>> repeatScenario(Map<String, String> scenario, int count) {
        ArrayList<Map<String, String>> scenarios = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            scenarios.add(Map.copyOf(Objects.requireNonNullElse(scenario, Map.of())));
        }
        return List.copyOf(scenarios);
    }

    @SafeVarargs
    private static List<String> warnings(List<String>... groups) {
        ArrayList<String> values = new ArrayList<>();
        for (List<String> group : groups) {
            if (group != null) {
                values.addAll(group);
            }
        }
        return List.copyOf(values);
    }

    private static boolean isManual(AuthProfile authProfile) {
        return authProfile.manualAuth(); // manual and Anonymous profiles never log in
    }

    private static String rawResponse(HttpResponse response) {
        StringBuilder raw = new StringBuilder();
        raw.append(response.httpVersion()).append(' ')
                .append(response.statusCode()).append(' ')
                .append(response.reasonPhrase()).append('\n');
        for (HttpHeader header : response.headers()) {
            raw.append(header).append('\n');
        }
        raw.append('\n');
        raw.append(response.bodyToString());
        return raw.toString();
    }

    private record ResolvedTarget(
            AccessWorkspace workspace,
            AccessTestCase testCase,
            AccessRequestTemplate template,
            AuthProfile authProfile,
            Optional<DataProfile> dataProfile,
            String resultId,
            ConcurrentLinkedQueue<FlowStepEvidence> workerEvidence) {
        private ResolvedTarget {
            workspace = Objects.requireNonNull(workspace, "workspace");
            testCase = Objects.requireNonNull(testCase, "testCase");
            template = Objects.requireNonNull(template, "template");
            authProfile = Objects.requireNonNull(authProfile, "authProfile");
            dataProfile = Objects.requireNonNull(dataProfile, "dataProfile");
        }
    }

    private record ScenarioPrepare(Map<String, String> scenario, boolean failedFlag) {
        private ScenarioPrepare {
            scenario = Map.copyOf(Objects.requireNonNullElse(scenario, Map.of()));
        }

        private static ScenarioPrepare success(Map<String, String> scenario) {
            return new ScenarioPrepare(scenario, false);
        }

        private static ScenarioPrepare failed() {
            return new ScenarioPrepare(Map.of(), true);
        }
    }

    private record ScenarioPlan(Map<String, String> scenario, List<Map<String, String>> workerScenarios) {
        private ScenarioPlan {
            scenario = Map.copyOf(Objects.requireNonNullElse(scenario, Map.of()));
            workerScenarios = List.copyOf(Objects.requireNonNullElse(workerScenarios, List.of()));
        }
    }

    private record IterationOutcome(
            List<RaceWorkerResult> results,
            List<String> warnings,
            boolean invalid,
            boolean failed) {
        private IterationOutcome {
            results = List.copyOf(Objects.requireNonNullElse(results, List.of()));
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
        }
    }
}
