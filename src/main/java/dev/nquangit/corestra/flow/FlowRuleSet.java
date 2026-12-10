package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Flow settings: rules applied to every step and default variables of each run.
 * Applied through {@link FlowStepEffective}; documents without the newer fields load unchanged.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
public final class FlowRuleSet {
    private final List<ExtractRule> sharedExtractRules;
    private final List<InjectRule> sharedInjectRules;
    /** Shared rule id → ids of steps the rule skips. */
    private final Map<String, List<String>> excludedSteps;
    /** Ordered key → initial value of every run. */
    private final Map<String, String> defaultVariables;

    /** Creates a rule set without exclusions or default variables. */
    public FlowRuleSet(List<ExtractRule> sharedExtractRules, List<InjectRule> sharedInjectRules) {
        this(sharedExtractRules, sharedInjectRules, null, null);
    }

    /**
     * Creates a flow-wide rule set.
     *
     * @param sharedExtractRules extraction rules run on every step's response after the step's own
     * @param sharedInjectRules injection rules applied to every step before the step's own
     * @param excludedSteps shared rule id → step ids the rule skips; {@code null} for none
     * @param defaultVariables ordered initial values of each run; {@code null} for none
     */
    @JsonCreator
    public FlowRuleSet(
            @JsonProperty("sharedExtractRules") List<ExtractRule> sharedExtractRules,
            @JsonProperty("sharedInjectRules") List<InjectRule> sharedInjectRules,
            @JsonProperty("excludedSteps") Map<String, List<String>> excludedSteps,
            @JsonProperty("defaultVariables") Map<String, String> defaultVariables) {
        this.sharedExtractRules = List.copyOf(sharedExtractRules == null ? List.of() : new ArrayList<>(sharedExtractRules));
        this.sharedInjectRules = List.copyOf(sharedInjectRules == null ? List.of() : new ArrayList<>(sharedInjectRules));
        LinkedHashMap<String, List<String>> excluded = new LinkedHashMap<>();
        if (excludedSteps != null) excludedSteps.forEach((ruleId, steps) -> {
            if (ruleId != null && steps != null && !steps.isEmpty())
                excluded.put(ruleId, steps.stream().filter(Objects::nonNull).distinct().toList());
        });
        this.excludedSteps = Collections.unmodifiableMap(excluded);
        LinkedHashMap<String, String> defaults = new LinkedHashMap<>();
        if (defaultVariables != null) defaultVariables.forEach((key, value) -> {
            if (key != null && !key.isBlank()) defaults.put(key.strip(), Objects.requireNonNullElse(value, ""));
        });
        this.defaultVariables = Collections.unmodifiableMap(defaults);
    }

    /** Returns an empty rule set. */
    public static FlowRuleSet empty() {
        return new FlowRuleSet(List.of(), List.of());
    }

    /** Returns the shared extraction rules. */
    public List<ExtractRule> sharedExtractRules() {
        return sharedExtractRules;
    }

    /** Returns the shared injection rules. */
    public List<InjectRule> sharedInjectRules() {
        return sharedInjectRules;
    }

    /** Returns shared rule id → excluded step ids. */
    public Map<String, List<String>> excludedSteps() {
        return excludedSteps;
    }

    /** Returns the step ids a shared rule skips. */
    public Set<String> excludedSteps(String ruleId) {
        return Set.copyOf(excludedSteps.getOrDefault(ruleId, List.of()));
    }

    /** Returns the ordered default variables. */
    public Map<String, String> defaultVariables() {
        return defaultVariables;
    }

    /** Returns whether nothing is configured. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isEmpty() {
        return sharedExtractRules.isEmpty() && sharedInjectRules.isEmpty() && defaultVariables.isEmpty();
    }

    /** Returns enabled shared rules plus default variables (the Flow settings badge). */
    public int activeCount() {
        return (int) (sharedInjectRules.stream().filter(InjectRule::enabled).count()
                + sharedExtractRules.stream().filter(ExtractRule::enabled).count()) + defaultVariables.size();
    }

    /** Returns a copy with other shared rules; exclusions of removed rules are dropped. */
    public FlowRuleSet withSharedRules(List<ExtractRule> extract, List<InjectRule> inject) {
        Set<String> ids = new java.util.HashSet<>();
        extract.forEach(rule -> ids.add(rule.id()));
        inject.forEach(rule -> ids.add(rule.id()));
        LinkedHashMap<String, List<String>> kept = new LinkedHashMap<>(excludedSteps);
        kept.keySet().retainAll(ids);
        return new FlowRuleSet(extract, inject, kept, defaultVariables);
    }

    /** Returns a copy where {@code ruleId} skips {@code stepIds}. */
    public FlowRuleSet withExcludedSteps(String ruleId, List<String> stepIds) {
        LinkedHashMap<String, List<String>> next = new LinkedHashMap<>(excludedSteps);
        next.put(ruleId, stepIds);
        return new FlowRuleSet(sharedExtractRules, sharedInjectRules, next, defaultVariables);
    }

    /** Returns a copy with other default variables. */
    public FlowRuleSet withDefaultVariables(Map<String, String> variables) {
        return new FlowRuleSet(sharedExtractRules, sharedInjectRules, excludedSteps, variables);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof FlowRuleSet that)) {
            return false;
        }
        return Objects.equals(sharedExtractRules, that.sharedExtractRules)
                && Objects.equals(sharedInjectRules, that.sharedInjectRules)
                && Objects.equals(excludedSteps, that.excludedSteps)
                && Objects.equals(List.copyOf(defaultVariables.entrySet()), List.copyOf(that.defaultVariables.entrySet()));
    }

    @Override
    public int hashCode() {
        return Objects.hash(sharedExtractRules, sharedInjectRules, excludedSteps, defaultVariables);
    }

    @Override
    public String toString() {
        return "FlowRuleSet{sharedExtractRules=" + sharedExtractRules + ", sharedInjectRules=" + sharedInjectRules
                + ", excludedSteps=" + excludedSteps + ", defaultVariables=" + defaultVariables.keySet() + '}';
    }
}
