package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionResult;
import dev.nquangit.corestra.access.postcheck.PostCheckAuthBinding;
import dev.nquangit.corestra.access.postcheck.PostCheckEvidence;
import dev.nquangit.corestra.access.postcheck.PostCheckRequest;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.scenario.ScenarioInstance;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.access.runner.TargetSender.SentTargetRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static dev.nquangit.corestra.access.runner.RunnerSupport.isManual;
import static dev.nquangit.corestra.access.runner.RunnerSupport.providerFor;
import static dev.nquangit.corestra.access.runner.RunnerSupport.requiresData;
import static dev.nquangit.corestra.access.runner.RunnerSupport.warnings;

/** Runs (or renders, in dry runs) the enabled post-check requests of one Access row. */
final class PostCheckRunner {
    private final AccessTargetRequestPreparer preparer;
    private final TargetSender targetSender;
    private final RedactionService redactionService;
    private final dev.nquangit.corestra.auth.runtime.AuthManager authManager;

    PostCheckRunner(AccessTargetRequestPreparer preparer, TargetSender targetSender, RedactionService redactionService,
                    dev.nquangit.corestra.auth.runtime.AuthManager authManager) {
        this.authManager = authManager;
        this.preparer = preparer;
        this.targetSender = targetSender;
        this.redactionService = redactionService;
    }

    PostCheckRunSummary run(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode) {
        if (testCase.postChecks().stream().noneMatch(PostCheckRequest::enabled)) {
            return PostCheckRunSummary.empty();
        }

        ArrayList<PostCheckEvidence> evidence = new ArrayList<>();
        ArrayList<String> warnings = new ArrayList<>();
        boolean assertionFailure = false;
        boolean reviewOrError = false;
        for (PostCheckRequest postCheck : testCase.postChecks()) {
            if (!postCheck.enabled()) {
                continue;
            }
            PostCheckExecution execution = runPostCheck(
                    postCheck,
                    testCase,
                    workspace,
                    targetAuthProfile,
                    targetDataProfile,
                    env,
                    scenario,
                    legacy,
                    mode);
            evidence.add(execution.evidence());
            warnings.addAll(execution.warnings());
            assertionFailure = assertionFailure || execution.assertionFailure();
            reviewOrError = reviewOrError || execution.reviewOrError();
        }

        String reason = "";
        if (assertionFailure) {
            reason = "Post-check assertion failure detected.";
        } else if (reviewOrError) {
            reason = "Post-check execution requires review.";
        }
        return new PostCheckRunSummary(List.copyOf(evidence), List.copyOf(warnings), assertionFailure, reviewOrError, reason);
    }

    DryRunPostCheckSummary dryRun(
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode) {
        if (testCase.postChecks().stream().noneMatch(PostCheckRequest::enabled)) {
            return DryRunPostCheckSummary.empty();
        }

        ArrayList<PostCheckEvidence> evidence = new ArrayList<>();
        ArrayList<String> warnings = new ArrayList<>();
        boolean failed = false;
        for (PostCheckRequest postCheck : testCase.postChecks()) {
            if (!postCheck.enabled()) {
                continue;
            }
            PostCheckExecution execution = dryRunPostCheck(
                    postCheck,
                    workspace,
                    targetAuthProfile,
                    targetDataProfile,
                    env,
                    scenario,
                    legacy,
                    mode);
            evidence.add(execution.evidence());
            warnings.addAll(execution.warnings());
            failed = failed || execution.reviewOrError();
        }
        return new DryRunPostCheckSummary(List.copyOf(evidence), List.copyOf(warnings), failed);
    }

    private PostCheckExecution dryRunPostCheck(
            PostCheckRequest postCheck,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode) {
        long capturedAt = System.currentTimeMillis();
        AccessRequestTemplate template = workspace.templates().get(postCheck.templateId());
        if (template == null) {
            return postCheckError(postCheck, "Dry run: post-check template not found (deleted)", capturedAt);
        }
        DataProfile dataProfile = resolvePostCheckDataProfile(postCheck, targetDataProfile, workspace).orElse(null);
        AuthProfile authProfile = resolvePostCheckAuthProfile(postCheck, targetAuthProfile, dataProfile, workspace)
                .orElse(null);
        if (authProfile == null) {
            return postCheckError(postCheck, "Dry run: post-check auth profile could not be resolved", capturedAt);
        }
        if (requiresData(template) && dataProfile == null) {
            return postCheckError(postCheck, "Dry run: post-check data profile could not be resolved", capturedAt);
        }

        Optional<Map<String, String>> postScenario = dryRunPostCheckScenario(postCheck, scenario, workspace);
        if (postScenario.isEmpty()) {
            return postCheckError(postCheck,
                    "Dry run: post-check scenario not found (deleted)",
                    capturedAt);
        }

        ArrayList<String> baseWarnings = new ArrayList<>();
        AuthProvider authProvider = providerFor(authProfile, workspace);
        if (!isManual(authProfile)) {
            baseWarnings.add("Dry run did not refresh or validate non-manual post-check auth profile: "
                    + authProfile.id());
            if (authProvider == null) {
                baseWarnings.add("Dry run could not resolve post-check auth provider (deleted)");
            }
        }
        PreparedAccessRequest prepared = preparer.prepare(
                template,
                authProfile,
                authProvider,
                dataProfile,
                env,
                postScenario.orElseThrow(),
                legacy,
                mode,
                baseWarnings);
        if (!prepared.success()) {
            return new PostCheckExecution(
                    new PostCheckEvidence(
                            postCheck.id(),
                            postCheck.name(),
                            "",
                            "",
                            Verdict.ERROR,
                            "Dry run post-check render failed: " + prepared.reason(),
                            List.of(),
                            capturedAt),
                    warnings(prepared.warnings(), List.of("Dry run post-check '" + postCheck.name()
                            + "' render failed: " + prepared.reason())),
                    false,
                    true);
        }

        String redactedRequest = redactionService.redactHttpMessage(prepared.rawRequest());
        return new PostCheckExecution(
                new PostCheckEvidence(
                        postCheck.id(),
                        postCheck.name(),
                        redactedRequest,
                        "",
                        Verdict.REVIEW,
                        "Dry run rendered post-check request; no HTTP request was sent",
                        List.of(),
                        Math.max(System.currentTimeMillis(), capturedAt),
                        prepared.rawRequest(),
                        ""),
                prepared.warnings(),
                false,
                false);
    }

    private Optional<Map<String, String>> dryRunPostCheckScenario(
            PostCheckRequest postCheck,
            Map<String, String> scenario,
            AccessWorkspace workspace) {
        if (postCheck.scenarioInstanceId().isBlank()) {
            return Optional.of(Objects.requireNonNullElse(scenario, Map.of()));
        }
        ScenarioInstance instance = workspace.scenarios().get(postCheck.scenarioInstanceId());
        if (instance == null) {
            return Optional.empty();
        }
        LinkedHashMap<String, String> merged = new LinkedHashMap<>(Objects.requireNonNullElse(scenario, Map.of()));
        merged.putAll(instance.toVariableMap());
        return Optional.of(Map.copyOf(merged));
    }

    private PostCheckExecution runPostCheck(
            PostCheckRequest postCheck,
            AccessTestCase testCase,
            AccessWorkspace workspace,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode) {
        long capturedAt = System.currentTimeMillis();
        AccessRequestTemplate template = workspace.templates().get(postCheck.templateId());
        if (template == null) {
            return postCheckError(postCheck, "Post-check template not found (deleted)", capturedAt);
        }
        DataProfile dataProfile = resolvePostCheckDataProfile(postCheck, targetDataProfile, workspace).orElse(null);
        AuthProfile authProfile = resolvePostCheckAuthProfile(postCheck, targetAuthProfile, dataProfile, workspace)
                .orElse(null);
        if (authProfile == null) {
            return postCheckError(postCheck, "Post-check auth profile could not be resolved", capturedAt);
        }
        if (requiresData(template) && dataProfile == null) {
            return postCheckError(postCheck, "Post-check data profile could not be resolved", capturedAt);
        }

        Map<String, String> postScenario = postCheckScenario(postCheck, scenario, workspace);
        if (authManager != null && postCheck.authBinding() != PostCheckAuthBinding.TARGET_ACTOR) {
            // The workspace snapshot is from plan start; another actor may have logged in or expired since.
            dev.nquangit.corestra.auth.runtime.AuthEnsureResult ensured = authManager.ensureAuth(
                    authProfile.id(), testCase.target().environmentId(), env, mode);
            if (ensured.failed()) {
                return postCheckError(postCheck, "Post-check actor auth failed: " + ensured.reason(), capturedAt);
            }
            authProfile = ensured.updatedProfile().orElse(authProfile);
        }
        AuthProvider authProvider = providerFor(authProfile, workspace);
        PreparedAccessRequest prepared = preparer.prepare(
                template,
                authProfile,
                authProvider,
                dataProfile,
                env,
                postScenario,
                legacy,
                mode,
                List.of());
        if (!prepared.success()) {
            return new PostCheckExecution(
                    new PostCheckEvidence(
                            postCheck.id(),
                            postCheck.name(),
                            "",
                            "",
                            Verdict.ERROR,
                            prepared.reason(),
                            List.of(),
                            capturedAt),
                    warnings(prepared.warnings(), List.of("Post-check '" + postCheck.name() + "' render failed: "
                            + prepared.reason())),
                    false,
                    true);
        }

        try {
            SentTargetRequest sent = targetSender.send(prepared.request().orElseThrow(), prepared.rawRequest());
            List<PostCheckAssertionResult> assertionResults =
                    PostCheckAssertions.evaluate(postCheck, sent.response().statusCode(), sent.rawResponse());
            boolean allPassed = assertionResults.stream().allMatch(PostCheckAssertionResult::passed);
            boolean noAssertions = assertionResults.isEmpty();
            Verdict verdict = noAssertions ? Verdict.REVIEW : allPassed ? Verdict.OK : Verdict.SUSPICIOUS;
            String reason = noAssertions ? "No enabled post-check assertions configured"
                    : allPassed ? "Post-check assertions passed" : "Post-check assertion failed";
            String redactedRequest = redactionService.redactHttpMessage(sent.rawRequest());
            String redactedResponse = redactionService.redactHttpMessage(sent.rawResponse());
            ArrayList<String> warnings = new ArrayList<>(prepared.warnings());
            if (noAssertions) {
                warnings.add("Post-check '" + postCheck.name() + "' has no enabled assertions");
            }
            if (!allPassed && !noAssertions) {
                assertionResults.stream()
                        .filter(result -> !result.passed())
                        .forEach(result -> warnings.add("Post-check '" + postCheck.name()
                                + "' assertion failed: " + result.name() + " - " + result.reason()));
            }
            return new PostCheckExecution(
                    new PostCheckEvidence(
                            postCheck.id(),
                            postCheck.name(),
                            redactedRequest,
                            redactedResponse,
                            verdict,
                            reason,
                            assertionResults,
                            Math.max(System.currentTimeMillis(), capturedAt),
                            sent.rawRequest(),
                            sent.rawResponse()),
                    List.copyOf(warnings),
                    !allPassed && !noAssertions,
                    noAssertions);
        } catch (RuntimeException exception) {
            String redactedRequest = redactionService.redactHttpMessage(prepared.rawRequest());
            return new PostCheckExecution(
                    new PostCheckEvidence(
                            postCheck.id(),
                            postCheck.name(),
                            redactedRequest,
                            "",
                            Verdict.ERROR,
                            "Post-check request failed: " + exception.getMessage(),
                            List.of(),
                            Math.max(System.currentTimeMillis(), capturedAt),
                            prepared.rawRequest(),
                            ""),
                    warnings(prepared.warnings(), List.of("Post-check '" + postCheck.name()
                            + "' request failed: " + exception.getMessage())),
                    false,
                    true);
        }
    }

    private PostCheckExecution postCheckError(PostCheckRequest postCheck, String reason, long capturedAt) {
        return new PostCheckExecution(
                new PostCheckEvidence(
                        postCheck.id(),
                        postCheck.name(),
                        "",
                        "",
                        Verdict.ERROR,
                        reason,
                        List.of(),
                        capturedAt),
                List.of("Post-check '" + postCheck.name() + "': " + reason),
                false,
                true);
    }

    private Optional<DataProfile> resolvePostCheckDataProfile(
            PostCheckRequest postCheck,
            DataProfile targetDataProfile,
            AccessWorkspace workspace) {
        if (!postCheck.dataProfileId().isBlank()) {
            return Optional.ofNullable(workspace.dataProfiles().get(postCheck.dataProfileId()));
        }
        return Optional.ofNullable(targetDataProfile);
    }

    private Optional<AuthProfile> resolvePostCheckAuthProfile(
            PostCheckRequest postCheck,
            AuthProfile targetAuthProfile,
            DataProfile dataProfile,
            AccessWorkspace workspace) {
        PostCheckAuthBinding binding = Objects.requireNonNullElse(postCheck.authBinding(), PostCheckAuthBinding.TARGET_ACTOR);
        return switch (binding) {
            case TARGET_ACTOR -> Optional.ofNullable(targetAuthProfile);
            case DATA_OWNER -> dataProfile == null || dataProfile.ownerAuthProfileId().isBlank()
                    ? Optional.empty()
                    : Optional.ofNullable(workspace.authProfiles().get(dataProfile.ownerAuthProfileId()));
            case FIXED_PROFILE -> postCheck.authProfileId().isBlank()
                    ? Optional.empty()
                    : Optional.ofNullable(workspace.authProfiles().get(postCheck.authProfileId()));
        };
    }

    private Map<String, String> postCheckScenario(
            PostCheckRequest postCheck,
            Map<String, String> scenario,
            AccessWorkspace workspace) {
        if (postCheck.scenarioInstanceId().isBlank()) {
            return Objects.requireNonNullElse(scenario, Map.of());
        }
        ScenarioInstance instance = workspace.scenarios().get(postCheck.scenarioInstanceId());
        if (instance == null) {
            return Objects.requireNonNullElse(scenario, Map.of());
        }
        LinkedHashMap<String, String> merged = new LinkedHashMap<>(Objects.requireNonNullElse(scenario, Map.of()));
        merged.putAll(instance.toVariableMap());
        return Map.copyOf(merged);
    }

    private record PostCheckExecution(
            PostCheckEvidence evidence,
            List<String> warnings,
            boolean assertionFailure,
            boolean reviewOrError) {
        private PostCheckExecution {
            evidence = Objects.requireNonNull(evidence, "evidence");
            warnings = List.copyOf(Objects.requireNonNull(warnings, "warnings"));
        }
    }

    record PostCheckRunSummary(
            List<PostCheckEvidence> evidence,
            List<String> warnings,
            boolean assertionFailure,
            boolean reviewOrError,
            String reason) {
        PostCheckRunSummary {
            evidence = List.copyOf(Objects.requireNonNull(evidence, "evidence"));
            warnings = List.copyOf(Objects.requireNonNull(warnings, "warnings"));
            reason = Objects.requireNonNullElse(reason, "");
        }

        static PostCheckRunSummary empty() {
            return new PostCheckRunSummary(List.of(), List.of(), false, false, "");
        }
    }

    record DryRunPostCheckSummary(
            List<PostCheckEvidence> evidence,
            List<String> warnings,
            boolean failed) {
        DryRunPostCheckSummary {
            evidence = List.copyOf(Objects.requireNonNullElse(evidence, List.of()));
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
        }

        static DryRunPostCheckSummary empty() {
            return new DryRunPostCheckSummary(List.of(), List.of(), false);
        }
    }
}
