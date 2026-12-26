package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.UndoSlot;

import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.util.LinkedHashMap;
import java.util.Map;

final class KeyValueTablePanel extends JPanel {
    private final DefaultTableModel tableModel;
    private final JTable table;

    /**
     * @param placeholderPrefix scope prefix of the keys in templates, e.g. {@code "credentials."}: Ctrl+C copies
     *                          {@code {{prefix+key}}}, Ctrl+Shift+C the value
     */
    KeyValueTablePanel(Map<String, String> initialValues, String placeholderPrefix) {
        super(new BorderLayout(6, 6));
        tableModel = new DefaultTableModel(new Object[]{"Key", "Value"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return true;
            }
        };
        table = AccessTables.table(tableModel, null);
        UndoSlot removed = new UndoSlot();
        RowActions actions = RowActions.on(table).add("Add row", this::addRow)
                .copy("Copy placeholder", row -> valueAt(row, 0).isBlank() ? null : "{{" + placeholderPrefix + valueAt(row, 0) + "}}")
                .copyValue("Copy value", row -> valueAt(row, 1))
                .remove(() -> AccessTables.removeSelected(table, removed, "value", 0)).undo(removed)
                .clearAll("rows", this::clearAllRows).install();

        add(actions.headerBar(""), BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No values yet.", EmptyHint.action("+ Add row", this::addRow)), BorderLayout.CENTER);
        setValues(initialValues);
    }

    /** Current rows, including a value still being typed; blank keys are skipped. */
    Map<String, String> values() {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            String key = valueAt(row, 0);
            String value = valueAt(row, 1);
            if (!key.isBlank()) {
                values.put(key, value);
            }
        }
        return values;
    }

    private void setValues(Map<String, String> values) {
        tableModel.setRowCount(0);
        if (values != null) {
            values.forEach((key, value) -> tableModel.addRow(new Object[]{key, value}));
        }
    }

    private void addRow() {
        AccessTables.commit(table);
        tableModel.addRow(new Object[]{"", ""});
        int row = table.convertRowIndexToView(tableModel.getRowCount() - 1);
        AccessTables.editNew(table, row, 0);
    }

    void clearAllRows() {
        AccessTables.commit(table);
        tableModel.setRowCount(0);
    }

    private String valueAt(int row, int column) {
        Object value = AccessTables.liveValue(table, row, column);
        return value == null ? "" : value.toString().strip();
    }
}
