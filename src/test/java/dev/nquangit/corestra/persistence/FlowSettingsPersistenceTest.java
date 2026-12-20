package dev.nquangit.corestra.persistence;

import dev.nquangit.corestra.access.flow.FlowTargetHasher;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.nquangit.corestra.flow.FlowSettingsFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class FlowSettingsPersistenceTest {
    private final FlowSerializer serializer = new FlowSerializer();

    @Test
    void settingsRoundTripKeepingDefaultVariableOrder() {
        LinkedHashMap<String, String> defaults = new LinkedHashMap<>();
        defaults.put("zeta", "1");
        defaults.put("alpha", "2");
        FlowDefinition flow = flow(settings(List.of(bodyRegex("csrf", "c=(\\w+)", "csrf")),
                List.of(header("ua", "User-Agent", "App"), removeHeader("etag", "If-None-Match")),
                Map.of("ua", List.of("s")), defaults), step("s"));

        FlowDefinition restored = serializer.deserialize(serializer.serialize(List.of(flow))).getFirst();

        assertEquals(flow, restored);
        assertEquals(List.of("zeta", "alpha"), List.copyOf(restored.rules().defaultVariables().keySet()));
        assertEquals(java.util.Set.of("s"), restored.rules().excludedSteps("ua"));
    }

    @Test
    void sharedConditionActionsAndExclusionsRoundTrip() {
        var shared = conditionAction("shared-condition", true);
        FlowRuleSet rules = new FlowRuleSet(List.of(), List.of(),
                Map.of(shared.id(), List.of("s")), null, List.of(), null, List.of(shared));
        FlowDefinition flow = flow(rules, step("s"));

        FlowDefinition restored = serializer.deserialize(serializer.serialize(List.of(flow))).getFirst();

        assertEquals(flow, restored);
        assertEquals(List.of(shared), restored.rules().sharedConditionActionRules());
        assertEquals(java.util.Set.of("s"), restored.rules().excludedSteps(shared.id()));
    }

    @Test
    void targetRulesRoundTripOnFlowAndStep() {
        dev.nquangit.corestra.flow.TargetRule flowRule = new dev.nquangit.corestra.flow.TargetRule("t", "Prod", true,
                "re:^(.+)\\.dev\\.test$", "https://$1.test", false, dev.nquangit.corestra.flow.TargetRule.HostMode.CUSTOM,
                "{{host}}", dev.nquangit.corestra.flow.TargetRule.SniMode.FOLLOW_HOST, "");
        dev.nquangit.corestra.flow.TargetRule own = new dev.nquangit.corestra.flow.TargetRule("o", "", true, "",
                "{{url}}", true, null, null, dev.nquangit.corestra.flow.TargetRule.SniMode.CUSTOM, "front.test");
        FlowDefinition flow = flow(new FlowRuleSet(List.of(), List.of(), Map.of("t", List.of("s")), null, List.of(flowRule)),
                step("s").withTargetRule(own));

        String json = serializer.serialize(List.of(flow));
        FlowDefinition restored = serializer.deserialize(json).getFirst();

        assertEquals(flow, restored);
        assertEquals(java.util.Set.of("s"), restored.rules().excludedSteps("t"));
        assertFalse(serializer.serialize(List.of(flow(FlowRuleSet.empty(), step("s")))).contains("\"targetRule\""),
                "steps without a rule do not write the field");
    }

    @Test
    void documentWithoutSettingsFieldsStillLoads() {
        String json = serializer.serialize(List.of(flow(FlowRuleSet.empty(), step("s"))))
                .replace("\"excludedSteps\":{},", "").replace(",\"defaultVariables\":{}", "")
                .replace("\"defaultVariables\":{},", "").replace(",\"excludedSteps\":{}", "")
                .replace("\"sharedConditionActionRules\":[],", "")
                .replace(",\"sharedConditionActionRules\":[]", "");
        assertFalse(json.contains("defaultVariables"), json);
        assertFalse(json.contains("excludedSteps"), json);
        assertFalse(json.contains("sharedConditionActionRules"), json);

        FlowDefinition restored = serializer.deserialize(json).getFirst();

        assertTrue(restored.rules().isEmpty());
        assertTrue(restored.rules().excludedSteps().isEmpty());
        assertTrue(restored.rules().sharedConditionActionRules().isEmpty());
    }

    @Test
    void exportRedactsSharedInjectValuesAndDefaultVariableValues() {
        FlowExportSanitizer sanitizer = new FlowExportSanitizer(new RedactionService());
        var sharedConditionAction = conditionAction("shared-condition", true);
        FlowDefinition flow = flow(new FlowRuleSet(List.of(),
                List.of(header("auth", "Authorization", "Bearer eyJhbGciOiJIUzI1NiJ9.e30.secret"), header("tpl", "X-T", "{{token}}")),
                null, Map.of("apiKey", "sk_live_abcdef123456", "ref", "{{credentials.password}}"),
                List.of(), null, List.of(sharedConditionAction)), step("s"));
        for (boolean exclude : List.of(false, true)) {
            FlowRuleSet rules = sanitizer.sanitizeFlow(flow, exclude).rules();
            assertFalse(rules.sharedInjectRules().getFirst().staticValue().contains("secret"));
            assertEquals("{{token}}", rules.sharedInjectRules().get(1).staticValue());
            assertFalse(rules.defaultVariables().get("apiKey").contains("abcdef"));
            assertEquals("{{credentials.password}}", rules.defaultVariables().get("ref"));
            assertEquals(List.of(sharedConditionAction), rules.sharedConditionActionRules());
        }
    }

    @Test
    void hashChangesWithSettingsButNotForFlowsWithout() {
        FlowTargetHasher hasher = new FlowTargetHasher();
        FlowStep step = step("s");
        String plain = hasher.hash(flow(FlowRuleSet.empty(), step));
        assertEquals(plain, hasher.hash(flow(null, step)));
        assertNotEquals(plain, hasher.hash(flow(settings(List.of(), List.of(header("ua", "User-Agent", "A")), null, null), step)));
        assertNotEquals(plain, hasher.hash(flow(settings(List.of(), List.of(), null, Map.of("k", "v")), step)));
    }
}
