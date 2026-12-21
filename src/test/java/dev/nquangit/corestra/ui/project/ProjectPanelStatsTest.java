package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.RuleType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProjectPanelStatsTest {
    private static ExtractRule status(String id) {
        return new ExtractRule(id, id, true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.STATUS_CODE,
                null, "v" + id, List.of(), null, null, RuleType.EXTRACT);
    }

    @Test
    void rulesIncludeFlowSettingsRules() {
        var template = new StoredRequestTemplate("GET", "https", "app.test", 443, "/", List.of(), "");
        var step = new FlowStep("s", "S", true, "", template, List.of(status("a")), List.of(), List.of(),
                FlowStep.StepErrorStrategy.FAIL_FLOW);
        var flow = new FlowDefinition("f", "F", "", true, List.of(step, new FlowStep("s2", "S2", true, "", template, List.of(), List.of(), List.of(),
                        FlowStep.StepErrorStrategy.FAIL_FLOW)),
                new FlowRuleSet(List.of(status("b"), status("c")), List.of()), null, null);

        assertEquals("Flows: 1   •   Steps: 2   •   Rules: 3", ProjectPanel.stats(List.of(flow)));
    }
}
