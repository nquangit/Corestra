package dev.nquangit.corestra.http.inject;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.transform.JsonCast;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Suggests variable injection rules from extractor names produced by earlier flow steps and from
 * stored values (credentials, auth state, data profiles) whose key or value matches a request field.
 */
public final class InjectionSuggestionService {
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Finds request fields whose name equals a variable extracted by an earlier enabled step.
     * Existing equivalent rules are excluded.
     *
     * @param flow active flow
     * @param currentStep step whose request will receive the rules
     * @return ordered suggestions
     */
    public List<Suggestion> suggest(FlowDefinition flow, FlowStep currentStep) {
        return suggest(flow, currentStep, Map.of());
    }

    /**
     * Same as {@link #suggest(FlowDefinition, FlowStep)}, also matching stored variables.
     *
     * @param storedValues full variable key (for example {@code credentials.Username}) to its stored
     *                     value; a request field matches when its name equals the key's last segment
     *                     (case-insensitive) or its literal value equals the stored value. Earlier
     *                     extractors win over stored keys with the same name.
     */
    public List<Suggestion> suggest(FlowDefinition flow, FlowStep currentStep, Map<String, String> storedValues) {
        Objects.requireNonNull(flow, "flow");
        Objects.requireNonNull(currentStep, "currentStep");
        Map<String, VariableSource> variables = earlierVariables(flow, currentStep);
        Map<String, VariableSource> byValue = new LinkedHashMap<>();
        storedValues.forEach((key, value) -> {
            int dot = key.lastIndexOf('.');
            String store = dot < 0 ? "Stored" : key.substring(0, dot);
            variables.putIfAbsent(key.substring(dot + 1).toLowerCase(Locale.ROOT),
                    new VariableSource(key, store, "name match", value));
            if (valueMatchable(value)) byValue.putIfAbsent(value, new VariableSource(key, store, "value match", value));
        });
        if (variables.isEmpty()) return List.of();
        Matcher matcher = new Matcher(variables, byValue);

        List<Suggestion> suggestions = new ArrayList<>();
        StoredRequestTemplate request = currentStep.requestTemplate();
        String contentType = "";
        for (String header : request.headerLines()) {
            int colon = header.indexOf(':');
            if (colon <= 0) continue;
            String name = header.substring(0, colon).strip();
            String value = header.substring(colon + 1).strip();
            if (name.equalsIgnoreCase("Content-Type")) contentType = value.toLowerCase(Locale.ROOT);
            if (name.equalsIgnoreCase("Cookie")) {
                for (String pair : value.split(";")) {
                    int equals = pair.indexOf('=');
                    if (equals > 0) {
                        String cookieName = pair.substring(0, equals).strip();
                        matcher.add(suggestions, cookieName, pair.substring(equals + 1).strip(),
                                InjectRule.Target.REQUEST_COOKIE, cookieName);
                    }
                }
            } else {
                matcher.add(suggestions, name, value, InjectRule.Target.REQUEST_HEADER, name);
            }
        }

        int queryStart = request.pathAndQuery().indexOf('?');
        if (queryStart >= 0) {
            addPairs(suggestions, matcher, request.pathAndQuery().substring(queryStart + 1),
                    InjectRule.Target.REQUEST_QUERY_PARAMETER);
        }
        if (contentType.contains("application/x-www-form-urlencoded")) {
            addPairs(suggestions, matcher, request.body(), InjectRule.Target.REQUEST_FORM_FIELD);
        } else if (contentType.contains("json") || looksLikeJson(request.body())) {
            addJsonPaths(suggestions, matcher, request.body());
        }

        Set<String> existing = new LinkedHashSet<>();
        for (InjectRule rule : currentStep.injectRules()) {
            for (String key : rule.referencedVariableKeys()) {
                existing.add(identity(rule.target(), rule.targetSelector(), key));
            }
        }
        return suggestions.stream()
                .filter(suggestion -> !existing.contains(identity(
                        suggestion.rule().target(), suggestion.rule().targetSelector(),
                        suggestion.rule().valueSourceKey())))
                .distinct()
                .toList();
    }

    private static Map<String, VariableSource> earlierVariables(FlowDefinition flow, FlowStep currentStep) {
        Map<String, VariableSource> result = new LinkedHashMap<>();
        boolean found = false;
        for (FlowStep step : flow.steps()) {
            if (step.id().equals(currentStep.id())) {
                found = true;
                break;
            }
            if (!step.enabled()) continue;
            for (ExtractRule rule : step.extractRules()) {
                if (rule.enabled()) {
                    result.put(rule.targetVariableName().toLowerCase(Locale.ROOT),
                            new VariableSource(rule.targetVariableName(), step.name(), rule.name(), null));
                }
            }
        }
        if (!found) result.clear();
        return result;
    }

    private static void addPairs(List<Suggestion> suggestions, Matcher matcher,
                                 String encodedPairs, InjectRule.Target target) {
        if (encodedPairs == null || encodedPairs.isBlank()) return;
        for (String pair : encodedPairs.split("&")) {
            int equals = pair.indexOf('=');
            String rawName = equals < 0 ? pair : pair.substring(0, equals);
            String name = decode(rawName);
            matcher.add(suggestions, name, equals < 0 ? "" : decode(pair.substring(equals + 1)), target, name);
        }
    }

    private static String decode(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            return raw;
        }
    }

    private void addJsonPaths(List<Suggestion> suggestions, Matcher matcher, String body) {
        try {
            JsonNode root = mapper.readTree(body);
            if (root != null && root.isObject()) walkJsonObject(suggestions, matcher, root, "", 0);
        } catch (Exception ignored) {
            // Invalid JSON cannot produce a safe structured suggestion.
        }
    }

    private void walkJsonObject(List<Suggestion> suggestions, Matcher matcher,
                                JsonNode node, String prefix, int depth) {
        if (depth > 16 || !node.isObject()) return;
        node.fields().forEachRemaining(entry -> {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            JsonNode value = entry.getValue();
            matcher.add(suggestions, entry.getKey(), value.isValueNode() ? value.asText() : "",
                    InjectRule.Target.REQUEST_JSON_PATH, path, value.toString(), JsonCast.forNode(value));
            if (value.isObject()) {
                walkJsonObject(suggestions, matcher, value, path, depth + 1);
            }
        });
    }

    /** Short or boolean-like values match too many unrelated fields to be useful. */
    private static boolean valueMatchable(String value) {
        if (value == null || value.strip().length() < 3) return false;
        return !Set.of("true", "false", "null").contains(value.strip().toLowerCase(Locale.ROOT));
    }

    private record Matcher(Map<String, VariableSource> byName, Map<String, VariableSource> byValue) {
        void add(List<Suggestion> suggestions, String candidateName, String literalValue,
                 InjectRule.Target target, String selector) {
            add(suggestions, candidateName, literalValue, target, selector, literalValue, null);
        }

        /** {@code shown} is the current value as displayed; {@code cast} keeps a typed JSON field typed. */
        void add(List<Suggestion> suggestions, String candidateName, String literalValue,
                 InjectRule.Target target, String selector, String shown, String cast) {
            VariableSource source = byName.get(candidateName.toLowerCase(Locale.ROOT));
            if (source == null && valueMatchable(literalValue)) source = byValue.get(literalValue);
            if (source != null) addRule(suggestions, source, target, selector, shown, cast);
        }
    }

    private static void addRule(List<Suggestion> suggestions, VariableSource source,
                                InjectRule.Target target, String selector, String shown, String cast) {
        // A typed JSON field keeps its type only when the known new value fits it (unknown values: the injector keeps it).
        List<String> transforms = cast != null && source.value() != null && JsonCast.valid(cast, source.value())
                ? List.of(cast) : List.of();
        InjectRule rule = new InjectRule(UUID.randomUUID().toString(),
                "Inject " + source.variableName() + " into " + selector, true, target, selector,
                InjectRule.ValueSourceType.VARIABLE, source.variableName(), "",
                InjectRule.WriteStrategy.OVERWRITE, transforms);
        suggestions.add(new Suggestion(rule, source.stepName(), source.ruleName(), shown, source.value()));
    }

    private static boolean looksLikeJson(String body) {
        return Objects.requireNonNullElse(body, "").stripLeading().startsWith("{");
    }

    private static String identity(InjectRule.Target target, String selector, String variable) {
        return target + "\u0000" + selector.toLowerCase(Locale.ROOT) + "\u0000" + variable;
    }

    /** Suggested rule and the extractor that made its variable available. */
    /**
     * @param currentValue the value the request holds now, as shown (JSON fields as JSON: {@code 1024}, {@code "abc"})
     * @param injectedValue the value the rule will write, or null when an earlier step extracts it at run time
     */
    public record Suggestion(InjectRule rule, String sourceStepName, String sourceRuleName,
                             String currentValue, String injectedValue) {
        public Suggestion(InjectRule rule, String sourceStepName, String sourceRuleName) {
            this(rule, sourceStepName, sourceRuleName, null, null);
        }

        /** Human-readable review label: where, current value → new value, and where the new value comes from. */
        public String displayLabel() {
            String chain = rule.transformChain().isEmpty() ? "" : "|" + String.join("|", rule.transformChain());
            String now = currentValue == null ? "" : "  " + clip(currentValue) + "  →";
            String next = injectedValue == null ? "" : " = " + clip(injectedValue);
            return rule.target() + "  " + rule.targetSelector() + now + "  {{" + rule.valueSourceKey() + chain + "}}"
                    + next + "  (" + sourceStepName + " / " + sourceRuleName + ")";
        }

        private static String clip(String value) {
            String line = value.replaceAll("\\s+", " ");
            return line.isEmpty() ? "(empty)" : line.length() <= 40 ? line : line.substring(0, 40) + "…";
        }
    }

    private record VariableSource(String variableName, String stepName, String ruleName, String value) {
    }
}
