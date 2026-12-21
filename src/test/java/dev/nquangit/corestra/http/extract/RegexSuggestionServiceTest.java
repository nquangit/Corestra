package dev.nquangit.corestra.http.extract;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegexSuggestionServiceTest {
    private final RegexSuggestionService service = new RegexSuggestionService();

    @Test
    void suggestsUniqueBodyRegexWithCapturedSelection() {
        String body = "{\"access_token\":\"abc-123_X\",\"type\":\"Bearer\"}";
        String selected = "abc-123_X";
        int start = body.indexOf(selected);

        RegexSuggestionService.SuggestionResult result = service.suggest(
                new HttpMessageSnapshot("HTTP/1.1 200 OK", List.of("Content-Type: application/json"), body),
                ExtractRule.RegexSource.BODY,
                start,
                start + selected.length());

        assertTrue(result.success());
        assertEquals(1, result.suggestion().captureGroup());
        assertTrue(result.suggestion().unique());
        Matcher matcher = Pattern.compile(result.suggestion().regex()).matcher(body);
        assertTrue(matcher.find());
        assertEquals(selected, matcher.group(1));
    }

    @Test
    void supportsHeaderSelections() {
        String header = "X-Csrf-Token: token-9988";
        String selected = "token-9988";
        HttpMessageSnapshot snapshot = new HttpMessageSnapshot("HTTP/1.1 200 OK", List.of(header, "Server: test"), "body");
        // HEADERS offsets are relative to the start line + headers text that runtime extraction searches.
        int start = snapshot.regexInput(ExtractRule.RegexSource.HEADERS).indexOf(selected);

        RegexSuggestionService.SuggestionResult result = service.suggest(
                snapshot,
                ExtractRule.RegexSource.HEADERS,
                start,
                start + selected.length());

        assertTrue(result.success());
        assertEquals(ExtractRule.RegexSource.HEADERS, result.suggestion().source());
        assertEquals(selected, result.suggestion().selectedValue());
    }

    @Test
    void rejectsInvalidOrEmptySelection() {
        RegexSuggestionService.SuggestionResult result = service.suggest(
                new HttpMessageSnapshot("HTTP/1.1 200 OK", List.of(), "body"),
                ExtractRule.RegexSource.BODY,
                2,
                2);

        assertFalse(result.success());
    }

    @Test
    void suggestsReplacementRegexForJsonBody() {
        String body = "{\"id\":\"abc123\",\"name\":\"x\"}";
        String selected = "abc123";
        int start = body.indexOf(selected);

        RegexSuggestionService.SuggestionResult result = service.suggestReplacement(
                new HttpMessageSnapshot("POST / HTTP/1.1", List.of("Content-Type: application/json"), body),
                ExtractRule.RegexSource.BODY,
                start,
                start + selected.length());

        assertTrue(result.success());
        assertEquals(0, result.suggestion().captureGroup());
        assertTrue(result.suggestion().regex().startsWith("(?<="));
        Matcher matcher = Pattern.compile(result.suggestion().regex()).matcher(body);
        assertTrue(matcher.find());
        assertEquals(selected, matcher.group());
        assertEquals("{\"id\":\"NEW\",\"name\":\"x\"}", matcher.replaceAll("NEW"));
    }

    @Test
    void replacementInFullMessagePreservesMessageSeparators() {
        HttpMessageSnapshot snapshot = new HttpMessageSnapshot(
                "GET / HTTP/1.1", List.of("Host: example.test", "X-Trace: old-value"), "body");
        String input = snapshot.regexInput(ExtractRule.RegexSource.FULL_MESSAGE);
        String selected = "old-value";
        int start = input.indexOf(selected);

        RegexSuggestionService.SuggestionResult result = service.suggestReplacement(
                snapshot, ExtractRule.RegexSource.FULL_MESSAGE, start, start + selected.length());

        assertTrue(result.success());
        String replaced = Pattern.compile(result.suggestion().regex()).matcher(input).replaceAll("new-value");
        assertEquals("GET / HTTP/1.1\r\nHost: example.test\r\nX-Trace: new-value\r\n\r\nbody", replaced);
    }

    @Test
    void replacementUsesPrefixToSelectOneOfRepeatedValues() {
        String body = "first=abc123&second=abc123";
        String selected = "abc123";
        int start = body.lastIndexOf(selected);

        RegexSuggestionService.SuggestionResult result = service.suggestReplacement(
                new HttpMessageSnapshot("POST / HTTP/1.1", List.of(), body),
                ExtractRule.RegexSource.BODY,
                start,
                start + selected.length());

        assertTrue(result.success());
        assertTrue(result.suggestion().unique());
        assertEquals(1, result.suggestion().matchCount());
        assertEquals("first=abc123&second=NEW",
                Pattern.compile(result.suggestion().regex()).matcher(body).replaceAll("NEW"));
    }

    @Test
    void replacementRejectsEmptySelection() {
        RegexSuggestionService.SuggestionResult result = service.suggestReplacement(
                new HttpMessageSnapshot("POST / HTTP/1.1", List.of(), "body"),
                ExtractRule.RegexSource.BODY,
                2,
                2);

        assertFalse(result.success());
    }
}
