package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.EmptyHint;

import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableModel;
import java.awt.Color;
import java.awt.Graphics;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Table helpers shared by the Authentication / Access editors: empty hints, safe inline editing, readable labels. */
final class AccessTables {
    private AccessTables() {
    }

    /**
     * Creates a table that fills its viewport, paints {@code emptyHint} when it has no rows and
     * commits an in-progress cell edit when focus moves elsewhere.
     */
    static JTable table(TableModel model, String emptyHint) {
        JTable table = emptyHint == null || emptyHint.isBlank() ? new JTable(model) : EmptyHint.table(model, emptyHint);
        table.setFillsViewportHeight(true);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        return table;
    }

    /** Commits the active cell edit (cancelling it if the editor rejects the value). Safe to call any time. */
    static void commit(JTable table) {
        TableCellEditor editor = table.getCellEditor();
        if (table.isEditing() && editor != null && !editor.stopCellEditing() && table.isEditing()) {
            editor.cancelCellEditing();
        }
    }

    /**
     * Returns the model value, or the text currently typed into the cell editor when that cell is
     * being edited. Reading never stops the editor, so it is safe from model listeners.
     */
    static Object liveValue(JTable table, int modelRow, int modelColumn) {
        TableCellEditor editor = table.getCellEditor();
        if (table.isEditing() && editor != null
                && table.convertRowIndexToModel(table.getEditingRow()) == modelRow
                && table.convertColumnIndexToModel(table.getEditingColumn()) == modelColumn) {
            // JTable's default text editor only reports its value after stopCellEditing, so read the field itself.
            if (editor instanceof DefaultCellEditor cellEditor) {
                if (cellEditor.getComponent() instanceof JTextComponent field) {
                    return field.getText();
                }
                if (cellEditor.getComponent() instanceof JComboBox<?> combo && combo.isEditable()) {
                    return combo.getEditor().getItem();
                }
            }
            return editor.getCellEditorValue();
        }
        return table.getModel().getValueAt(modelRow, modelColumn);
    }
}
