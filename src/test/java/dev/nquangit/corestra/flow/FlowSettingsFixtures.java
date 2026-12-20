package dev.nquangit.corestra.flow;

import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;

import java.util.List;
import java.util.Map;

/** Shared builders for Flow settings tests. */
public final class FlowSettingsFixtures {
    private FlowSettingsFixtures() { }

    public static InjectRule header(String id, String name, String value) {
        return new InjectRule(id, id, true, InjectRule.Target.REQUEST_HEADER, name,
                InjectRule.ValueSourceType.TEMPLATE, "", value, InjectRule.WriteStrategy.OVERWRITE);
    }

    public static InjectRule removeHeader(String id, String name) {
        return new InjectRule(id, id, true, InjectRule.Target.REQUEST_REMOVE_HEADER, name,
                InjectRule.ValueSourceType.STATIC, "", "", InjectRule.WriteStrategy.OVERWRITE);
    }

    public static ExtractRule bodyRegex(String id, String regex, String variable) {
        return new ExtractRule(id, id, true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.REGEX,
                regex, variable, List.of(), ExtractRule.RegexSource.BODY, 1);
    }

    public static StepConditionActionRule conditionAction(String id, boolean enabled) {
        return new StepConditionActionRule(id, id, enabled, ConditionMatchPolicy.ALL, List.of(), List.of());
    }

    public static FlowStep step(String id, String... headers) {
        return new FlowStep(id, "Step " + id, true, "",
                new StoredRequestTemplate("GET", "https", "example.test", 443, "/" + id, List.of(headers), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    public static FlowDefinition flow(FlowRuleSet rules, FlowStep... steps) {
        return new FlowDefinition("flow", "Flow", "", true, List.of(steps), rules, null, null);
    }

    public static FlowRuleSet settings(List<ExtractRule> extract, List<InjectRule> inject,
                                       Map<String, List<String>> excluded, Map<String, String> defaults) {
        return new FlowRuleSet(extract, inject, excluded, defaults);
    }
}
