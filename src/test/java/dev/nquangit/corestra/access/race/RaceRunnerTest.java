package dev.nquangit.corestra.access.race;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.BasicResultEvaluator;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertion;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionType;
import dev.nquangit.corestra.access.postcheck.PostCheckAuthBinding;
import dev.nquangit.corestra.access.postcheck.PostCheckRequest;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.runner.AccessRunResult;
import dev.nquangit.corestra.access.scenario.ScenarioManager;
import dev.nquangit.corestra.access.scenario.ScenarioPreparationResult;
import dev.nquangit.corestra.access.teardown.TeardownConfig;
import dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer;
import dev.nquangit.corestra.access.runner.ManualAuthApplier;
import dev.nquangit.corestra.access.runner.SingleAccessTestRunner;
import dev.nquangit.corestra.access.runner.StoredRequestHttpRequestAdapter;
import dev.nquangit.corestra.access.scenario.ScenarioInstance;
import dev.nquangit.corestra.access.scenario.ScenarioVariable;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.ScopedVariableRef;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.variable.VariableScope;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.integration.HttpClient;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RaceRunnerTest {
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC);

    @Test
    void closingRunnerStopsWorkerExecutor() {
        InMemoryAccessRepository repository = repository(template("/accounts/{{data.accountId}}",
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId"))), testCase(List.of()));
        try (Harness harness = harness(repository, new CountingHttpClient(200), false)) {
            harness.runner.close();
            harness.runner.close();
            assertTrue(harness.executor.isShutdown());
            RaceRunResult result = harness.runner.run(
                    RaceRunConfig.defaults("case-1"), Map.of(), Map.of(), RenderMode.STRICT);
            assertEquals(RaceRunStatus.INVALID, result.status());
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("closed")));
        }
    }

    @Test
    void dryRunSendsZeroHttpRequests() {
        InMemoryAccessRepository repository = repository(template("/accounts/{{data.accountId}}",
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId"))), testCase(List.of()));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, false)) {
            RaceRunResult result = harness.runner.run(
                    RaceRunConfig.defaults("case-1").withDryRun(true),
                    Map.of(),
                    Map.of(),
                    RenderMode.STRICT);

            assertEquals(RaceRunStatus.COMPLETED, result.status());
            assertEquals(2, result.workerResults().size());
            assertEquals(0, httpClient.count());
            assertTrue(result.workerResults().stream().allMatch(worker -> worker.reason().contains("Dry run")));
        }
    }

    @Test
    void concurrencyTwoSendsTwoTargetRequestsThroughGate() {
        InMemoryAccessRepository repository = repository(template("/accounts/{{data.accountId}}",
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId"))), testCase(List.of()));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, false)) {
            RaceRunResult result = harness.runner.run(
                    RaceRunConfig.defaults("case-1"),
                    Map.of(),
                    Map.of(),
                    RenderMode.STRICT);

            assertEquals(RaceRunStatus.COMPLETED, result.status());
            assertEquals(2, httpClient.count());
            assertEquals(2, result.workerResults().size());
            assertTrue(result.workerResults().stream().allMatch(worker -> worker.releasedAtEpochMillis() > 0L));
            assertEquals(1, repository.results().size());
            assertEquals(1, repository.evidence().size());
        }
    }

    @Test
    void raceSavesOneAggregateResultWithEveryWorkerAsEvidence() {
        InMemoryAccessRepository repository = repository(template("/accounts/{{data.accountId}}",
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId"))), testCase(List.of()));
        try (Harness harness = harness(repository, new CountingHttpClient(200), false)) {
            RaceRunResult result = harness.runner.run(config(3, 2), Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(1, repository.results().size());
            AccessTestResult saved = repository.results().getFirst();
            assertEquals(saved.id(), result.resultId());
            assertTrue(result.workerResults().stream().allMatch(worker -> worker.resultId().equals(saved.id())));
            AccessEvidence evidence = repository.evidenceByResultId(saved.id()).orElseThrow();
            assertEquals(6, evidence.flowStepEvidence().size());
            assertTrue(evidence.flowStepEvidence().stream().allMatch(step -> step.responseStatusCode() == 200
                    && step.responseRaw().contains("\"ok\":true")));
            assertEquals(Verdict.OK, saved.verdict());
            assertEquals(Verdict.OK, result.verdict());
        }
    }

    @Test
    void atMostOneSuccessFlagsRaceWhenEveryWorkerSucceeds() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), testCase(List.of()));
        try (Harness harness = harness(repository, new CountingHttpClient(200), false)) {
            RaceRunResult result = harness.runner.run(config(3, 1).withMaxSuccesses(1),
                    Map.of(), Map.of(), RenderMode.STRICT);

            AccessTestResult saved = repository.results().getFirst();
            assertEquals(Verdict.SUSPICIOUS, saved.verdict());
            assertEquals(Verdict.SUSPICIOUS, result.verdict());
            assertTrue(saved.reason().contains("3 of 3"), saved.reason());
        }
    }

    @Test
    void atMostOneSuccessPassesWhenOnlyOneWorkerSucceeds() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), testCase(List.of()));
        try (Harness harness = harness(repository, new FirstSucceedsHttpClient(), false)) {
            RaceRunResult result = harness.runner.run(config(3, 1).withMaxSuccesses(1),
                    Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(Verdict.OK, result.verdict());
            assertEquals(Verdict.OK, repository.results().getFirst().verdict());
        }
    }

    @Test
    void freshScenarioPerWorkerTearsDownEveryCreatedScenario() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), setupRow());
        RecordingHooks hooks = new RecordingHooks();
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, new NumberedScenarios(99), hooks)) {
            RaceRunResult result = harness.runner.run(new RaceRunConfig("case-1", 2, 1, true, 0L, 0L, 10_000L,
                    RaceScenarioMode.FRESH_SCENARIO_PER_WORKER, RaceAuthMode.ENSURE_AUTH_BEFORE_GATE,
                    false, true, true, false), Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(RaceRunStatus.COMPLETED, result.status());
            assertEquals(List.of("s1", "s2"), hooks.scenarios());
            assertEquals(List.of(false, false), hooks.postChecks()); // the row has no post-checks
            assertEquals(List.of(true, true), hooks.teardowns());
            assertEquals(1, repository.results().size());
            assertEquals(2, repository.evidenceByResultId(result.resultId()).orElseThrow().teardownEvidence().size());
        }
    }

    @Test
    void failedScenarioPreparationStillTearsDownScenariosAlreadyCreated() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), setupRow());
        RecordingHooks hooks = new RecordingHooks();
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, new NumberedScenarios(1), hooks)) {
            RaceRunResult result = harness.runner.run(new RaceRunConfig("case-1", 2, 1, true, 0L, 0L, 10_000L,
                    RaceScenarioMode.FRESH_SCENARIO_PER_ITERATION, RaceAuthMode.ENSURE_AUTH_BEFORE_GATE,
                    false, true, true, false), Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(RaceRunStatus.INVALID, result.status());
            assertEquals(0, httpClient.count());
            assertEquals(List.of("s1"), hooks.scenarios());
            assertEquals(List.of(false), hooks.postChecks());
            assertEquals(List.of(true), hooks.teardowns());
        }
    }

    @Test
    void completionTimeoutCancelsWorkersInsteadOfBlockingCoordinatorForever() {
        InMemoryAccessRepository repository = repository(template("/accounts/{{data.accountId}}",
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId"))), testCase(List.of()));
        BlockingHttpClient httpClient = new BlockingHttpClient();
        RaceRunConfig config = new RaceRunConfig(
                "case-1", 2, 1, true, 0L, 0L, 1_000L,
                RaceScenarioMode.REUSE_SINGLE_SCENARIO, RaceAuthMode.ENSURE_AUTH_BEFORE_GATE,
                false, false, false, false, 50L);

        try (Harness harness = harness(repository, httpClient, false)) {
            RaceRunResult result = harness.runner.run(config, Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(RaceRunStatus.FAILED, result.status());
            assertEquals(2, result.workerResults().size());
            assertTrue(result.workerResults().stream()
                    .allMatch(worker -> worker.reason().contains("timed out")));
            assertTrue(result.warnings().stream()
                    .anyMatch(warning -> warning.contains("completion timeout")));
        }
    }

    @Test
    void setupRequiredWithoutScenarioManagerPreventsAllSends() {
        AccessTestCase row = new AccessTestCase(
                "case-1",
                "Race row",
                "template-1",
                "flow-1",
                "step-1",
                new dev.nquangit.corestra.access.matrix.SetupConfig(
                        dev.nquangit.corestra.access.matrix.SetupMode.RUN_PREFIX,
                        "flow-setup",
                        "target-step",
                        "",
                        dev.nquangit.corestra.access.matrix.SetupAuthBinding.DATA_OWNER,
                        dev.nquangit.corestra.access.matrix.ScenarioPolicy.FRESH_PER_TEST),
                new TargetBinding("auth-1", "data-1", "", ""),
                ExpectedResult.ALLOW,
                "",
                List.of(),
                List.of(),
                true,
                RunStatus.PENDING,
                0L);
        InMemoryAccessRepository repository = repository(template("/accounts/{{data.accountId}}",
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId"))), row);
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, false)) {
            RaceRunResult result = harness.runner.run(
                    RaceRunConfig.defaults("case-1"),
                    Map.of(),
                    Map.of(),
                    RenderMode.STRICT);

            assertEquals(RaceRunStatus.INVALID, result.status());
            assertEquals(0, httpClient.count());
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("ScenarioManager")));
        }
    }

    @Test
    void reuseSingleScenarioUsesSameScenarioValueForAllWorkers() {
        AccessRequestTemplate template = template(
                "/confirm/{{scenario.confirmToken}}",
                Set.of(new ScopedVariableRef(VariableScope.SCENARIO, "confirmToken")));
        AccessTestCase row = new AccessTestCase(
                "case-1",
                "Race row",
                "template-1",
                "flow-1",
                "step-1",
                SetupConfig.none(),
                new TargetBinding("auth-1", "data-1", "", "scenario-1"),
                ExpectedResult.ALLOW,
                "",
                List.of(),
                List.of(),
                true,
                RunStatus.PENDING,
                0L);
        InMemoryAccessRepository repository = repository(template, row);
        repository.saveScenario(new ScenarioInstance(
                "scenario-1",
                "Confirm scenario",
                "data-1",
                Map.of("confirmToken", new ScenarioVariable(
                        "confirmToken",
                        "token-123",
                        1000L,
                        0L,
                        true,
                        false,
                        "flow-1",
                        "step-setup",
                        "data-1")),
                dev.nquangit.corestra.access.matrix.ScenarioPolicy.REUSE_EXISTING,
                1000L,
                false,
                "flow-1",
                "step-setup"));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, false)) {
            RaceRunResult result = harness.runner.run(
                    RaceRunConfig.defaults("case-1"),
                    Map.of(),
                    Map.of(),
                    RenderMode.STRICT);

            assertEquals(RaceRunStatus.COMPLETED, result.status());
            assertEquals(2, httpClient.count());
            assertTrue(httpClient.request(0).contains("/confirm/token-123"));
            assertTrue(httpClient.request(1).contains("/confirm/token-123"));
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("consumable")
                    || warning.contains("Selected row has no teardown")));
        }
    }

    @Test
    void postChecksRunOnceAfterBatch() {
        PostCheckRequest postCheck = new PostCheckRequest(
                "post-1",
                "Status check",
                true,
                "template-post",
                "",
                PostCheckAuthBinding.TARGET_ACTOR,
                "",
                "",
                List.of(new PostCheckAssertion(
                        "assert-1",
                        "Status 200",
                        true,
                        PostCheckAssertionType.STATUS_CODE,
                        "",
                        "200",
                        false)));
        InMemoryAccessRepository repository = repository(template("/accounts/{{data.accountId}}",
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId"))), testCase(List.of(postCheck)));
        repository.saveTemplate(new AccessRequestTemplate(
                "template-post",
                "Post-check",
                new StoredRequestTemplate("GET", "https", "example.test", 443,
                        "/accounts/{{data.accountId}}/audit", List.of(), ""),
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId")),
                OperationMetadata.unknown(),
                "flow-1",
                "step-post",
                "hash-post",
                true));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, true)) {
            RaceRunResult result = harness.runner.run(
                    RaceRunConfig.defaults("case-1"),
                    Map.of(),
                    Map.of(),
                    RenderMode.STRICT);

            assertEquals(RaceRunStatus.COMPLETED, result.status());
            assertEquals(3, httpClient.count());
            assertEquals(1, repository.results().size());
            AccessEvidence evidence = repository.evidenceByResultId(result.resultId()).orElseThrow();
            assertEquals(1, evidence.postCheckEvidence().size());
            assertEquals(2, evidence.flowStepEvidence().size());
        }
    }

    @Test
    void stateChangingTemplateProducesWarning() {
        AccessRequestTemplate template = new AccessRequestTemplate(
                "template-1",
                "Transfer",
                new StoredRequestTemplate("POST", "https", "example.test", 443, "/transfer", List.of(), ""),
                Set.of(),
                new OperationMetadata(dev.nquangit.corestra.access.template.OperationType.STATE_CHANGING,
                        true,
                        false,
                        "transfer"),
                "flow-1",
                "step-1",
                "hash-1",
                true);
        InMemoryAccessRepository repository = repository(template, testCase(List.of()));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, false)) {
            RaceRunResult result = harness.runner.run(
                    RaceRunConfig.defaults("case-1").withDryRun(true),
                    Map.of(),
                    Map.of(),
                    RenderMode.STRICT);

            assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("state-changing")));
            assertEquals(0, httpClient.count());
        }
    }

    private static RaceRunConfig config(int concurrency, int iterations) {
        return new RaceRunConfig("case-1", concurrency, iterations, true, 0L, 0L, 10_000L,
                RaceScenarioMode.REUSE_SINGLE_SCENARIO, RaceAuthMode.ENSURE_AUTH_BEFORE_GATE,
                false, false, false, false);
    }

    private static AccessTestCase setupRow() {
        return new AccessTestCase("case-1", "Race row", "template-1", "flow-1", "step-1",
                new SetupConfig(dev.nquangit.corestra.access.matrix.SetupMode.RUN_PREFIX, "flow-setup", "target-step", "",
                        dev.nquangit.corestra.access.matrix.SetupAuthBinding.DATA_OWNER,
                        dev.nquangit.corestra.access.matrix.ScenarioPolicy.FRESH_PER_TEST),
                new TargetBinding("auth-1", "data-1", "", ""), ExpectedResult.ALLOW, "", List.of(), List.of(),
                TeardownConfig.runFlow("flow-teardown"), true, RunStatus.PENDING, 0L);
    }

    /** Hands out scenarios s1, s2, ... and fails once {@code limit} were created. */
    private static final class NumberedScenarios implements RaceRunner.ScenarioPreparer {
        private final int limit;
        private final AtomicInteger created = new AtomicInteger();

        NumberedScenarios(int limit) {
            this.limit = limit;
        }

        @Override
        public ScenarioPreparationResult prepare(AccessTestCase testCase, AccessWorkspace workspace,
                                                 Map<String, String> env, Map<String, String> legacy, RenderMode mode) {
            if (created.get() >= limit) return ScenarioPreparationResult.failed("setup failed", List.of());
            String name = "s" + created.incrementAndGet();
            return ScenarioPreparationResult.success(Optional.of(new ScenarioInstance(name, name, "data-1",
                    Map.of("name", new ScenarioVariable("name", name, 1000L, 0L, true, false, "flow-setup", "s", "data-1")),
                    dev.nquangit.corestra.access.matrix.ScenarioPolicy.FRESH_PER_TEST, 1000L, false, "flow-setup", "s")),
                    "", List.of());
        }
    }

    private static final class RecordingHooks implements RaceRunner.AfterBatchHooks {
        private final List<String> scenarios = new ArrayList<>();
        private final List<Boolean> postChecks = new ArrayList<>();
        private final List<Boolean> teardowns = new ArrayList<>();

        @Override
        public AccessRunResult run(AccessTestCase testCase, AccessWorkspace workspace, AuthProfile authProfile,
                                   DataProfile dataProfile, Map<String, String> env, Map<String, String> scenario,
                                   Map<String, String> legacy, RenderMode mode, boolean runPostChecks,
                                   boolean runTeardown, RunStatus batchStatus, Verdict batchVerdict) {
            scenarios.add(scenario.get("name"));
            postChecks.add(runPostChecks);
            teardowns.add(runTeardown);
            AccessTestResult result = new AccessTestResult("hook-" + scenarios.size(), testCase.id(), RunStatus.COMPLETED,
                    Verdict.OK, "Teardown done", 1000L, 1000L, "", "", List.of());
            AccessEvidence evidence = new AccessEvidence(testCase.id(), result.id(), "", "", "", "", List.of(),
                    List.of(new dev.nquangit.corestra.access.teardown.TeardownEvidence("flow-teardown", "Teardown",
                            true, "", List.of(), 1000L)), 1000L);
            return new AccessRunResult(result, Optional.of(evidence), true);
        }

        List<String> scenarios() { return scenarios; }
        List<Boolean> postChecks() { return postChecks; }
        List<Boolean> teardowns() { return teardowns; }
    }

    /** Records each batch; answers 200 to every request unless told it is unavailable. */
    private static final class FakeBatchSender implements RaceBatchSender {
        private final List<Integer> batches = Collections.synchronizedList(new ArrayList<>());
        private final String unavailable;

        FakeBatchSender(String unavailable) {
            this.unavailable = unavailable;
        }

        @Override
        public Optional<String> unavailableReason() {
            return Optional.ofNullable(unavailable);
        }

        @Override
        public List<HttpResponse> sendAll(List<HttpRequest> requests) {
            batches.add(requests.size());
            return requests.stream().map(request -> response((short) 200, "{\"ok\":true}")).toList();
        }
    }

    @Test
    void sameHostRaceGoesOutAsOneBatchPerIteration() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), testCase(List.of()));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        FakeBatchSender batch = new FakeBatchSender(null);
        try (Harness harness = harness(repository, httpClient, batch)) {
            RaceRunResult result = harness.runner.run(config(3, 2), Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(RaceRunStatus.COMPLETED, result.status());
            assertEquals(List.of(3, 3), batch.batches);
            assertEquals(0, httpClient.count());
            assertEquals(6, result.twoXxCount());
            assertEquals(6, repository.evidenceByResultId(result.resultId()).orElseThrow().flowStepEvidence().size());
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("single packet")));
        }
    }

    @Test
    void threadModeKeepsTheStartGate() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), testCase(List.of()));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        FakeBatchSender batch = new FakeBatchSender(null);
        try (Harness harness = harness(repository, httpClient, batch)) {
            harness.runner.run(config(2, 1).withSendMode(RaceSendMode.THREADS), Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(List.of(), batch.batches);
            assertEquals(2, httpClient.count());
        }
    }

    @Test
    void unavailableBatchSendFallsBackToThreadsAndSaysWhy() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), testCase(List.of()));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        try (Harness harness = harness(repository, httpClient, new FakeBatchSender("send mode is Proxy pipeline"))) {
            RaceRunResult result = harness.runner.run(config(2, 1), Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(2, httpClient.count());
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("Proxy pipeline")));
        }
    }

    @Test
    void aThrottleBelowTheWorkerCountSendsThroughWorkerThreads() {
        InMemoryAccessRepository repository = repository(template("/coupon", Set.of()), testCase(List.of()));
        CountingHttpClient httpClient = new CountingHttpClient(200);
        FakeBatchSender batch = new FakeBatchSender(null);
        try (Harness harness = harness(repository, httpClient, batch)) {
            harness.runner.useThrottle(() -> 1);
            RaceRunResult result = harness.runner.run(config(2, 1), Map.of(), Map.of(), RenderMode.STRICT);

            assertEquals(List.of(), batch.batches);
            assertEquals(2, httpClient.count());
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("request throttle allows 1")));
        }
    }

    @Test
    void requestsToDifferentHostsCannotShareOnePacket() {
        StoredRequestTemplate a = new StoredRequestTemplate("GET", "https", "a.test", 443, "/", List.of(), "");
        StoredRequestTemplate b = new StoredRequestTemplate("GET", "https", "b.test", 443, "/", List.of(), "");

        assertTrue(RaceRunner.sameTarget(List.of(a, a)));
        assertFalse(RaceRunner.sameTarget(List.of(a, b)));
    }

    private static Harness harness(InMemoryAccessRepository repository, HttpClient httpClient, RaceBatchSender batch) {
        TemplateRenderer templateRenderer = new TemplateRenderer(new VariableResolver(key -> Optional.empty()));
        FakeRequestAdapter adapter = new FakeRequestAdapter();
        AccessTargetRequestPreparer preparer = new AccessTargetRequestPreparer(
                new AccessRequestTemplateRenderer(templateRenderer), new AccessScopedVariableStoreFactory(),
                new ManualAuthApplier(templateRenderer), adapter);
        AtomicInteger ids = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(RaceRunConfig.MAX_CONCURRENCY);
        RaceRunner runner = new RaceRunner(repository, preparer, adapter, httpClient, new BasicResultEvaluator(),
                new RedactionService(), prefix -> prefix + "-" + ids.incrementAndGet(), (RaceRunner.AfterBatchHooks) null, null,
                (RaceRunner.ScenarioPreparer) null, CLOCK, executor);
        runner.useBatchSender(batch);
        return new Harness(runner, executor);
    }

    private static Harness harness(
            InMemoryAccessRepository repository,
            HttpClient httpClient,
            RaceRunner.ScenarioPreparer scenarios,
            RaceRunner.AfterBatchHooks hooks) {
        TemplateRenderer templateRenderer = new TemplateRenderer(new VariableResolver(key -> Optional.empty()));
        FakeRequestAdapter adapter = new FakeRequestAdapter();
        AccessTargetRequestPreparer preparer = new AccessTargetRequestPreparer(
                new AccessRequestTemplateRenderer(templateRenderer), new AccessScopedVariableStoreFactory(),
                new ManualAuthApplier(templateRenderer), adapter);
        AtomicInteger ids = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(RaceRunConfig.MAX_CONCURRENCY);
        RaceRunner runner = new RaceRunner(repository, preparer, adapter, httpClient, new BasicResultEvaluator(),
                new RedactionService(), prefix -> prefix + "-" + ids.incrementAndGet(), hooks, null, scenarios,
                CLOCK, executor);
        return new Harness(runner, executor);
    }

    private static Harness harness(
            InMemoryAccessRepository repository,
            HttpClient httpClient,
            boolean includeSingleRunner) {
        TemplateRenderer templateRenderer = new TemplateRenderer(new VariableResolver(key -> Optional.empty()));
        AccessRequestTemplateRenderer requestRenderer = new AccessRequestTemplateRenderer(templateRenderer);
        AccessScopedVariableStoreFactory storeFactory = new AccessScopedVariableStoreFactory();
        FakeRequestAdapter adapter = new FakeRequestAdapter();
        AccessTargetRequestPreparer preparer = new AccessTargetRequestPreparer(
                requestRenderer,
                storeFactory,
                new ManualAuthApplier(templateRenderer),
                adapter);
        AtomicInteger ids = new AtomicInteger();
        AccessIdGenerator idGenerator = prefix -> prefix + "-" + ids.incrementAndGet();
        SingleAccessTestRunner singleRunner = includeSingleRunner
                ? new SingleAccessTestRunner(
                        requestRenderer,
                        storeFactory,
                        httpClient,
                        new BasicResultEvaluator(),
                        new RedactionService(),
                        new ManualAuthApplier(templateRenderer),
                        adapter,
                        idGenerator)
                : null;
        ExecutorService executor = Executors.newFixedThreadPool(RaceRunConfig.MAX_CONCURRENCY);
        RaceRunner runner = new RaceRunner(
                repository,
                preparer,
                adapter,
                httpClient,
                new BasicResultEvaluator(),
                new RedactionService(),
                idGenerator,
                singleRunner,
                null,
                (ScenarioManager) null,
                CLOCK,
                executor);
        return new Harness(runner, executor);
    }

    private static InMemoryAccessRepository repository(AccessRequestTemplate template, AccessTestCase testCase) {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveAuthProfile(new AuthProfile(
                "auth-1",
                "Owner",
                "user",
                AuthProfile.MANUAL_PROVIDER_ID,
                Map.of(),
                new AuthState(Map.of("accessToken", "token-1"),
                        Map.of("Authorization", "Bearer {{auth.accessToken}}"),
                        Map.of(),
                        0L,
                        0L),
                true));
        repository.saveDataProfile(new DataProfile("data-1", "Owner data", "auth-1",
                Map.of("accountId", "acct-1"), true));
        repository.saveTemplate(template);
        repository.saveTestCase(testCase);
        return repository;
    }

    private static AccessTestCase testCase(List<PostCheckRequest> postChecks) {
        return new AccessTestCase(
                "case-1",
                "Race row",
                "template-1",
                "flow-1",
                "step-1",
                SetupConfig.none(),
                new TargetBinding("auth-1", "data-1", "", ""),
                ExpectedResult.ALLOW,
                "",
                List.of(),
                postChecks,
                true,
                RunStatus.PENDING,
                0L);
    }

    private static AccessRequestTemplate template(String path, Set<ScopedVariableRef> placeholders) {
        return new AccessRequestTemplate(
                "template-1",
                "Target",
                new StoredRequestTemplate("GET", "https", "example.test", 443, path, List.of(), ""),
                placeholders,
                OperationMetadata.unknown(),
                "flow-1",
                "step-1",
                "hash-1",
                true);
    }

    private record Harness(RaceRunner runner, ExecutorService executor) implements AutoCloseable {
        @Override
        public void close() {
            executor.shutdownNow();
        }
    }

    private static final class CountingHttpClient implements HttpClient {
        private final short statusCode;
        private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger count = new AtomicInteger();
        private final CountDownLatch releaseTogether = new CountDownLatch(2);

        private CountingHttpClient(int statusCode) {
            this.statusCode = (short) statusCode;
        }

        @Override
        public HttpResponse send(HttpRequest request) {
            requests.add(request.toString());
            int current = count.incrementAndGet();
            if (current <= 2) {
                releaseTogether.countDown();
                try {
                    releaseTogether.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            return response(statusCode, "{\"ok\":true}");
        }

        private int count() {
            return count.get();
        }

        private String request(int index) {
            return requests.get(index);
        }
    }

    /** The first request redeems the coupon; every later one is refused. */
    private static final class FirstSucceedsHttpClient implements HttpClient {
        private final AtomicInteger count = new AtomicInteger();

        @Override
        public HttpResponse send(HttpRequest request) {
            return count.incrementAndGet() == 1 ? response((short) 200, "{\"ok\":true}")
                    : response((short) 409, "{\"error\":\"already redeemed\"}");
        }
    }

    private static final class BlockingHttpClient implements HttpClient {
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public HttpResponse send(HttpRequest request) {
            try {
                release.await(5, TimeUnit.SECONDS);
                return response((short) 200, "{}");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("cancelled", exception);
            }
        }
    }

    private static HttpResponse response(short statusCode, String body) {
        return (HttpResponse) Proxy.newProxyInstance(
                HttpResponse.class.getClassLoader(),
                new Class<?>[]{HttpResponse.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> statusCode;
                    case "reasonPhrase" -> statusCode == 403 ? "Forbidden" : "OK";
                    case "httpVersion" -> "HTTP/1.1";
                    case "headers" -> List.of();
                    case "bodyToString" -> body;
                    case "toString" -> "HTTP/1.1 " + statusCode + "\n\n" + body;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class FakeRequestAdapter extends StoredRequestHttpRequestAdapter {
        @Override
        public HttpRequest toHttpRequest(StoredRequestTemplate request) {
            return (HttpRequest) Proxy.newProxyInstance(
                    HttpRequest.class.getClassLoader(),
                    new Class<?>[]{HttpRequest.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "toString" -> rawRequest(request);
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
