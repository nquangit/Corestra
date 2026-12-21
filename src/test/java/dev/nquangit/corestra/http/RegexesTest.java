package dev.nquangit.corestra.http;

import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegexesTest {
    @Test void compiledPatternsAreReused() {
        assertSame(Regexes.compile("a(b+)", 0), Regexes.compile("a(b+)", 0));
        assertEquals(Pattern.CASE_INSENSITIVE, Regexes.compile("a(b+)", Pattern.CASE_INSENSITIVE).flags());
    }

    @Test void boundedTextMatchesNormallyAndGroupsAreStrings() {
        var matcher = Regexes.compile("token=(\\w+)", 0).matcher(Regexes.bounded("x token=abc y"));
        assertTrue(matcher.find());
        assertEquals("abc", matcher.group(1));
        assertEquals("x [T] y", Regexes.compile("token=\\w+", 0).matcher(Regexes.bounded("x token=abc y")).replaceAll("[T]"));
    }

    @Test void catastrophicBacktrackingStopsAtTheDeadline() {
        String text = "a".repeat(30); // ((a+)+)+b takes seconds on 26 a's without the bound
        long started = System.nanoTime();
        assertThrows(Regexes.Timeout.class, () -> Regexes.compile("((a+)+)+b", 0).matcher(Regexes.bounded(text, 50)).find());
        assertTrue(System.nanoTime() - started < 5_000_000_000L);
    }

    @Test void anInterruptedThreadStopsTheScan() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(Regexes.Timeout.class, () -> Regexes.compile("((a+)+)+b", 0).matcher(Regexes.bounded("a".repeat(30))).find());
        } finally {
            Thread.interrupted();
        }
    }
}
