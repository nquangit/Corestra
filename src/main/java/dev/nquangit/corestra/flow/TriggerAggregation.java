package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What one auto trigger adds to the live response of the request that fired it: the output of
 * {@link #includedStepIds()} (those that ran in the trigger's range: prerequisites, the triggered step, downstream steps)
 * in {@link #mode()} format; {@link AggregationPlan.Mode#APPEND_SELECTED_EXTRACTS} keeps only
 * {@link #selectedExtractVariables()} (empty = every extracted value). Absent in JSON = disabled.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
@JsonIgnoreProperties(ignoreUnknown = true)
public final class TriggerAggregation {
    private static final TriggerAggregation DISABLED = new TriggerAggregation(false, null, List.of(), List.of());

    private final boolean enabled;
    private final AggregationPlan.Mode mode;
    private final List<String> includedStepIds;
    private final List<String> selectedExtractVariables;

    @JsonCreator
    public TriggerAggregation(
            @JsonProperty("enabled") boolean enabled,
            @JsonProperty("mode") AggregationPlan.Mode mode,
            @JsonProperty("includedStepIds") List<String> includedStepIds,
            @JsonProperty("selectedExtractVariables") List<String> selectedExtractVariables) {
        this.enabled = enabled;
        this.mode = Objects.requireNonNullElse(mode, AggregationPlan.Mode.APPEND_RAW_RESPONSES);
        this.includedStepIds = clean(includedStepIds);
        this.selectedExtractVariables = clean(selectedExtractVariables);
    }

    public static TriggerAggregation disabled() { return DISABLED; }

    public boolean enabled() { return enabled; }
    public AggregationPlan.Mode mode() { return mode; }
    public List<String> includedStepIds() { return includedStepIds; }
    public List<String> selectedExtractVariables() { return selectedExtractVariables; }

    /** Whether the step's output goes into the live response (enabled and listed). */
    public boolean includes(String stepId) {
        return enabled && includedStepIds.contains(stepId);
    }

    public TriggerAggregation withEnabled(boolean value) {
        return new TriggerAggregation(value, mode, includedStepIds, selectedExtractVariables);
    }

    public TriggerAggregation withMode(AggregationPlan.Mode value) {
        return new TriggerAggregation(enabled, value, includedStepIds, selectedExtractVariables);
    }

    public TriggerAggregation withIncludedStepIds(List<String> value) {
        return new TriggerAggregation(enabled, mode, value, selectedExtractVariables);
    }

    public TriggerAggregation withSelectedExtractVariables(List<String> value) {
        return new TriggerAggregation(enabled, mode, includedStepIds, value);
    }

    /**
     * Moves an enabled flow-level {@link AggregationPlan} (older documents) into the triggers it applied to, then
     * disables the flow plan so it never applies twice: {@code useTriggeredStep} → every step whose trigger is enabled
     * or has match rules; otherwise the {@code finalStepId} step. Included steps = those with
     * {@link FlowStep#includeInAggregation()} (the old runtime filtered the triggered step by that flag too). A trigger
     * that already has its own enabled aggregation keeps it. Returns {@code flow} unchanged when the plan is off.
     */
    public static FlowDefinition migrate(FlowDefinition flow) {
        AggregationPlan plan = flow.aggregation();
        if (!plan.enabled()) return flow;
        List<String> included = flow.steps().stream().filter(FlowStep::includeInAggregation).map(FlowStep::id).toList();
        TriggerAggregation copied = new TriggerAggregation(true, plan.mode(), included, plan.selectedExtractVariables());
        List<FlowStep> steps = new ArrayList<>();
        for (FlowStep step : flow.steps()) {
            StepTriggerRule rule = step.triggerRule();
            boolean target = plan.useTriggeredStep()
                    ? rule.enabled() || !rule.criteria().isEmpty()
                    : step.id().equals(plan.finalStepId());
            steps.add(target && !rule.aggregation().enabled() ? step.withTriggerRule(rule.withAggregation(copied)) : step);
        }
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), steps, flow.rules(),
                AggregationPlan.disabled(), flow.triggerConfig());
    }

    private static List<String> clean(List<String> values) {
        if (values == null) return List.of();
        return values.stream().filter(v -> v != null && !v.isBlank()).map(String::strip).distinct().toList();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TriggerAggregation that)) return false;
        return enabled == that.enabled && mode == that.mode && includedStepIds.equals(that.includedStepIds)
                && selectedExtractVariables.equals(that.selectedExtractVariables);
    }

    @Override
    public int hashCode() {
        return Objects.hash(enabled, mode, includedStepIds, selectedExtractVariables);
    }

    @Override
    public String toString() {
        return "TriggerAggregation{enabled=" + enabled + ", mode=" + mode + ", includedStepIds=" + includedStepIds
                + ", selectedExtractVariables=" + selectedExtractVariables + "}";
    }
}
