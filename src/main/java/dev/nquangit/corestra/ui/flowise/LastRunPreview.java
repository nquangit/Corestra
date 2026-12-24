package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.flow.execution.StepExecutor;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Selects and describes the latest sent Flow Log entry for one flow step. */
public record LastRunPreview(Optional<FlowExecutionLog.Entry> entry, String label) {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_ERROR_LENGTH = 120;
    private static final String NOT_RETAINED = "Not retained (over the Flow Log size limit)";
    private static final String NOT_RUN = "No run of this step yet";

    /**
     * Selects the first matching sent entry from a newest-first Flow Log snapshot.
     *
     * @param entries newest-first Flow Log snapshot
     * @param flowId active flow id
     * @param stepId selected step id
     * @param zoneId time zone used for the display label
     * @return the selected entry and its display label
     */
    public static LastRunPreview select(
            List<FlowExecutionLog.Entry> entries,
            String flowId,
            String stepId,
            ZoneId zoneId) {
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(zoneId, "zoneId");
        Optional<FlowExecutionLog.Entry> selected = entries.stream()
                .filter(candidate -> Objects.equals(candidate.flowId(), flowId)
                        && Objects.equals(candidate.stepId(), stepId)
                        && !isRenderOnly(candidate))
                .findFirst();
        return new LastRunPreview(selected, selected.map(entry -> label(entry, zoneId)).orElse(NOT_RUN));
    }

    /** What the editors show in place of a run that never happened. */
    static String notRun(boolean sentPicked, boolean runPicked, boolean savedResponse) {
        String response = savedResponse ? "the saved response" : "no response, none was saved";
        return "Not run yet: showing " + (sentPicked && runPicked ? "the template and " + response
                : sentPicked ? "the template" : response);
    }

    private static boolean isRenderOnly(FlowExecutionLog.Entry entry) {
        return !entry.success()
                && Objects.requireNonNullElse(entry.errorMessage(), "").startsWith(StepExecutor.RENDERED_MESSAGE);
    }

    private static String label(FlowExecutionLog.Entry entry, ZoneId zoneId) {
        if (entry.request() == null || entry.request().isEmpty()) {
            return NOT_RETAINED;
        }
        String time = TIME.format(Instant.ofEpochMilli(entry.startedAtEpochMillis()).atZone(zoneId));
        String status = entry.statusCode() == 0 ? "no response" : Integer.toString(entry.statusCode());
        String label = "Sent " + time + " · " + status + " · " + entry.durationMillis() + " ms";
        String error = Objects.requireNonNullElse(entry.errorMessage(), "");
        return entry.success() || error.isEmpty() ? label : label + " · failed: " + truncate(error);
    }

    private static String truncate(String value) {
        return value.length() <= MAX_ERROR_LENGTH
                ? value
                : value.substring(0, MAX_ERROR_LENGTH - 1) + "…";
    }
}
