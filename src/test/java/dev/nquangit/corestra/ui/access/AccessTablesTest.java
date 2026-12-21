package dev.nquangit.corestra.ui.access;

import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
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
