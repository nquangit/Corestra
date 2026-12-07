package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepListPanelActionsTest {
    @Test void duplicateKeepsEveryFieldButGetsANewIdNameAndKeepsEnabledWithoutTrigger() {
        var original = new FlowStep("s1", "Login", true, "notes",
                new StoredRequestTemplate("POST", "https", "api.test", 443, "/login", List.of("X: 1"), "a=b"),
                List.of(new ExtractRule("e", "Token", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.HEADER,
                        "X-Token", "token", List.of())),
                List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)
                .withLastResponseRaw("cmF3").withIncludeInAggregation(true).withManualInjectRulesEnabled(false);

        FlowStep copy = StepListPanel.copyOf(original, "s2");

        assertEquals("s2", copy.id());
        assertEquals("Login (copy)", copy.name());
        assertEquals(original.enabled(), copy.enabled(), "no auto-trigger, so the copy keeps its enabled flag");
        FlowStep triggered = original.withTriggerRule(new dev.nquangit.corestra.flow.StepTriggerRule(true, List.of("PROXY"),
                List.of(), null, "", false, List.of()));
        assertFalse(StepListPanel.copyOf(triggered, "s3").enabled(), "a copied auto-trigger must not double-fire");
        assertEquals(original.withName("Login (copy)"), new FlowStep("s1", copy.name(), copy.enabled(),
                copy.notes(), copy.requestTemplate(), copy.extractRules(), copy.injectRules(), copy.preconditions(),
                copy.errorStrategy(), copy.lastResponseRaw(), copy.triggerRule(), copy.includeInAggregation(),
                copy.conditionActionRules(), copy.sendModeOverride(), copy.manualInjectRulesEnabled()));
    }

    @Test void endpointSummaryShowsHostAndPathWithoutDefaultPorts() {
        assertEquals("api.test/login?a=1", StepListPanel.endpointSummary(
                new StoredRequestTemplate("POST", "https", "api.test", 443, "/login?a=1", List.of(), "")));
        assertEquals("api.test:8080/", StepListPanel.endpointSummary(
                new StoredRequestTemplate("GET", "http", "api.test", 8080, "/", List.of(), "")));
        assertEquals("", StepListPanel.endpointSummary(null));
    }

    @Test void lastStatusCodeReadsOnlyTheBase64StatusLine() {
        var b64 = java.util.Base64.getEncoder();
        assertEquals(302, StepListPanel.lastStatusCode(b64.encodeToString(
                ("HTTP/1.1 302 Found\r\nLocation: /x\r\n\r\n" + "b".repeat(5000)).getBytes())));
        assertEquals(200, StepListPanel.lastStatusCode(b64.encodeToString("HTTP/2 200\r\n\r\n".getBytes())));
        assertEquals(0, StepListPanel.lastStatusCode(null));
        assertEquals(0, StepListPanel.lastStatusCode(""));
        assertEquals(0, StepListPanel.lastStatusCode("not base64 !!"));
        assertEquals(0, StepListPanel.lastStatusCode(b64.encodeToString("garbage".getBytes())));
    }
}
