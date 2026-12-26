package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.PathText;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UndoSlot;

import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.RowFilter;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableColumn;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import javax.swing.text.JTextComponent;

import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Table helpers shared by the Authentication / Access editors: empty hints, safe inline editing, readable labels. */
public final class AccessTables {
    private static final String FILTER = "corestra.access.filter";
    private static final String FILTERED_OUT = "corestra.access.filteredOut";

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

    /**
     * Makes {@code model} show {@code rows}, told apart by {@code idColumn}, touching only what changed: the selection,
     * the scroll position and cells that stayed the same are left alone.
     */
    static void sync(DefaultTableModel model, int idColumn, List<Object[]> rows) {
        Set<Object> ids = rows.stream().map(row -> row[idColumn]).collect(Collectors.toSet());
        for (int row = model.getRowCount() - 1; row >= 0; row--) {
            if (!ids.contains(model.getValueAt(row, idColumn))) model.removeRow(row);
        }
        for (int row = 0; row < rows.size(); row++) {
            Object[] wanted = rows.get(row);
            if (row >= model.getRowCount() || !wanted[idColumn].equals(model.getValueAt(row, idColumn))) {
                for (int old = model.getRowCount() - 1; old > row; old--) {
                    if (wanted[idColumn].equals(model.getValueAt(old, idColumn))) model.removeRow(old);
                }
                model.insertRow(row, wanted);
                continue;
            }
            for (int column = 0; column < wanted.length; column++) {
                if (!Objects.equals(wanted[column], model.getValueAt(row, column))) model.setValueAt(wanted[column], row, column);
            }
        }
    }

    /** A cell whose cut text is in its tooltip; {@code middle} cuts the middle, because the end tells two paths apart. */
    static DefaultTableCellRenderer cutText(boolean middle) {
        return new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                           int row, int column) {
                String text = EnumLabels.label(value);
                super.getTableCellRendererComponent(table, text, selected, focus, row, column);
                Insets insets = getInsets();
                int room = table.getColumnModel().getColumn(column).getWidth() - insets.left - insets.right;
                FontMetrics metrics = getFontMetrics(getFont());
                setToolTipText(metrics.stringWidth(text) > room ? Tooltips.text(text) : null);
                if (middle) setText(PathText.middle(metrics, text, room));
                return this;
            }
        };
    }

    /**
     * The filter of a list that can reach {@link FilterField#FROM} rows, over the text of its shown columns; hidden while
     * the list is short. {@link #selectId} clears it when the wanted row is filtered out.
     */
    static FilterField filter(JTable table, JComponent scope, String placeholder) {
        TableRowSorter<TableModel> sorter = new TableRowSorter<>(table.getModel()) {
            @Override public boolean isSortable(int column) { return false; } // the stored order means something
        };
        sorter.setSortsOnUpdates(true); // a renamed row is filtered by its new name
        FilterField[] field = new FilterField[1];
        Runnable count = () -> {
            int total = table.getModel().getRowCount();
            field[0].setCount(table.getRowCount(), total);
            field[0].setVisible(total >= FilterField.FROM || !field[0].filter().isEmpty());
            if (table.getClientProperty(FILTERED_OUT) instanceof Runnable cards) cards.run();
        };
        field[0] = new FilterField(placeholder, scope, text -> {
            sorter.setRowFilter(text.isEmpty() ? null : new RowFilter<>() {
                @Override public boolean include(Entry<? extends TableModel, ? extends Integer> entry) {
                    for (int view = 0; view < table.getColumnCount(); view++) {
                        Object value = entry.getValue(table.convertColumnIndexToModel(view));
                        if (!(value instanceof Boolean) && EnumLabels.label(value).toLowerCase(Locale.ROOT).contains(text)) return true;
                    }
                    return false;
                }
            });
            count.run();
        });
        table.setRowSorter(sorter);
        table.putClientProperty(FILTER, field[0]);
        table.getModel().addTableModelListener(event -> SwingUtilities.invokeLater(count)); // after the table's own update
        count.run();
        return field[0];
    }

    /** {@code rows} (the table with its empty hint), replaced by "17 hidden by the filter" and a way back when nothing matches. */
    static JComponent filteredRows(JTable table, JComponent rows) {
        FilterField field = (FilterField) table.getClientProperty(FILTER);
        JLabel hidden = new JLabel();
        CardLayout cards = new CardLayout();
        JPanel area = new JPanel(cards);
        area.add(rows, "rows");
        area.add(filteredOut(hidden, field), "filteredOut");
        table.putClientProperty(FILTERED_OUT, (Runnable) () -> {
            int total = table.getModel().getRowCount();
            hidden.setText(total + " hidden by the filter");
            cards.show(area, total > 0 && table.getRowCount() == 0 ? "filteredOut" : "rows");
        });
        return area;
    }

    /** What a list shows when its filter matches nothing. */
    static JPanel filteredOut(JLabel hidden, FilterField field) {
        JButton showAll = StyledButton.neutral("Show all");
        showAll.addActionListener(event -> field.setText(""));
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 12));
        panel.add(hidden);
        panel.add(showAll);
        return panel;
    }

    /**
     * Removes the selected rows of a form table at once; {@code slot} puts them back where they were.
     * {@code nameColumn} (model) names a single removed row, {@code what} is its kind ("rule").
     */
    static void removeSelected(JTable table, UndoSlot slot, String what, int nameColumn) {
        commit(table);
        DefaultTableModel model = (DefaultTableModel) table.getModel();
        int[] rows = IntStream.of(table.getSelectedRows()).map(table::convertRowIndexToModel).sorted().toArray();
        if (rows.length == 0) return;
        List<Object[]> removed = IntStream.of(rows).mapToObj(row -> IntStream.range(0, model.getColumnCount())
                .mapToObj(column -> model.getValueAt(row, column)).toArray()).toList();
        for (int i = rows.length - 1; i >= 0; i--) model.removeRow(rows[i]);
        String name = EnumLabels.label(removed.getFirst()[nameColumn]).strip();
        slot.offer(table, "Removed " + (rows.length > 1 ? rows.length + " " + what + "s"
                : what + (name.isEmpty() ? "" : " \"" + ChooserPopup.clip(name, 40) + "\"")), () -> {
            commit(table); // a cell still open belongs to the row it was opened on
            for (int i = 0; i < rows.length; i++) model.insertRow(Math.min(rows[i], model.getRowCount()), removed.get(i));
        });
        // Undo changes this form only: once its drawer is closed or hidden (and saved) it would do nothing the user can see.
        table.addHierarchyListener(new HierarchyListener() {
            @Override public void hierarchyChanged(HierarchyEvent event) {
                if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0 || table.isShowing()) return;
                if (!leavesForm(table, event.getChanged())) return; // another section of the same drawer
                table.removeHierarchyListener(this);
                slot.clear();
            }
        });
    }

    /** Whether hiding or removing {@code changed} takes the whole form of {@code table} off the screen, not just one page of it. */
    static boolean leavesForm(Component table, Component changed) {
        Component frame = Drawer.frameOf(table);
        return frame == null || SwingUtilities.isDescendingFrom(frame, changed);
    }

    /** Preferred widths of the shown columns, in order; the "Enabled" switch column keeps room for the row's "⋯" beside it. */
    static void widths(JTable table, int... widths) {
        for (int view = 0; view < widths.length; view++) {
            TableColumn column = table.getColumnModel().getColumn(view);
            column.setPreferredWidth(widths[view]);
            if ("Enabled".equals(column.getHeaderValue())) {
                column.setMinWidth(widths[view]);
                column.setMaxWidth(widths[view]);
            }
        }
    }

    /** Selects and scrolls to the row whose (possibly hidden) model column {@code idColumn} equals {@code id}. */
    static void selectId(JTable table, int idColumn, String id) {
        for (int row = 0; row < table.getModel().getRowCount(); row++) {
            if (id.equals(table.getModel().getValueAt(row, idColumn))) {
                int view = table.convertRowIndexToView(row);
                if (view < 0 && table.getClientProperty(FILTER) instanceof FilterField filter) {
                    filter.setText("");
                    view = table.convertRowIndexToView(row);
                }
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
