package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs enabled access test cases sequentially.
 */
public final class AccessPlanRunner {
    private final InMemoryAccessRepository repository;
    private final SingleAccessTestRunner singleRunner;
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final BaselineVerdictReconciler baselineReconciler = new BaselineVerdictReconciler();

    /**
     * Creates a sequential access plan runner.
     *
     * @param repository in-memory access repository
     * @param singleRunner single-row runner
     */
    public AccessPlanRunner(InMemoryAccessRepository repository, SingleAccessTestRunner singleRunner) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.singleRunner = Objects.requireNonNull(singleRunner, "singleRunner");
    }

    /**
     * Runs selected rows sequentially.
     *
     * @param config run config
     * @param listener progress listener
     * @return plan summary
     */
    public AccessPlanSummary run(AccessPlanRunConfig config, AccessPlanListener listener) {
        AccessPlanRunConfig runConfig = config == null ? AccessPlanRunConfig.defaults() : config;
        AccessPlanListener safeListener = listener == null ? new AccessPlanListener() { } : listener;
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("Access plan is already running");
        }
        try (LogTrace.Scope trace = LogTrace.openIfAbsent(LogTrace.ACCESS)) {
            if (runConfig.throttle() != null) {
                CorestraLog.info(CorestraLog.Area.ACCESS, "Plan", "Throttle for this run: " + runConfig.throttle().describe(), "");
            }
            // The plan sends every row on this thread, so a thread override covers setup, target, post-checks, teardown.
            AccessPlanSummary summary = dev.nquangit.corestra.http.HostThrottle.withOverride(runConfig.throttle(),
                    () -> runPlan(runConfig, safeListener));
            CorestraLog.info(CorestraLog.Area.ACCESS, "Plan", (summary.stopped() ? "Plan stopped: " : "Plan finished: ")
                            + summary.attempted() + " of " + summary.total() + " row(s) run",
                    CorestraLog.details("completed", summary.completed(), "ok", summary.ok(),
                            "suspicious", summary.suspicious(), "review", summary.review(), "error", summary.error(),
                            "failed", summary.failed(), "invalid", summary.invalid(), "skipped", summary.skipped(),
                            "duration", Math.max(0L, summary.finishedAtEpochMillis() - summary.startedAtEpochMillis()) + " ms"));
            return summary;
        } catch (RuntimeException failure) {
            CorestraLog.error(CorestraLog.Area.ACCESS, "Plan", "Plan run failed", CorestraLog.describe(failure));
            throw failure;
        } finally {
            stopRequested.set(false);
            running.set(false);
        }
    }

    private AccessPlanSummary runPlan(AccessPlanRunConfig runConfig, AccessPlanListener safeListener) {
        long startedAt = System.currentTimeMillis();
        AccessWorkspace snapshot = repository.snapshot();
        List<AccessTestCase> selectedRows = selectedRows(runConfig, snapshot);
        AccessPlanSummary.Builder summary = new AccessPlanSummary.Builder(selectedRows.size(), startedAt);
        CorestraLog.info(CorestraLog.Area.ACCESS, "Plan", (runConfig.dryRun() ? "Dry run started: " : "Plan started: ")
                + selectedRows.size() + " row(s)", "");
        safeListener.onPlanStarted(selectedRows.size());
        Map<String, String> unusableActors = runConfig.dryRun()
                ? Map.of()
                : checkActors(selectedRows, snapshot, runConfig, safeListener);
        int index = 0;
        List<AccessTestCase> ranRows = new ArrayList<>();
        Map<String, AccessRunResult> runResults = new LinkedHashMap<>();
        for (AccessTestCase row : selectedRows) {
            if (stopRequested.get()) {
                reconcileBaselines(ranRows, runResults, summary, runConfig.dryRun());
                AccessPlanSummary stopped = summary.build(true, System.currentTimeMillis());
                safeListener.onPlanStopped(stopped);
                return stopped;
            }
            index++;
            String archived = snapshot.archivedReason(row.target().targetAuthProfileId());
            String actorProblem = unusableActors.get(row.target().targetAuthProfileId());
            if (!archived.isEmpty() || actorProblem != null) {
                // Recorded like a run, but never trips stop-on-first-error: the user knows (archived) or was told (check).
                safeListener.onRowStarted(row.id(), index, selectedRows.size());
                AccessRunResult result = singleRunner.notRun(row, !archived.isEmpty() ? "Not run: " + archived : "Not run: actor \""
                        + actorName(snapshot, row.target().targetAuthProfileId()) + "\" failed the pre-run check ("
                        + actorProblem + ")");
                saveResult(row, result);
                summary.record(result);
                ranRows.add(row);
                runResults.put(row.id(), result);
                safeListener.onRowFinished(row.id(), result, index, selectedRows.size());
                continue;
            }
            markStatus(row, RunStatus.RUNNING, row.lastRunAtEpochMillis());
            safeListener.onRowStarted(row.id(), index, selectedRows.size());
            AccessRunResult result = runConfig.dryRun()
                    ? singleRunner.dryRun(row, snapshot, runConfig.env(), runConfig.scenario(),
                    runConfig.legacy(), runConfig.renderMode())
                    : singleRunner.run(row, snapshot, runConfig.env(), runConfig.scenario(),
                    runConfig.legacy(), runConfig.renderMode());
            saveResult(row, result);
            summary.record(result);
            ranRows.add(row);
            runResults.put(row.id(), result);
            safeListener.onRowFinished(row.id(), result, index, selectedRows.size());
            if (runConfig.stopOnFirstError() && shouldStopOnResult(result)) {
                reconcileBaselines(ranRows, runResults, summary, runConfig.dryRun());
                AccessPlanSummary stopped = summary.build(true, System.currentTimeMillis());
                safeListener.onPlanStopped(stopped);
                return stopped;
            }
        }

        reconcileBaselines(ranRows, runResults, summary, runConfig.dryRun());
        boolean stopped = stopRequested.get();
        AccessPlanSummary planSummary = summary.build(stopped, System.currentTimeMillis());
        if (stopped) {
            safeListener.onPlanStopped(planSummary);
        } else {
            safeListener.onPlanFinished(planSummary);
        }
        return planSummary;
    }

    /**
     * Requests the plan to stop before starting the next row.
     */
    public void requestStop() {
        stopRequested.set(true);
    }

    /** Forgets a stop pressed as the last plan ended, so it cannot end the next one; no effect while a plan runs. */
    public void clearStopRequest() {
        if (!running.get()) stopRequested.set(false);
    }

    /**
     * Returns whether a stop was requested.
     *
     * @return true when stop has been requested
     */
    public boolean isStopRequested() {
        return stopRequested.get();
    }

    /**
     * Returns whether a plan is currently running.
     *
     * @return true when running
     */
    public boolean isRunning() {
        return running.get();
    }

    /** Checks every actor once; reports the unusable ones (by name) to the listener and the log before any row runs. */
    private Map<String, String> checkActors(
            List<AccessTestCase> rows,
            AccessWorkspace snapshot,
            AccessPlanRunConfig config,
            AccessPlanListener listener) {
        Map<String, String> unusable = singleRunner.unusableActors(rows, snapshot, config.env(), config.renderMode(), stopRequested::get);
        Map<String, String> byName = new LinkedHashMap<>();
        unusable.forEach((actorId, problem) -> {
            String name = actorName(snapshot, actorId);
            long count = rows.stream().filter(row -> actorId.equals(row.target().targetAuthProfileId())).count();
            byName.put(name, problem);
            CorestraLog.warn(CorestraLog.Area.ACCESS, "Plan", "Actor \"" + name + "\" failed the pre-run check; its "
                    + count + " row(s) will not run", CorestraLog.details("reason", problem));
        });
        listener.onActorsChecked(java.util.Collections.unmodifiableMap(byName));
        return unusable;
    }

    private static String actorName(AccessWorkspace snapshot, String actorId) {
        var actor = snapshot.authProfiles().get(actorId);
        return actor == null ? "(deleted actor)" : actor.name();
    }

    private List<AccessTestCase> selectedRows(AccessPlanRunConfig config, AccessWorkspace snapshot) {
        return snapshot.testCases().values().stream()
                .filter(row -> config.includeDisabledRows() || row.enabled())
                .toList();
    }

    /**
     * Downgrades DENY rows whose ALLOW baseline failed in this run. Dry runs never send, so their
     * verdicts are left untouched.
     */
    private void reconcileBaselines(
            List<AccessTestCase> ranRows,
            Map<String, AccessRunResult> runResults,
            AccessPlanSummary.Builder summary,
            boolean dryRun) {
        if (dryRun || ranRows.isEmpty()) {
            return;
        }
        Map<String, AccessTestResult> latest = new LinkedHashMap<>();
        runResults.forEach((rowId, runResult) -> latest.put(rowId, runResult.result()));
        Map<String, AccessTestResult> adjusted = baselineReconciler.reconcile(ranRows, latest);
        adjusted.forEach((rowId, result) -> {
            AccessRunResult original = runResults.get(rowId);
            repository.saveResult(result);
            original.evidence().ifPresent(repository::saveEvidence);
            summary.replaceVerdict(original.result().verdict(), result.verdict());
        });
    }

    private void saveResult(AccessTestCase original, AccessRunResult result) {
        repository.saveResult(result.result());
        result.evidence().ifPresent(repository::saveEvidence);
        markStatus(original, result.result().runStatus(), result.result().finishedAtEpochMillis());
    }

    private void markStatus(AccessTestCase original, RunStatus status, long lastRunAtEpochMillis) {
        AccessTestCase source = repository.testCase(original.id()).orElse(original);
        repository.saveTestCase(new AccessTestCase(
                source.id(),
                source.name(),
                source.targetType(),
                source.templateId(),
                source.flowTargetId(),
                source.flowId(),
                source.targetStepId(),
                source.setup(),
                source.target(),
                source.expected(),
                source.evaluationProfileId(),
                source.assertions(),
                source.postChecks(),
                source.teardown(),
                source.enabled(),
                status,
                lastRunAtEpochMillis));
    }

    private boolean shouldStopOnResult(AccessRunResult result) {
        AccessTestResult testResult = result.result();
        return testResult.runStatus() == RunStatus.INVALID
                || testResult.runStatus() == RunStatus.FAILED
                || testResult.runStatus() == RunStatus.SKIPPED
                || testResult.verdict() == Verdict.ERROR
                || testResult.verdict() == Verdict.SUSPICIOUS;
    }
}
