package dev.nquangit.corestra.ui.component;

import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.Color;
import java.awt.Component;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * Renders a column whose meaning depends on another cell of the row (for example an action's
 * parameter that depends on its type): rows where it does not apply show an empty grey cell,
 * rows where it does can show the value with its unit ("3 s", "1 retry"). Editing must also be
 * refused for those rows by the table model's {@code isCellEditable}.
 */
public final class ConditionalCells {
    /** Tooltip used on cells that do not apply. */
    public static final String NOT_USED = "Not used by this type";

    private ConditionalCells() {
    }

    /**
     * Installs the renderer on a view column.
     *
     * @param applies  model row → whether the column is used for that row
     * @param display  (model row, raw value) → display text; {@code null} keeps the column's normal rendering
     */
    public static void install(JTable table, int viewColumn, IntPredicate applies, BiFunction<Integer, Object, String> display) {
        install(table, viewColumn, applies, display, null);
    }

    /**
     * Installs the renderer on a view column, with a per-row tooltip for cells that apply.
     *
     * @param applies  model row → whether the column is used for that row
     * @param display  (model row, raw value) → display text; {@code null} keeps the column's normal rendering
     * @param hint     model row → tooltip saying what to enter; {@code null} keeps the table tooltip
     */
    public static void install(JTable table, int viewColumn, IntPredicate applies,
                               BiFunction<Integer, Object, String> display, IntFunction<String> hint) {
        TableColumn column = table.getColumnModel().getColumn(viewColumn);
        TableCellRenderer empty = new DefaultTableCellRenderer();
        TableCellRenderer normal = column.getCellRenderer() != null ? column.getCellRenderer()
                : display != null ? new DefaultTableCellRenderer()
                : table.getDefaultRenderer(table.getModel().getColumnClass(column.getModelIndex()));
        column.setCellRenderer((t, value, selected, focus, row, col) -> {
            int modelRow = t.convertRowIndexToModel(row);
            boolean used = applies.test(modelRow);
            Component cell = used
                    ? normal.getTableCellRendererComponent(t, display == null ? value : display.apply(modelRow, value),
                            selected, focus, row, col)
                    // Empty text cell, also for Boolean columns: an unticked box would read as "off", not "n/a".
                    : empty.getTableCellRendererComponent(t, "", selected, focus, row, col);
            if (!used && !selected) cell.setBackground(notUsedBackground());
            else if (!selected && cell instanceof DefaultTableCellRenderer) cell.setBackground(t.getBackground());
            if (cell instanceof JComponent component) {
                component.setToolTipText(used ? (hint == null ? null : hint.apply(modelRow)) : NOT_USED);
            }
            return cell;
        });
    }

    private static Color notUsedBackground() {
        Color color = UIManager.getColor("TextField.inactiveBackground");
        if (color == null) color = UIManager.getColor("Panel.background");
        return color == null ? Color.LIGHT_GRAY : color;
    }
}
