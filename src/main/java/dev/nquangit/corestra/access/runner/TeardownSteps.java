package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.teardown.TeardownConfig;
import dev.nquangit.corestra.access.teardown.TeardownEvidence;
import dev.nquangit.corestra.access.teardown.TeardownFlowRunner;
import dev.nquangit.corestra.access.teardown.TeardownMode;
import dev.nquangit.corestra.access.teardown.TeardownRunResult;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Decides whether a row runs its teardown and runs (or dry-runs) it. */
final class TeardownSteps {
    private final TeardownFlowRunner teardownFlowRunner;

    TeardownSteps(TeardownFlowRunner teardownFlowRunner) {
        this.teardownFlowRunner = teardownFlowRunner;
    }

    TeardownRunResult run(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            RunStatus runStatus,
            Verdict verdict) {
        if (!shouldRunTeardown(testCase.teardown(), runStatus, verdict)) {
            return TeardownRunResult.notConfigured();
        }
        if (teardownFlowRunner == null) {
            return new TeardownRunResult(
                    true,
                    false,
                    "Teardown runner is not configured",
                    List.of("Teardown configured but teardown runner is not configured"),
                    Optional.empty());
        }
        return teardownFlowRunner.run(
                testCase,
                workspace,
                targetAuthProfile,
                targetDataProfile,
                Objects.requireNonNullElse(env, Map.of()),
                Objects.requireNonNullElse(scenario, Map.of()),
                Objects.requireNonNullElse(legacy, Map.of()),
                mode);
    }

    TeardownRunResult dryRun(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode) {
        if (testCase.teardown().mode() == TeardownMode.NONE) {
            return TeardownRunResult.notConfigured();
        }
        if (teardownFlowRunner == null) {
            return new TeardownRunResult(
                    true,
                    false,
                    "Teardown runner is not configured",
                    List.of("Teardown configured but teardown runner is not configured"),
                    Optional.empty());
        }
        return teardownFlowRunner.dryRun(
                testCase,
                workspace,
                targetAuthProfile,
                targetDataProfile,
                Objects.requireNonNullElse(env, Map.of()),
                Objects.requireNonNullElse(scenario, Map.of()),
                Objects.requireNonNullElse(legacy, Map.of()),
                mode);
    }

    private boolean shouldRunTeardown(TeardownConfig config, RunStatus runStatus, Verdict verdict) {
        if (config.mode() != TeardownMode.RUN_FLOW) {
            return false;
        }
        if (runStatus == RunStatus.SKIPPED || verdict == Verdict.NOT_RUN) {
            return config.runOnSkipped();
        }
        if (runStatus == RunStatus.COMPLETED && (verdict == Verdict.OK || verdict == Verdict.REVIEW)) {
            return config.runOnSuccess();
        }
        return config.runOnFailure();
    }

    /** A row's teardown that runs at most once, whichever exit path reaches it first (B14). */
    Once once(AccessTestCase testCase, AccessWorkspace workspace, DataProfile dataProfile,
              Map<String, String> env, Map<String, String> legacy, RenderMode mode) {
        return new Once(testCase, workspace, dataProfile, env, legacy, mode);
    }

    final class Once {
        private final AccessTestCase testCase;
        private final AccessWorkspace workspace;
        private final DataProfile dataProfile;
        private final Map<String, String> env;
        private final Map<String, String> legacy;
        private final RenderMode mode;
        private TeardownRunResult result;

        private Once(AccessTestCase testCase, AccessWorkspace workspace, DataProfile dataProfile,
                     Map<String, String> env, Map<String, String> legacy, RenderMode mode) {
            this.testCase = testCase;
            this.workspace = workspace;
            this.dataProfile = dataProfile;
            this.env = env;
            this.legacy = legacy;
            this.mode = mode;
        }

        TeardownRunResult run(AuthProfile actor, Map<String, String> scenario, RunStatus status, Verdict verdict) {
            if (result == null) {
                result = TeardownSteps.this.run(testCase, workspace, actor, dataProfile, env, scenario, legacy, mode,
                        status, verdict);
            }
            return result;
        }
    }

    static boolean failed(TeardownRunResult teardown) {
        return teardown.executed() && !teardown.success();
    }

    static List<TeardownEvidence> evidence(TeardownRunResult teardown) {
        return teardown.evidence().map(List::of).orElseGet(List::of);
    }
}
