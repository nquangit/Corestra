package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.flow.execution.StepExecutor;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LastRunPreviewTest {
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final long STARTED = Instant.parse("2024-01-02T03:04:05Z").toEpochMilli();

    @Test
    void selectsNewestMatchingSentEntryAndSkipsOtherEntriesAndRenderOnly() {
        FlowExecutionLog.Entry expected = entry("flow", "step", true, "", 200, "request", "response");
        FlowExecutionLog.Entry renderOnly = entry("flow", "step", false,
                StepExecutor.RENDERED_MESSAGE, 0, "rendered", "");

        LastRunPreview preview = LastRunPreview.select(List.of(
                entry("other-flow", "step", true, "", 200, "wrong flow", ""),
                entry("flow", "other-step", true, "", 200, "wrong step", ""),
                renderOnly,
                expected,
                entry("flow", "step", true, "", 201, "older", "")),
                "flow", "step", UTC);

        assertEquals(expected, preview.entry().orElseThrow());
    }

    @Test
    void formatsSuccessfulRun() {
        LastRunPreview preview = LastRunPreview.select(
                List.of(entry("flow", "step", true, "", 200, "request", "response")),
                "flow", "step", UTC);

        assertEquals("Sent 03:04:05 · 200 · 184 ms", preview.label());
    }

    @Test
    void formatsFailedRunAndTruncatesLongErrorTo120Characters() {
        String error = "x".repeat(130);
        LastRunPreview preview = LastRunPreview.select(
                List.of(entry("flow", "step", false, error, 500, "request", "response")),
                "flow", "step", UTC);

        String prefix = "Sent 03:04:05 · 500 · 184 ms · failed: ";
        assertTrue(preview.label().startsWith(prefix));
        String shownError = preview.label().substring(prefix.length());
        assertEquals(120, shownError.length());
        assertTrue(shownError.endsWith("…"));
    }

    @Test
    void formatsRunWithoutResponse() {
        LastRunPreview preview = LastRunPreview.select(
                List.of(entry("flow", "step", false, "connection failed", 0, "request", "")),
                "flow", "step", UTC);

        assertEquals("Sent 03:04:05 · no response · 184 ms · failed: connection failed", preview.label());
    }

    @Test
    void explainsWhenRawMessagesWereNotRetained() {
        LastRunPreview preview = LastRunPreview.select(
                List.of(entry("flow", "step", true, "", 200, "", "")),
                "flow", "step", UTC);

        assertEquals("Not retained (over the Flow Log size limit)", preview.label());
    }

    @Test
    void reportsWhenStepHasNotRun() {
        LastRunPreview preview = LastRunPreview.select(List.of(), "flow", "step", UTC);

        assertTrue(preview.entry().isEmpty());
        assertEquals("No run of this step yet", preview.label());
    }

    private static FlowExecutionLog.Entry entry(
            String flowId,
            String stepId,
            boolean success,
            String error,
            int status,
            String request,
            String response) {
        return new FlowExecutionLog.Entry("run", flowId, "Flow", stepId, success, error, status,
                STARTED, STARTED + 184, request, response);
    }
}
