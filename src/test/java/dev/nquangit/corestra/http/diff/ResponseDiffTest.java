package dev.nquangit.corestra.http.diff;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResponseDiffTest {
    private static RawHttpMessage response(String headers, String body) {
        return RawHttpMessage.parse(("HTTP/1.1 200 OK\r\n" + headers + "\r\n" + body).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void comparesJsonLeavesHeadersAndStatusWithSharedIgnoreRules() {
        RawHttpMessage owner = response("Content-Type: application/json\r\nX-Role: owner\r\n", "{\"id\":1,\"email\":\"a@x\",\"updatedAt\":\"t1\"}");
        RawHttpMessage other = response("Content-Type: application/json\r\nX-Role: user\r\n", "{\"id\":1,\"phone\":\"9\",\"updatedAt\":\"t2\"}");
        DiffIgnoreRules rules = new DiffIgnoreRules(List.of(new DiffIgnoreRules.Rule(DiffIgnoreRules.Where.HEADER, "X-Role", false)));

        ResponseDiff.Result diff = ResponseDiff.diff(owner, other, rules);

        assertTrue(diff.json());
        assertEquals(1, diff.count(ResponseDiff.Change.ADDED));
        assertEquals(1, diff.count(ResponseDiff.Change.REMOVED));
        assertEquals(0, diff.count(ResponseDiff.Change.CHANGED), "updatedAt is ignored by a built-in rule");
        assertEquals(1, diff.ignoredCount());
        assertTrue(diff.headers().stream().anyMatch(h -> h.name().equals("X-Role") && h.ignored()));
        assertEquals(200, diff.otherStatus());
    }

    @Test
    void bodyRegexScanIsBoundedAndSkippedWhenStopped() {
        DiffIgnoreRules rules = new DiffIgnoreRules(List.of(new DiffIgnoreRules.Rule(DiffIgnoreRules.Where.BODY_REGEX, "a", false)));
        String body = "a".repeat(20_000);

        Thread.currentThread().interrupt(); // the bounded scan stops as it does after its 2 s deadline
        try {
            assertEquals(body, rules.stripBody(body, null), "the rule is skipped, the body kept");
        } finally {
            Thread.interrupted();
        }
        assertEquals("", rules.stripBody(body, null));
    }

    @Test
    void largeIdKeyedArraysAreWalkedOnceAndTruncated() {
        StringBuilder a = new StringBuilder("["), b = new StringBuilder("[");
        for (int i = 0; i < 20_000; i++) {
            a.append(i == 0 ? "" : ",").append("{\"id\":").append(i).append(",\"v\":1}");
            b.append(i == 0 ? "" : ",").append("{\"id\":").append(i).append(",\"v\":2}");
        }
        RawHttpMessage left = response("Content-Type: application/json\r\n", a.append("]").toString());
        RawHttpMessage right = response("Content-Type: application/json\r\n", b.append("]").toString());

        long started = System.nanoTime();
        ResponseDiff.Result diff = ResponseDiff.diff(left, right, DiffIgnoreRules.builtIn());

        assertTrue(diff.truncated());
        assertEquals(ResponseDiff.MAX_FIELDS, diff.fields().size());
        assertTrue(System.nanoTime() - started < 5_000_000_000L, "no per-element scan of the array");
    }
}
