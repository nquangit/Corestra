package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepListPanelActionsTest {
    @Test void duplicateKeepsEveryFieldButGetsANewIdNameAndStartsDisabled() {
        var original = new FlowStep("s1", "Login", true, "notes",
                new StoredRequestTemplate("POST", "https", "api.test", 443, "/login", List.of("X: 1"), "a=b"),
                List.of(new ExtractRule("e", "Token", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.HEADER,
                        "X-Token", "token", List.of())),
                List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)
                .withLastResponseRaw("cmF3").withIncludeInAggregation(true).withManualInjectRulesEnabled(false);

        FlowStep copy = StepListPanel.copyOf(original, "s2");

        assertEquals("s2", copy.id());
        assertEquals("Login (copy)", copy.name());
        assertFalse(copy.enabled());
        assertEquals(original.withName("Login (copy)").withEnabled(false), new FlowStep("s1", copy.name(), copy.enabled(),
                copy.notes(), copy.requestTemplate(), copy.extractRules(), copy.injectRules(), copy.preconditions(),
                copy.errorStrategy(), copy.lastResponseRaw(), copy.triggerRule(), copy.includeInAggregation(),
                copy.conditionActionRules(), copy.sendModeOverride(), copy.manualInjectRulesEnabled()));
    }
}
