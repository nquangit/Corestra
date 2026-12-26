package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;

import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JOptionPane;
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
import java.util.function.Supplier;

/** Table helpers shared by the Authentication / Access editors: empty hints, safe inline editing, readable labels. */
public final class AccessTables {
    private AccessTables() {
    }

    /**
     * Creates a table that fills its viewport, paints {@code emptyHint} when it has no rows and
     * commits an in-progress cell edit when focus moves elsewhere.
     */
    static JTable table(TableModel model, String emptyHint) {
        JTable table = EnumLabels.install(emptyHint == null || emptyHint.isBlank() ? new JTable(model) : EmptyHint.table(model, emptyHint));
        table.setFillsViewportHeight(true);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        return table;
    }

    /**
     * Runs a controller duplicate ({@code duplicate} returns the copy's id), refreshes the table and
     * selects the copy; a refused copy is reported in a dialog titled {@code what}.
     */
    static void duplicate(JTable table, int idColumn, String what, Supplier<String> duplicate, Runnable refresh) {
        try {
            String copyId = duplicate.get();
            refresh.run();
            selectId(table, idColumn, copyId);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            MessageDialogs.showMessageDialog(table, exception.getMessage(), "Cannot duplicate " + what,
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Selects and scrolls to the row whose (possibly hidden) model column {@code idColumn} equals {@code id}. */
    static void selectId(JTable table, int idColumn, String id) {
        for (int row = 0; row < table.getModel().getRowCount(); row++) {
            if (id.equals(table.getModel().getValueAt(row, idColumn))) {
                int view = table.convertRowIndexToView(row);
                if (view >= 0) {
                    table.setRowSelectionInterval(view, view);
                    table.scrollRectToVisible(table.getCellRect(view, 0, true));
                }
                return;
            }
        }
    }

    /**
     * Selects a just-added row and starts editing {@code column} with the keyboard focus in the editor, so typing goes
     * into the cell (not to Burp). Focus is asked again after the current event: a right-click menu that ran the action
     * gives focus back to its invoker when it closes.
     */
    static void editNew(JTable table, int viewRow, int column) {
        table.setRowSelectionInterval(viewRow, viewRow);
        table.scrollRectToVisible(table.getCellRect(viewRow, column, true));
        if (!table.editCellAt(viewRow, column)) return;
        Runnable focus = () -> {
            if (table.isEditing() && table.getEditorComponent() != null) {
                table.getEditorComponent().requestFocusInWindow();
                if (table.getEditorComponent() instanceof JTextComponent text) text.selectAll();
            }
        };
        focus.run();
        javax.swing.SwingUtilities.invokeLater(focus);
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
    public static Object liveValue(JTable table, int modelRow, int modelColumn) {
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
