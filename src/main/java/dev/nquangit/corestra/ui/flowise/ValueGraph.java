package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStepEffective;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepCondition;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.control.StepConditionSource;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.InjectValueTemplate;
import dev.nquangit.corestra.intel.SuggestionConfidence;
import dev.nquangit.corestra.intel.flow.CorrelationSuggestion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which step gives which value to which step. Immutable, no Swing; one pass over the flow's effective rules with the
 * engine's own rule: the last enabled earlier extractor of a variable wins, then the flow's default variables.
 */
final class ValueGraph {
    /** Where a value comes from. NOWHERE = nothing in this flow sets it. */
    enum Origin { STEP, DEFAULT, OUTSIDE, NOWHERE }

    /**
     * @param from producing step's index, -1 unless {@code origin} is STEP
     * @param where place(s) in the request of step {@code to}
     * @param confidence null = a rule exists; else a guess of ValueCorrelationService
     */
    record Edge(Origin origin, int from, int to, String variable, String where, SuggestionConfidence confidence) {
        boolean guess() { return confidence != null; }
    }

    private final List<FlowStep> steps;
    private final List<List<Edge>> in = new ArrayList<>(), out = new ArrayList<>();

    private ValueGraph(List<FlowStep> steps) {
        this.steps = steps;
        for (int i = 0; i < steps.size(); i++) { in.add(new ArrayList<>()); out.add(new ArrayList<>()); }
    }

    static ValueGraph of(FlowDefinition flow) {
        ValueGraph graph = new ValueGraph(flow.steps());
        Map<String, Integer> last = new HashMap<>();
        boolean anything = false; // a "Run flow" action may set any variable, as RuleRowText.missingVariables assumes
        for (int i = 0; i < flow.steps().size(); i++) {
            FlowStep step = FlowStepEffective.of(flow, flow.steps().get(i));
            Map<String, String> reads = new LinkedHashMap<>(); // one edge per variable, however many places use it
            for (InjectRule rule : step.injectRules()) {
                if (rule.enabled() && step.manualInjectRulesEnabled()) for (String key : reads(rule)) reads.merge(key, RuleRowText.targetText(rule), (a, b) -> a + ", " + b);
            }
            if (step.targetRule() != null && step.targetRule().enabled())
                for (String key : step.targetRule().variableKeys()) reads.merge(key, "Target", (a, b) -> a + ", " + b);
            for (var read : reads.entrySet()) {
                String key = read.getKey();
                Integer from = last.get(key);
                Origin origin = from != null ? Origin.STEP
                        : flow.rules().defaultVariables().containsKey(key) ? Origin.DEFAULT
                        : anything || RuleRowText.external(key) ? Origin.OUTSIDE : Origin.NOWHERE;
                graph.add(new Edge(origin, from == null ? -1 : from, i, key, read.getValue(), null));
            }
            if (!step.enabled()) continue;
            for (ExtractRule rule : step.extractRules()) if (rule.enabled()) last.put(rule.targetVariableName(), i);
            for (StepConditionActionRule rule : step.conditionActionRules()) for (StepCondition condition : rule.conditions()) {
                // Checked after the step's own extractors; an unset variable is a normal outcome there, never "not set".
                Integer from = condition.source() == StepConditionSource.VARIABLE ? last.get(condition.selector()) : null;
                if (rule.enabled() && condition.enabled() && from != null && from != i && reads.putIfAbsent(condition.selector(), "If/Then") == null)
                    graph.add(new Edge(Origin.STEP, from, i, condition.selector(), "If/Then", null));
            }
            anything |= step.conditionActionRules().stream().filter(rule -> rule.enabled()).flatMap(rule -> rule.actions().stream())
                    .anyMatch(action -> action.enabled() && action.type() == StepActionType.TRIGGER_FLOW);
        }
        return graph;
    }

    /** Variables an inject rule reads: its value, then the arguments of its transforms ({@code hmac:SHA256:{{key}}}). */
    static Set<String> reads(InjectRule rule) {
        Set<String> keys = new LinkedHashSet<>(rule.referencedVariableKeys());
        for (String transform : rule.transformChain()) {
            try {
                for (String key : InjectValueTemplate.variableKeys(transform)) if (!RuleRowText.computed(key)) keys.add(key);
            } catch (IllegalArgumentException malformed) { } // the rule's own check reports it
        }
        return keys;
    }

    private void add(Edge edge) {
        in.get(edge.to()).add(edge);
        if (edge.origin() == Origin.STEP && steps.get(edge.to()).enabled()) out.get(edge.from()).add(edge);
    }

    /** Links into step {@code to}: its rules, then what {@code suggestions} found without a rule (weak matches left out). */
    List<Edge> into(int to, List<CorrelationSuggestion> suggestions) {
        List<Edge> edges = new ArrayList<>(in.get(to));
        for (CorrelationSuggestion suggestion : suggestions) {
            int from = index(suggestion.producerStepId());
            if (from >= 0 && from < to && suggestion.confidence() != SuggestionConfidence.LOW
                    && edges.stream().noneMatch(edge -> edge.variable().equals(suggestion.variableName())))
                edges.add(new Edge(Origin.STEP, from, to, suggestion.variableName(), suggestion.location(), suggestion.confidence()));
        }
        return edges;
    }

    List<Edge> into(int step) { return in.get(step); }

    /** Links from {@code step} to every enabled step that reads one of its values, in step order. */
    List<Edge> outOf(int step) { return out.get(step); }

    private int index(String stepId) {
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).id().equals(stepId)) return i;
        return -1;
    }
}
