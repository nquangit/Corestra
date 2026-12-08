package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ManualLaneComparisonTest {
    private static FlowStep step(String id) {
        return new FlowStep(id, "Step " + id, true, "", new StoredRequestTemplate("GET", "https", "x.test", 443, "/", List.of(), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static byte[] raw(String text) { return text.getBytes(StandardCharsets.ISO_8859_1); }

    @Test
    void comparesBodiesByBytesIgnoringHeadersAndReportsRawFacts() {
        var rows = ManualLaneComparison.compare(List.of(step("s1"), step("s2"), step("s3")),
                Map.of("s1", raw("HTTP/1.1 200 OK\r\nDate: a\r\n\r\n{\"id\":1}"),
                        "s2", raw("HTTP/1.1 200 OK\r\n\r\n{\"id\":1}"),
                        "s3", raw("HTTP/1.1 200 OK\n\nsame")),
                Map.of("s1", raw("HTTP/1.1 200 OK\r\nDate: bb\r\n\r\n{\"id\":1}"),
                        "s2", raw("HTTP/1.1 403 Forbidden\r\n\r\n{\"id\":2}")));

        assertEquals(ManualLaneComparison.Body.IDENTICAL, rows.get(0).body());
        assertEquals(1, rows.get(0).deltaLength());
        assertEquals(ManualLaneComparison.Body.DIFFERENT, rows.get(1).body());
        assertEquals(200, rows.get(1).statusA());
        assertEquals(403, rows.get(1).statusB());
        assertEquals(ManualLaneComparison.Body.MISSING, rows.get(2).body());
        assertEquals(-1, rows.get(2).statusB());
        assertNull(rows.get(2).deltaLength());
    }

    @Test
    void responseWithoutBodyHasEmptyBody() {
        assertEquals(0, ManualLaneComparison.body(raw("HTTP/1.1 204 No Content\r\nX: y")).length);
        assertEquals(-1, ManualLaneComparison.status(raw("garbage")));
    }
}
