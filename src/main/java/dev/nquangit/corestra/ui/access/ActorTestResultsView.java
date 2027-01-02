package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Drawer body of "Test this request as other actors": one row per actor, filled as each run finishes. */
final class ActorTestResultsView extends JPanel {
    private static final int VERDICT = 5;
    private static final int ROW_ID = 7;
    private static final int RESULT_ID = 8;

    private final AccessUiController controller;
    private final Consumer<String> openResult;
    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{"Request", "Actor", "Expected", "Status", "Length", "Verdict", "Reason", "Row", "Result"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = EnumLabels.install(new JTable(model));
    private final WrappedText notes = new WrappedText("Preparing…");
    private final List<String> lines = new ArrayList<>();
    private Runnable onOpen = () -> { };
    private int done;
    private int suspicious;
    private int review;

    ActorTestResultsView(AccessUiController controller, Consumer<String> openResult) {
        super(new BorderLayout(0, 8));
        this.controller = controller;
        this.openResult = openResult;
        setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(VERDICT).setCellRenderer(StatusPill.renderer(ResultsPanel::tone, EnumLabels::label));
        table.getColumn("Reason").setCellRenderer(AccessTables.cutText(false));
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(RESULT_ID));
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ROW_ID));
        RowActions.on(table).edit("Open in Results", this::openSelected).install();
        add(notes, BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "Rows appear as each actor's run finishes."), BorderLayout.CENTER);
    }

    /** Runs when a row is opened in Results (closes the drawer). */
    void setOnOpen(Runnable onOpen) {
        this.onOpen = onOpen == null ? () -> { } : onOpen;
    }

    void addPlan(AccessUiController.ActorTestPlan plan) {
        lines.addAll(plan.notes());
        for (AccessTestCase row : plan.rows()) {
            model.addRow(new Object[]{plan.template().name(), actor(row), row.expected(), "", "", Verdict.NOT_RUN,
                    "Waiting…", row.id(), ""});
        }
        showNotes();
    }

    /** Shows a row's result; a second call for the same row (baseline reconciliation) replaces the first. */
    void update(AccessTestCase row, AccessTestResult result) {
        boolean replaced = false;
        for (int index = 0; index < model.getRowCount(); index++) {
            if (!row.id().equals(model.getValueAt(index, ROW_ID))) continue;
            if (!String.valueOf(model.getValueAt(index, RESULT_ID)).isEmpty()) {
                replaced = true;
                Object before = model.getValueAt(index, VERDICT);
                if (before == Verdict.SUSPICIOUS) suspicious--;
                if (before == Verdict.REVIEW) review--;
            }
            String response = controller.evidenceByResultId(result.id()).map(AccessEvidence::responseRaw).orElse("");
            model.setValueAt(statusCode(response), index, 3);
            model.setValueAt(bodyLength(response), index, 4);
            model.setValueAt(result.verdict(), index, VERDICT);
            model.setValueAt(result.reason(), index, 6);
            model.setValueAt(result.id(), index, RESULT_ID);
        }
        if (!replaced) done++;
        if (result.verdict() == Verdict.SUSPICIOUS) suspicious++;
        if (result.verdict() == Verdict.REVIEW) review++;
    }

    void problem(String text) {
        lines.add(text);
        showNotes();
    }

    void finished() {
        lines.add(summary());
        showNotes();
    }

    /** "Tested 3 run(s): 1 Suspicious, 1 Review". */
    String summary() {
        return "Tested " + done + " run(s)" + (suspicious + review == 0 ? ""
                : ": " + suspicious + " Suspicious, " + review + " Review");
    }

    private void showNotes() {
        notes.setText(String.join("\n", lines));
    }

    private void openSelected() {
        int view = table.getSelectedRow();
        if (view < 0) return;
        String resultId = (String) model.getValueAt(table.convertRowIndexToModel(view), RESULT_ID);
        if (resultId == null || resultId.isBlank()) return;
        onOpen.run();
        openResult.accept(resultId);
    }

    private String actor(AccessTestCase row) {
        return controller.authProfile(row.target().targetAuthProfileId()).map(AuthProfile::label).orElse("(deleted actor)");
    }

    /** Status code of a raw response ("HTTP/1.1 403 Forbidden" → "403"), empty when there is none. */
    static String statusCode(String rawResponse) {
        String first = rawResponse == null ? "" : rawResponse.lines().findFirst().orElse("");
        String[] parts = first.split(" ");
        return parts.length >= 2 && parts[1].matches("\\d{3}") ? parts[1] : "";
    }

    /** UTF-8 byte length of the body after the first blank line, empty when there is no response. */
    static String bodyLength(String rawResponse) {
        if (rawResponse == null || rawResponse.isBlank()) return "";
        int split = rawResponse.indexOf("\r\n\r\n");
        int gap = 4;
        if (split < 0) {
            split = rawResponse.indexOf("\n\n");
            gap = 2;
        }
        String body = split < 0 ? "" : rawResponse.substring(split + gap);
        return Integer.toString(body.getBytes(StandardCharsets.UTF_8).length);
    }
}
