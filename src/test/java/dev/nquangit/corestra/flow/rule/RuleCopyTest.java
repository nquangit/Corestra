package dev.nquangit.corestra.flow.rule;

import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class RuleCopyTest {
    private static InjectRule header(String id, String name, String header, String value, boolean enabled) {
        return new InjectRule(id, name, enabled, InjectRule.Target.REQUEST_HEADER, header, InjectRule.ValueSourceType.TEMPLATE,
                null, value, InjectRule.WriteStrategy.OVERWRITE, List.of(), RuleType.INJECT);
    }

    private static ExtractRule status(String id, String name, String variable) {
        return new ExtractRule(id, name, true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.STATUS_CODE,
                null, variable, List.of(), null, null, RuleType.EXTRACT);
    }

    private static FlowStep step(String id, List<ExtractRule> extract, List<InjectRule> inject) {
        return new FlowStep(id, "Request " + id, true, "", new StoredRequestTemplate("GET", "https", "example.test", 443, "/" + id, List.of(), ""),
                extract, inject, List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static final InjectRule AUTH = header("src-auth", "authorization", "Authorization", "Bearer {{t}}", false);
    private static final ExtractRule CODE = status("src-code", "code", "status");

    private static FlowDefinition flow() {
        return new FlowDefinition("f", "f", "", true, List.of(
                step("s1", List.of(CODE), List.of(AUTH)),
                step("s2", List.of(), List.of()),
                step("s3", List.of(status("x", "code", "other")), List.of(header("old", "auth", "authorization", "Basic", true))),
                step("s4", List.of(), List.of())),
                FlowRuleSet.empty(), AggregationPlan.disabled(), FlowTriggerConfig.none());
    }

    private static FlowStep stepOf(FlowDefinition flow, String id) {
        return flow.steps().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void skipLeavesConflictingStepsAloneAndCopiesKeepEnabledFlagWithNewIds() {
        RuleCopy.Result result = RuleCopy.apply(flow(), Set.of("s2", "s3", "s4"), List.of(CODE), List.of(AUTH), RuleCopy.Conflict.SKIP);

        assertEquals(3, result.changedSteps());
        assertEquals(5, result.added());
        assertEquals(1, result.skipped(), "header names compare case-insensitively");
        assertEquals(List.of("s3"), result.skippedSteps());
        InjectRule copy = stepOf(result.flow(), "s2").injectRules().getFirst();
        assertNotEquals(AUTH.id(), copy.id());
        assertEquals(AUTH, copy.copyAs(AUTH.id(), AUTH.name(), AUTH.enabled()));
        assertEquals(false, copy.enabled());
        assertEquals("auth", stepOf(result.flow(), "s3").injectRules().getFirst().name());
        assertEquals(2, stepOf(result.flow(), "s3").extractRules().size(), "different target variable is no conflict");
        assertEquals("code (copy)", stepOf(result.flow(), "s3").extractRules().get(1).name(), "name clash gets (copy)");
        assertEquals(stepOf(flow(), "s1"), stepOf(result.flow(), "s1"), "source untouched");
    }

    @Test
    void replaceSwapsTheConflictingRuleInPlace() {
        RuleCopy.Result result = RuleCopy.apply(flow(), Set.of("s3"), List.of(), List.of(AUTH), RuleCopy.Conflict.REPLACE);

        List<InjectRule> rules = stepOf(result.flow(), "s3").injectRules();
        assertEquals(1, rules.size());
        assertEquals("authorization", rules.getFirst().name());
        assertEquals("Bearer {{t}}", rules.getFirst().staticValue());
        assertEquals(1, result.replaced());
        assertEquals(0, result.skipped());
    }

    @Test
    void addCopyKeepsBothRulesWithUniqueNames() {
        FlowDefinition once = RuleCopy.apply(flow(), Set.of("s2"), List.of(), List.of(AUTH), RuleCopy.Conflict.ADD_COPY).flow();
        RuleCopy.Result twice = RuleCopy.apply(once, Set.of("s2"), List.of(), List.of(AUTH), RuleCopy.Conflict.ADD_COPY);

        assertEquals(List.of("authorization", "authorization (copy)"),
                stepOf(twice.flow(), "s2").injectRules().stream().map(InjectRule::name).toList());
        assertEquals(1, twice.added());
    }

    @Test
    void stepsNotInTheFlowAreIgnoredAndNothingChangesWithoutTargets() {
        RuleCopy.Result result = RuleCopy.apply(flow(), Set.of("missing"), List.of(CODE), List.of(), RuleCopy.Conflict.SKIP);
        assertEquals(flow(), result.flow());
        assertEquals(0, result.changedSteps());
    }
}
