package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.auth.runtime.TargetAuthFailureDetector;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.integration.HttpClient;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

import static dev.nquangit.corestra.access.runner.RunnerSupport.isManual;

/** Sends a prepared Access target request and decides whether a target auth failure gets one retry. */
final class TargetSender {
    private final HttpClient httpClient;
    private final StoredRequestHttpRequestAdapter requestAdapter;
    private final AuthManager authManager;
    private final TargetAuthFailureDetector targetAuthFailureDetector;

    TargetSender(HttpClient httpClient, StoredRequestHttpRequestAdapter requestAdapter, AuthManager authManager,
                 TargetAuthFailureDetector targetAuthFailureDetector) {
        this.httpClient = httpClient;
        this.requestAdapter = requestAdapter;
        this.authManager = authManager;
        this.targetAuthFailureDetector = targetAuthFailureDetector;
    }

    SentTargetRequest send(StoredRequestTemplate request, String rawRequest) {
        HttpResponse response = httpClient.send(requestAdapter.toHttpRequest(request));
        return new SentTargetRequest(request, rawRequest, response, rawResponse(response));
    }

    static void logAuthRetry(AuthProfile actor, AuthProvider provider, SentTargetRequest sent) {
        if (!CorestraLog.isEnabled(CorestraLog.Level.INFO)) return;
        try {
            String rule = dev.nquangit.corestra.auth.runtime.AuthRuleMatcher.firstMatch(
                    dev.nquangit.corestra.auth.runtime.AuthRuleMatcher.Rule.of(provider.failureRules()),
                    dev.nquangit.corestra.auth.AuthRuleScope.TARGET,
                    new dev.nquangit.corestra.auth.runtime.AuthRuleMatcher.Subject(
                            sent.response().statusCode(), sent.rawResponse(), Map.of()),
                    new ArrayList<>()).orElse("?");
            CorestraLog.info(CorestraLog.Area.ACCESS, actor.name(), "Target response matched failure rule \""
                            + rule + "\" (HTTP " + sent.response().statusCode() + "); re-authenticating and resending once",
                    CorestraLog.details("provider", provider.name(), "policy", provider.targetRetryPolicy()));
        } catch (RuntimeException ignored) {
            // Logging must never change a run result.
        }
    }

    boolean shouldRetryAuth(
            AuthProfile authProfile,
            AuthProvider authProvider,
            SentTargetRequest sent) {
        return authManager != null
                && authProvider != null
                && authProvider.enabled()
                && !isManual(authProfile)
                && authProvider.targetRetryPolicy() != AuthRetryPolicy.NO_RETRY
                && AuthManager.canLogIn(authProvider) // nothing to retry with: the row keeps the target's answer
                && targetAuthFailureDetector.isAuthFailure(
                        authProvider,
                        sent.response().statusCode(),
                        sent.rawResponse());
    }

    /**
     * Why the final target response says the actor's own session is not valid, or empty. A dead session makes
     * every expectation meaningless (a 401 on a DENY row is not a deny), so the row needs review.
     */
    java.util.Optional<String> deadSession(AuthProfile actor, AuthProvider provider,
                                           dev.nquangit.corestra.access.matrix.ExpectedResult expected,
                                           SentTargetRequest sent) {
        if (actor == null || actor.anonymous()) {
            return java.util.Optional.empty();
        }
        int status = sent.response().statusCode();
        if (provider != null && !isManual(actor)) {
            java.util.Optional<String> rule = targetAuthFailureDetector.matchedRule(provider, status, sent.rawResponse());
            // A retry policy with nothing to log in with: no fresh login has shown that this 403 is not the session's end.
            boolean unproven = provider.targetRetryPolicy() != AuthRetryPolicy.NO_RETRY && !AuthManager.canLogIn(provider);
            if (rule.isPresent() && status == 403 && !unproven && (expected == dev.nquangit.corestra.access.matrix.ExpectedResult.DENY
                    || expected == dev.nquangit.corestra.access.matrix.ExpectedResult.READ_ONLY)) {
                // A 403 is the deny such a row expects: only a rule that reads more than the status proves a dead session.
                rule = targetAuthFailureDetector.matchedRule(provider.withFailureRules(provider.failureRules().stream()
                        .filter(failure -> failure.type() != dev.nquangit.corestra.auth.AuthRuleType.STATUS_CODE).toList()),
                        status, sent.rawResponse());
            }
            if (rule.isPresent()) {
                return java.util.Optional.of("Actor session invalid: the response matched failure rule \""
                        + rule.get() + "\" of " + provider.name() + " (HTTP " + status + ")");
            }
        }
        if (isManual(actor) && expected == dev.nquangit.corestra.access.matrix.ExpectedResult.DENY && status == 401) {
            return java.util.Optional.of("Actor session may be invalid: HTTP 401 for manual actor " + actor.name()
                    + " on a DENY row; check its credentials before trusting the deny");
        }
        return java.util.Optional.empty();
    }

    static String rawResponse(HttpResponse response) {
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

    record SentTargetRequest(
            StoredRequestTemplate request,
            String rawRequest,
            HttpResponse response,
            String rawResponse) {
        SentTargetRequest {
            request = Objects.requireNonNull(request, "request");
            rawRequest = Objects.requireNonNull(rawRequest, "rawRequest");
            response = Objects.requireNonNull(response, "response");
            rawResponse = Objects.requireNonNull(rawResponse, "rawResponse");
        }
    }
}
