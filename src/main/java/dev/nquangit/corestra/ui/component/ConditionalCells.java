package dev.nquangit.corestra.ui.component;

import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import java.awt.Color;
import java.awt.Component;
import java.util.function.BiFunction;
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
     * @param display  (model row, raw value) → display text; {@code null} keeps the value's toString
     */
    public static void install(JTable table, int viewColumn, IntPredicate applies, BiFunction<Integer, Object, String> display) {
        TableCellRenderer base = new DefaultTableCellRenderer();
        table.getColumnModel().getColumn(viewColumn).setCellRenderer((t, value, selected, focus, row, column) -> {
            int modelRow = t.convertRowIndexToModel(row);
            boolean used = applies.test(modelRow);
            Object shown = !used ? "" : display == null ? value : display.apply(modelRow, value);
            Component cell = base.getTableCellRendererComponent(t, shown, selected, focus, row, column);
            if (!used && !selected) cell.setBackground(notUsedBackground());
            else if (!selected) cell.setBackground(t.getBackground());
            if (cell instanceof JComponent component) component.setToolTipText(used ? null : NOT_USED);
            return cell;
        });
    }

    private static Color notUsedBackground() {
        Color color = UIManager.getColor("TextField.inactiveBackground");
        if (color == null) color = UIManager.getColor("Panel.background");
        return color == null ? Color.LIGHT_GRAY : color;
    }
}
