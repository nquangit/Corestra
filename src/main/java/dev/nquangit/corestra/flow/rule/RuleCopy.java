package dev.nquangit.corestra.flow.rule;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.util.Duplicates;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Adds extract/inject rules to several steps of a flow in one immutable update ("Copy rules to steps…" and paste).
 * Each copy gets a new id, keeps the source's enabled flag and is renamed "(copy)" when its name is taken.
 * A conflict is an existing rule with the same target + selector (inject; header names ignore case) or the same
 * target variable (extract).
 */
public final class RuleCopy {
    private RuleCopy() {
    }

    /** What to do when a target step already has a conflicting rule. */
    public enum Conflict {
        SKIP("Skip that rule"), REPLACE("Replace the existing rule"), ADD_COPY("Add anyway as \"(copy)\"");

        private final String label;

        Conflict(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** The updated flow and per-rule counts; {@code skippedSteps} lists ids of steps where at least one rule was skipped. */
    public record Result(FlowDefinition flow, int changedSteps, int added, int replaced, int skipped, List<String> skippedSteps) {
    }

    public static Result apply(FlowDefinition flow, Set<String> targetStepIds, List<ExtractRule> extract, List<InjectRule> inject,
                               Conflict policy) {
        List<FlowStep> steps = new ArrayList<>(flow.steps());
        int[] counts = new int[3]; // added, replaced, skipped
        int changed = 0;
        List<String> skippedSteps = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            FlowStep step = steps.get(i);
            if (!targetStepIds.contains(step.id())) continue;
            int skippedBefore = counts[2];
            List<ExtractRule> extractRules = merge(step.extractRules(), extract, policy, counts,
                    rule -> rule.targetVariableName(), ExtractRule::name,
                    (rule, name) -> rule.copyAs(UUID.randomUUID().toString(), name, rule.enabled()));
            List<InjectRule> injectRules = merge(step.injectRules(), inject, policy, counts,
                    RuleCopy::slot, InjectRule::name,
                    (rule, name) -> rule.copyAs(UUID.randomUUID().toString(), name, rule.enabled()));
            if (counts[2] > skippedBefore) skippedSteps.add(step.id());
            if (extractRules.equals(step.extractRules()) && injectRules.equals(step.injectRules())) continue;
            steps.set(i, step.withExtractRules(extractRules).withInjectRules(injectRules));
            changed++;
        }
        FlowDefinition updated = changed == 0 ? flow : new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                steps, flow.rules(), flow.aggregation(), flow.triggerConfig());
        return new Result(updated, changed, counts[0], counts[1], counts[2], List.copyOf(skippedSteps));
    }

    private interface Copier<T> {
        T copy(T rule, String name);
    }

    private static <T> List<T> merge(List<T> existing, List<T> copies, Conflict policy, int[] counts,
                                     Function<T, String> key, Function<T, String> name, Copier<T> copier) {
        List<T> result = new ArrayList<>(existing);
        for (T source : copies) {
            int conflict = indexOf(result, key.apply(source), key);
            if (conflict >= 0 && policy == Conflict.SKIP) {
                counts[2]++;
                continue;
            }
            boolean replace = conflict >= 0 && policy == Conflict.REPLACE;
            Collection<String> taken = new ArrayList<>(result.stream().map(name).toList());
            if (replace) taken.remove(name.apply(result.get(conflict)));
            String copyName = taken.contains(name.apply(source)) ? Duplicates.copyName(name.apply(source), taken) : name.apply(source);
            T copy = copier.copy(source, copyName);
            if (replace) {
                result.set(conflict, copy);
                counts[1]++;
            } else {
                result.add(copy);
                counts[0]++;
            }
        }
        return List.copyOf(result);
    }

    private static <T> int indexOf(List<T> rules, String wanted, Function<T, String> key) {
        for (int i = 0; i < rules.size(); i++) {
            if (key.apply(rules.get(i)).equals(wanted)) return i;
        }
        return -1;
    }

    private static String slot(InjectRule rule) {
        String selector = rule.target() == InjectRule.Target.REQUEST_HEADER
                ? rule.targetSelector().toLowerCase(Locale.ROOT) : rule.targetSelector();
        return rule.target() + "\u0000" + selector;
    }
}
