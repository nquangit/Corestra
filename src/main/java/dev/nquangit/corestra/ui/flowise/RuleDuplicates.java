package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.util.Duplicates;

import java.util.List;
import java.util.UUID;

/**
 * Step rule lists with the rule at {@code index} duplicated right after itself: new id, unique "(copy)" name,
 * and disabled like a duplicated step, so the copy never injects/extracts/acts twice until the user enables it.
 */
final class RuleDuplicates {
    private RuleDuplicates() {
    }

    static List<ExtractRule> extract(List<ExtractRule> rules, int index) {
        ExtractRule source = rules.get(index);
        return Duplicates.insertAfter(rules, index, source.copyAs(UUID.randomUUID().toString(),
                Duplicates.copyName(source.name(), rules.stream().map(ExtractRule::name).toList()), false));
    }

    static List<InjectRule> inject(List<InjectRule> rules, int index) {
        InjectRule source = rules.get(index);
        return Duplicates.insertAfter(rules, index, source.copyAs(UUID.randomUUID().toString(),
                Duplicates.copyName(source.name(), rules.stream().map(InjectRule::name).toList()), false));
    }

    static List<StepConditionActionRule> conditionAction(List<StepConditionActionRule> rules, int index) {
        StepConditionActionRule source = rules.get(index);
        return Duplicates.insertAfter(rules, index, source.copyAs(UUID.randomUUID().toString(),
                Duplicates.copyName(source.name(), rules.stream().map(StepConditionActionRule::name).toList()),
                false));
    }
}
