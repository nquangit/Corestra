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
}
