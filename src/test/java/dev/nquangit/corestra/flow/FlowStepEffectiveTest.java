package dev.nquangit.corestra.flow;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.nquangit.corestra.flow.FlowSettingsFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class FlowStepEffectiveTest {
    @Test
    void sharedInjectRulesRunBeforeStepRulesAndSameTargetStepRuleWins() {
        InjectRule sharedUa = header("ua", "User-Agent", "App/1");
        InjectRule sharedAuth = header("auth", "Authorization", "Bearer {{token}}");
        InjectRule own = header("own-auth", "authorization", "Basic x");
        FlowStep step = step("s1").withInjectRules(List.of(own));
        FlowDefinition flow = flow(settings(List.of(), List.of(sharedUa, sharedAuth), null, null), step);

        FlowStep effective = FlowStepEffective.of(flow, step);

        assertEquals(List.of(sharedUa, own), effective.injectRules());
    }

    @Test
    void disabledStepRuleDoesNotHideSharedRuleAndDisabledSharedRuleIsDropped() {
        InjectRule shared = header("auth", "Authorization", "Bearer a");
        InjectRule off = header("off", "X-Off", "1").copyAs("off", "off", false);
        InjectRule ownDisabled = header("own", "Authorization", "Basic").copyAs("own", "own", false);
        FlowStep step = step("s1").withInjectRules(List.of(ownDisabled));
        FlowDefinition flow = flow(settings(List.of(), List.of(shared, off), null, null), step);

        assertEquals(List.of(shared, ownDisabled), FlowStepEffective.of(flow, step).injectRules());
    }

    @Test
    void excludedStepsSkipSharedRules() {
        InjectRule shared = header("ua", "User-Agent", "App/1");
        ExtractRule csrf = bodyRegex("csrf", "csrf=(\\w+)", "csrf");
        FlowStep login = step("login");
        FlowStep api = step("api");
        FlowDefinition flow = flow(settings(List.of(csrf), List.of(shared),
                Map.of("ua", List.of("login"), "csrf", List.of("login")), null), login, api);

        assertSame(login, FlowStepEffective.of(flow, login));
        assertEquals(List.of(shared), FlowStepEffective.of(flow, api).injectRules());
        assertEquals(List.of(csrf), FlowStepEffective.of(flow, api).extractRules());
    }

    @Test
    void sharedExtractRulesRunAfterStepExtractorsUnlessStepWritesSameVariable() {
        ExtractRule own = bodyRegex("own", "id=(\\d+)", "id");
        ExtractRule sharedId = bodyRegex("sid", "x=(\\d+)", "id");
        ExtractRule sharedCsrf = bodyRegex("csrf", "csrf=(\\w+)", "csrf");
        FlowStep step = step("s").withExtractRules(List.of(own));
        FlowDefinition flow = flow(settings(List.of(sharedId, sharedCsrf), List.of(), null, null), step);

        assertEquals(List.of(own, sharedCsrf), FlowStepEffective.of(flow, step).extractRules());
    }

    @Test
    void materializeMergesOnceAndKeepsDefaults() {
        FlowStep step = step("s");
        FlowDefinition flow = flow(settings(List.of(), List.of(header("ua", "User-Agent", "A")), null,
                Map.of("device", "pixel")), step);

        FlowDefinition materialized = FlowStepEffective.materialize(flow);

        assertEquals(1, materialized.steps().getFirst().injectRules().size());
        assertTrue(materialized.rules().sharedInjectRules().isEmpty());
        assertEquals(Map.of("device", "pixel"), materialized.rules().defaultVariables());
        assertEquals(materialized, FlowStepEffective.materialize(materialized), "idempotent");
        FlowDefinition plain = flow(FlowRuleSet.empty(), step);
        assertSame(plain, FlowStepEffective.materialize(plain));
    }

    @Test
    void defaultVariablesLoseToNonBlankCallerValues() {
        LinkedHashMap<String, String> defaults = new LinkedHashMap<>();
        defaults.put("a", "default-a");
        defaults.put("b", "default-b");
        defaults.put("c", "default-c");
        FlowDefinition flow = flow(settings(List.of(), List.of(), null, defaults), step("s"));

        Map<String, String> merged = FlowStepEffective.withDefaults(flow, Map.of("a", "run-a", "b", " ", "d", "run-d"));

        assertEquals(Map.of("a", "run-a", "b", "default-b", "c", "default-c", "d", "run-d"), merged);
    }
}
