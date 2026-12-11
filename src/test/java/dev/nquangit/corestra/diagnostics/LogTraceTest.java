package dev.nquangit.corestra.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class LogTraceTest {
    @Test
    void scopesNestAndRestore() {
        assertEquals("", LogTrace.current());
        try (var outer = LogTrace.open("L-1")) {
            try (var inner = LogTrace.openIfAbsent(LogTrace.MANUAL)) {
                assertEquals("L-1", LogTrace.current());
            }
            try (var other = LogTrace.open("M-9")) {
                assertEquals("M-9", LogTrace.current());
            }
            assertEquals("L-1", LogTrace.current());
        }
        assertEquals("", LogTrace.current());
    }

    @Test
    void newIdsArePrefixedAndUnique() {
        String a = LogTrace.next(LogTrace.FLOWISE);
        String b = LogTrace.next(LogTrace.FLOWISE);
        assertNotEquals(a, b);
        assertEquals("F-", a.substring(0, 2));
        assertEquals("L-77", LogTrace.live(77));
        try (var opened = LogTrace.openIfAbsent(LogTrace.ACCESS)) {
            assertEquals("A-", LogTrace.current().substring(0, 2));
        }
    }
}
