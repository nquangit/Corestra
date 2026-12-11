package dev.nquangit.corestra.access.runner;


import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthProvider;

import java.util.Objects;

/**
 * Decides whether a target response means the actor's session was lost, using the Auth Provider's
 * enabled failure rules. Shared by Access Testing, Race and live Session Handler traffic so every
 * path interprets the user's rules identically.
 */
public final class TargetAuthFailureDetector {
    /**
     * Returns whether an enabled provider failure rule matches the response.
     *
     * @param provider auth provider whose failure rules are evaluated
     * @param statusCode response status code
     * @param rawResponse raw response text (status line, headers, blank line, body)
     * @return true when a failure rule matches
     */
    public boolean isAuthFailure(AuthProvider provider, int statusCode, String rawResponse) {
        Objects.requireNonNull(provider, "provider");
        return isAuthFailure(provider.failureRules(), statusCode, rawResponse);
    }

    /**
     * Returns whether an enabled failure rule matches the response. Used directly by standalone
     * Session Handler profiles, which own their failure rules instead of an Auth Provider.
     *
     * @param rules failure rules to evaluate
     * @param statusCode response status code
     * @param rawResponse raw response text (status line, headers, blank line, body)
     * @return true when a failure rule matches
     */
    public boolean isAuthFailure(java.util.List<AuthFailureRule> rules, int statusCode, String rawResponse) {
        return matchedRule(rules, statusCode, rawResponse).isPresent();
    }

    /** Name of the first enabled provider failure rule matching the response, or empty. */
    public java.util.Optional<String> matchedRule(AuthProvider provider, int statusCode, String rawResponse) {
        Objects.requireNonNull(provider, "provider");
        return matchedRule(provider.failureRules(), statusCode, rawResponse);
    }

    /** Name of the first enabled failure rule (or AND group) matching the response, or empty. */
    public java.util.Optional<String> matchedRule(java.util.List<AuthFailureRule> rules, int statusCode, String rawResponse) {
        if (rules == null) {
            return java.util.Optional.empty();
        }
        return dev.nquangit.corestra.access.auth.runtime.AuthRuleMatcher.firstMatch(
                dev.nquangit.corestra.access.auth.runtime.AuthRuleMatcher.Rule.of(rules),
                dev.nquangit.corestra.access.auth.AuthRuleScope.TARGET,
                new dev.nquangit.corestra.access.auth.runtime.AuthRuleMatcher.Subject(statusCode, rawResponse, java.util.Map.of()),
                new java.util.ArrayList<>());
    }
}
