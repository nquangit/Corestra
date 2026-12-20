package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion.MatchType;
import dev.nquangit.corestra.flow.TriggerInputBindings;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Summary-first Trigger tab texts: the card lines, the problems and the one-line aggregation summary. */
class TriggerTabTextTest {
    private static FlowDefinition flow(FlowStep... steps) {
        return new FlowDefinition("f", "Flow", "", true, List.of(steps), FlowRuleSet.empty(), AggregationPlan.disabled(), FlowTriggerConfig.none());
    }

    private static FlowStep step(String id) {
        return FlowisePerformanceTest.flow(id).steps().getFirst();
    }

    @Test void cardSaysWhenWhatRunsAsWhomAndWhatElse() {
        FlowStep login = step("a"), target = step("b");
        StepTriggerRule rule = new StepTriggerRule(true, List.of("PROXY", "REPEATER"),
                List.of(new MatchCriterion(MatchType.HOST, "", "api\\.test"), new MatchCriterion(MatchType.PATH, "", "/orders")),
                StepTriggerRule.ExecutionScope.MATCHED_STEP, "", false, List.of(),
                new TriggerInputBindings("", "", List.of("x", "y")), StepTriggerRule.MatchMode.ANY);
        FlowDefinition flow = flow(login, target.withTriggerRule(rule));
        List<String[]> card = TriggerPanel.card(flow, flow.steps().get(1), "alice");
        assertEquals(List.of("When", "Runs", "As", "Also"), card.stream().map(line -> line[0]).toList());
        assertEquals("Proxy, Repeater sends Host ~ api\\.test or Path ~ /orders", card.get(0)[1]);
        assertEquals("steps 1–2 (this step on the live request)", card.get(1)[1]);
        assertEquals("alice", card.get(2)[1]);
        assertEquals("skips 2 inject rules on the live request", card.get(3)[1]);
        assertEquals(List.of(), TriggerPanel.problems(flow, flow.steps().get(1)));
    }

    @Test void offTriggersSayOffAndBrokenOnesListProblems() {
        FlowDefinition off = flow(step("a"));
        assertEquals("Off", TriggerPanel.card(off, off.steps().getFirst(), "").getFirst()[0]);
        StepTriggerRule never = new StepTriggerRule(true, List.of(StepTriggerRule.NO_TOOLS), List.of(),
                StepTriggerRule.ExecutionScope.STOP_AT_STEP, "gone", true, List.of("https://b.test:443"));
        FlowDefinition flow = flow(step("a").withTriggerRule(never));
        assertEquals(List.of("No source tool: it never fires", "Stop step unreachable: runs only up to this step"),
                TriggerPanel.problems(flow, flow.steps().getFirst()));
        List<String[]> card = TriggerPanel.card(flow, flow.steps().getFirst(), "");
        assertEquals("the triggering request's session", card.get(2)[1]);
        assertEquals("session shared with https://b.test:443", card.get(3)[1]);
    }

    @Test void runStatusNamesOnlyUnusualCompletions() {
        assertEquals("", FlowToolbar.completionText("COMPLETED"));
        assertEquals("", FlowToolbar.completionText(null));
        assertEquals("break flow", FlowToolbar.completionText("BREAK_FLOW"));
    }
}
