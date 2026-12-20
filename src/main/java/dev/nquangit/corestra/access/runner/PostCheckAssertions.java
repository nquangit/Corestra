package dev.nquangit.corestra.access.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.nquangit.corestra.http.json.JsonPathSelector;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertion;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionResult;
import dev.nquangit.corestra.access.postcheck.PostCheckRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Evaluates post-check assertions against a captured response. */
final class PostCheckAssertions {
    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder().build();

    private PostCheckAssertions() {
    }

    static List<PostCheckAssertionResult> evaluate(PostCheckRequest postCheck, int statusCode, String rawResponse) {
        ResponseSnapshot snapshot = ResponseSnapshot.from(statusCode, rawResponse);
        ArrayList<PostCheckAssertionResult> results = new ArrayList<>();
        for (PostCheckAssertion assertion : postCheck.assertions()) {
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

    private static AssertionEvaluation evaluateAssertion(PostCheckAssertion assertion, ResponseSnapshot snapshot) {
        return switch (assertion.type()) {
            case STATUS_CODE -> statusMatches(snapshot.statusCode(), assertion);
            case BODY_CONTAINS -> contains(snapshot.body(), assertion.expectedValue(), "body contains");
            case BODY_NOT_CONTAINS -> notContains(snapshot.body(), assertion.expectedValue(), "body does not contain");
            case HEADER_EXISTS -> new AssertionEvaluation(
                    snapshot.header(assertion.expression()).isPresent(),
                    "header exists: " + assertion.expression());
            case HEADER_VALUE_CONTAINS -> snapshot.header(assertion.expression())
                    .map(value -> contains(value, assertion.expectedValue(), "header contains"))
                    .orElseGet(() -> new AssertionEvaluation(false, "header missing: " + assertion.expression()));
            case JSON_PATH_EXISTS -> new AssertionEvaluation(
                    jsonValue(snapshot, assertion.expression()).isPresent(),
                    "JSON path exists: " + assertion.expression());
            case JSON_PATH_EQUALS -> jsonValue(snapshot, assertion.expression())
                    .map(node -> new AssertionEvaluation(
                            jsonComparableValue(node).equals(assertion.expectedValue()),
                            "JSON path equals " + assertion.expectedValue()))
                    .orElseGet(() -> new AssertionEvaluation(false, "JSON path missing: " + assertion.expression()));
            case JSON_PATH_NOT_EQUALS -> jsonValue(snapshot, assertion.expression())
                    .map(node -> new AssertionEvaluation(
                            !jsonComparableValue(node).equals(assertion.expectedValue()),
                            "JSON path does not equal " + assertion.expectedValue()))
                    .orElseGet(() -> new AssertionEvaluation(false, "JSON path missing: " + assertion.expression()));
        };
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

    private static Optional<JsonNode> jsonValue(ResponseSnapshot snapshot, String dotPath) {
        if (dotPath == null || dotPath.isBlank()) {
            return Optional.empty();
        }
        // Post-check assertions compare one value: use the first match of the shared path syntax
        // (indexes, [*], $. prefix and implicit array fan-out), same as evaluation profiles.
        return JsonPathSelector.select(snapshot.jsonBody(OBJECT_MAPPER).orElse(null), dotPath)
                .stream()
                .findFirst();
    }

    private static String jsonComparableValue(JsonNode node) {
        return JsonPathSelector.comparableText(node);
    }
    private record AssertionEvaluation(boolean passed, String reason) {
        private AssertionEvaluation {
            reason = Objects.requireNonNullElse(reason, "");
        }
    }

    private static final class ResponseSnapshot {
        private final int statusCode;
        private final Map<String, String> headers;
        private final String body;
        private JsonNode parsedJson;
        private boolean jsonParsed;

        private ResponseSnapshot(int statusCode, Map<String, String> headers, String body) {
            this.statusCode = statusCode;
            this.headers = headers;
            this.body = body;
        }

        private static ResponseSnapshot from(int statusCode, String rawResponse) {
            String raw = Objects.requireNonNullElse(rawResponse, "");
            String[] sections = raw.split("\\r?\\n\\r?\\n", 2);
            String head = sections.length > 0 ? sections[0] : "";
            String body = sections.length > 1 ? sections[1] : "";
            LinkedHashMap<String, String> headers = new LinkedHashMap<>();
            String[] lines = head.split("\\r?\\n");
            for (int index = 1; index < lines.length; index++) {
                String line = lines[index];
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).strip().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).strip());
                }
            }
            return new ResponseSnapshot(statusCode, Map.copyOf(headers), body);
        }

        private int statusCode() {
            return statusCode;
        }

        private String body() {
            return body;
        }

        private Optional<String> header(String name) {
            if (name == null || name.isBlank()) {
                return Optional.empty();
            }
            return Optional.ofNullable(headers.get(name.strip().toLowerCase(Locale.ROOT)));
        }

        private Optional<JsonNode> jsonBody(ObjectMapper objectMapper) {
            if (!jsonParsed) {
                jsonParsed = true;
                try {
                    parsedJson = objectMapper.readTree(body);
                } catch (RuntimeException | java.io.IOException ignored) {
                    parsedJson = null;
                }
            }
            return Optional.ofNullable(parsedJson);
        }
    }
}
