package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.auth.runtime.TargetAuthFailureDetector;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthFlowPurpose;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunner;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.BasicResultEvaluator;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupAuthBinding;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.matrix.ScenarioPolicy;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.Verdict;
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
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.integration.HttpClient;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessPlanRunnerTest {
    @Test
    void failingStartListenerDoesNotLeavePlanPermanentlyRunning() {
        QueueHttpClient client = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        AccessPlanRunner runner = runner(repository, client);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> runner.run(AccessPlanRunConfig.defaults(), new AccessPlanListener() {
                    @Override
                    public void onPlanStarted(int totalRows) {
                        throw new IllegalStateException("Listener failed");
                    }
                }));
        assertFalse(runner.isRunning());
        runner.run(AccessPlanRunConfig.defaults(), null);
        assertFalse(runner.isRunning());
    }

    @Test
    void runsEnabledRowsSequentiallyAndSavesResults() {
        QueueHttpClient httpClient = new QueueHttpClient(403, 200);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.ALLOW, SetupConfig.none()));

        AccessPlanSummary summary = runner(repository, httpClient).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(2, httpClient.count());
        assertEquals(2, summary.total());
        assertEquals(2, summary.attempted());
        assertEquals(2, summary.completed());
        assertEquals(2, summary.ok());
        assertEquals(List.of("case-1", "case-2"), httpClient.sentCaseOrder());
        assertEquals(2, repository.results().size());
        assertEquals(RunStatus.COMPLETED, repository.testCase("case-1").orElseThrow().status());
    }

    @Test
    void planAndRowsAreLoggedUnderOneAccessTrace() {
        var log = new dev.nquangit.corestra.diagnostics.CorestraLog();
        dev.nquangit.corestra.diagnostics.CorestraLog.install(log);
        try {
            InMemoryAccessRepository repository = repository();
            repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
            runner(repository, new QueueHttpClient(403)).run(AccessPlanRunConfig.defaults(), null);

            List<String> messages = log.snapshot().reversed().stream().map(entry -> entry.message()).toList();
            assertEquals("Plan started: 1 row(s)", messages.getFirst());
            assertTrue(messages.get(1).startsWith("Row completed: "), messages.toString());
            assertEquals("Plan finished: 1 of 1 row(s) run", messages.getLast());
            String trace = log.snapshot().getFirst().trace();
            assertTrue(trace.startsWith("A-"), trace);
            assertTrue(log.snapshot().stream().allMatch(entry -> entry.trace().equals(trace)), log.snapshot().toString());
        } finally {
            dev.nquangit.corestra.diagnostics.CorestraLog.install(null);
        }
    }

    @Test
    void rowsOfAnArchivedActorAreSkippedWithoutSendingOrStoppingThePlan() {
        QueueHttpClient httpClient = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(provider("").withArchived(true));
        repository.saveAuthProfile(providerActor());
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none()));

        runner(repository, httpClient).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(1, httpClient.count(), "only the row of the actor in use is sent");
        assertEquals(RunStatus.COMPLETED, repository.testCase("case-2").orElseThrow().status());
        assertEquals(RunStatus.SKIPPED, repository.testCase("case-1").orElseThrow().status());
        assertTrue(repository.results().stream().anyMatch(result -> result.toString().contains("is archived")));
    }

    @Test
    void skipsDisabledRowsByDefault() {
        QueueHttpClient httpClient = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", false, ExpectedResult.DENY, SetupConfig.none()));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none()));

        AccessPlanSummary summary = runner(repository, httpClient).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(1, summary.total());
        assertEquals(1, summary.attempted());
        assertEquals(1, httpClient.count());
        assertEquals(RunStatus.PENDING, repository.testCase("case-1").orElseThrow().status());
    }

    @Test
    void unsupportedSetupModeIsSkippedBySingleRunnerAndCounted() {
        QueueHttpClient httpClient = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY,
                new SetupConfig(SetupMode.RUN_PREFIX, "flow", "step", "auth-1",
                        SetupAuthBinding.DATA_OWNER, ScenarioPolicy.REUSE_EXISTING)));

        AccessPlanSummary summary = runner(repository, httpClient).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(0, httpClient.count());
        assertEquals(1, summary.skipped());
        assertEquals(RunStatus.SKIPPED, repository.testCase("case-1").orElseThrow().status());
    }

    @Test
    void stopRequestedBeforeRunPreventsRowsFromStarting() {
        QueueHttpClient httpClient = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        AccessPlanRunner runner = runner(repository, httpClient);

        runner.requestStop();
        AccessPlanSummary summary = runner.run(AccessPlanRunConfig.defaults(), null);

        assertTrue(summary.stopped());
        assertEquals(0, summary.attempted());
        assertEquals(0, httpClient.count());
    }

    @Test
    void aStopPressedAsThePlanEndedDoesNotEndTheNextOne() {
        QueueHttpClient httpClient = new QueueHttpClient(403, 403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        AccessPlanRunner runner = runner(repository, httpClient);

        runner.run(AccessPlanRunConfig.defaults(), new AccessPlanListener() {
            @Override
            public void onRowFinished(String testCaseId, AccessRunResult result, int index, int total) {
                runner.requestStop();
                runner.clearStopRequest();
                assertTrue(runner.isStopRequested(), "a stop of the running plan stays");
            }
        });
        runner.requestStop(); // the button is still on while the last results are stored
        runner.clearStopRequest(); // what starting a plan does

        assertFalse(runner.run(AccessPlanRunConfig.defaults(), null).stopped());
        assertEquals(2, httpClient.count());
    }

    @Test
    void stopRequestedAfterFirstRowPreventsSecondRow() {
        QueueHttpClient httpClient = new QueueHttpClient(403, 403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none()));
        AccessPlanRunner runner = runner(repository, httpClient);

        AccessPlanSummary summary = runner.run(AccessPlanRunConfig.defaults(), new AccessPlanListener() {
            @Override
            public void onRowFinished(String testCaseId, AccessRunResult result, int index, int total) {
                runner.requestStop();
            }
        });

        assertTrue(summary.stopped());
        assertEquals(1, summary.attempted());
        assertEquals(1, httpClient.count());
        assertEquals(RunStatus.PENDING, repository.testCase("case-2").orElseThrow().status());
    }

    @Test
    void stopOnFirstErrorStopsAfterInvalidRow() {
        QueueHttpClient httpClient = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none(), "missing-data"));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none()));

        AccessPlanSummary summary = runner(repository, httpClient).run(
                new AccessPlanRunConfig(RenderMode.STRICT, Map.of(), Map.of(), Map.of(), true, false),
                null);

        assertTrue(summary.stopped());
        assertEquals(1, summary.attempted());
        assertEquals(1, summary.invalid());
        assertEquals(0, httpClient.count());
    }

    @Test
    void listenerReceivesEventsInExpectedOrder() {
        QueueHttpClient httpClient = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        List<String> events = new ArrayList<>();

        AccessPlanSummary summary = runner(repository, httpClient).run(AccessPlanRunConfig.defaults(), new AccessPlanListener() {
            @Override
            public void onPlanStarted(int totalRows) {
                events.add("started:" + totalRows);
            }

            @Override
            public void onRowStarted(String testCaseId, int index, int total) {
                events.add("row-start:" + testCaseId + ":" + index + "/" + total);
            }

            @Override
            public void onRowFinished(String testCaseId, AccessRunResult result, int index, int total) {
                events.add("row-finish:" + testCaseId + ":" + result.result().verdict());
            }

            @Override
            public void onPlanFinished(AccessPlanSummary summary) {
                events.add("finished:" + summary.attempted());
            }
        });

        assertFalse(summary.stopped());
        assertEquals(List.of("started:1", "row-start:case-1:1/1", "row-finish:case-1:OK", "finished:1"), events);
    }

    @Test
    void summaryCountsSuspiciousFailedAndSkipped() {
        QueueHttpClient httpClient = new QueueHttpClient(200, true);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none()));
        repository.saveTestCase(testCase("case-3", true, ExpectedResult.DENY,
                new SetupConfig(SetupMode.RUN_PREFIX, "flow", "step", "auth-1",
                        SetupAuthBinding.DATA_OWNER, ScenarioPolicy.REUSE_EXISTING)));

        AccessPlanSummary summary = runner(repository, httpClient).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(3, summary.attempted());
        assertEquals(1, summary.suspicious());
        assertEquals(1, summary.failed());
        assertEquals(1, summary.skipped());
    }

    @Test
    void dryRunRendersRowsWithoutSendingHttp() {
        QueueHttpClient httpClient = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));

        AccessPlanSummary summary = runner(repository, httpClient).run(
                new AccessPlanRunConfig(RenderMode.STRICT, Map.of(), Map.of(), Map.of(), false, false, true),
                null);

        assertEquals(0, httpClient.count());
        assertEquals(1, summary.completed());
        assertEquals(1, summary.review());
        assertEquals(RunStatus.COMPLETED, repository.results().getFirst().runStatus());
        assertEquals(Verdict.REVIEW, repository.results().getFirst().verdict());
        assertTrue(repository.evidence().getFirst().redactedRequestRaw().contains("/accounts/acct-1"));
    }

    @Test
    void planUsesSnapshotWhenRepositoryChangesBetweenRows() {
        QueueHttpClient httpClient = new QueueHttpClient(403, 403);
        InMemoryAccessRepository repository = repository();
        repository.saveDataProfile(new DataProfile(
                "data-2",
                "Data 2",
                "auth-1",
                Map.of("accountId", "acct-2"),
                true));
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none(), "data-1"));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-2"));

        AccessPlanSummary summary = runner(repository, httpClient).run(AccessPlanRunConfig.defaults(), new AccessPlanListener() {
            @Override
            public void onRowFinished(String testCaseId, AccessRunResult result, int index, int total) {
                if ("case-1".equals(testCaseId)) {
                    repository.saveDataProfile(new DataProfile(
                            "data-2",
                            "Data 2",
                            "auth-1",
                            Map.of("accountId", "acct-edited"),
                            true));
                }
            }
        });

        assertEquals(2, summary.completed());
        assertEquals(2, httpClient.count());
        assertTrue(httpClient.request(1).contains("/accounts/acct-2"));
        assertFalse(httpClient.request(1).contains("acct-edited"));
    }

    @Test
    void rowsOfAnActorThatFailsTheCheckAreNotRunAndTheListenerHearsFirst() {
        QueueHttpClient client = new QueueHttpClient(403);
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(provider(""));
        repository.saveAuthProfile(providerActor());
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));
        List<String> logins = new ArrayList<>();
        AuthManager authManager = authManager(repository, (flowId, profile, provider, env, purpose, mode) -> {
            logins.add(purpose + " " + profile.id());
            return AuthFlowRunResult.notExecuted("login server down");
        });
        List<String> events = new ArrayList<>();

        AccessPlanSummary summary = runner(repository, client, authManager).run(
                new AccessPlanRunConfig(RenderMode.STRICT, Map.of(), Map.of(), Map.of(), true, false),
                new AccessPlanListener() {
                    @Override
                    public void onActorsChecked(Map<String, String> unusableActors) {
                        events.add("checked " + unusableActors.keySet());
                    }

                    @Override
                    public void onRowStarted(String testCaseId, int index, int total) {
                        events.add("row " + testCaseId);
                    }
                });

        assertEquals("checked [Bob]", events.getFirst());
        assertEquals(1, client.count());
        assertEquals(List.of("LOGIN auth-2"), logins);
        AccessTestResult notRun = repository.resultHistory("case-2").getFirst();
        assertEquals(RunStatus.SKIPPED, notRun.runStatus());
        assertEquals(Verdict.NOT_RUN, notRun.verdict());
        assertTrue(notRun.reason().contains("Bob") && notRun.reason().contains("login server down"), notRun.reason());
        assertFalse(summary.stopped(), "a row skipped by the actor check does not trip stop-on-first-error");
        assertEquals(2, summary.attempted());
    }

    @Test
    void stopDuringTheActorCheckLogsNobodyElseIn() {
        QueueHttpClient client = new QueueHttpClient();
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(provider(""));
        repository.saveAuthProfile(providerActor());
        repository.saveAuthProfile(new AuthProfile("auth-3", "Carol", "user", "provider-1", Map.of(),
                new AuthState(Map.of(), Map.of(), Map.of(), 0, 0), true));
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-3"));
        List<String> logins = new ArrayList<>();
        java.util.concurrent.atomic.AtomicReference<AccessPlanRunner> plan = new java.util.concurrent.atomic.AtomicReference<>();
        plan.set(runner(repository, client, authManager(repository, (flowId, profile, provider, env, purpose, mode) -> {
            logins.add(profile.id());
            plan.get().requestStop();
            return AuthFlowRunResult.notExecuted("login server down");
        })));

        AccessPlanSummary summary = plan.get().run(AccessPlanRunConfig.defaults(), null);

        assertEquals(List.of("auth-2"), logins);
        assertTrue(summary.stopped());
        assertEquals(0, summary.attempted());
    }

    @Test
    void actorWhoseValidateFlowStillFailsAfterAFreshLoginIsNotRun() {
        QueueHttpClient client = new QueueHttpClient();
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(provider("validate-flow"));
        repository.saveAuthProfile(providerActor());
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));
        List<String> runs = new ArrayList<>();
        AuthManager authManager = authManager(repository, (flowId, profile, provider, env, purpose, mode) -> {
            runs.add(purpose.name());
            return purpose == AuthFlowPurpose.VALIDATE
                    ? AuthFlowRunResult.executed(false, "who am I: 401", 401, Map.of(), "HTTP/1.1 401\r\n\r\n", List.of())
                    : AuthFlowRunResult.executed(true, "login ok", 200, Map.of("accessToken", "t"), "HTTP/1.1 200\r\n\r\n",
                    List.of());
        });

        runner(repository, client, authManager).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(0, client.count());
        assertTrue(runs.indexOf("VALIDATE") < runs.lastIndexOf("LOGIN") && runs.getLast().equals("VALIDATE"),
                "validate, log in again, validate again: " + runs);
        AccessTestResult notRun = repository.resultHistory("case-2").getFirst();
        assertEquals(Verdict.NOT_RUN, notRun.verdict());
        assertTrue(notRun.reason().contains("validation"), notRun.reason());
    }

    @Test
    void whoamiReplacesTheValidateFlowAndAFailedOneLogsInAgainOnce() {
        QueueHttpClient client = new QueueHttpClient(401, 200, 403);
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(provider("validate-flow").withWhoami(whoami(List.of())));
        repository.saveAuthProfile(providerActor());
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));
        List<String> runs = new ArrayList<>();
        AuthManager authManager = authManager(repository, (flowId, profile, provider, env, purpose, mode) -> {
            runs.add(purpose.name());
            return AuthFlowRunResult.executed(true, "login ok", 200, Map.of("accessToken", "t-" + runs.size()),
                    "HTTP/1.1 200\r\n\r\n", List.of());
        });

        runner(repository, client, authManager).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(List.of("LOGIN", "LOGIN"), runs, "no validate flow: whoami, log in again, whoami");
        assertTrue(client.request(0).contains("GET /me") && client.request(0).contains("Bearer t-1"), client.request(0));
        assertTrue(client.request(1).contains("Bearer t-2"), client.request(1));
        assertEquals(3, client.count(), "the row runs once whoami passes");
    }

    @Test
    void actorWhoseWhoamiRuleNeverMatchesIsNotRun() {
        QueueHttpClient client = new QueueHttpClient(200, 200);
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(provider("").withWhoami(whoami(List.of(new AuthSuccessRule("r", "Body has bob",
                true, AuthRuleType.BODY_CONTAINS, "\"user\":\"bob\"", "")))));
        repository.saveAuthProfile(providerActor());
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));
        AuthManager authManager = authManager(repository, (flowId, profile, provider, env, purpose, mode) ->
                AuthFlowRunResult.executed(true, "login ok", 200, Map.of("accessToken", "t"), "HTTP/1.1 200\r\n\r\n", List.of()));

        runner(repository, client, authManager).run(AccessPlanRunConfig.defaults(), null);

        assertEquals(2, client.count());
        AccessTestResult notRun = repository.resultHistory("case-2").getFirst();
        assertEquals(Verdict.NOT_RUN, notRun.verdict());
        assertTrue(notRun.reason().contains("whoami failed even after a fresh login")
                && notRun.reason().contains("no whoami success rule matched"), notRun.reason());
    }

    @Test
    void aLoginBeforeThePassingValidateFlowIsStillAFreshLogin() {
        QueueHttpClient client = new QueueHttpClient(401, 401, 401, 401);
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(new AuthProvider("provider-1", "Provider", "", true, "login-flow", "", "validate-flow",
                List.of(), List.of(), List.of(), AuthFallbackPolicy.VALIDATE_THEN_REFRESH_THEN_LOGIN, AuthRetryPolicy.NO_RETRY)
                .withWhoami(whoami(List.of())));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));
        List<String> runs = new ArrayList<>();
        AuthFlowRunner flows = (flowId, profile, provider, env, purpose, mode) -> {
            runs.add(purpose.name());
            boolean ok = purpose == AuthFlowPurpose.LOGIN || !profile.state().variables().isEmpty();
            return AuthFlowRunResult.executed(ok, "x", ok ? 200 : 401, ok ? Map.of("accessToken", "t") : Map.of(),
                    "HTTP/1.1 200\r\n\r\n", List.of());
        };
        for (String expected : List.of("after a fresh login", "though the validate flow passed (so no login ran)")) {
            repository.saveAuthProfile(expected.startsWith("after") ? providerActor() : new AuthProfile("auth-2", "Bob", "user", "provider-1",
                    Map.of("username", "bob"), new AuthState(Map.of("accessToken", "t"), Map.of(), Map.of(), 9_000_000L, 1), true));
            runs.clear();
            runner(repository, client, authManager(repository, flows)).run(AccessPlanRunConfig.defaults(), null);
            String reason = repository.resultHistory("case-2").stream().map(AccessTestResult::reason)
                    .filter(text -> text.contains("whoami failed even " + expected)).findFirst().orElse(null);
            assertTrue(reason != null, expected + " after " + runs + ": "
                    + repository.resultHistory("case-2").stream().map(AccessTestResult::reason).toList());
            assertEquals(expected.startsWith("after"), runs.contains("LOGIN"), runs.toString());
        }
    }

    @Test
    void whoamiOfASessionTakenByHandAsksForANewOneInsteadOfClaimingALogin() {
        QueueHttpClient client = new QueueHttpClient(401);
        InMemoryAccessRepository repository = repository();
        repository.saveAuthProvider(new AuthProvider("provider-1", "Provider", "", true, "", "", "", List.of(), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY).withWhoami(whoami(List.of())));
        repository.saveAuthProfile(new AuthProfile("auth-2", "Bob", "user", "provider-1", Map.of(),
                new AuthState(Map.of("accessToken", "t"), Map.of(), Map.of(), 0, 1), true));
        repository.saveTestCase(testCase("case-2", true, ExpectedResult.DENY, SetupConfig.none(), "data-1", "auth-2"));

        runner(repository, client, authManager(repository, (flowId, profile, provider, env, purpose, mode) -> {
            throw new AssertionError("no flow to run");
        })).run(AccessPlanRunConfig.defaults(), null);

        AccessTestResult notRun = repository.resultHistory("case-2").getFirst();
        assertEquals(1, client.count(), notRun.reason());
        assertEquals(Verdict.NOT_RUN, notRun.verdict());
        assertTrue(!notRun.reason().contains("fresh login") && notRun.reason().contains("Take session"), notRun.reason());
    }

    private static dev.nquangit.corestra.auth.AuthWhoami whoami(List<AuthSuccessRule> rules) {
        return new dev.nquangit.corestra.auth.AuthWhoami(new StoredRequestTemplate("GET", "https", "example.test", 443,
                "/me", List.of("Authorization: Bearer {{auth.accessToken}}"), ""), rules);
    }

    @Test
    void dryRunsAndManualActorsAreNotChecked() {
        InMemoryAccessRepository repository = repository();
        repository.saveTestCase(testCase("case-1", true, ExpectedResult.DENY, SetupConfig.none()));
        List<String> runs = new ArrayList<>();
        AuthManager authManager = authManager(repository, (flowId, profile, provider, env, purpose, mode) -> {
            runs.add(purpose.name());
            return AuthFlowRunResult.notExecuted("unexpected");
        });
        List<Map<String, String>> checked = new ArrayList<>();
        AccessPlanListener listener = new AccessPlanListener() {
            @Override
            public void onActorsChecked(Map<String, String> unusableActors) {
                checked.add(unusableActors);
            }
        };

        runner(repository, new QueueHttpClient(403), authManager).run(AccessPlanRunConfig.defaults(), listener);
        runner(repository, new QueueHttpClient(), authManager).run(
                new AccessPlanRunConfig(RenderMode.STRICT, Map.of(), Map.of(), Map.of(), false, false, true), listener);

        assertEquals(List.of(), runs);
        assertEquals(List.of(Map.of()), checked, "live run: checked, nothing unusable; dry run: no check");
    }

    private static AuthProvider provider(String validateFlowId) {
        return new AuthProvider("provider-1", "Provider", "", true, "login-flow", "", validateFlowId,
                List.of(), List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY);
    }

    private static AuthProfile providerActor() {
        return new AuthProfile("auth-2", "Bob", "user", "provider-1", Map.of("username", "bob"),
                new AuthState(Map.of(), Map.of(), Map.of(), 0, 0), true);
    }

    private static AuthManager authManager(InMemoryAccessRepository repository, AuthFlowRunner flows) {
        return new AuthManager(repository, flows, new AuthRuleEvaluator(),
                Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));
    }

    private static InMemoryAccessRepository repository() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveAuthProfile(new AuthProfile(
                "auth-1",
                "Owner",
                "admin",
                "manual",
                Map.of(),
                new AuthState(Map.of("accessToken", "token"), Map.of("Authorization", "Bearer {{auth.accessToken}}"), Map.of(), 0, 0),
                true));
        repository.saveDataProfile(new DataProfile("data-1", "Data", "auth-1", Map.of("accountId", "acct-1"), true));
        repository.saveTemplate(template());
        return repository;
    }

    private static AccessPlanRunner runner(InMemoryAccessRepository repository, QueueHttpClient httpClient) {
        return runner(repository, httpClient, null);
    }

    private static AccessPlanRunner runner(
            InMemoryAccessRepository repository, QueueHttpClient httpClient, AuthManager authManager) {
        TemplateRenderer templateRenderer = new TemplateRenderer(new VariableResolver(key -> Optional.empty()));
        AtomicInteger counter = new AtomicInteger();
        AccessIdGenerator ids = prefix -> prefix + "-" + counter.incrementAndGet();
        SingleAccessTestRunner singleRunner = new SingleAccessTestRunner(
                new AccessRequestTemplateRenderer(templateRenderer),
                new AccessScopedVariableStoreFactory(),
                httpClient,
                new BasicResultEvaluator(),
                new RedactionService(),
                new ManualAuthApplier(templateRenderer),
                new FakeRequestAdapter(),
                ids,
                authManager,
                new AuthProviderRequestApplier(templateRenderer),
                new TargetAuthFailureDetector());
        return new AccessPlanRunner(repository, singleRunner);
    }

    private static AccessRequestTemplate template() {
        return new AccessRequestTemplate(
                "template-1",
                "Template",
                new StoredRequestTemplate("GET", "https", "example.test", 443, "/accounts/{{data.accountId}}", List.of(), ""),
                Set.of(new ScopedVariableRef(VariableScope.DATA, "accountId")),
                OperationMetadata.unknown(),
                "flow-1",
                "step-1",
                "hash-1",
                true);
    }

    private static AccessTestCase testCase(String id, boolean enabled, ExpectedResult expected, SetupConfig setup) {
        return testCase(id, enabled, expected, setup, "data-1");
    }

    private static AccessTestCase testCase(String id, boolean enabled, ExpectedResult expected, SetupConfig setup, String dataId) {
        return testCase(id, enabled, expected, setup, dataId, "auth-1");
    }

    private static AccessTestCase testCase(
            String id, boolean enabled, ExpectedResult expected, SetupConfig setup, String dataId, String actorId) {
        return new AccessTestCase(
                id,
                id,
                "template-1",
                "flow-1",
                "step-1",
                setup,
                new TargetBinding(actorId, dataId, "", ""),
                expected,
                List.of(),
                enabled,
                RunStatus.PENDING,
                0L);
    }

    private static final class QueueHttpClient implements HttpClient {
        private final List<Object> responses = new ArrayList<>();
        private final List<String> sentCaseOrder = new ArrayList<>();
        private final List<String> requests = new ArrayList<>();
        private int count;

        private QueueHttpClient(Object... responses) {
            this.responses.addAll(List.of(responses));
        }

        @Override
        public HttpResponse send(HttpRequest request) {
            count++;
            sentCaseOrder.add("case-" + count);
            requests.add(request.toString());
            Object response = responses.removeFirst();
            if (response instanceof Boolean shouldThrow && shouldThrow) {
                throw new IllegalStateException("boom");
            }
            return response((int) response);
        }

        int count() {
            return count;
        }

        List<String> sentCaseOrder() {
            return sentCaseOrder;
        }

        String request(int index) {
            return requests.get(index);
        }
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

    private static HttpResponse response(int statusCode) {
        short status = (short) statusCode;
        return (HttpResponse) Proxy.newProxyInstance(
                HttpResponse.class.getClassLoader(),
                new Class<?>[]{HttpResponse.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> status;
                    case "reasonPhrase" -> statusCode == 403 ? "Forbidden" : "OK";
                    case "httpVersion" -> "HTTP/1.1";
                    case "headers" -> List.of();
                    case "bodyToString" -> "";
                    case "toString" -> "HTTP/1.1 " + statusCode + "\n\n";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
