package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.scenario.ScenarioInstance;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.access.runner.PostCheckRunner.PostCheckRunSummary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Stateless helpers shared by {@link SingleAccessTestRunner} and its parts. */
final class RunnerSupport {
    private RunnerSupport() {
    }

    static AccessRunResult notSent(
            AccessIdGenerator idGenerator,
            AccessTestCase testCase,
            RunStatus runStatus,
            Verdict verdict,
            String reason,
            long startedAt,
            List<String> warnings) {
        long finishedAt = Math.max(System.currentTimeMillis(), startedAt);
        AccessTestResult result = new AccessTestResult(
                idGenerator.newId("result"),
                testCase.id(),
                runStatus,
                verdict,
                reason,
                startedAt,
                finishedAt,
                "",
                "",
                warnings);
        return new AccessRunResult(result, Optional.empty(), false);
    }

    static DryRunScenario dryRunScenario(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            Map<String, String> scenario) {
        Map<String, String> baseScenario = Objects.requireNonNullElse(scenario, Map.of());
        if (testCase.setup().mode() == SetupMode.NONE) {
            if (testCase.target().scenarioInstanceId().isBlank()) {
                return DryRunScenario.success(baseScenario, List.of());
            }
            ScenarioInstance instance = workspace.scenarios().get(testCase.target().scenarioInstanceId());
            if (instance == null) {
                return DryRunScenario.failed(
                        "Dry run: scenario not found (deleted)",
                        List.of());
            }
            return DryRunScenario.success(
                    scenarioVariables(baseScenario, Optional.of(instance)),
                    List.of("Dry run reused target scenario: " + testCase.target().scenarioInstanceId()));
        }
        if (testCase.setup().mode() == SetupMode.REUSE_SCENARIO) {
            String scenarioId = testCase.target().scenarioInstanceId();
            if (scenarioId.isBlank()) {
                return DryRunScenario.failed("Dry run: setup mode REUSE_SCENARIO requires a scenario id", List.of());
            }
            ScenarioInstance instance = workspace.scenarios().get(scenarioId);
            if (instance == null) {
                return DryRunScenario.failed("Dry run: scenario not found (deleted)", List.of());
            }
            return DryRunScenario.success(
                    scenarioVariables(baseScenario, Optional.of(instance)),
                    List.of("Dry run reused scenario: " + scenarioId));
        }
        return DryRunScenario.success(
                baseScenario,
                List.of("Dry run did not execute setup mode " + testCase.setup().mode()
                        + "; unresolved setup-produced variables will be reported during rendering"));
    }

    static Verdict finalVerdict(Verdict baseVerdict, ExpectedResult expected, PostCheckRunSummary postChecks) {
        if (postChecks.assertionFailure()) {
            if (baseVerdict == Verdict.ERROR) {
                return Verdict.ERROR;
            }
            if (expected == ExpectedResult.DENY || expected == ExpectedResult.READ_ONLY || expected == ExpectedResult.MASKED) {
                return Verdict.SUSPICIOUS;
            }
            return baseVerdict == Verdict.SUSPICIOUS ? Verdict.SUSPICIOUS : Verdict.REVIEW;
        }
        if (postChecks.reviewOrError() && baseVerdict == Verdict.OK) {
            return Verdict.REVIEW;
        }
        return baseVerdict;
    }

    /** {@code evaluation}, or REVIEW naming the dead actor session when there is one. */
    static dev.nquangit.corestra.access.evaluate.EvaluationResult sessionChecked(
            dev.nquangit.corestra.access.evaluate.EvaluationResult evaluation, Optional<String> deadSession) {
        return deadSession
                .map(reason -> new dev.nquangit.corestra.access.evaluate.EvaluationResult(
                        Verdict.REVIEW, reason + ". " + evaluation.reason(), evaluation.warnings()))
                .orElse(evaluation);
    }

    /** A row that ended before (or instead of) its target request, with the teardown that ran after its setup. */
    static AccessRunResult endedAfterSetup(
            AccessIdGenerator idGenerator,
            AccessTestCase testCase,
            RunStatus runStatus,
            Verdict verdict,
            String reason,
            long startedAt,
            List<String> warnings,
            dev.nquangit.corestra.access.teardown.TeardownRunResult teardown) {
        AccessRunResult result = notSent(idGenerator, testCase, runStatus, verdict, reason, startedAt,
                warnings(warnings, teardown.warnings()));
        if (!teardown.executed() || teardown.evidence().isEmpty()) {
            return result;
        }
        AccessTestResult row = result.result();
        return new AccessRunResult(row, Optional.of(new dev.nquangit.corestra.access.result.AccessEvidence(
                testCase.id(), row.id(), "", "", "", "", List.of(), TeardownSteps.evidence(teardown),
                row.finishedAtEpochMillis())), false);
    }

    static boolean requiresData(AccessRequestTemplate template) {
        return template.placeholders().stream()
                .anyMatch(ref -> ref.scope() == dev.nquangit.corestra.variable.VariableScope.DATA);
    }

    /** The actor's provider; for an Anonymous profile the provider it removes auth of (never used to log in). */
    static AuthProvider providerFor(AuthProfile authProfile, AccessWorkspace workspace) {
        if (authProfile != null && authProfile.anonymous()) return workspace.authProviders().get(authProfile.anonymousOf());
        if (authProfile == null || isManual(authProfile)) {
            return null;
        }
        return workspace.authProviders().get(authProfile.providerId());
    }

    static Optional<EvaluationProfile> evaluationProfile(AccessTestCase testCase, AccessWorkspace workspace) {
        String profileId = testCase.evaluationProfileId();
        if (profileId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(workspace.evaluationProfiles().get(profileId));
    }

    static Map<String, String> scenarioVariables(
            Map<String, String> inputScenario,
            Optional<ScenarioInstance> preparedScenario) {
        if (preparedScenario.isEmpty()) {
            return Objects.requireNonNullElse(inputScenario, Map.of());
        }
        Map<String, String> merged = new java.util.LinkedHashMap<>(Objects.requireNonNullElse(inputScenario, Map.of()));
        merged.putAll(preparedScenario.get().toVariableMap());
        return Map.copyOf(merged);
    }

    @SafeVarargs
    static List<String> warnings(List<String>... groups) {
        List<String> warnings = new ArrayList<>();
        for (List<String> group : groups) {
            if (group != null) {
                warnings.addAll(group);
            }
        }
        return List.copyOf(warnings);
    }

    static boolean isManual(AuthProfile authProfile) {
        return authProfile.manualAuth(); // manual and Anonymous profiles never log in
    }

    record DryRunScenario(
            Map<String, String> scenario,
            List<String> warnings,
            boolean failed,
            String reason) {
        DryRunScenario {
            scenario = Map.copyOf(Objects.requireNonNullElse(scenario, Map.of()));
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
            reason = Objects.requireNonNullElse(reason, "");
        }

        static DryRunScenario success(Map<String, String> scenario, List<String> warnings) {
            return new DryRunScenario(scenario, warnings, false, "");
        }

        static DryRunScenario failed(String reason, List<String> warnings) {
            return new DryRunScenario(Map.of(), warnings, true, reason);
        }
    }
}
