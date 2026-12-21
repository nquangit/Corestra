package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.RegexSelection;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Issue #332: "Regex from selection" in the inject rule form. */
class InjectRegexSuggestionTest {
    private static final String HEAD = "POST /api/orders HTTP/1.1\r\nHost: shop.test\r\nX-Csrf: tok123\r\n\r\n";
    private static final String BODY = "{\"id\":\"abc123\",\"owner\":\"abc123x\"}";

    private static RegexSelection select(ExtractRule.SourceSide side, String value) {
        int start = (HEAD + BODY).indexOf(value);
        return RegexSelection.fromRawMessage(side, HEAD, BODY, start, start + value.length()).orElseThrow();
    }

    @Test
    void aBodySelectionBecomesABodyRegexThatRewritesOnlyThatValue() {
        var suggestion = RuleEditorDialog.suggestInjectRegex(select(ExtractRule.SourceSide.REQUEST, "abc123"), InjectRule.Target.REQUEST_HEADER);
        assertEquals(InjectRule.Target.REQUEST_REGEX_REPLACEMENT, suggestion.target());
        assertEquals("{\"id\":\"NEW\",\"owner\":\"abc123x\"}", Pattern.compile(suggestion.regex()).matcher(BODY).replaceAll("NEW"));
    }

    @Test
    void aHeaderSelectionOrAFullTargetUsesTheWholeRequest() {
        String full = HEAD + BODY;
        var header = RuleEditorDialog.suggestInjectRegex(select(ExtractRule.SourceSide.REQUEST, "tok123"), InjectRule.Target.REQUEST_HEADER);
        assertEquals(InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT, header.target());
        assertEquals(full.replace("tok123", "NEW"), Pattern.compile(header.regex()).matcher(full).replaceAll("NEW"));

        var body = RuleEditorDialog.suggestInjectRegex(select(ExtractRule.SourceSide.REQUEST, "abc123"),
                InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT);
        assertEquals(InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT, body.target(), "the chosen full target is kept");
        assertEquals(full.replace("\"abc123\"", "\"NEW\""), Pattern.compile(body.regex()).matcher(full).replaceAll("NEW"));
    }

    @Test
    void aStartLineSelectionRewritesOnlyThatPathSegment() {
        String head = "GET /api/orders/202 HTTP/1.1\r\nHost: 127.0.0.1:8765\r\nAuthorization: Bearer c2b2\r\n\r\n";
        int start = head.indexOf("202");
        var selection = RegexSelection.fromRawMessage(ExtractRule.SourceSide.REQUEST, head, "", start, start + 3).orElseThrow();
        var suggestion = RuleEditorDialog.suggestInjectRegex(selection, InjectRule.Target.REQUEST_HEADER);
        String full = head;
        assertEquals(full.replace("202", "NEW"), Pattern.compile(suggestion.regex()).matcher(full).replaceAll("NEW"), suggestion.regex());
    }

    @Test
    void noSelectionOrAResponseSelectionOnlyExplains() {
        assertNull(RuleEditorDialog.suggestInjectRegex(null, InjectRule.Target.REQUEST_HEADER).target());
        var response = RuleEditorDialog.suggestInjectRegex(select(ExtractRule.SourceSide.RESPONSE, "abc123"), InjectRule.Target.REQUEST_HEADER);
        assertNull(response.target());
        assertTrue(response.message().contains("request editor"));
    }
}
