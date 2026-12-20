package dev.nquangit.corestra.flow;

import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Merges Flow settings into steps. Every path that applies a step's rules goes through here, so
 * Flowise, Manual Testing, Auto Trigger, auth flows, Access runs and teardown behave the same.
 *
 * <p>Shared inject rules run before the step's own rules; an enabled step rule with the same
 * target and selector replaces the shared one for that step. Shared extract rules run after the
 * step's own extractors, unless an enabled step extractor writes the same variable. Disabled and
 * excluded shared rules are left out. A step without an enabled target rule of its own gets the
 * flow's first enabled, non-excluded target rule that matches its template origin.
 */
public final class FlowStepEffective {
    private FlowStepEffective() { }

    /** Returns {@code step} with the flow's shared rules merged in. */
    public static FlowStep of(FlowDefinition flow, FlowStep step) {
        FlowRuleSet rules = flow.rules();
        if (!rules.hasStepRules()) return step;
        if (!rules.targetRules().isEmpty() && (step.targetRule() == null || !step.targetRule().enabled())) {
            TargetRule target = rules.targetRuleFor(step.id(), step.requestTemplate());
            if (target != null) step = step.withTargetRule(target);
        }
        List<InjectRule> inject = new ArrayList<>();
        for (InjectRule shared : rules.sharedInjectRules()) {
            if (shared.enabled() && !rules.excludedSteps(shared.id()).contains(step.id())
                    && step.injectRules().stream().noneMatch(own -> own.enabled() && sameTarget(own, shared))) {
                inject.add(shared);
            }
        }
        List<ExtractRule> extract = new ArrayList<>(step.extractRules());
        for (ExtractRule shared : rules.sharedExtractRules()) {
            if (shared.enabled() && !rules.excludedSteps(shared.id()).contains(step.id())
                    && step.extractRules().stream().noneMatch(own -> own.enabled()
                    && own.targetVariableName().equals(shared.targetVariableName()))) {
                extract.add(shared);
            }
        }
        List<StepConditionActionRule> conditionActions = new ArrayList<>(step.conditionActionRules());
        for (StepConditionActionRule shared : rules.sharedConditionActionRules()) {
            if (shared.enabled() && !rules.excludedSteps(shared.id()).contains(step.id())) conditionActions.add(shared);
        }
        if (inject.isEmpty() && extract.size() == step.extractRules().size()
                && conditionActions.size() == step.conditionActionRules().size()) return step;
        inject.addAll(step.injectRules());
        return step.withInjectRules(inject).withExtractRules(extract).withConditionActionRules(conditionActions);
    }

    /** Returns the flow with shared rules merged into each step and removed from its settings (defaults kept); idempotent. */
    public static FlowDefinition materialize(FlowDefinition flow) {
        FlowRuleSet rules = flow.rules();
        if (!rules.hasStepRules()) return flow;
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                flow.steps().stream().map(step -> of(flow, step)).toList(),
                new FlowRuleSet(List.of(), List.of(), null, rules.defaultVariables()).withOrganizerLog(rules.organizerLog()),
                flow.aggregation(), flow.triggerConfig());
    }

    /** Returns the flow's default variables overlaid by {@code variables} (defaults lose to nonblank values). */
    public static Map<String, String> withDefaults(FlowDefinition flow, Map<String, String> variables) {
        Map<String, String> defaults = flow.rules().defaultVariables();
        if (defaults.isEmpty()) return variables;
        LinkedHashMap<String, String> merged = new LinkedHashMap<>(defaults);
        // A blank caller value (an empty Run Context row) does not hide a default.
        variables.forEach((key, value) -> {
            if (value != null && !value.isBlank() || !merged.containsKey(key)) merged.put(key, value);
        });
        return merged;
    }

    /** Whether a step rule replaces a shared rule: same target and selector (header names ignore case). */
    static boolean sameTarget(InjectRule own, InjectRule shared) {
        if (own.target() != shared.target()) return false;
        String a = Objects.requireNonNullElse(own.targetSelector(), "").strip();
        String b = Objects.requireNonNullElse(shared.targetSelector(), "").strip();
        return switch (own.target()) {
            case REQUEST_HEADER, REQUEST_REMOVE_HEADER -> a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT));
            default -> a.equals(b);
        };
    }
}
