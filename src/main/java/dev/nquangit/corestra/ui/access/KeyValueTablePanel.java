package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UndoSlot;

import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.event.TableModelEvent;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

final class KeyValueTablePanel extends JPanel {
    private final DefaultTableModel tableModel;
    private final JTable table;
    private final TotpCredentialsPanel totp;
    private Runnable moved = () -> { };

    /**
     * @param placeholderPrefix scope prefix of the keys in templates, e.g. {@code "credentials."}: Ctrl+C copies
     *                          {@code {{prefix+key}}}, Ctrl+Shift+C the value
     */
    KeyValueTablePanel(Map<String, String> initialValues, String placeholderPrefix) {
        this(initialValues, placeholderPrefix, "No values yet.");
    }

    KeyValueTablePanel(Map<String, String> initialValues, String placeholderPrefix, String empty) {
        this(initialValues, placeholderPrefix, empty, null);
    }

    KeyValueTablePanel(Map<String, String> initialValues, String placeholderPrefix, String empty, TotpCredentialsPanel totp) {
        super(new BorderLayout(6, 6));
        this.totp = totp;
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
                .clearAll("rows", this::clearAllRows);
        if (totp != null) {
            actions.item("Move to TOTP", () -> moveToTotp(table.convertRowIndexToModel(table.getSelectedRow())))
                    .group(MenuGroup.EDIT);
            moveUrisAfterEditing();
        }
        actions.install();

        add(actions.headerBar(""), BorderLayout.NORTH);
        add(EmptyHint.wrap(table, empty, EmptyHint.action("+ Add row", this::addRow)), BorderLayout.CENTER);
        setValues(initialValues);
    }

    /** Runs after a row went to the TOTP page (the drawer counts both pages again). */
    void onMoved(Runnable moved) { this.moved = moved; }

    /** Moves the selected model row after committing its editor. */
    void moveToTotp(int row) {
        AccessTables.commit(table);
        if (row < 0 || row >= tableModel.getRowCount()) return;
        String key = valueAt(row, 0);
        String problem = totp.take(key, valueAt(row, 1));
        if (problem != null) {
            Toast.warn(table, problem);
            return;
        }
        tableModel.removeRow(row);
        moved.run();
        Toast.show(table, key + " moved to TOTP");
    }

    private void moveUrisAfterEditing() {
        // Keep row identities while JTable may open another editor or change model indices.
        var pending = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        Runnable move = () -> {
            if (table.isEditing() || pending.isEmpty()) return;
            for (int row = tableModel.getRowCount() - 1; row >= 0; row--) {
                if (pending.remove(tableModel.getDataVector().get(row)) && table.isEnabled()
                        && !valueAt(row, 0).isBlank() && Totp.isUri(valueAt(row, 1))) {
                    moveToTotp(row);
                }
            }
            pending.clear();
        };
        tableModel.addTableModelListener(event -> {
            int row = event.getFirstRow();
            if (event.getType() == TableModelEvent.UPDATE && row == event.getLastRow() && row >= 0
                    && !valueAt(row, 0).isBlank() && Totp.isUri(valueAt(row, 1))
                    && pending.add(tableModel.getDataVector().get(row))) {
                SwingUtilities.invokeLater(move);
            }
        });
        table.addPropertyChangeListener("tableCellEditor", event -> {
            if (event.getNewValue() == null && !pending.isEmpty()) SwingUtilities.invokeLater(move);
        });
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

    /** Adds a row without a value, for a key the user has to fill in. */
    void addBlank(String key) {
        tableModel.addRow(new Object[]{key, ""});
    }

    /** Removes the row of {@code key} while it has no value; returns whether one went. */
    boolean removeBlank(String key) {
        AccessTables.commit(table);
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            if (valueAt(row, 0).equals(key) && valueAt(row, 1).isBlank()) {
                tableModel.removeRow(row);
                return true;
            }
        }
        return false;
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
