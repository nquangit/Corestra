package dev.nquangit.corestra.manual;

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
}
