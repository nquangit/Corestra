package dev.nquangit.corestra.flow.rule;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleClipboardTest {
    private static final String SIGV4 = "accessKey=AKIAEXAMPLE\nsecretKey=s3cr\"et\\x\nregion=ap-southeast-1\nservice=execute-api";

    private static ExtractRule regex(String name, String pattern) {
        return new ExtractRule("e-" + name, name, true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.REGEX,
                pattern, "token", List.of("trim"), ExtractRule.RegexSource.FULL_MESSAGE, 1, RuleType.EXTRACT);
    }

    private static InjectRule inject(String name, InjectRule.Target target, String selector,
                                     InjectRule.ValueSourceType source, String value) {
        return new InjectRule("i-" + name, name, false, target, selector, source,
                source == InjectRule.ValueSourceType.VARIABLE ? value : null,
                source == InjectRule.ValueSourceType.VARIABLE ? null : value,
                InjectRule.WriteStrategy.OVERWRITE, List.of("urlEncode"), RuleType.INJECT);
    }

    private static final List<ExtractRule> EXTRACT = List.of(
            regex("quote \" backslash \\", "\"token\":\"([^\"]+)\"\\s*\\d+"),
            regex("tiếng Việt 🚀", "a\r\nb\tc ✓ 😀"));
    private static final List<InjectRule> INJECT = List.of(
            inject("pipe", InjectRule.Target.REQUEST_HEADER, "Authorization", InjectRule.ValueSourceType.TEMPLATE, "Bearer {{a | b:x\\|y}}"),
            inject("full", InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT, "(GET /x)\\r\\n", InjectRule.ValueSourceType.STATIC, "$1\r\nX-A: \"v\"\t\\"),
            inject("sig", InjectRule.Target.REQUEST_AWS_SIGV4, "", InjectRule.ValueSourceType.STATIC, SIGV4));

    @Test
    void roundTripKeepsEveryCharacterAndAssignsNewIds() {
        RuleClipboard.Parsed parsed = RuleClipboard.read(RuleClipboard.write(EXTRACT, INJECT));

        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        assertEquals(EXTRACT.size(), parsed.extract().size());
        assertEquals(INJECT.size(), parsed.inject().size());
        for (int i = 0; i < EXTRACT.size(); i++) {
            ExtractRule pasted = parsed.extract().get(i);
            assertNotEquals(EXTRACT.get(i).id(), pasted.id());
            assertEquals(EXTRACT.get(i), pasted.copyAs(EXTRACT.get(i).id(), pasted.name(), pasted.enabled()));
        }
        for (int i = 0; i < INJECT.size(); i++) {
            InjectRule pasted = parsed.inject().get(i);
            assertNotEquals(INJECT.get(i).id(), pasted.id());
            assertEquals(INJECT.get(i), pasted.copyAs(INJECT.get(i).id(), pasted.name(), pasted.enabled()));
        }
        assertFalse(parsed.inject().getFirst().enabled(), "enabled flag travels with the rule");
    }

    @Test
    void writesMarkedPrettyJsonWithoutIdsOrNonAsciiEscapes() {
        String text = RuleClipboard.write(EXTRACT, INJECT);

        assertTrue(text.contains("\"corestra\" : \"rules\""), text);
        assertTrue(text.contains("\"version\" : 1"));
        assertTrue(text.contains("tiếng Việt 🚀"), "non-ASCII stays literal");
        assertTrue(text.contains("\\\"token\\\""), "quotes escaped exactly once");
        assertFalse(text.contains("\\\\\\\"token"), "no double escaping");
        assertFalse(text.contains("\"id\""), "ids are omitted");
        assertTrue(text.contains("\n  "), "pretty-printed");
    }

    @Test
    void readAcceptsBomWhitespaceAndFencedBlockAndIgnoresUnknownFields() {
        String body = "{\"corestra\":\"rules\",\"version\":1,\"future\":true,\"inject\":[{\"name\":\"h\",\"enabled\":true,"
                + "\"target\":\"REQUEST_HEADER\",\"targetSelector\":\"X-A\",\"valueSourceType\":\"STATIC\",\"staticValue\":\"v\","
                + "\"unknown\":42}]}";

        RuleClipboard.Parsed parsed = RuleClipboard.read("﻿  \nHere:\n```json\n" + body + "\n```\n");

        assertEquals(1, parsed.inject().size());
        assertEquals("X-A", parsed.inject().getFirst().targetSelector());
        assertTrue(parsed.extract().isEmpty());
    }

    @Test
    void invalidRulesAreReportedByNameWhileValidOnesSurvive() {
        String text = "{\"corestra\":\"rules\",\"version\":1,\"extract\":[{\"name\":\"broken\",\"sourceSide\":\"RESPONSE\","
                + "\"extractorType\":\"HEADER\",\"sourceSelector\":\"\",\"targetVariableName\":\"x\"},"
                + "{\"name\":\"ok\",\"sourceSide\":\"RESPONSE\",\"extractorType\":\"STATUS_CODE\",\"targetVariableName\":\"status\"}]}";

        RuleClipboard.Parsed parsed = RuleClipboard.read(text);

        assertEquals(List.of("ok"), parsed.extract().stream().map(ExtractRule::name).toList());
        assertEquals(1, parsed.errors().size());
        assertTrue(parsed.errors().getFirst().startsWith("broken: "), parsed.errors().toString());
    }

    @Test
    void malformedJsonAndForeignTextAreRejectedWithClearMessages() {
        IllegalArgumentException curly = assertThrows(IllegalArgumentException.class,
                () -> RuleClipboard.read("{\n  “corestra”: \"rules\"}"));
        assertTrue(curly.getMessage().contains("line 2"), curly.getMessage());
        assertTrue(curly.getMessage().contains("column"), curly.getMessage());

        assertThrows(IllegalArgumentException.class, () -> RuleClipboard.read("{\"name\":\"x\"}"));
        assertThrows(IllegalArgumentException.class, () -> RuleClipboard.read("  "));
        assertThrows(IllegalArgumentException.class, () -> RuleClipboard.read("{\"corestra\":\"rules\",\"version\":99}"));
    }

    @Test
    void secretsAreStaticLiteralsAndSigV4Blocks() {
        assertTrue(RuleClipboard.hasSecrets(List.of(INJECT.get(1))));
        assertTrue(RuleClipboard.hasSecrets(List.of(INJECT.get(2))));
        assertFalse(RuleClipboard.hasSecrets(List.of(INJECT.getFirst())));
    }
}
