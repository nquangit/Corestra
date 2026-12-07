package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.intel.SuggestionConfidence;
import dev.nquangit.corestra.intel.flow.CorrelationSuggestion;
import dev.nquangit.corestra.intel.flow.FlowRuleAutoApplier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FlowRuleAnalysisActionTest {

    @Test
    void conflictLinesUseStepLabelsNotIdsAndSummaryCountsRules() {
        FlowDefinition flow = new FlowDefinition("f", "Flow", "", true,
                List.of(step("id-1", "Login"), step("id-2", "Orders"), step("id-3", "Orders")), null, null, null);
        InjectRule inject = new InjectRule("i", "Inject", true, InjectRule.Target.REQUEST_HEADER, "Authorization",
                InjectRule.ValueSourceType.VARIABLE, "token", "", InjectRule.WriteStrategy.OVERWRITE);
        CorrelationSuggestion suggestion = new CorrelationSuggestion("id-1", "Login", "token", null, inject,
                "Header Authorization", "abc", SuggestionConfidence.HIGH, "");
        FlowRuleAutoApplier.Plan plan = new FlowRuleAutoApplier.Plan(List.of(
                new FlowRuleAutoApplier.Item("id-3", suggestion, "replaces inject rule 'Old'"),
                new FlowRuleAutoApplier.Item("id-2", suggestion, null)), 2);

        assertEquals(List.of("Orders (#3) · Header Authorization  ←  Login: replaces inject rule 'Old'"),
                FlowRuleAnalysisAction.conflictLines(flow, plan));
        assertEquals("3 steps added, 2 extract rules + 1 inject rule applied — review them in Extract/Inject Rules."
                        + "\n1 suggestion(s) skipped because they conflict with existing rules;"
                        + " use Analyze & apply rules… on the flow to review them."
                        + "\n2 low-confidence match(es) left out; Suggest on a step lists them.",
                FlowRuleAnalysisAction.summary(3, new FlowRuleAutoApplier.Result(flow, 2, 1, 1), plan));
    }

    private static FlowStep step(String id, String name) {
        return new FlowStep(id, name, true, "", new StoredRequestTemplate("GET", "https", "a.test", 443, "/",
                List.of(), ""), List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }
}
