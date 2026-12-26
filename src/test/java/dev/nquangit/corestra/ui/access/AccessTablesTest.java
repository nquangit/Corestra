package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.UndoSlot;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessTablesTest {
    @Test
    void undoWhileAnotherCellIsOpenKeepsEachValueInItsRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = new JTable(new DefaultTableModel(new Object[][]{{"user", "u"}, {"pass", "p"}, {"otp", "o"}}, new Object[]{"Key", "Value"}));
            UndoSlot slot = new UndoSlot();
            table.setRowSelectionInterval(0, 0);
            AccessTables.removeSelected(table, slot, "value", 0);
            table.editCellAt(0, 1);
            ((JTextField) table.getEditorComponent()).setText("NEW");

            slot.run();

            assertEquals(List.of("u", "NEW", "o"), List.of(table.getValueAt(0, 1), table.getValueAt(1, 1), table.getValueAt(2, 1)));
        });
    }

    @Test
    void editNewStartsEditingTheKeyCellAndFocusesItsEditor() throws Exception {
        int[] focusRequests = {0};
        JTextField editor = new JTextField() {
            @Override public boolean requestFocusInWindow() {
                focusRequests[0]++;
                return super.requestFocusInWindow();
            }
        };
        JTable table = new JTable(new javax.swing.table.DefaultTableModel(new Object[][]{{"a", "1"}, {"", ""}},
                new Object[]{"Key", "Value"}));
        table.setDefaultEditor(Object.class, new javax.swing.DefaultCellEditor(editor));

        SwingUtilities.invokeAndWait(() -> AccessTables.editNew(table, 1, 0));
        SwingUtilities.invokeAndWait(() -> { });

        assertTrue(table.isEditing());
        assertEquals(1, table.getEditingRow());
        assertEquals(0, table.getEditingColumn());
        assertEquals(1, table.getSelectedRow());
        assertEquals(2, focusRequests[0], "focus now and again after the popup that ran the action closes");
    }

    @Test
    void keyValueValuesIncludeTheCellBeingTyped() throws Exception {
        KeyValueTablePanel panel = new KeyValueTablePanel(Map.of("user", "alice"), "credentials.");
        JTable table = table(panel);
        AtomicReference<Map<String, String>> values = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(table.editCellAt(0, 1));
            ((JTextField) table.getEditorComponent()).setText("bob");
            values.set(panel.values());
            assertTrue(table.isEditing());
        });
        assertEquals(Map.of("user", "bob"), values.get());
        assertEquals(Boolean.TRUE, table.getClientProperty("terminateEditOnFocusLost"));
    }

    @Test
    void removedRowsComeBackWhereTheyWere() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = new JTable(new DefaultTableModel(new Object[][]{{"a", 1}, {"b", 2}, {"c", 3}, {"d", 4}}, new Object[]{"Key", "Id"}));
            UndoSlot slot = new UndoSlot();
            table.setRowSelectionInterval(1, 1);
            table.addRowSelectionInterval(3, 3);

            AccessTables.removeSelected(table, slot, "value", 0);
            assertEquals(List.of("a", "c"), keys(table));
            assertEquals("Undo: Removed 2 values", slot.label());

            slot.run();
            assertEquals(List.of("a", "b", "c", "d"), keys(table));
            assertEquals(4, table.getValueAt(3, 1));
        });
    }

    @Test
    void undoIsWithdrawnWhenTheFormLeavesTheScreen() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = new JTable(new DefaultTableModel(new Object[][]{{"password", 1}}, new Object[]{"Key", "Id"}));
            javax.swing.JPanel form = new javax.swing.JPanel();
            form.add(table);
            UndoSlot slot = new UndoSlot();
            table.setRowSelectionInterval(0, 0);
            AccessTables.removeSelected(table, slot, "value", 0);
            assertTrue(slot.available());

            java.awt.event.HierarchyEvent closed = new java.awt.event.HierarchyEvent(table, java.awt.event.HierarchyEvent.HIERARCHY_CHANGED,
                    form, null, java.awt.event.HierarchyEvent.SHOWING_CHANGED);
            for (var listener : table.getHierarchyListeners()) listener.hierarchyChanged(closed);
            assertFalse(slot.available(), "the drawer saved without the row; putting it back in the closed form would do nothing");
        });
    }

    @Test
    void aFilterCountsWhatItHidesAndGivesWayToARowThatMustShow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DefaultTableModel model = new DefaultTableModel(new Object[]{"Name", "Id"}, 0);
            for (int i = 0; i < 20; i++) model.addRow(new Object[]{"order " + i, "id" + i});
            JTable table = new JTable(model);
            table.getColumnModel().removeColumn(table.getColumnModel().getColumn(1));
            FilterField filter = AccessTables.filter(table, new javax.swing.JPanel(), "Filter");
            javax.swing.JComponent area = AccessTables.filteredRows(table, new javax.swing.JPanel());

            filter.setText("ORDER 1");
            assertEquals(11, table.getRowCount());
            assertEquals("11 of 20", filter.countText());
            filter.setText("id3"); // a hidden column is not searched: nobody could see why it matched
            assertEquals(0, table.getRowCount());
            assertTrue(area.getComponent(1).isVisible(), "20 hidden by the filter · Show all, not the empty hint");

            AccessTables.selectId(table, 1, "id3");
            assertEquals("", filter.getText());
            assertEquals(3, table.getSelectedRow());
            assertTrue(area.getComponent(0).isVisible());
        });
    }

    @Test
    void theEmptyHintOfAFilteredListShowsAsSoonAsTheLastRowIsGone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DefaultTableModel model = new DefaultTableModel(new Object[][]{{"a"}}, new Object[]{"Name"});
            JTable table = new JTable(model);
            FilterField filter = AccessTables.filter(table, new javax.swing.JPanel(), "Filter");
            javax.swing.JLayer<?> rows = (javax.swing.JLayer<?>) EmptyHint.wrap(table, "Nothing yet.", EmptyHint.action("+ Add", () -> { }));
            filter.setText("zzz");
            assertFalse(rows.getGlassPane().isVisible(), "hidden by the filter is not empty");
            filter.setText("");
            model.removeRow(0);
            assertTrue(rows.getGlassPane().isVisible());
        });
    }

    private static List<Object> keys(JTable table) {
        return java.util.stream.IntStream.range(0, table.getRowCount()).mapToObj(row -> table.getValueAt(row, 0)).toList();
    }

    private static JTable table(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof JTable table) return table;
            if (child instanceof Container container) {
                JTable found = table(container);
                if (found != null) return found;
            }
        }
        return null;
    }
}
