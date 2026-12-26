package dev.nquangit.corestra.ui.flowise;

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

    @Test
    void aNameMatchIsNotTickedWhenALaterResponseHoldsTheValueTheRequestSends() {
        ExtractRule state = new ExtractRule("x1", "State", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.REGEX, "name=\"__VIEWSTATE\" value=\"([^\"]*)", "__VIEWSTATE", List.of(),
                ExtractRule.RegexSource.BODY, 1);
        String delta = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n\r\n"
                + "1|#||4|9|updatePanel|up1|<b>x</b>|20|hiddenField|__VIEWSTATE|/wEPsecond02AAAABBBB|";
        FlowStep third = new FlowStep("c", "Send", true, "",
                new StoredRequestTemplate("POST", "https", "app.test", 443, "/home",
                        List.of("Content-Type: application/x-www-form-urlencoded"), "__VIEWSTATE=%2FwEPsecond02AAAABBBB"),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        for (boolean updated : List.of(true, false)) {
            FlowStep second = new FlowStep("b", "Update panel", true, "",
                    new StoredRequestTemplate("POST", "https", "app.test", 443, "/home", List.of(), ""),
                    List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW, Base64.getEncoder()
                    .encodeToString((updated ? delta : "HTTP/1.1 200 OK\r\n\r\nok").getBytes(StandardCharsets.UTF_8)));
            FlowDefinition flow = new FlowDefinition("f", "F", "", true,
                    List.of(page("a", List.of(state), "/wEPfirst001AAAABBBB"), second, third), null, null, null);

            List<RuleSummaryPanel.SuggestionEntry> entries = RuleSummaryPanel.suggestionEntries(flow, third);

            assertEquals(1, entries.size(), entries.toString());
            assertEquals(!updated, entries.getFirst().preselected());
            assertEquals(updated, entries.getFirst().tooltip().contains("Update panel"), entries.getFirst().tooltip());
        }
    }

    @Test
    void theLaterResponseThatHoldsTheSentValueReplacesTheNameMatch() {
        String html = "Content-Type: text/html\r\n\r\n";
        ExtractRule id = new ExtractRule("x1", "Id", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.REGEX, "name=id value=(\\d+)", "id", List.of(), ExtractRule.RegexSource.BODY, 1);
        var row = only(send("a", "/a", List.of(), html + "<input name=id value=100235>").withExtractRules(List.of(id)),
                send("b", "/b", List.of(), html + "<input name=id value=100236>"),
                send("c", "/c?id=100236", List.of(), null));
        assertEquals("b", row.byValue().producerStepId());
        assertEquals(false, row.preselected(), "a number from a page is never ticked, the older one is not offered");

        ExtractRule cookie = new ExtractRule("x2", "Session", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.COOKIE, "sid", "sid", List.of());
        FlowStep first = send("a", "/a", List.of(), "Set-Cookie: sid=aaaa1111bbbb2222\r\n\r\n")
                .withExtractRules(List.of(cookie));
        FlowStep second = send("b", "/b", List.of(), "Set-Cookie: sid=cccc3333dddd4444\r\n\r\n");
        FlowStep third = send("c", "/c", List.of("Cookie: sid=cccc3333dddd4444"), null);
        row = only(first, second, third);
        assertEquals("b", row.byValue().producerStepId());
        assertTrue(row.preselected());

        ExtractRule token = new ExtractRule("x3", "Token", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.REGEX, "name=x-csrf value=(\\w+)", "x-csrf", List.of(), ExtractRule.RegexSource.BODY, 1);
        row = only(send("a", "/a", List.of(), html + "<input name=x-csrf value=old1111aaaa2222bb>").withExtractRules(List.of(token)),
                send("b", "/b", List.of(), "X-Csrf: new3333cccc4444dd\r\n\r\n"),
                send("c", "/c", List.of("X-Csrf: new3333cccc4444dd"), null));
        assertEquals("b", row.byValue().producerStepId());
    }

    @Test
    void aFieldThatAlreadyHasAnInjectRuleGetsNoSecondOneByName() {
        ExtractRule cookie = new ExtractRule("x2", "Session", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.COOKIE, "sid", "sid", List.of());
        FlowStep first = send("a", "/a", List.of(), "Set-Cookie: sid=aaaa1111bbbb2222\r\n\r\n")
                .withExtractRules(List.of(cookie));
        FlowStep wired = send("c", "/c", List.of("Cookie: sid=cccc3333dddd4444"), null).withInjectRules(List.of(
                new InjectRule("i1", "Session", true, InjectRule.Target.REQUEST_COOKIE, "sid",
                        InjectRule.ValueSourceType.VARIABLE, "sid2", "", InjectRule.WriteStrategy.OVERWRITE, List.of())));

        assertEquals(List.of(), RuleSummaryPanel.suggestionEntries(
                new FlowDefinition("f", "F", "", true, List.of(first, wired), null, null, null), wired));
    }

    private static RuleSummaryPanel.SuggestionEntry only(FlowStep... steps) {
        List<RuleSummaryPanel.SuggestionEntry> entries = RuleSummaryPanel.suggestionEntries(
                new FlowDefinition("f", "F", "", true, List.of(steps), null, null, null), steps[steps.length - 1]);
        assertEquals(1, entries.size(), entries.toString());
        assertNotNull(entries.getFirst().byValue(), entries.toString());
        return entries.getFirst();
    }

    private static FlowStep send(String id, String path, List<String> headers, String response) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate("GET", "https", "app.test", 443, path, headers, ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW, response == null ? null
                : Base64.getEncoder().encodeToString(("HTTP/1.1 200 OK\r\n" + response).getBytes(StandardCharsets.UTF_8)));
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
