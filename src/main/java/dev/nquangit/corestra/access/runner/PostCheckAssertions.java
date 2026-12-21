package dev.nquangit.corestra.access.runner;

import com.fasterxml.jackson.databind.JsonNode;
import dev.nquangit.corestra.access.evaluate.EvaluationResult;
import dev.nquangit.corestra.access.evaluate.ResponseView;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.ResponseAssertion;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertion;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionResult;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionType;
import dev.nquangit.corestra.access.postcheck.PostCheckRequest;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.http.json.JsonPathSelector;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Evaluates post-check assertions, and a row's own response assertions, against a captured response. */
final class PostCheckAssertions {
    private PostCheckAssertions() {
    }

    static List<PostCheckAssertionResult> evaluate(PostCheckRequest postCheck, int statusCode, String rawResponse) {
        return evaluate(postCheck.assertions(), statusCode, rawResponse);
    }

    static List<PostCheckAssertionResult> evaluate(List<PostCheckAssertion> assertions, int statusCode,
                                                   String rawResponse) {
        ResponseView snapshot = ResponseView.of(statusCode, rawResponse);
        ArrayList<PostCheckAssertionResult> results = new ArrayList<>();
        for (PostCheckAssertion assertion : assertions) {
            if (!assertion.enabled()) {
                continue;
            }
            AssertionEvaluation evaluation = evaluateAssertion(assertion, snapshot);
            boolean passed = assertion.negate() ? !evaluation.passed() : evaluation.passed();
            String reason = assertion.negate() ? "negated: " + evaluation.reason() : evaluation.reason();
            results.add(new PostCheckAssertionResult(assertion.id(), assertion.name(), passed, reason));
        }
        return List.copyOf(results);
    }

    /**
     * {@code evaluation} after the row's own enabled response assertions: a failed one counts like a failed
     * post-check assertion (SUSPICIOUS on DENY/READ_ONLY/MASKED rows, otherwise REVIEW; ERROR stays).
     */
    static EvaluationResult rowChecked(EvaluationResult evaluation, AccessTestCase testCase, int statusCode,
                                       String rawResponse) {
        List<PostCheckAssertion> assertions = new ArrayList<>();
        List<String> warnings = new ArrayList<>(evaluation.warnings());
        for (ResponseAssertion assertion : testCase.assertions()) {
            if (!assertion.enabled()) {
                continue;
            }
            PostCheckAssertionType type = switch (assertion.type()) {
                case STATUS_CODE -> PostCheckAssertionType.STATUS_CODE;
                case BODY_CONTAINS -> PostCheckAssertionType.BODY_CONTAINS;
                case BODY_NOT_CONTAINS -> PostCheckAssertionType.BODY_NOT_CONTAINS;
                case HEADER_EXISTS -> PostCheckAssertionType.HEADER_EXISTS;
                case HEADER_VALUE -> PostCheckAssertionType.HEADER_VALUE_CONTAINS;
                case JSON_PATH -> assertion.expectedValue().isBlank()
                        ? PostCheckAssertionType.JSON_PATH_EXISTS : PostCheckAssertionType.JSON_PATH_EQUALS;
                case BODY_MATCHES_REGEX -> PostCheckAssertionType.BODY_MATCHES_REGEX;
                case HEADER_MATCHES_REGEX -> PostCheckAssertionType.HEADER_VALUE_MATCHES_REGEX;
                case JSON_PATH_MATCHES_REGEX -> PostCheckAssertionType.JSON_PATH_MATCHES_REGEX;
                case CUSTOM -> null;
            };
            if (type == null) {
                warnings.add("Assertion '" + assertion.name() + "' is CUSTOM and is not checked automatically");
                continue;
            }
            assertions.add(new PostCheckAssertion(assertion.id(), assertion.name(), true, type,
                    assertion.expression(), assertion.expectedValue(), false));
        }
        List<String> failures = evaluate(assertions, statusCode, rawResponse).stream()
                .filter(result -> !result.passed())
                .map(result -> "assertion '" + result.name() + "' failed (" + result.reason() + ")")
                .toList();
        if (failures.isEmpty()) {
            return warnings.size() == evaluation.warnings().size()
                    ? evaluation
                    : new EvaluationResult(evaluation.verdict(), evaluation.reason(), warnings);
        }
        ExpectedResult expected = testCase.expected();
        Verdict verdict = evaluation.verdict() == Verdict.ERROR ? Verdict.ERROR
                : expected == ExpectedResult.DENY || expected == ExpectedResult.READ_ONLY
                || expected == ExpectedResult.MASKED || evaluation.verdict() == Verdict.SUSPICIOUS
                ? Verdict.SUSPICIOUS : Verdict.REVIEW;
        return new EvaluationResult(verdict, evaluation.reason() + " Row " + String.join("; ", failures) + ".",
                warnings);
    }

    private static AssertionEvaluation evaluateAssertion(PostCheckAssertion assertion, ResponseView snapshot) {
        String expected = assertion.expectedValue();
        return switch (assertion.type()) {
            case STATUS_CODE -> statusMatches(snapshot.statusCode(), assertion);
            case BODY_CONTAINS -> contains(snapshot.body(), expected, "body contains");
            case BODY_NOT_CONTAINS -> notContains(snapshot.body(), expected, "body does not contain");
            case HEADER_EXISTS -> new AssertionEvaluation(
                    snapshot.header(assertion.expression()).isPresent(),
                    "header exists: " + assertion.expression());
            case HEADER_VALUE_CONTAINS -> snapshot.header(assertion.expression())
                    .map(value -> contains(value, expected, "header contains"))
                    .orElseGet(() -> new AssertionEvaluation(false, "header missing: " + assertion.expression()));
            case JSON_PATH_EXISTS -> json(snapshot, assertion, values -> new AssertionEvaluation(
                    !values.isEmpty(), "JSON path exists: " + assertion.expression()));
            // Every match counts: EQUALS passes when any match equals, NOT_EQUALS when none does.
            case JSON_PATH_EQUALS -> json(snapshot, assertion, values -> values.isEmpty() ? missing(assertion)
                    : new AssertionEvaluation(values.stream().anyMatch(node -> text(node).equals(expected)),
                    "JSON path equals " + expected + matches(values)));
            case JSON_PATH_NOT_EQUALS -> json(snapshot, assertion, values -> values.isEmpty() ? missing(assertion)
                    : new AssertionEvaluation(values.stream().noneMatch(node -> text(node).equals(expected)),
                    "JSON path does not equal " + expected + matches(values)));
            case BODY_MATCHES_REGEX -> regex(snapshot.body(), expected, "body matches");
            case HEADER_VALUE_MATCHES_REGEX -> snapshot.header(assertion.expression())
                    .map(value -> regex(value, expected, "header matches"))
                    .orElseGet(() -> new AssertionEvaluation(false, "header missing: " + assertion.expression()));
            case JSON_PATH_MATCHES_REGEX -> json(snapshot, assertion, values -> {
                if (values.isEmpty()) {
                    return missing(assertion);
                }
                if (ResponseView.finds("", expected).isEmpty()) {
                    return new AssertionEvaluation(false, "invalid or too slow regex: " + expected);
                }
                return new AssertionEvaluation(values.stream()
                        .anyMatch(node -> ResponseView.finds(text(node), expected).orElse(false)),
                        "JSON path matches " + expected + matches(values));
            });
        };
    }

    private static AssertionEvaluation json(ResponseView snapshot, PostCheckAssertion assertion,
                                            java.util.function.Function<List<JsonNode>, AssertionEvaluation> check) {
        if (snapshot.notJson()) {
            return new AssertionEvaluation(false, "response body is not JSON: " + assertion.expression());
        }
        return check.apply(snapshot.jsonValues(assertion.expression()));
    }

    private static AssertionEvaluation missing(PostCheckAssertion assertion) {
        return new AssertionEvaluation(false, "JSON path missing: " + assertion.expression());
    }

    private static String matches(List<JsonNode> values) {
        return values.size() > 1 ? " (" + values.size() + " matches)" : "";
    }

    private static AssertionEvaluation regex(String text, String regex, String label) {
        Optional<Boolean> found = ResponseView.finds(text, regex);
        return found.map(value -> new AssertionEvaluation(value, label + " " + regex))
                .orElseGet(() -> new AssertionEvaluation(false, "invalid or too slow regex: " + regex));
    }

    private static AssertionEvaluation statusMatches(int statusCode, PostCheckAssertion assertion) {
        String expected = !assertion.expectedValue().isBlank() ? assertion.expectedValue() : assertion.expression();
        for (String token : expected.split(",")) {
            String value = token.strip();
            if (value.isBlank()) {
                continue;
            }
            if (value.contains("-")) {
                String[] bounds = value.split("-", 2);
                try {
                    int lower = Integer.parseInt(bounds[0].strip());
                    int upper = Integer.parseInt(bounds[1].strip());
                    if (statusCode >= lower && statusCode <= upper) {
                        return new AssertionEvaluation(true, "status " + statusCode + " in " + value);
                    }
                } catch (NumberFormatException ignored) {
                    return new AssertionEvaluation(false, "invalid status range: " + value);
                }
                continue;
            }
            try {
                if (statusCode == Integer.parseInt(value)) {
                    return new AssertionEvaluation(true, "status " + statusCode + " matched");
                }
            } catch (NumberFormatException ignored) {
                return new AssertionEvaluation(false, "invalid status code: " + value);
            }
        }
        return new AssertionEvaluation(false, "status " + statusCode + " did not match " + expected);
    }

    private static AssertionEvaluation contains(String source, String expected, String label) {
        return new AssertionEvaluation(source.contains(expected), label + ": " + expected);
    }

    private static AssertionEvaluation notContains(String source, String expected, String label) {
        return new AssertionEvaluation(!source.contains(expected), label + ": " + expected);
    }

    private static String text(JsonNode node) {
        return JsonPathSelector.comparableText(node);
    }

    private record AssertionEvaluation(boolean passed, String reason) {
        private AssertionEvaluation {
            reason = Objects.requireNonNullElse(reason, "");
        }
    }
}
