package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.access.flow.FlowInjectionOverrideTarget;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Lane;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Mapping;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Request;
import dev.nquangit.corestra.manual.ManualPromotionPlanner.Swap;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ManualPromotionPlannerTest {
    public static FlowDefinition flow() {
        FlowStep login = new FlowStep("login", "Login", true, "",
                new StoredRequestTemplate("POST", "https", "shop.test", 443, "/login", List.of(),
                        "{\"u\":\"{{credentials.username}}\"}"),
                List.of(new ExtractRule("x", "token", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.JSON_PATH,
                        "$.token", "session.token", List.of())),
                List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        FlowStep order = new FlowStep("order", "Get order", true, "",
                new StoredRequestTemplate("GET", "https", "shop.test", 443,
                        "/orders/{{data.orderId}}?amount={{amount|urlEncode}}&r={{runtime.uuid}}",
                        List.of("Authorization: Bearer {{token}}", "X-Lit: \\{{notavar}}"), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        FlowStep after = new FlowStep("after", "After", true, "",
                new StoredRequestTemplate("GET", "https", "shop.test", 443, "/after/{{later}}", List.of(), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        return new FlowDefinition("mf", "Checkout", "", true, List.of(login, order, after), null, null, null);
    }

    public static List<Lane> lanes() {
        return List.of(
                new Lane("a", "Alice", "auth-a", "data-a", Set.of("credentials.username", "data.orderId"), ExpectedResult.ALLOW),
                new Lane("b", "Bob", "auth-b", "data-b", Set.of("credentials.username"), null),
                new Lane("g", "Guest", "", "", Set.of(), ExpectedResult.DENY));
    }

    @Test
    void buildsRowsPerLaneWithAuthProfileAndExcludesTheRest() {
        var plan = ManualPromotionPlanner.plan(new Request(flow(), "order", lanes(), List.of(),
                Map.of("order", new ManualMark(ManualMark.Kind.VULNERABLE, "Bob reads Alice's order")), Map.of()));

        assertEquals(2, plan.rows().size());
        assertEquals(ExpectedResult.ALLOW, plan.rows().get(0).expected());
        assertEquals(ExpectedResult.REVIEW, plan.rows().get(1).expected());
        assertEquals("auth-b", plan.rows().get(1).authProfileId());
        assertEquals("data-b", plan.rows().get(1).dataProfileId());
        assertEquals("Manual: Checkout / Get order as Bob [Vulnerable: Bob reads Alice's order]", plan.rows().get(1).name());
        assertEquals(List.of("Guest"), plan.excluded().stream().map(ManualPromotionPlanner.Excluded::laneName).toList());
    }

    @Test
    void reportsManualOnlyVariablesBeforeCreateAndIgnoresExtractedRuntimeAndLaterSteps() {
        var plan = ManualPromotionPlanner.plan(new Request(flow(), "order", lanes(), List.of(), Map.of(), Map.of()));

        assertEquals(List.of("data.orderId", "amount"), plan.manualOnly().stream().map(ManualPromotionPlanner.ManualOnlyVariable::key).toList());
        assertEquals(List.of("Bob"), plan.manualOnly().get(0).laneNames());
        assertEquals(List.of("Alice", "Bob"), plan.manualOnly().get(1).laneNames());
        assertEquals(List.of("data.orderId", "amount"), plan.unmapped());
        assertFalse(plan.canCreate());
    }

    @Test
    void swapsAndMappingsBecomeKeyOverrides() {
        var plan = ManualPromotionPlanner.plan(new Request(flow(), "order", lanes(),
                List.of(new Swap("order", "data.orderId", "a", "b", "1001"), new Swap("after", "later", "a", "b", "x")),
                Map.of(), Map.of("amount", Mapping.staticValue("5"))));

        assertTrue(plan.canCreate(), plan.unmapped().toString());
        assertEquals(List.of("data.orderId", "amount"), plan.overrides().stream().map(o -> o.targetKey()).toList());
        assertEquals("1001", plan.overrides().get(0).valueTemplate());
        assertEquals("Swap data.orderId from Alice", plan.overrides().get(0).name());
        assertEquals(FlowInjectionOverrideTarget.VALUE_SOURCE_KEY, plan.overrides().get(1).targetType());

        var mapped = ManualPromotionPlanner.plan(new Request(flow(), "order", lanes(), List.of(), Map.of(),
                Map.of("amount", Mapping.toDataKey("amount"), "data.orderId", Mapping.toDataKey("orderId"))));
        assertEquals("{{data.amount}}", mapped.overrides().stream().filter(o -> o.targetKey().equals("amount")).findFirst().orElseThrow().valueTemplate());
        assertTrue(mapped.canCreate());
    }
}
