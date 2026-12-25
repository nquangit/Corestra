package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleSummaryPanelSuggestionTest {

    @Test
    void nameAndValueSuggestionsForTheSameSlotAreMergedOnce() {
        String response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n"
                + "{\"csrf\":\"Tok3nValue1234\",\"session\":\"S3ssionValue99xx\"}";
        ExtractRule csrf = new ExtractRule("x1", "csrf", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH, "csrf", "csrf", List.of());
        FlowStep first = new FlowStep("s1", "Load form", true, "",
                new StoredRequestTemplate("GET", "https", "app.test", 443, "/form", List.of(), ""),
                List.of(csrf), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW,
                Base64.getEncoder().encodeToString(response.getBytes(StandardCharsets.UTF_8)));
        FlowStep second = new FlowStep("s2", "Submit", true, "",
                new StoredRequestTemplate("POST", "https", "app.test", 443, "/submit?csrf=Tok3nValue1234",
                        List.of("X-Session: S3ssionValue99xx"), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        FlowDefinition flow = new FlowDefinition("f", "F", "", true, List.of(first, second), null, null, null);

        List<RuleSummaryPanel.SuggestionEntry> entries = RuleSummaryPanel.suggestionEntries(flow, second);

        assertEquals(2, entries.size(), entries.toString());
        assertNotNull(entries.getFirst().byName(), "name match listed first");
        assertEquals("csrf", entries.getFirst().byName().rule().targetSelector());
        assertNotNull(entries.get(1).byValue());
        assertEquals("X-Session", entries.get(1).byValue().injectRule().targetSelector());
        assertTrue(entries.stream().allMatch(RuleSummaryPanel.SuggestionEntry::preselected));
    }

    @Test
    void theFieldOfTheLatestPageWinsOverAnOlderExtractorWithTheSameName() {
        ExtractRule older = new ExtractRule("x1", "State", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.REGEX, "name=\"__VIEWSTATE\" value=\"([^\"]*)", "__VIEWSTATE", List.of(),
                ExtractRule.RegexSource.BODY, 1);
        FlowStep first = page("a", List.of(older), "/wEPfirst001AAAABBBB");
        FlowStep second = page("b", List.of(), "/wEPsecond02AAAABBBB");
        FlowStep third = new FlowStep("c", "Send", true, "",
                new StoredRequestTemplate("POST", "https", "app.test", 443, "/home",
                        List.of("Content-Type: application/x-www-form-urlencoded"), "__VIEWSTATE=%2FwEPsecond02AAAABBBB"),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        FlowDefinition flow = new FlowDefinition("f", "F", "", true, List.of(first, second, third), null, null, null);

        List<RuleSummaryPanel.SuggestionEntry> entries = RuleSummaryPanel.suggestionEntries(flow, third);

        assertEquals(1, entries.size(), entries.toString());
        assertNotNull(entries.getFirst().byValue(), "the name match would send the first page's value");
        assertEquals("b", entries.getFirst().byValue().producerStepId());

        ExtractRule newer = new ExtractRule("x2", "State 2", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.REGEX, older.sourceSelector(), "__VIEWSTATE2", List.of(),
                ExtractRule.RegexSource.BODY, 1);
        FlowDefinition again = new FlowDefinition("f", "F", "", true,
                List.of(first, page("b", List.of(newer), "/wEPsecond02AAAABBBB"), third), null, null, null);
        entries = RuleSummaryPanel.suggestionEntries(again, third);
        assertEquals(1, entries.size(), entries.toString());
        assertEquals("__VIEWSTATE2", entries.getFirst().byValue().variableName(), "also once it is extracted");
    }

    private static FlowStep page(String id, List<ExtractRule> rules, String state) {
        String response = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n\r\n"
                + "<input type=\"hidden\" name=\"__VIEWSTATE\" value=\"" + state + "\" />";
        return new FlowStep(id, id, true, "",
                new StoredRequestTemplate("GET", "https", "app.test", 443, "/" + id, List.of(), ""),
                rules, List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW,
                java.util.Base64.getEncoder().encodeToString(response.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
