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
import dev.nquangit.corestra.ui.component.FilterField;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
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

    @Test
    void statusHasItsOwnColumnAndIsBlankWithoutAResponse() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        save(repository, "answered", "{}");
        repository.saveResult(new AccessTestResult("result-silent", "silent", RunStatus.FAILED, Verdict.ERROR, "timed out",
                1L, 0L, "", "", List.of()));
        SwingUtilities.invokeAndWait(() -> {
            JTable table = find(new ResultsPanel(new AccessUiController(repository)), JTable.class);
            assertEquals(List.of("Test case", "Actor", "Expected", "Status", "Verdict", "Reason", "Finished"), titles(table),
                    "Vs owner is hidden while it is empty for every row");
            assertEquals(200, table.getValueAt(0, 3));
            assertEquals(null, table.getValueAt(1, 3));
            assertEquals("timed out", table.getValueAt(1, 5));
        });
    }

    @Test
    void finishedIsShortTodayAndNamesTheDayBefore() {
        long at = LocalDateTime.of(2026, 12, 25, 10, 14, 32).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        assertEquals("10:14:32", ResultsPanel.finished(at, LocalDate.of(2026, 12, 25)));
        assertEquals("25 Dec 10:14", ResultsPanel.finished(at, LocalDate.of(2026, 12, 26)));
        assertEquals("", ResultsPanel.finished(0, LocalDate.of(2026, 12, 26)));
    }

    @Test
    void resultsThatArriveWhileReadingMoveNothing() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        for (String id : List.of("a", "b", "c")) save(repository, id, "{\"row\":\"" + id + "\"}");
        SwingUtilities.invokeAndWait(() -> {
            ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
            JTable table = find(panel, JTable.class);
            javax.swing.JTabbedPane tabs = find(panel, javax.swing.JTabbedPane.class);
            table.setRowSelectionInterval(1, 1);
            tabs.setSelectedIndex(2);
            panel.select("result-b");

            repository.saveResult(new AccessTestResult("again-b", "b", RunStatus.COMPLETED, Verdict.SUSPICIOUS, "", 1L, 3L, "", "", List.of()));
            save(repository, "d", "{}");
            panel.refreshUi();

            assertEquals(4, table.getRowCount());
            assertEquals(1, table.getSelectedRow(), "the rerun row keeps its place");
            assertEquals(Verdict.SUSPICIOUS, table.getValueAt(1, 4));
            assertEquals(2, tabs.getSelectedIndex());
            assertTrue(shown(panel).contains("{\"row\":\"b\"}"), "the run being read stays");
            button(panel, "Show latest").doClick();
            assertFalse(shown(panel).contains("{\"row\":\"b\"}"));
        });
    }

    @Test
    void theRowBeingReadStaysWhenItsNewVerdictLeavesTheFilter() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        for (String id : List.of("a", "b")) save(repository, id, "{}");
        SwingUtilities.invokeAndWait(() -> {
            ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
            JTable table = find(panel, JTable.class);
            button(panel, "OK 2").doClick();
            table.setRowSelectionInterval(0, 0);
            repository.saveResult(new AccessTestResult("again-a", "a", RunStatus.COMPLETED, Verdict.REVIEW, "", 1L, 3L, "", "", List.of()));
            panel.refreshUi();
            assertEquals(2, table.getRowCount());
            assertEquals(0, table.getSelectedRow());
        });
    }

    @Test
    void filteredToNothingSaysSoAndShowAllBringsTheRowsBack() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        for (String id : List.of("a", "b")) save(repository, id, "{}");
        SwingUtilities.invokeAndWait(() -> {
            ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
            JTable table = find(panel, JTable.class);
            FilterField filter = find(panel, FilterField.class);
            filter.setText("nothing has this");
            assertEquals("0 of 2", filter.countText());
            assertFalse(find(panel, javax.swing.JScrollPane.class).isVisible());
            assertTrue(findAll(panel, javax.swing.JLabel.class).stream().anyMatch(label -> "2 hidden by the filter".equals(label.getText())));
            button(panel, "Show all").doClick();
            assertEquals(2, table.getRowCount());

            filter.setText("nothing has this");
            panel.select("result-b"); // "Open" elsewhere shows its row although the filter hides it
            assertEquals("b", table.getModel().getValueAt(table.convertRowIndexToModel(table.getSelectedRow()), 9));
        });
    }

    @Test
    void narrowEvidenceShowsRequestAndResponseAsTabs() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        save(repository, "a", "{}");
        SwingUtilities.invokeAndWait(() -> {
            ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
            find(panel, JTable.class).setRowSelectionInterval(0, 0);
            javax.swing.JTabbedPane tabs = find(panel, javax.swing.JTabbedPane.class);
            for (int width : new int[]{600, 1000, 600}) {
                tabs.setSize(width, 300);
                for (var listener : tabs.getComponentListeners()) {
                    listener.componentResized(new java.awt.event.ComponentEvent(tabs, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
                }
                assertEquals(width < 700 ? List.of("Request", "Response", "Vs owner", "Checks (0)")
                        : List.of("Request + Response", "Vs owner", "Checks (0)"),
                        java.util.stream.IntStream.range(0, tabs.getTabCount()).mapToObj(tabs::getTitleAt).toList());
                assertTrue(shown(panel).contains("GET /a HTTP/1.1"));
                assertEquals(0, tabs.getSelectedIndex());
            }
        });
    }

    private static List<String> titles(JTable table) {
        return java.util.stream.IntStream.range(0, table.getColumnCount()).mapToObj(table::getColumnName).toList();
    }

    private static javax.swing.AbstractButton button(Container panel, String text) {
        return findAll(panel, javax.swing.AbstractButton.class).stream().filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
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
