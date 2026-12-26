package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UndoSlot;

import java.awt.Component;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Undo of a removal inside one flow (steps, rules, match rules, default variables). It never brings an old copy back:
 * what the removal took out (the difference of {@code before} and {@code after}) goes into the flow as it is stored now,
 * each item at its old position, and an item that is there again is left alone.
 */
final class RemovalUndo {
    private final FlowDefinition before, after;
    private int removed, restored;

    private RemovalUndo(FlowDefinition before, FlowDefinition after) {
        this.before = before;
        this.after = after;
    }

    /** Offers the undo of the change the controller just stored; {@code before} is the flow as it was, {@code done} says what happened. */
    static void offer(UndoSlot slot, Component anchor, FlowWorkspaceController controller, String done, FlowDefinition before) {
        FlowDefinition after = find(controller, before.id());
        if (after == null || after.equals(before)) return; // nothing was removed
        slot.offer(anchor, done, () -> {
            FlowDefinition now = find(controller, before.id());
            if (now == null) {
                refused(anchor, "Nothing was put back: flow \"" + before.name() + "\" no longer exists");
                return;
            }
            RemovalUndo undo = new RemovalUndo(before, after);
            FlowDefinition next;
            try {
                next = undo.into(now);
            } catch (IllegalArgumentException needed) { // e.g. a step that requires one deleted since
                refused(anchor, "Nothing was put back: it needs a step that no longer exists");
                return;
            }
            if (undo.restored > 0) controller.updateFlow(next); // a refused save throws: the undo stays available
            FlowDefinition open = controller.activeFlow();
            if (undo.restored < undo.removed) refused(anchor, (undo.restored == 0 ? "Nothing was put back" : "Put back " + undo.restored + " of " + undo.removed)
                    + ": the rest is there again, or its step was deleted");
            else if (open == null || !open.id().equals(now.id())) Toast.info(anchor, "Put back in flow \"" + now.name() + "\"");
        });
    }

    /** A toast is gone in seconds: the Log keeps why. */
    static void refused(Component anchor, String why) {
        Toast.warn(anchor, why);
        dev.nquangit.corestra.diagnostics.CorestraLog.warn(dev.nquangit.corestra.diagnostics.CorestraLog.Area.FLOWISE, "Steps", why, "");
    }

    /** "Deleted 3 inject rules · Log in"; {@code where} may be blank. */
    static String deleted(int count, String one, String where) {
        return "Deleted " + count + " " + one + (count == 1 ? "" : "s") + (where.isBlank() ? "" : " · " + ChooserPopup.clip(where, 40));
    }

    private static FlowDefinition find(FlowWorkspaceController controller, String flowId) {
        return controller.flows().stream().filter(flow -> flow.id().equals(flowId)).findFirst().orElse(null);
    }

    private FlowDefinition into(FlowDefinition now) {
        List<FlowStep> steps = new ArrayList<>(back(before.steps(), after.steps(), now.steps(), FlowStep::id));
        for (FlowStep old : before.steps()) {
            FlowStep left = step(after, old.id());
            if (left == null || left == old) continue; // the whole step was removed, or nothing in it
            int index = steps.indexOf(step(now, old.id()));
            FlowStep current = index < 0 ? left : steps.get(index); // a step deleted meanwhile only counts what stays out
            int restoredBefore = restored;
            FlowStep full = rules(old, left, current);
            if (index < 0) restored = restoredBefore; else steps.set(index, full);
        }
        FlowRuleSet was = before.rules(), gone = after.rules(), rules = now.rules();
        List<ExtractRule> extract = back(was.sharedExtractRules(), gone.sharedExtractRules(), rules.sharedExtractRules(), ExtractRule::id);
        List<InjectRule> inject = back(was.sharedInjectRules(), gone.sharedInjectRules(), rules.sharedInjectRules(), InjectRule::id);
        List<TargetRule> targets = back(was.targetRules(), gone.targetRules(), rules.targetRules(), TargetRule::id);
        List<StepConditionActionRule> conditions = back(was.sharedConditionActionRules(), gone.sharedConditionActionRules(),
                rules.sharedConditionActionRules(), StepConditionActionRule::id);
        List<Map.Entry<String, String>> defaults = back(entries(was), entries(gone), entries(rules), Map.Entry::getKey);
        Map<String, String> variables = new LinkedHashMap<>();
        defaults.forEach(entry -> variables.put(entry.getKey(), entry.getValue()));
        FlowRuleSet next = rules.withSharedRules(extract, inject).withTargetRules(targets).withSharedConditionActionRules(conditions)
                .withDefaultVariables(variables);
        for (Map.Entry<String, List<String>> skipped : was.excludedSteps().entrySet()) // dropped together with its rule
            if (!gone.excludedSteps().containsKey(skipped.getKey()) && !RuleSummaryPanel.sharedRuleIds(rules).contains(skipped.getKey()))
                next = next.withExcludedSteps(skipped.getKey(), skipped.getValue());
        // Switched off together with its final step: back on only when that step is there and nobody changed the plan.
        boolean aggregation = now.aggregation().equals(after.aggregation()) && (!before.aggregation().enabled()
                || before.aggregation().useTriggeredStep() || steps.stream().anyMatch(step -> step.id().equals(before.aggregation().finalStepId())));
        return new FlowDefinition(now.id(), now.name(), now.description(), now.enabled(), steps, next,
                aggregation ? before.aggregation() : now.aggregation(), now.triggerConfig());
    }

    private FlowStep rules(FlowStep old, FlowStep left, FlowStep now) {
        FlowStep next = now
                .withExtractRules(back(old.extractRules(), left.extractRules(), now.extractRules(), ExtractRule::id))
                .withInjectRules(back(old.injectRules(), left.injectRules(), now.injectRules(), InjectRule::id))
                .withConditionActionRules(back(old.conditionActionRules(), left.conditionActionRules(), now.conditionActionRules(), StepConditionActionRule::id));
        StepTriggerRule trigger = now.triggerRule();
        return next.withTriggerRule(trigger.withCriteria(back(old.triggerRule().criteria(), left.triggerRule().criteria(), trigger.criteria(), Function.identity())));
    }

    /** {@code now} plus the items of {@code before} that are missing in {@code after}, at their old positions; twins (equal match rules) count one by one. */
    private <T> List<T> back(List<T> before, List<T> after, List<T> now, Function<T, ?> id) {
        if (before.equals(after)) return now;
        List<T> next = new ArrayList<>(now);
        List<Object> old = keys(before, id);
        Set<Object> left = new HashSet<>(keys(after, id)), there = new HashSet<>(keys(now, id));
        for (int i = 0; i < before.size(); i++) {
            if (left.contains(old.get(i))) continue;
            removed++;
            if (there.contains(old.get(i))) continue;
            next.add(Math.min(i, next.size()), before.get(i));
            restored++;
        }
        return next;
    }

    private static <T> List<Object> keys(List<T> items, Function<T, ?> id) {
        Map<Object, Integer> seen = new HashMap<>();
        return items.stream().<Object>map(item -> List.of(id.apply(item), seen.merge(id.apply(item), 1, Integer::sum))).toList();
    }

    private static List<Map.Entry<String, String>> entries(FlowRuleSet rules) {
        return List.copyOf(rules.defaultVariables().entrySet());
    }

    private static FlowStep step(FlowDefinition flow, String id) {
        return flow.steps().stream().filter(step -> step.id().equals(id)).findFirst().orElse(null);
    }
}
