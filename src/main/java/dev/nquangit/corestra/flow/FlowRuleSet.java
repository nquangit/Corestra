package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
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
    /** Ordered target rules; the first enabled one matching a step's template applies (see {@link FlowStepEffective}). */
    private final List<TargetRule> targetRules;
    /** Organizer evidence mode of steps without their own; null (absent) means {@link OrganizerLogMode#FULL}. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private final OrganizerLogMode organizerLog;
    /** Ordered condition/action rules run after each step's own rules. */
    private final List<StepConditionActionRule> sharedConditionActionRules;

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
    public FlowRuleSet(List<ExtractRule> sharedExtractRules, List<InjectRule> sharedInjectRules,
                       Map<String, List<String>> excludedSteps, Map<String, String> defaultVariables) {
        this(sharedExtractRules, sharedInjectRules, excludedSteps, defaultVariables, null);
    }

    /** Creates a flow-wide rule set with target rules; {@code null} lists mean none. */
    public FlowRuleSet(List<ExtractRule> sharedExtractRules, List<InjectRule> sharedInjectRules,
                       Map<String, List<String>> excludedSteps, Map<String, String> defaultVariables,
                       List<TargetRule> targetRules) {
        this(sharedExtractRules, sharedInjectRules, excludedSteps, defaultVariables, targetRules, null);
    }

    /** Creates a flow-wide rule set; {@code null} lists mean none, a {@code null} Organizer mode means Full. */
    public FlowRuleSet(
            List<ExtractRule> sharedExtractRules,
            List<InjectRule> sharedInjectRules,
            Map<String, List<String>> excludedSteps,
            Map<String, String> defaultVariables,
            List<TargetRule> targetRules,
            OrganizerLogMode organizerLog) {
        this(sharedExtractRules, sharedInjectRules, excludedSteps, defaultVariables, targetRules, organizerLog, null);
    }

    /** Creates a flow-wide rule set including shared condition/action rules. */
    @JsonCreator
    public FlowRuleSet(
            @JsonProperty("sharedExtractRules") List<ExtractRule> sharedExtractRules,
            @JsonProperty("sharedInjectRules") List<InjectRule> sharedInjectRules,
            @JsonProperty("excludedSteps") Map<String, List<String>> excludedSteps,
            @JsonProperty("defaultVariables") Map<String, String> defaultVariables,
            @JsonProperty("targetRules") List<TargetRule> targetRules,
            @JsonProperty("organizerLog") OrganizerLogMode organizerLog,
            @JsonProperty("sharedConditionActionRules") List<StepConditionActionRule> sharedConditionActionRules) {
        this.organizerLog = organizerLog == OrganizerLogMode.FULL ? null : organizerLog;
        this.targetRules = targetRules == null ? List.of() : targetRules.stream().filter(Objects::nonNull).toList();
        this.sharedExtractRules = List.copyOf(sharedExtractRules == null ? List.of() : new ArrayList<>(sharedExtractRules));
        this.sharedInjectRules = List.copyOf(sharedInjectRules == null ? List.of() : new ArrayList<>(sharedInjectRules));
        this.sharedConditionActionRules = List.copyOf(sharedConditionActionRules == null
                ? List.of() : new ArrayList<>(sharedConditionActionRules));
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

    /** Returns the shared condition/action rules. */
    public List<StepConditionActionRule> sharedConditionActionRules() {
        return sharedConditionActionRules;
    }

    /** Returns shared rule id → excluded step ids. */
    public Map<String, List<String>> excludedSteps() {
        return excludedSteps;
    }

    /** Returns the step ids a shared rule skips. */
    public Set<String> excludedSteps(String ruleId) {
        return Set.copyOf(excludedSteps.getOrDefault(ruleId, List.of()));
    }

    /** Returns the ordered target rules. */
    public List<TargetRule> targetRules() {
        return targetRules;
    }

    /** Returns the first enabled target rule that does not skip {@code stepId} and matches its template, or null. */
    public TargetRule targetRuleFor(String stepId, StoredRequestTemplate template) {
        for (TargetRule rule : targetRules)
            if (rule.enabled() && !excludedSteps(rule.id()).contains(stepId) && rule.matches(template)) return rule;
        return null;
    }

    /** Returns the ordered default variables. */
    public Map<String, String> defaultVariables() {
        return defaultVariables;
    }

    /** Returns whether nothing is configured. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isEmpty() {
        return sharedExtractRules.isEmpty() && sharedInjectRules.isEmpty() && sharedConditionActionRules.isEmpty()
                && defaultVariables.isEmpty() && targetRules.isEmpty();
    }

    /** Returns whether there are shared or target rules to merge into steps. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean hasStepRules() {
        return !sharedExtractRules.isEmpty() || !sharedInjectRules.isEmpty()
                || !sharedConditionActionRules.isEmpty() || !targetRules.isEmpty();
    }

    /** Returns enabled shared and target rules plus default variables (the Flow settings badge). */
    public int activeCount() {
        return (int) (sharedInjectRules.stream().filter(InjectRule::enabled).count()
                + sharedExtractRules.stream().filter(ExtractRule::enabled).count()
                + sharedConditionActionRules.stream().filter(StepConditionActionRule::enabled).count()
                + targetRules.stream().filter(TargetRule::enabled).count()) + defaultVariables.size();
    }

    /** Returns a copy with other shared rules; exclusions of removed rules are dropped. */
    public FlowRuleSet withSharedRules(List<ExtractRule> extract, List<InjectRule> inject) {
        return withRules(extract, inject, targetRules, sharedConditionActionRules);
    }

    /** Returns a copy with other target rules; exclusions of removed rules are dropped. */
    public FlowRuleSet withTargetRules(List<TargetRule> targets) {
        return withRules(sharedExtractRules, sharedInjectRules, targets, sharedConditionActionRules);
    }

    /** Returns a copy with other shared condition/action rules; exclusions of removed rules are dropped. */
    public FlowRuleSet withSharedConditionActionRules(List<StepConditionActionRule> conditionActions) {
        return withRules(sharedExtractRules, sharedInjectRules, targetRules, conditionActions);
    }

    private FlowRuleSet withRules(List<ExtractRule> extract, List<InjectRule> inject, List<TargetRule> targets,
                                  List<StepConditionActionRule> conditionActions) {
        Set<String> ids = new java.util.HashSet<>();
        extract.forEach(rule -> ids.add(rule.id()));
        inject.forEach(rule -> ids.add(rule.id()));
        targets.forEach(rule -> ids.add(rule.id()));
        conditionActions.forEach(rule -> ids.add(rule.id()));
        LinkedHashMap<String, List<String>> kept = new LinkedHashMap<>(excludedSteps);
        kept.keySet().retainAll(ids);
        return new FlowRuleSet(extract, inject, kept, defaultVariables, targets, organizerLog, conditionActions);
    }

    /** Returns a copy where {@code ruleId} skips {@code stepIds}. */
    public FlowRuleSet withExcludedSteps(String ruleId, List<String> stepIds) {
        LinkedHashMap<String, List<String>> next = new LinkedHashMap<>(excludedSteps);
        next.put(ruleId, stepIds);
        return new FlowRuleSet(sharedExtractRules, sharedInjectRules, next, defaultVariables, targetRules, organizerLog,
                sharedConditionActionRules);
    }

    /** Returns a copy with other default variables. */
    public FlowRuleSet withDefaultVariables(Map<String, String> variables) {
        return new FlowRuleSet(sharedExtractRules, sharedInjectRules, excludedSteps, variables, targetRules, organizerLog,
                sharedConditionActionRules);
    }

    /** Returns the Organizer evidence mode of steps without their own (Full by default). */
    public OrganizerLogMode organizerLog() {
        return organizerLog == null ? OrganizerLogMode.FULL : organizerLog;
    }

    /** Returns a copy with another Organizer evidence mode for steps without their own. */
    public FlowRuleSet withOrganizerLog(OrganizerLogMode mode) {
        return new FlowRuleSet(sharedExtractRules, sharedInjectRules, excludedSteps, defaultVariables, targetRules, mode,
                sharedConditionActionRules);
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
                && Objects.equals(List.copyOf(defaultVariables.entrySet()), List.copyOf(that.defaultVariables.entrySet()))
                && Objects.equals(targetRules, that.targetRules)
                && Objects.equals(sharedConditionActionRules, that.sharedConditionActionRules)
                && organizerLog == that.organizerLog;
    }

    @Override
    public int hashCode() {
        return Objects.hash(sharedExtractRules, sharedInjectRules, excludedSteps, defaultVariables, targetRules, organizerLog,
                sharedConditionActionRules);
    }

    @Override
    public String toString() {
        return "FlowRuleSet{sharedExtractRules=" + sharedExtractRules + ", sharedInjectRules=" + sharedInjectRules
                + ", excludedSteps=" + excludedSteps + ", defaultVariables=" + defaultVariables.keySet()
                + ", targetRules=" + targetRules + ", sharedConditionActionRules=" + sharedConditionActionRules + '}';
    }
}
