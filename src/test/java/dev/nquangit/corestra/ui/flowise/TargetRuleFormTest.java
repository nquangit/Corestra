package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.TargetRule;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TargetRuleFormTest {
    @Test
    void flowPreviewExplainsExcludedOwnAndRunTimeVariableSteps() {
        TargetRule rule = rule("flow", "Preview", "*", "https://{{x}}",
                TargetRule.HostMode.FOLLOW_CONNECT, "", TargetRule.SniMode.DEFAULT, "");
        FlowStep skipped = step("skip", "Skipped", "dev.example");
        FlowStep own = step("own", "Own", "dev.example").withTargetRule(
                rule("own-rule", "Own target", "*", "https://own.example",
                        TargetRule.HostMode.FOLLOW_CONNECT, "", TargetRule.SniMode.DEFAULT, ""));
        FlowStep missing = step("missing", "Missing", "dev.example");
        FlowRuleSet rules = new FlowRuleSet(List.of(), List.of(),
                Map.of(rule.id(), List.of(skipped.id())), Map.of(), List.of(rule));
        FlowDefinition flow = flow(List.of(skipped, own, missing), rules);

        List<String> lines = TargetRuleForm.previewLines(flow, null, rule);

        assertTrue(lines.get(0).endsWith("1. Skipped: skipped"));
        assertTrue(lines.get(1).endsWith("2. Own: own step rule"));
        assertTrue(lines.get(2).endsWith("3. Missing: needs {{x}} (filled at run time)"));
    }

    @Test
    void stepPreviewShowsResolvedOriginHostAndSni() {
        FlowStep step = step("send", "Send", "dev.example");
        FlowDefinition flow = flow(List.of(step), FlowRuleSet.empty());
        TargetRule rule = rule("step-rule", "Production", "*", "https://prod.example/base",
                TargetRule.HostMode.CUSTOM, "public.example", TargetRule.SniMode.CUSTOM, "tls.example");

        assertEquals(List.of("1. Send: https://dev.example:443 → https://prod.example:443 · Host public.example · SNI tls.example"),
                TargetRuleForm.previewLines(flow, step, rule));
    }

    @Test
    void formRoundTripsRegexAnyAndCustomHostAndSni() throws Exception {
        FlowStep step = step("send", "Send", "dev.example");
        FlowDefinition flow = flow(List.of(step), FlowRuleSet.empty());
        TargetRule existing = rule("rule", "Production", "re:^dev\\.(.*)$", "https://$1.example",
                TargetRule.HostMode.CUSTOM, "public.example", TargetRule.SniMode.CUSTOM, "tls.example");
        SwingUtilities.invokeAndWait(() -> {
            TargetRuleForm form = new TargetRuleForm(flow, null, existing);
            assertEquals(existing, form.ruleValue());
            form.matchMode.setSelectedItem("Any");
            assertEquals("*", form.ruleValue().match());
            form.matchMode.setSelectedItem("Regex");
            form.matchField.setText("^api\\.(.*)$");
            assertEquals("re:^api\\.(.*)$", form.ruleValue().match());
        });
    }

    @Test
    void reloadKeepsUncommittedEditsOnlyForTheSameStepAndRule() throws Exception {
        FlowStep first = step("a", "A", "dev.example");
        FlowStep second = step("b", "B", "dev.example");
        FlowDefinition flow = flow(List.of(first, second), FlowRuleSet.empty());
        TargetRule existing = rule("rule", "Prod", "*", "https://prod.example",
                TargetRule.HostMode.FOLLOW_CONNECT, "", TargetRule.SniMode.DEFAULT, "");
        SwingUtilities.invokeAndWait(() -> {
            List<TargetRule> committed = new java.util.ArrayList<>();
            TargetRuleForm form = new TargetRuleForm(flow, first, existing);
            form.onCommit(committed::add);
            form.connectField.setText("https://typing.example");
            form.load(flow, first, existing);
            assertEquals("https://typing.example", form.connectField.getText(), "same step: edits kept");
            form.load(flow, first, existing.withEnabled(false));
            org.junit.jupiter.api.Assertions.assertFalse(form.ruleValue().enabled(), "switched off in the table meanwhile");
            assertEquals("https://typing.example", form.connectField.getText());
            form.load(flow, second, existing);
            assertEquals("https://prod.example", form.connectField.getText(), "another step: reloaded");
            assertTrue(form.commit());
            assertTrue(committed.isEmpty(), "nothing changed, nothing committed");
        });
    }

    private static TargetRule rule(String id, String name, String match, String connect,
                                   TargetRule.HostMode hostMode, String host,
                                   TargetRule.SniMode sniMode, String sni) {
        return new TargetRule(id, name, true, match, connect, false, hostMode, host, sniMode, sni);
    }

    private static FlowStep step(String id, String name, String host) {
        return new FlowStep(id, name, true, "",
                new StoredRequestTemplate("GET", "https", host, 443, "/v1?q=1", List.of(), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static FlowDefinition flow(List<FlowStep> steps, FlowRuleSet rules) {
        return new FlowDefinition("flow", "Flow", "", true, steps, rules, null, null);
    }
}
