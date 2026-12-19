package dev.nquangit.corestra.flow;

import dev.nquangit.corestra.persistence.FlowSerializer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The flow-level aggregation plan of older documents moves into the triggers it applied to. */
class TriggerAggregationTest {
    private static final StoredRequestTemplate TEMPLATE =
            new StoredRequestTemplate("GET", "https", "api.test", 443, "/", List.of(), "");

    private static FlowStep step(String id) {
        return new FlowStep(id, id, true, "", TEMPLATE, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static FlowDefinition flow(AggregationPlan plan, FlowStep... steps) {
        return new FlowDefinition("f", "Flow", "", true, List.of(steps), null, plan, null);
    }

    private static final StepTriggerRule ON = new StepTriggerRule(true, List.of("PROXY"), List.of());

    @Test void triggeredStepPlanGoesToEveryTriggerWithTheOptedInSteps() {
        FlowStep criteriaOnly = step("c").withTriggerRule(StepTriggerRule.fromTemplate(TEMPLATE)); // disabled, has rules
        FlowDefinition old = flow(new AggregationPlan(true, AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS, "", List.of("tok"), true),
                step("a").withIncludeInAggregation(true), step("b").withTriggerRule(ON), criteriaOnly,
                step("d").withIncludeInAggregation(true));
        FlowDefinition migrated = TriggerAggregation.migrate(old);

        assertFalse(migrated.aggregation().enabled(), "the flow plan never applies twice");
        TriggerAggregation expected = new TriggerAggregation(true, AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS,
                List.of("a", "d"), List.of("tok"));
        assertEquals(TriggerAggregation.disabled(), migrated.steps().get(0).triggerRule().aggregation());
        assertEquals(expected, migrated.steps().get(1).triggerRule().aggregation());
        assertEquals(expected, migrated.steps().get(2).triggerRule().aggregation());
        assertEquals(TriggerAggregation.disabled(), migrated.steps().get(3).triggerRule().aggregation());
        assertSame(migrated, TriggerAggregation.migrate(migrated), "idempotent");
    }

    @Test void finalStepPlanGoesToThatStepOnlyAndKeepsAnOwnAggregation() {
        TriggerAggregation own = new TriggerAggregation(true, AggregationPlan.Mode.APPEND_RAW_RESPONSES, List.of("x"), List.of());
        FlowDefinition old = flow(new AggregationPlan(true, AggregationPlan.Mode.APPEND_NORMALIZED_SUMMARIES, "b", List.of()),
                step("a").withTriggerRule(ON), step("b").withTriggerRule(ON).withIncludeInAggregation(true),
                step("c").withTriggerRule(ON.withAggregation(own)));
        FlowDefinition migrated = TriggerAggregation.migrate(old);
        assertFalse(migrated.steps().get(0).triggerRule().aggregation().enabled());
        assertEquals(new TriggerAggregation(true, AggregationPlan.Mode.APPEND_NORMALIZED_SUMMARIES, List.of("b"), List.of()),
                migrated.steps().get(1).triggerRule().aggregation());
        assertEquals(own, migrated.steps().get(2).triggerRule().aggregation());
        FlowDefinition off = flow(AggregationPlan.disabled(), step("a"));
        assertSame(off, TriggerAggregation.migrate(off));
    }

    @Test void oldJsonLoadsIntoTriggerAggregationAndNewJsonRoundTrips() {
        String old = """
                {"schemaVersion":1,"flows":[{"id":"f","name":"Flow","description":"","enabled":true,
                 "aggregation":{"enabled":true,"mode":"APPEND_RAW_RESPONSES","finalStepId":"","selectedExtractVariables":[],"useTriggeredStep":true},
                 "steps":[{"id":"s1","name":"One","enabled":true,"requestTemplate":{"method":"GET","scheme":"https","host":"api.test","port":443,"pathAndQuery":"/a","headerLines":[],"body":""},
                   "includeInAggregation":true},
                  {"id":"s2","name":"Two","enabled":true,"requestTemplate":{"method":"GET","scheme":"https","host":"api.test","port":443,"pathAndQuery":"/b","headerLines":[],"body":""},
                   "triggerRule":{"enabled":true,"allowedToolTypes":["PROXY"],"criteria":[]}}]}]}
                """;
        FlowSerializer serializer = new FlowSerializer();
        FlowDefinition loaded = serializer.deserialize(old).getFirst();
        assertFalse(loaded.aggregation().enabled());
        TriggerAggregation agg = loaded.steps().get(1).triggerRule().aggregation();
        assertEquals(new TriggerAggregation(true, AggregationPlan.Mode.APPEND_RAW_RESPONSES, List.of("s1"), List.of()), agg);
        String saved = serializer.serialize(List.of(loaded));
        assertTrue(saved.contains("\"aggregation\":{\"enabled\":true,\"mode\":\"APPEND_RAW_RESPONSES\",\"includedStepIds\":[\"s1\"]"), saved);
        assertEquals(List.of(loaded), serializer.deserialize(saved));
    }
}
