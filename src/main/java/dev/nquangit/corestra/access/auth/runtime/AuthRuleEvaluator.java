package dev.nquangit.corestra.access.auth.runtime;


import dev.nquangit.corestra.access.auth.AuthProvider;
import dev.nquangit.corestra.access.auth.AuthRuleScope;
import dev.nquangit.corestra.access.auth.AuthSuccessRule;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Evaluates configured AuthProvider success and failure rules against an auth flow result.
 */
public final class AuthRuleEvaluator {
    /**
     * Evaluates auth rules for a flow run.
     *
     * @param provider auth provider whose rules should be evaluated
     * @param purpose flow purpose
     * @param runResult flow run result
     * @return evaluation result
     */
    public AuthRuleEvaluationResult evaluate(
            AuthProvider provider,
            AuthFlowPurpose purpose,
            AuthFlowRunResult runResult) {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(runResult, "runResult");
        if (!runResult.executed() || !runResult.success()) {
            return AuthRuleEvaluationResult.failure(runResult.reason(), runResult.warnings());
        }

        List<String> warnings = new ArrayList<>(runResult.warnings());
        String kind = purpose.name().toLowerCase(Locale.ROOT);
        java.util.Optional<String> failure = firstMatch(provider.failureRules(), AuthRuleScope.AUTH_FLOW, runResult, warnings);
        if (failure.isPresent()) {
            return AuthRuleEvaluationResult.failure("Auth " + kind + " failure rule matched: " + failure.get(), warnings);
        }
        if (provider.successRules().stream().anyMatch(AuthSuccessRule::enabled)) {
            return firstMatch(provider.successRules(), AuthRuleScope.ANY, runResult, warnings)
                    .map(name -> AuthRuleEvaluationResult.success("Auth " + kind + " success rule matched: " + name, warnings))
                    .orElseGet(() -> AuthRuleEvaluationResult.failure(
                            "No enabled auth " + kind + " success rule matched", warnings));
        }
        return AuthRuleEvaluationResult.success(runResult.reason(), warnings);
    }

    /**
     * Returns the first matching lone rule or AND group of {@code rules} (success or failure rules) against the flow's
     * final response and extracted variables; failure rules outside {@code scope} are skipped.
     */
    public java.util.Optional<String> firstMatch(List<?> rules, AuthRuleScope scope, AuthFlowRunResult run, List<String> warnings) {
        return AuthRuleMatcher.firstMatch(AuthRuleMatcher.Rule.of(rules), scope,
                new AuthRuleMatcher.Subject(run.finalStatusCode(), run.finalResponseRaw(), run.extractedVariables()), warnings);
    }
}
