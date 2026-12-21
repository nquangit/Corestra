package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStepEffective;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Builds the initial variable map used by an explicit Flowise run. */
public final class FlowRunContext {
    private FlowRunContext() {
    }

    /**
     * Builds scoped variables from the selected shared auth profile, Access Testing data profile,
     * and custom values.
     * Profile values are exposed through their documented scope only, which keeps collisions
     * deterministic when credential, auth, and data keys share the same suffix.
     *
     * @param authProfile selected auth profile, or {@code null}
     * @param dataProfile selected data profile, or {@code null}
     * @param customVariables user supplied variables; these override profile-derived values
     * @return immutable initial variable map
     */
    public static Map<String, String> variables(
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> customVariables) {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        if (authProfile != null) {
            authProfile.credentials().forEach((key, value) -> values.put("credentials." + key, value));
            authProfile.state().variables().forEach((key, value) -> values.put("auth." + key, value));
            authProfile.state().headers().forEach((key, value) -> values.put("auth.header." + key, value));
            authProfile.state().cookies().forEach((key, value) -> values.put("auth.cookie." + key, value));
        }
        if (dataProfile != null) {
            dataProfile.values().forEach((key, value) -> values.put("data." + key, value));
        }
        if (customVariables != null) {
            customVariables.forEach((key, value) -> {
                String normalized = normalizeKey(key);
                if (values.containsKey(normalized)) {
                    values.remove(normalized);
                }
                values.put(normalized, Objects.requireNonNullElse(value, ""));
            });
        }
        return Map.copyOf(values);
    }

    /**
     * Profile-scoped keys ({@code credentials.*}, {@code auth.*}, {@code data.*}) that enabled inject rules need but
     * neither {@code initialVariables}, the flow's default variables nor an earlier extractor provides; whole flow when
     * {@code onlyStep} is null.
     */
    static List<String> missingScopedVariables(FlowDefinition flow, FlowStep onlyStep, Map<String, String> initialVariables) {
        return missingVariables(flow, onlyStep, initialVariables, false);
    }

    /** Like {@link #missingScopedVariables}; {@code everyKey} (strict runs) checks every referenced variable, not only profile keys. */
    static List<String> missingVariables(FlowDefinition flow, FlowStep onlyStep, Map<String, String> initialVariables, boolean everyKey) {
        LinkedHashSet<String> available = new LinkedHashSet<>(initialVariables.keySet());
        available.addAll(flow.rules().defaultVariables().keySet());
        LinkedHashSet<String> missing = new LinkedHashSet<>();
        List<FlowStep> steps = onlyStep == null ? FlowStepEffective.materialize(flow).steps()
                : List.of(FlowStepEffective.of(flow, onlyStep));
        for (FlowStep step : steps) {
            if (onlyStep == null && !step.enabled()) continue;
            for (InjectRule rule : step.injectRules()) {
                if (!rule.enabled()) continue;
                for (String key : rule.referencedVariableKeys()) {
                    if ((everyKey || isProfileScoped(key)) && !available.contains(key)) missing.add(key);
                }
            }
            step.extractRules().stream().filter(ExtractRule::enabled).forEach(rule -> available.add(rule.targetVariableName()));
        }
        return List.copyOf(missing);
    }

    private static boolean isProfileScoped(String key) {
        return key.startsWith("credentials.") || key.startsWith("auth.") || key.startsWith("data.");
    }

    /** Parses one {@code key=value} variable per line. Blank and comment lines are ignored. */
    public static Map<String, String> parseCustomVariables(String text) {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return Map.of();
        }
        int lineNumber = 0;
        for (String line : text.split("\\R", -1)) {
            lineNumber++;
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.startsWith("#")) {
                continue;
            }
            int separator = line.indexOf('=');
            if (separator < 1) {
                throw new IllegalArgumentException(
                        "Run Context line " + lineNumber + " must use key=value.");
            }
            String key = normalizeKey(line.substring(0, separator));
            if (values.containsKey(key)) {
                throw new IllegalArgumentException(
                        "Run Context contains duplicate variable: " + key);
            }
            values.put(key, line.substring(separator + 1));
        }
        return Map.copyOf(values);
    }

    private static String normalizeKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Variable key must not be blank.");
        }
        String normalized = key.strip();
        if (normalized.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Variable key must not contain whitespace: " + normalized);
        }
        return normalized;
    }
}
