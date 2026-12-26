package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;

import dev.nquangit.corestra.ui.component.MessageDialogs;

import javax.swing.JOptionPane;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Where an inline rule edit saves: the flow, step and rule ids captured when the editor page opened. The flow may
 * change while the page is open, so every save re-resolves them by id against the flows as they are now.
 *
 * @param ruleId the edited rule's id, or {@code null} for a new rule (appended on save)
 */
record RuleEditSession(String flowId, String stepId, String ruleId, boolean extract) {

    /** Why a save could not go where the editor was opened. */
    enum Problem { STEP_GONE, RULE_GONE }

    /** Either the updated flow and its saved step, or the {@link Problem}. */
    record Outcome(FlowDefinition flow, FlowStep step, Problem problem) {
        boolean saved() {
            return problem == null;
        }
    }

    RuleEditSession {
        Objects.requireNonNull(flowId, "flowId");
        Objects.requireNonNull(stepId, "stepId");
    }

    /** What the user leaves the page with when the edited step is no longer the one shown. */
    enum Leave {
        SAVE, DISCARD, KEEP;

        /** The one question of every rule editor; {@code saveProblem} (null = none) is why saving cannot work, then Save is not offered. */
        static Leave ask(java.awt.Component parent, String saveProblem) {
            Object[] options = saveProblem == null ? new Object[]{"Save", "Discard", "Keep editing"} : new Object[]{"Discard", "Keep editing"};
            int choice = MessageDialogs.showOptionDialog(parent, saveProblem == null ? "This rule has unsaved changes." : saveProblem,
                    "Unsaved rule", JOptionPane.DEFAULT_OPTION, saveProblem == null ? JOptionPane.QUESTION_MESSAGE : JOptionPane.WARNING_MESSAGE,
                    null, options, options[saveProblem == null ? 0 : 1]);
            if (choice < 0) return KEEP;
            return "Save".equals(options[choice]) ? SAVE : "Discard".equals(options[choice]) ? DISCARD : KEEP;
        }

        /** "Keep editing" after a click elsewhere: the caret goes back into the page, or its save key and Esc would do nothing. */
        static void keepFocusIn(java.awt.Component page, Runnable focusFirstField) {
            java.awt.EventQueue.invokeLater(() -> { // after the closed question gave the focus back
                java.awt.Component owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
                if (owner == null || !javax.swing.SwingUtilities.isDescendingFrom(owner, page)) focusFirstField.run();
            });
        }
    }

    /** Whether showing {@code activeFlowId}/{@code selectedStepId} means the user left the edited step. */
    boolean leftBy(String activeFlowId, String selectedStepId) {
        return !flowId.equals(activeFlowId) || !stepId.equals(selectedStepId);
    }

    /** Replaces the rule by id (a new rule is appended) in the step as it is now in {@code flows}. */
    Outcome save(List<FlowDefinition> flows, Object rule) {
        FlowDefinition flow = flow(flows, flowId);
        FlowStep step = step(flow, stepId);
        if (step == null) return new Outcome(null, null, Problem.STEP_GONE);
        FlowStep updated = put(step, rule, ruleId);
        return updated == null ? new Outcome(null, null, Problem.RULE_GONE) : saved(flow, updated);
    }

    /**
     * "Save as new rule": appends a copy with a fresh id to the edited step, or to {@code fallbackStep} of
     * {@code fallbackFlow} (what is shown now) when the edited step is gone; STEP_GONE when there is neither.
     */
    Outcome saveAsNew(List<FlowDefinition> flows, FlowDefinition fallbackFlow, FlowStep fallbackStep, Object rule) {
        FlowDefinition flow = flow(flows, flowId);
        FlowStep step = step(flow, stepId);
        if (step == null && fallbackFlow != null && fallbackStep != null) {
            flow = flow(flows, fallbackFlow.id());
            step = step(flow, fallbackStep.id());
        }
        if (step == null) return new Outcome(null, null, Problem.STEP_GONE);
        String id = UUID.randomUUID().toString();
        Object copy = rule instanceof ExtractRule extract ? extract.copyAs(id, extract.name(), extract.enabled())
                : ((InjectRule) rule).copyAs(id, ((InjectRule) rule).name(), ((InjectRule) rule).enabled());
        return saved(flow, put(step, copy, null));
    }

    /** {@code step} with {@code rule} replacing the rule {@code replaceId} (appended when null); null when that rule is gone. */
    private FlowStep put(FlowStep step, Object rule, String replaceId) {
        if (extract) {
            List<ExtractRule> rules = new ArrayList<>(step.extractRules());
            int index = replaceId == null ? rules.size() : rules.stream().map(ExtractRule::id).toList().indexOf(replaceId);
            if (index < 0) return null;
            if (index == rules.size()) rules.add((ExtractRule) rule); else rules.set(index, (ExtractRule) rule);
            return step.withExtractRules(rules);
        }
        List<InjectRule> rules = new ArrayList<>(step.injectRules());
        int index = replaceId == null ? rules.size() : rules.stream().map(InjectRule::id).toList().indexOf(replaceId);
        if (index < 0) return null;
        if (index == rules.size()) rules.add((InjectRule) rule); else rules.set(index, (InjectRule) rule);
        return step.withInjectRules(rules);
    }

    private static Outcome saved(FlowDefinition flow, FlowStep step) {
        List<FlowStep> steps = flow.steps().stream().map(s -> s.id().equals(step.id()) ? step : s).toList();
        return new Outcome(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), steps,
                flow.rules(), flow.aggregation(), flow.triggerConfig()), step, null);
    }

    private static FlowDefinition flow(List<FlowDefinition> flows, String id) {
        return flows.stream().filter(f -> f.id().equals(id)).findFirst().orElse(null);
    }

    private static FlowStep step(FlowDefinition flow, String id) {
        return flow == null ? null : flow.steps().stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
    }
}
