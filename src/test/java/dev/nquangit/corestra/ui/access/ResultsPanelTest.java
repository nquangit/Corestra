package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.TargetBinding;
import dev.nquangit.corestra.access.postcheck.PostCheckEvidence;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.FlowStepEvidence;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.teardown.TeardownEvidence;
import dev.nquangit.corestra.access.teardown.TeardownStepEvidence;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResultsPanelTest {
    @Test
    void selectedResultShowsRawEvidenceAndWrapsLongLines() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveResult(new AccessTestResult(
                "result-1", "case-1", RunStatus.COMPLETED, Verdict.REVIEW, "review",
                1L, 2L, "", "", List.of()));
        repository.saveEvidence(new AccessEvidence(
                "case-1", "result-1",
                "GET / HTTP/1.1\nAuthorization: Bearer raw-request-token",
                "GET / HTTP/1.1\nAuthorization: <redacted>",
                "HTTP/1.1 200 OK\n\nraw-response-token",
                "HTTP/1.1 200 OK\n\n<redacted>",
                2L));

        ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
        SwingUtilities.invokeAndWait(() -> find(panel, JTable.class).setRowSelectionInterval(0, 0));

        List<JTextArea> textAreas = findAll(panel, JTextArea.class);
        assertTrue(textAreas.stream().anyMatch(area -> area.getText().contains("raw-request-token")));
        assertTrue(textAreas.stream().anyMatch(area -> area.getText().contains("raw-response-token")));
        assertFalse(textAreas.stream().anyMatch(area -> area.getText().contains("<redacted>")));
        assertTrue(textAreas.stream().allMatch(JTextArea::getLineWrap));
        assertTrue(textAreas.stream().allMatch(JTextArea::getWrapStyleWord));
    }

    @Test
    void selectedResultShowsRawChildEvidenceAndFallsBackForOldDocuments() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveResult(new AccessTestResult(
                "result-1", "case-1", RunStatus.COMPLETED, Verdict.REVIEW, "review",
                1L, 2L, "", "", List.of()));
        repository.saveEvidence(new AccessEvidence(
                "case-1", "result-1", "", "", "", "",
                List.of(new FlowStepEvidence(
                        "step-1", "Flow step", true,
                        "flow-redacted-request", "flow-legacy-response",
                        200, true, "done", 2L,
                        "flow-raw-request", "")),
                List.of(new PostCheckEvidence(
                        "post-1", "Post-check",
                        "post-redacted-request", "post-legacy-response",
                        Verdict.OK, "done", List.of(), 2L,
                        "post-raw-request", "")),
                List.of(new TeardownEvidence(
                        "flow-1", "Teardown", true, "done",
                        List.of(new TeardownStepEvidence(
                                "step-2", "teardown-redacted-request", "teardown-legacy-response",
                                200, true, "done", 2L,
                                "teardown-raw-request", "")),
                        2L)),
                2L));

        ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
        SwingUtilities.invokeAndWait(() -> find(panel, JTable.class).setRowSelectionInterval(0, 0));

        List<JTextArea> textAreas = findAll(panel, JTextArea.class);
        String shown = textAreas.stream().map(JTextArea::getText).reduce("", (left, right) -> left + right);
        assertTrue(shown.contains("flow-raw-request"));
        assertTrue(shown.contains("post-raw-request"));
        assertTrue(shown.contains("teardown-raw-request"));
        assertTrue(shown.contains("flow-legacy-response"));
        assertTrue(shown.contains("post-legacy-response"));
        assertTrue(shown.contains("teardown-legacy-response"));
        assertFalse(shown.contains("flow-redacted-request"));
        assertFalse(shown.contains("post-redacted-request"));
        assertFalse(shown.contains("teardown-redacted-request"));
        assertTrue(textAreas.stream().allMatch(JTextArea::getLineWrap));
        assertTrue(textAreas.stream().allMatch(JTextArea::getWrapStyleWord));
    }

    @Test
    void runPickerShowsAnEarlierRunOfTheSelectedRow() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        for (String run : List.of("first", "second")) {
            repository.saveResult(new AccessTestResult(run, "case-1", RunStatus.COMPLETED, Verdict.OK, run,
                    1L, 2L, "", "", List.of()));
            repository.saveEvidence(new AccessEvidence("case-1", run, "GET /" + run + "-request HTTP/1.1", "",
                    "HTTP/1.1 200 OK", "", 2L));
        }

        ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
        SwingUtilities.invokeAndWait(() -> find(panel, JTable.class).setRowSelectionInterval(0, 0));
        javax.swing.JComboBox<?> runs = find(panel, javax.swing.JComboBox.class);
        assertTrue(runs.isEnabled());
        assertTrue(shown(panel).contains("second-request"));

        SwingUtilities.invokeAndWait(() -> runs.setSelectedIndex(1));

        assertTrue(shown(panel).contains("first-request"));
        assertFalse(shown(panel).contains("second-request"));
        assertTrue(find(panel, JTable.class).getRowCount() == 1);
    }

    @Test
    void denyRowThatGotSuccessIsComparedWithItsOwnerUnasked() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        for (var row : List.of(row("owner", ExpectedResult.ALLOW), row("attacker", ExpectedResult.DENY))) {
            repository.saveTestCase(row);
        }
        save(repository, "owner", "{\"id\":1,\"email\":\"owner@x\",\"phone\":\"1\"}");
        save(repository, "attacker", "{\"id\":1,\"email\":\"other@x\"}");

        ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
        javax.swing.table.TableModel model = find(panel, JTable.class).getModel();
        String[] summary = {""};
        for (int i = 0; i < 100 && summary[0].isEmpty(); i++) {
            Thread.sleep(50);
            SwingUtilities.invokeAndWait(() -> {
                for (int r = 0; r < model.getRowCount(); r++) {
                    if ("result-attacker".equals(model.getValueAt(r, 7))) summary[0] = (String) model.getValueAt(r, 5);
                }
            });
        }
        assertEquals("differs in 2 fields", summary[0], "email changed, phone only on the owner");
        SwingUtilities.invokeAndWait(() -> {
            for (int r = 0; r < model.getRowCount(); r++) {
                if ("result-owner".equals(model.getValueAt(r, 7))) assertEquals("", model.getValueAt(r, 5), "owner rows are not compared");
            }
        });
    }

    private static AccessTestCase row(String id, ExpectedResult expected) {
        return new AccessTestCase(id, id, "template-1", "", "", SetupConfig.none(),
                new TargetBinding("auth-" + id, "data-1", "", ""), expected, "", List.of(), List.of(), true,
                RunStatus.COMPLETED, 2L);
    }

    private static void save(InMemoryAccessRepository repository, String rowId, String body) {
        repository.saveResult(new AccessTestResult("result-" + rowId, rowId, RunStatus.COMPLETED, Verdict.OK, "",
                1L, 2L, "", "", List.of()));
        repository.saveEvidence(new AccessEvidence(rowId, "result-" + rowId, "GET /a HTTP/1.1", "",
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n" + body, "", 2L));
    }

    private static String shown(Container panel) {
        return findAll(panel, JTextArea.class).stream().map(JTextArea::getText).reduce("", String::concat);
    }

    private static <T extends Component> T find(Container root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container nested) {
                T found = find(nested, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) found.add(type.cast(child));
            if (child instanceof Container nested) found.addAll(findAll(nested, type));
        }
        return found;
    }
}
