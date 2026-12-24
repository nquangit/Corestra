package dev.nquangit.corestra.manual;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** Markdown export of the Compare tab: matrix, the tester's marks and notes, and seen values. Raw values, no redaction. */
public final class ManualCompareSummary {
    private ManualCompareSummary() { }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    /**
     * @param seen step id → lane id → values seen (only the steps/lanes to list); may be empty
     * @param onlyMarked keep only steps with a mark or note
     */
    public static String markdown(String flowName, List<ManualLaneMatrix.Lane> lanes, ManualLaneMatrix.Result matrix,
                                  Map<String, ManualMark> marks, Map<String, Map<String, List<ManualSeenValues.Seen>>> seen,
                                  boolean onlyMarked) {
        String referenceName = lanes.stream().filter(l -> l.id().equals(matrix.referenceLaneId())).map(ManualLaneMatrix.Lane::name).findFirst().orElse("—");
        StringBuilder out = new StringBuilder();
        out.append("## ").append(cell(flowName)).append(" — compare, reference ").append(cell(referenceName)).append("\n\n");
        out.append("> Contains raw request/response values (no redaction).\n\n");
        out.append("Actors: ");
        for (int i = 0; i < lanes.size(); i++) {
            var lane = lanes.get(i);
            out.append(i == 0 ? "" : ", ").append(cell(lane.name()));
            long run = lane.lastRun();
            out.append(" (").append(lane.id().equals(matrix.referenceLaneId()) ? "reference, " : "")
                    .append(run == 0 ? "not run" : "run " + TIME.format(Instant.ofEpochMilli(run))).append(')');
        }
        out.append("\n\n| # | Step |");
        lanes.forEach(l -> out.append(' ').append(cell(l.name())).append(" |"));
        out.append(" Mark | Note |\n|---|---|");
        lanes.forEach(l -> out.append("---|"));
        out.append("---|---|\n");
        var rows = matrix.rows().stream().filter(r -> !onlyMarked || !marks.getOrDefault(r.stepId(), ManualMark.NONE).isEmpty()).toList();
        for (var row : rows) {
            ManualMark mark = marks.getOrDefault(row.stepId(), ManualMark.NONE);
            out.append("| ").append(row.position()).append(" | ").append(cell(row.stepName())).append(" |");
            for (var lane : lanes) out.append(' ').append(cell(cellText(row.cells().get(lane.id())))).append(" |");
            out.append(' ').append(mark.kind() == ManualMark.Kind.NONE ? "" : mark.kind().toString()).append(" | ").append(cell(mark.note())).append(" |\n");
        }
        for (var row : rows) {
            var byLane = seen.getOrDefault(row.stepId(), Map.of());
            if (byLane.values().stream().allMatch(List::isEmpty)) continue;
            out.append("\n### Step ").append(row.position()).append(" · ").append(cell(row.stepName())).append('\n');
            for (var lane : lanes) {
                var values = byLane.getOrDefault(lane.id(), List.of());
                if (values.isEmpty()) continue;
                out.append("- ").append(cell(referenceName)).append("'s values in ").append(cell(lane.name())).append("'s response: ");
                for (int i = 0; i < values.size(); i++) {
                    var s = values.get(i);
                    out.append(i == 0 ? "" : "; ").append('`').append(s.value().replace("`", "'")).append("` (").append(cell(s.source()))
                            .append(") at ").append(cell(String.join(", ", s.where()))).append(s.echo() ? " (also in its request)" : "");
                }
                out.append('\n');
            }
        }
        out.append("\n_Groups are equality classes of status and body after ignore rules (* = equal only because of them); marks are the tester's own._\n");
        return out.toString();
    }

    /** "200 1262 B [B] seen 5", "302 → /login [E]", or "—". */
    public static String cellText(ManualLaneMatrix.Cell cell) {
        if (cell == null || cell.missing()) return cell == null || cell.problem().isEmpty() ? "—" : cell.problem();
        String text = cell.status() + (cell.redirect().isEmpty() ? " " + cell.size() + " B" : " → " + cell.redirect())
                + (cell.binary() ? " binary" : "") + (cell.group().isEmpty() ? "" : " [" + cell.groupLabel() + "]");
        return cell.seenNew() > 0 ? text + " seen " + cell.seenNew() : text;
    }

    private static String cell(String text) {
        return text == null ? "" : text.replace("\\", "\\\\").replace("|", "\\|").replaceAll("[\r\n]+", " ");
    }
}
