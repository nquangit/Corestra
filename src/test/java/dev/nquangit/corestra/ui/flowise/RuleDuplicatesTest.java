package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepAction;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.util.Duplicates;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class RuleDuplicatesTest {
    @Test
    void copyNameIsUniqueAgainstTakenNames() {
        assertEquals("Login (copy)", Duplicates.copyName("Login", Set.of("Login")));
        assertEquals("Login (copy 3)", Duplicates.copyName(" Login ", Set.of("Login (copy)", "Login (copy 2)")));
        assertEquals(List.of("a", "b", "x", "c"), Duplicates.insertAfter(List.of("a", "b", "c"), 1, "x"));
    }

    @Test
    void extractRuleCopyIsDisabledAndInsertedAfterSourceWithEveryOtherFieldKept() {
        ExtractRule token = new ExtractRule("e1", "Token", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH, "$.token", "token", List.of("trim"))
                .withJsonResultMode(ExtractRule.JsonResultMode.FIRST);
        ExtractRule other = new ExtractRule("e2", "Other", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.STATUS_CODE, "", "status", List.of());

        List<ExtractRule> rules = RuleDuplicates.extract(List.of(token, other), 0);

        ExtractRule copy = rules.get(1);
        assertEquals(List.of("e1", copy.id(), "e2"), rules.stream().map(ExtractRule::id).toList());
        assertNotEquals("e1", copy.id());
        assertEquals(token.copyAs(copy.id(), "Token (copy)", false), copy);
        assertEquals(ExtractRule.JsonResultMode.FIRST, copy.jsonResultMode());
    }

    @Test
    void injectRuleCopyIsDisabledWithUniqueName() {
        InjectRule auth = new InjectRule("i1", "Auth", true, InjectRule.Target.REQUEST_HEADER, "Authorization",
                InjectRule.ValueSourceType.TEMPLATE, "", "Bearer {{token}}", InjectRule.WriteStrategy.OVERWRITE);

        List<InjectRule> once = RuleDuplicates.inject(List.of(auth), 0);
        List<InjectRule> twice = RuleDuplicates.inject(once, 0);

        assertEquals(List.of("Auth", "Auth (copy 2)", "Auth (copy)"), twice.stream().map(InjectRule::name).toList());
        InjectRule copy = once.get(1);
        assertEquals(new InjectRule(copy.id(), "Auth (copy)", false, InjectRule.Target.REQUEST_HEADER,
                "Authorization", InjectRule.ValueSourceType.TEMPLATE, "", "Bearer {{token}}",
                InjectRule.WriteStrategy.OVERWRITE), copy);
    }

    @Test
    void conditionActionCopyGetsFreshActionIds() {
        StepAction action = new StepAction("a1", "Retry", true, StepActionType.BREAK_FLOW, Map.of("k", "v"));
        StepConditionActionRule rule = new StepConditionActionRule("r1", "On 401", true, ConditionMatchPolicy.ANY,
                List.of(), List.of(action));

        StepConditionActionRule copy = RuleDuplicates.conditionAction(List.of(rule), 0).get(1);

        assertNotEquals("r1", copy.id());
        assertEquals("On 401 (copy)", copy.name());
        assertEquals(false, copy.enabled());
        assertEquals(ConditionMatchPolicy.ANY, copy.matchPolicy());
        StepAction copiedAction = copy.actions().getFirst();
        assertNotEquals("a1", copiedAction.id());
        assertEquals(new StepAction(copiedAction.id(), "Retry", true, StepActionType.BREAK_FLOW, Map.of("k", "v")),
                copiedAction);
    }
}
