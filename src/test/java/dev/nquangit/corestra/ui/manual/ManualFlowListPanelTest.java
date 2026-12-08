package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.manual.ManualRunProgress;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ManualFlowListPanelTest {
    private final List<String> calls = new ArrayList<>();
    private final Map<String, List<ManualRunProgress.State>> runs = new HashMap<>();

    private ManualFlowListPanel panel() {
        return new ManualFlowListPanel(new ManualFlowListPanel.Actions() {
            @Override public void select(FlowDefinition flow) { calls.add("select " + flow.id()); }
            @Override public void rename(FlowDefinition flow, String name) { calls.add("rename " + flow.id() + " " + name); }
            @Override public void duplicate(FlowDefinition flow) { calls.add("duplicate " + flow.id()); }
            @Override public void delete(FlowDefinition flow) { calls.add("delete " + flow.id()); }
            @Override public void analyze(FlowDefinition flow) { calls.add("analyze " + flow.id()); }
            @Override public JPopupMenu createMenu() { return new JPopupMenu(); }
        }, runs::get);
    }
    private static FlowDefinition flow(String id, String name) { return new FlowDefinition(id, name, "", true, List.of(), null, null, null); }
    private static final List<FlowDefinition> FLOWS = List.of(flow("a", "Login"), flow("b", "Login"), flow("c", "Transfer IDOR"));

    private static String text(ManualFlowListPanel p, int row, int column) {
        var table = p.table();
        var c = table.getCellRenderer(row, column).getTableCellRendererComponent(table, table.getValueAt(row, column), false, false, row, column);
        return ((JLabel) c).getText();
    }
    private static void onEdt(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); SwingUtilities.invokeAndWait(() -> { }); }

    @Test void rowsDisambiguateNamesAndSelectActiveWithoutReportingIt() throws Exception {
        onEdt(() -> {
            var p = panel(); p.setFlows(FLOWS, "b");
            assertEquals(List.of("Login #1", "Login #2", "Transfer IDOR"), List.of(text(p, 0, 1), text(p, 1, 1), text(p, 2, 1)));
            assertEquals(1, p.table().getSelectedRow());
            assertTrue(calls.isEmpty());
            p.table().setRowSelectionInterval(2, 2);
            assertEquals(List.of("select c"), calls);
        });
    }
    @Test void filterNarrowsRowsAndSurvivesRebuild() throws Exception {
        onEdt(() -> {
            var p = panel(); p.setFlows(FLOWS, "a");
            p.filterField().setText("idor");
            assertEquals(1, p.table().getRowCount()); assertEquals("Transfer IDOR", text(p, 0, 1));
            assertEquals(-1, p.table().getSelectedRow()); // the active flow is filtered out
            p.setFlows(FLOWS, "c");
            assertEquals(1, p.table().getRowCount()); assertEquals(0, p.table().getSelectedRow());
            p.filterField().setText(""); assertEquals(3, p.table().getRowCount());
        });
    }
    @Test void renameIgnoresBlankAndUnchangedAndStripsNewName() throws Exception {
        onEdt(() -> {
            var p = panel(); p.setFlows(FLOWS, "a");
            var editor = p.table().getCellEditor(0, 1).getTableCellEditorComponent(p.table(), p.table().getValueAt(0, 1), true, 0, 1);
            assertEquals("Login", ((JTextField) editor).getText()); // raw name, not "Login #1"
            p.table().getModel().setValueAt("  ", 0, 1);
            p.table().getModel().setValueAt(" Login ", 0, 1);
            p.table().getModel().setValueAt("  Admin login ", 0, 1);
        });
        assertEquals(List.of("rename a Admin login"), calls);
    }
    @Test void statusDotFollowsLastRunAndEditingLocksDuringRuns() throws Exception {
        onEdt(() -> {
            var p = panel(); runs.put("a", List.of(ManualRunProgress.State.FAILED)); p.setFlows(FLOWS, "a");
            var table = p.table();
            var failed = (JComponent) table.getCellRenderer(0, 0).getTableCellRendererComponent(table, table.getValueAt(0, 0), false, false, 0, 0);
            assertEquals("Last run: Failed", failed.getToolTipText());
            runs.put("c", Arrays.asList(ManualRunProgress.State.COMPLETED, null)); p.setMaxDots(2);
            var lanes = (JComponent) table.getCellRenderer(2, 0).getTableCellRendererComponent(table, table.getValueAt(2, 0), false, false, 2, 0);
            assertEquals("Last run per actor: Done · Not run", lanes.getToolTipText());
            assertTrue(table.getColumnModel().getColumn(0).getPreferredWidth() >= 20);
            var none = (JComponent) table.getCellRenderer(1, 0).getTableCellRendererComponent(table, table.getValueAt(1, 0), false, false, 1, 0);
            assertEquals("Not run", none.getToolTipText());
            assertTrue(table.getModel().isCellEditable(0, 1));
            p.setEditable(false);
            assertFalse(table.isEnabled()); assertFalse(table.getModel().isCellEditable(0, 1)); assertTrue(p.filterField().isEnabled());
        });
    }
}
