package dev.nquangit.corestra.flow.execution;

import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FlowInputValidatorRuntimeTest {
    @Test
    void runtimeVariableAndTemplateKeysAreNotReportedMissing() {
        InjectRule variable = new InjectRule("variable", "Variable", true, InjectRule.Target.REQUEST_HEADER,
                "X-One", InjectRule.ValueSourceType.VARIABLE, "runtime.uuid", "", InjectRule.WriteStrategy.OVERWRITE);
        InjectRule template = new InjectRule("template", "Template", true, InjectRule.Target.REQUEST_HEADER,
                "X-Two", InjectRule.ValueSourceType.TEMPLATE, "", "{{runtime.randomHex.8}}/{{auth.missing}}",
                InjectRule.WriteStrategy.OVERWRITE);
        FlowStep step = new FlowStep("step", "Step", true, "",
                new StoredRequestTemplate("GET", "https", "example.test", 443, "/", List.of(), ""),
                List.of(), List.of(variable, template), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);

        assertEquals(List.of("auth.missing"), FlowInputValidator.missingStepVariables(step, Map.of()));
    }

    @Test
    void pkceVariableAndTemplateKeysAreNotReportedMissing() {
        InjectRule variable = new InjectRule("variable", "Variable", true, InjectRule.Target.REQUEST_HEADER,
                "X-One", InjectRule.ValueSourceType.VARIABLE, "pkce.verifier", "", InjectRule.WriteStrategy.OVERWRITE);
        InjectRule template = new InjectRule("template", "Template", true, InjectRule.Target.REQUEST_HEADER,
                "X-Two", InjectRule.ValueSourceType.TEMPLATE, "", "{{pkce.challenge}}/{{auth.missing}}",
                InjectRule.WriteStrategy.OVERWRITE);

        assertEquals(List.of(), variable.referencedVariableKeys());
        assertEquals(List.of("auth.missing"), template.referencedVariableKeys());
    }
}
