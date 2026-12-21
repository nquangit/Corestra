package dev.nquangit.corestra.ui.component;

import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.TableCellRenderer;
import java.util.Locale;
import java.util.Set;

/**
 * Prototype: Boolean table columns that say whether a row is on ("On", "Enabled", "Active") paint a {@link SwitchBox};
 * every other Boolean column (pick columns such as "Add", "Use", "Negate") keeps the check box. Decided per cell from the
 * column name, so models that change their columns later stay right.
 */
public final class SwitchCells {
    private static final String INSTALLED = "corestra.switchCells";
    private static final Set<String> SWITCH_COLUMNS = Set.of("on", "enabled", "active", "enable", "apply on live target");

    private SwitchCells() {
    }

    public static void install(JTable table) {
        if (table.getClientProperty(INSTALLED) != null) return;
        table.putClientProperty(INSTALLED, Boolean.TRUE);
        TableCellRenderer fallback = table.getDefaultRenderer(Boolean.class);
        SwitchBox box = new SwitchBox();
        box.setHorizontalAlignment(SwingConstants.CENTER);
        box.setOpaque(true);
        table.setDefaultRenderer(Boolean.class, (t, value, selected, focus, row, column) -> {
            if (!isSwitchColumn(t, column)) return fallback.getTableCellRendererComponent(t, value, selected, focus, row, column);
            box.setSelected(Boolean.TRUE.equals(value));
            box.setEnabled(t.isEnabled());
            box.setBackground(selected ? t.getSelectionBackground() : t.getBackground());
            return box;
        });
    }

    static boolean isSwitchColumn(JTable table, int column) {
        String name = table.getColumnName(column);
        return name != null && SWITCH_COLUMNS.contains(name.strip().toLowerCase(Locale.ROOT));
    }
}
