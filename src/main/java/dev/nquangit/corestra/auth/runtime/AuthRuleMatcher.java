package dev.nquangit.corestra.auth.runtime;

import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthRuleOptions;
import dev.nquangit.corestra.auth.AuthRuleScope;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.retry.RetryCondition;
import dev.nquangit.corestra.http.retry.RetryConditionSource;
import dev.nquangit.corestra.http.retry.RetryMessage;
import dev.nquangit.corestra.http.retry.RetryRuleEvaluator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Matches Auth Provider / Session Handler success and failure rules against one response (and, for auth flows, the
 * variables the flow extracted). Comparisons reuse the Global Retry condition engine, so operators, case and NOT
 * behave the same everywhere. Rules with group 0 match on their own; rules sharing a group 1-20 must all match.
 */
public final class AuthRuleMatcher {
    private static final RetryRuleEvaluator EVALUATOR = new RetryRuleEvaluator();

    private AuthRuleMatcher() {
    }

    /** One rule reduced to what matching needs. */
    public record Rule(String name, boolean enabled, AuthRuleType type, String expression, String expectedValue,
                       AuthRuleOptions options) {
        public Rule {
            type = Objects.requireNonNullElse(type, AuthRuleType.CUSTOM);
            expression = expression == null ? "" : expression;
            expectedValue = expectedValue == null ? "" : expectedValue;
            options = Objects.requireNonNullElse(options, AuthRuleOptions.LEGACY);
        }

        /** Adapts success and failure rules; other objects are ignored. */
        public static List<Rule> of(List<?> rules) {
            List<Rule> out = new ArrayList<>();
            for (Object rule : rules == null ? List.of() : rules) {
                if (rule instanceof AuthSuccessRule r) {
                    out.add(new Rule(r.name(), r.enabled(), r.type(), r.expression(), r.expectedValue(), r.options()));
                } else if (rule instanceof AuthFailureRule r) {
                    out.add(new Rule(r.name(), r.enabled(), r.type(), r.expression(), r.expectedValue(), r.options()));
                }
            }
            return out;
        }

        /** Whether the rule judges responses of this kind. */
        public boolean appliesTo(AuthRuleScope scope) {
            return options.appliesTo() == AuthRuleScope.ANY || scope == AuthRuleScope.ANY || options.appliesTo() == scope;
        }
    }

    /** What is judged: a response (raw text, status) and the variables extracted while producing it. */
    public record Subject(int status, String rawResponse, Map<String, String> variables) {
        public Subject {
            rawResponse = rawResponse == null ? "" : rawResponse;
            variables = variables == null ? Map.of() : variables;
        }
    }

    /**
     * Returns a label of the first matching lone rule or AND group ("a + b"), or empty when nothing matches.
     * Disabled rules and rules outside {@code scope} are skipped; invalid rules never match and add a warning.
     */
    public static Optional<String> firstMatch(List<Rule> rules, AuthRuleScope scope, Subject subject, List<String> warnings) {
        RetryMessage message = message(subject);
        Map<Integer, List<Rule>> groups = new LinkedHashMap<>();
        for (Rule rule : rules) {
            if (!rule.enabled() || !rule.appliesTo(scope)) continue;
            if (rule.options().group() == 0) {
                if (matches(rule, message, subject, warnings)) return Optional.of(rule.name());
            } else {
                groups.computeIfAbsent(rule.options().group(), g -> new ArrayList<>()).add(rule);
            }
        }
        for (List<Rule> group : groups.values()) {
            if (group.stream().allMatch(rule -> matches(rule, message, subject, warnings))) {
                return Optional.of(String.join(" + ", group.stream().map(Rule::name).toList()));
            }
        }
        return Optional.empty();
    }

    /** The comparison a rule uses: its own operator, or its type's original fixed one. */
    public static StepConditionOperator operator(AuthRuleType type, String expectedValue, AuthRuleOptions options) {
        if (options != null && options.operator() != null) return options.operator();
        return switch (Objects.requireNonNullElse(type, AuthRuleType.CUSTOM)) {
            case HEADER_EXISTS, HEADER, VARIABLE -> StepConditionOperator.EXISTS;
            case BODY_CONTAINS, BODY, FULL_RESPONSE, CUSTOM -> StepConditionOperator.CONTAINS;
            case BODY_NOT_CONTAINS -> StepConditionOperator.NOT_CONTAINS;
            case JSON_PATH -> expectedValue == null || expectedValue.isBlank()
                    ? StepConditionOperator.EXISTS : StepConditionOperator.EQUALS;
            case STATUS_CODE -> StepConditionOperator.EQUALS;
            case BODY_LENGTH -> StepConditionOperator.NUMERIC_GT;
        };
    }

    /** Whether the type reads a named thing (header, JSON path, variable) from Expression. */
    public static boolean usesSelector(AuthRuleType type) {
        return type == AuthRuleType.HEADER_EXISTS || type == AuthRuleType.HEADER || type == AuthRuleType.JSON_PATH
                || type == AuthRuleType.VARIABLE;
    }

    private static boolean matches(Rule rule, RetryMessage message, Subject subject, List<String> warnings) {
        if (rule.type() == AuthRuleType.CUSTOM) {
            warnings.add("Auth rule '" + rule.name() + "' has an unsupported type; pick a type from the list");
            return false;
        }
        boolean selector = usesSelector(rule.type());
        String value = selector ? rule.expectedValue() : ruleText(rule);
        StepConditionOperator operator = operator(rule.type(), rule.expectedValue(), rule.options());
        // Rules saved before options existed compared case-sensitively.
        boolean caseSensitive = rule.options().operator() == null || !rule.options().ignoreCase();
        RetryCondition condition;
        try {
            condition = new RetryCondition(true, 1, source(rule.type()), selector && rule.type() != AuthRuleType.VARIABLE
                    ? rule.expression() : "", operator, value, caseSensitive, rule.options().negate());
        } catch (IllegalArgumentException invalid) {
            warnings.add("Auth rule '" + rule.name() + "' ignored: " + invalid.getMessage());
            return false;
        }
        if (rule.type() == AuthRuleType.VARIABLE) {
            return RetryRuleEvaluator.matchesValues(condition, variable(subject.variables(), rule.expression()));
        }
        return EVALUATOR.matches(condition, message);
    }

    private static RetryConditionSource source(AuthRuleType type) {
        return switch (type) {
            case HEADER_EXISTS, HEADER -> RetryConditionSource.RESPONSE_HEADER;
            case BODY_CONTAINS, BODY_NOT_CONTAINS, BODY -> RetryConditionSource.RESPONSE_BODY;
            case JSON_PATH -> RetryConditionSource.RESPONSE_JSON_PATH;
            case FULL_RESPONSE -> RetryConditionSource.RESPONSE_FULL_MESSAGE;
            case BODY_LENGTH -> RetryConditionSource.BODY_LENGTH;
            default -> RetryConditionSource.STATUS; // STATUS_CODE; VARIABLE reads its own values
        };
    }

    /** Looks a variable up by exact name, then with or without the {@code auth.} prefix. */
    private static List<String> variable(Map<String, String> variables, String name) {
        String key = name == null ? "" : name.strip();
        for (String candidate : List.of(key, "auth." + key, key.startsWith("auth.") ? key.substring(5) : key)) {
            String value = variables.get(candidate);
            if (value != null) return List.of(WireText.readable(value));
        }
        return List.of();
    }

    private static String ruleText(Rule rule) {
        return !rule.expectedValue().isBlank() ? rule.expectedValue().strip() : rule.expression().strip();
    }

    private static RetryMessage message(Subject subject) {
        try {
            RetryMessage parsed = RetryMessage.parse(subject.rawResponse(), "", "");
            return subject.status() > 0 && subject.status() != parsed.status()
                    ? new RetryMessage(parsed.response(), subject.status(), "", "", List.of()) : parsed;
        } catch (IllegalArgumentException noStatusLine) {
            String raw = subject.rawResponse().replace("\r\n", "\n");
            int split = raw.indexOf("\n\n");
            return new RetryMessage(new HttpMessageSnapshot("HTTP/1.1 " + subject.status(), List.of(),
                    split < 0 ? "" : raw.substring(split + 2)), subject.status(), "", "", List.of());
        }
    }
}
