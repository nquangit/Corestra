package dev.nquangit.corestra.intel.flow;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowRuleAutoApplierTest {
    private static final String JWT = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhbGljZSJ9.c2lnLTEyMw";
    private static final String LOGIN_RESPONSE = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n"
            + "{\"access_token\":\"" + JWT + "\",\"csrf\":\"c5rfT0kenValue\"}";

    private final FlowRuleAutoApplier autoApplier = new FlowRuleAutoApplier();

    @Test
    void multiStepCaptureGetsOneExtractorReusedByEveryLaterStep() {
        FlowDefinition flow = flow(login(), api("profile", List.of()), api("orders", List.of()));

        FlowRuleAutoApplier.Plan plan = autoApplier.analyze(flow, List.of("profile", "orders"));
        FlowRuleAutoApplier.Result result = autoApplier.apply(flow, plan, false);

        assertTrue(plan.conflicts().isEmpty());
        List<ExtractRule> extractors = result.flow().steps().getFirst().extractRules();
        assertEquals(List.of("access_token", "csrf"),
                extractors.stream().map(ExtractRule::targetVariableName).toList());
        assertEquals(2, result.extractRules());
        assertEquals(4, result.injectRules());
        assertEquals(0, result.skipped());
        InjectRule auth = result.flow().steps().get(2).injectRules().stream()
                .filter(rule -> rule.targetSelector().equals("Authorization")).findFirst().orElseThrow();
        assertEquals("Bearer {{access_token}}", auth.staticValue());
    }

    @Test
    void existingInjectRuleOnTheSameSlotIsAConflictAndOnlyReplacedWhenAsked() {
        InjectRule manual = new InjectRule("i1", "Static auth", true, InjectRule.Target.REQUEST_HEADER,
                "authorization", InjectRule.ValueSourceType.STATIC, "", "Bearer fixed",
                InjectRule.WriteStrategy.OVERWRITE);
        FlowDefinition flow = flow(login(), api("profile", List.of(manual)));

        FlowRuleAutoApplier.Plan plan = autoApplier.analyze(flow, null);

        assertEquals(1, plan.conflicts().size());
        assertEquals("replaces inject rule 'Static auth'", plan.conflicts().getFirst().conflict());

        FlowRuleAutoApplier.Result safe = autoApplier.apply(flow, plan, false);
        List<InjectRule> kept = safe.flow().steps().get(1).injectRules();
        assertTrue(kept.contains(manual));
        assertEquals(1, safe.skipped());
        assertEquals(List.of("csrf"), safe.flow().steps().getFirst().extractRules().stream()
                .map(ExtractRule::targetVariableName).toList());

        FlowRuleAutoApplier.Result all = autoApplier.apply(flow, plan, true);
        List<InjectRule> replaced = all.flow().steps().get(1).injectRules();
        assertTrue(replaced.stream().noneMatch(rule -> rule.id().equals("i1")));
        assertEquals(2, replaced.size());
    }

    @Test
    void identicalExistingWiringIsNotSuggestedAgain() {
        FlowDefinition flow = flow(login(), api("profile", List.of()));
        FlowDefinition applied = autoApplier.apply(flow, autoApplier.analyze(flow, null), false).flow();

        assertTrue(autoApplier.analyze(applied, null).isEmpty());
    }

    @Test
    void duplicateExtractorIsReportedAsAConflict() {
        ExtractRule disabled = new ExtractRule("x1", "Old token", false, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH, "pointer:/access_token", "tok", List.of());
        FlowStep login = login();
        FlowDefinition flow = flow(login.withExtractRules(List.of(disabled)), api("profile", List.of()));

        FlowRuleAutoApplier.Plan plan = autoApplier.analyze(flow, null);

        assertEquals(List.of("duplicates extractor 'Old token' ({{tok}})"),
                plan.conflicts().stream().map(FlowRuleAutoApplier.Item::conflict).toList());
    }

    private static FlowStep login() {
        return new FlowStep("login", "Login", true, "",
                new StoredRequestTemplate("POST", "https", "app.test", 443, "/login",
                        List.of("Content-Type: application/json"), "{\"username\":\"alice\"}"),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW,
                Base64.getEncoder().encodeToString(LOGIN_RESPONSE.getBytes(StandardCharsets.UTF_8)));
    }

    private static FlowStep api(String id, List<InjectRule> injects) {
        return new FlowStep(id, id, true, "",
                new StoredRequestTemplate("GET", "https", "app.test", 443, "/api/" + id + "?csrf=c5rfT0kenValue",
                        List.of("Authorization: Bearer " + JWT), ""),
                List.of(), injects, List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static FlowDefinition flow(FlowStep... steps) {
        return new FlowDefinition("flow-1", "Flow", "", true, List.of(steps), null, null, null);
    }
}
