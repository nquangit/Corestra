package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.ManualRequestTemplate;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.rule.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualFlowImporterInlineTest {
    @Test void newlyAppliedInjectRulesBecomeVisiblePlaceholdersAndUntouchedStepsStay() {
        var template = new StoredRequestTemplate("GET", "https", "app.test", 443, "/orders?id=4821", List.of("Host: app.test"), "");
        var untouched = new FlowStep("a", "A", true, "", template, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var target = new FlowStep("b", "B", true, "", template, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var before = new FlowDefinition("f", "F", "", true, List.of(untouched, target), null, null, null);
        var rule = new InjectRule("r", "id", true, InjectRule.Target.REQUEST_QUERY_PARAMETER, "id",
                InjectRule.ValueSourceType.VARIABLE, "orderId", "", InjectRule.WriteStrategy.OVERWRITE, List.of());
        var after = new FlowDefinition("f", "F", "", true, List.of(untouched, target.withInjectRules(List.of(rule))), null, null, null);

        var result = new ManualFlowImporter().inlineChangedInjectRules(before, after);

        assertSame(untouched, result.steps().get(0));
        var inlined = result.steps().get(1);
        assertTrue(inlined.injectRules().isEmpty(), "rule moved into the template");
        assertEquals("/orders?id={{orderId|urlEncode}}", inlined.requestTemplate().pathAndQuery());
    }

    @Test void jsonRulesKeepTheTypeOfTheFieldTheyReplace() {
        var template = new StoredRequestTemplate("POST", "https", "app.test", 443, "/orders", List.of("Host: app.test",
                "Content-Type: application/json"), "{\"id\":4821,\"paid\":false,\"meta\":{\"a\":1},\"name\":\"x\"}");
        var step = new FlowStep("b", "B", true, "", template, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var before = new FlowDefinition("f", "F", "", true, List.of(step), null, null, null);
        var rules = new ArrayList<InjectRule>();
        for (String field : List.of("id", "paid", "meta", "name", "missing")) {
            rules.add(new InjectRule("r" + field, field, true, InjectRule.Target.REQUEST_JSON_PATH, field,
                    InjectRule.ValueSourceType.VARIABLE, "v" + field, "", InjectRule.WriteStrategy.OVERWRITE, List.of()));
        }
        var after = new FlowDefinition("f", "F", "", true, List.of(step.withInjectRules(rules)), null, null, null);

        String body = new ManualFlowImporter().inlineChangedInjectRules(before, after).steps().getFirst().requestTemplate().body();

        assertEquals("{\"id\":\"{{vid|number}}\",\"paid\":\"{{vpaid|bool}}\",\"meta\":\"{{vmeta|json}}\","
                + "\"name\":\"{{vname|jsonEscape}}\",\"missing\":\"{{vmissing|jsonEscape}}\"}", body);
        assertEquals("{\"id\":7,\"paid\":true,\"meta\":{\"b\":[1]},\"name\":\"q\\\"\",\"missing\":\"m\"}",
                ManualRequestTemplate.render(body, Map.of("vid", "7", "vpaid", "true", "vmeta", "{\"b\":[1]}",
                        "vname", "q\"", "vmissing", "m")));
    }
}
