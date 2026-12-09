package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthRuleType;
import dev.nquangit.corestra.access.auth.AuthSuccessRule;
import dev.nquangit.corestra.ui.component.ConditionalCells;
import dev.nquangit.corestra.ui.component.RowActions;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Editable table of Auth success or failure rules. Shared by the Auth Provider editor and the
 * Session Handler (standalone live re-login) so both edit the same rule model the same way.
 */
public final class AuthOutcomeRulesTable extends JPanel {
    private static final int ID_COLUMN = 4;

    private final boolean success;
    private final DefaultTableModel model;
    private final JTable table;
    private boolean loading;

    /**
     * Creates the table.
     *
     * @param title rule kind (kept for callers; tabs and borders name the table)
     * @param rules initial {@link AuthSuccessRule}s or {@link AuthFailureRule}s
     * @param success true for success rules (new rows default to 200), false for failure rules
     */
    public AuthOutcomeRulesTable(String title, List<?> rules, boolean success) {
        super(new BorderLayout(6, 6));
        this.success = success;
        setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        model = new DefaultTableModel(new Object[]{"Enabled", "Type", "Expression", "Expected Value", "Id"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return column != 3 || usesExpectedValue(row);
            }

            @Override
            public void setValueAt(Object value, int row, int column) {
                String before = column == 1 ? kind(ruleType(row)) : "";
                super.setValueAt(value, row, column);
                if (column != 1 || before.equals(kind(ruleType(row)))) return;
                // A different kind of rule: the old status code / header name / body text means nothing now.
                super.setValueAt(ruleType(row) == AuthRuleType.STATUS_CODE ? (success ? "200" : "401") : "", row, 2);
                super.setValueAt("", row, 3);
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 0 ? Boolean.class : Object.class;
            }
        };
        table = AccessTables.table(model, "Right-click to add a rule");
        table.getColumnModel().getColumn(1)
                .setCellEditor(new DefaultCellEditor(new JComboBox<>(new AuthRuleType[]{
                        AuthRuleType.STATUS_CODE,
                        AuthRuleType.HEADER_EXISTS,
                        AuthRuleType.BODY_CONTAINS,
                        AuthRuleType.BODY_NOT_CONTAINS,
                        AuthRuleType.JSON_PATH})));
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID_COLUMN));
        ConditionalCells.install(table, 2, row -> true, null, row -> switch (ruleType(row)) {
            case STATUS_CODE -> "HTTP status code, for example " + (success ? "200" : "401");
            case HEADER_EXISTS -> "Response header that must be present";
            case BODY_CONTAINS -> "Text the response body must contain";
            case BODY_NOT_CONTAINS -> "Text the response body must not contain";
            case JSON_PATH -> "JSONPath in the response body, for example $.data.token or $.errors[?(@.code=='EXPIRED')]";
            default -> "Unsupported type: choose one from the list";
        });
        ConditionalCells.install(table, 3, this::usesExpectedValue, null,
                row -> ruleType(row) == AuthRuleType.JSON_PATH ? "Optional: a match must equal this value (blank = path exists)"
                        : "Optional: when set, used instead of Expression");

        RowActions.on(table).add("Add rule", this::addRow).separator().remove(this::removeSelectedRow)
                .clearAll("rules", this::clearAllRows).install();
        add(new JScrollPane(table), BorderLayout.CENTER);
        setRules(rules);
    }

    /**
     * Calls {@code listener} after the user edits, adds or removes a row (not after {@link #setRules}).
     *
     * @param listener change callback
     */
    public void addChangeListener(Runnable listener) {
        model.addTableModelListener(event -> {
            if (!loading) {
                listener.run();
            }
        });
    }

    /**
     * Returns the rows as success rules, including a value still being typed; blank rows are skipped.
     *
     * @return immutable rules
     */
    public List<AuthSuccessRule> successRules() {
        ArrayList<AuthSuccessRule> rules = new ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            String expression = stringAt(row, 2);
            String expectedValue = stringAt(row, 3);
            if (expression.isBlank() && expectedValue.isBlank()) {
                continue;
            }
            rules.add(new AuthSuccessRule(
                    idAt(row, "success"),
                    nameFor("Success", expression, expectedValue),
                    booleanAt(row, 0),
                    enumAt(row, 1, AuthRuleType.class, AuthRuleType.CUSTOM),
                    expression,
                    expectedValue));
        }
        return List.copyOf(rules);
    }

    /**
     * Returns the rows as failure rules, including a value still being typed; blank rows are skipped.
     *
     * @return immutable rules
     */
    public List<AuthFailureRule> failureRules() {
        ArrayList<AuthFailureRule> rules = new ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            String expression = stringAt(row, 2);
            String expectedValue = stringAt(row, 3);
            if (expression.isBlank() && expectedValue.isBlank()) {
                continue;
            }
            rules.add(new AuthFailureRule(
                    idAt(row, "failure"),
                    nameFor("Failure", expression, expectedValue),
                    booleanAt(row, 0),
                    enumAt(row, 1, AuthRuleType.class, AuthRuleType.CUSTOM),
                    expression,
                    expectedValue));
        }
        return List.copyOf(rules);
    }

    /**
     * Replaces all rows without notifying change listeners.
     *
     * @param rules {@link AuthSuccessRule}s or {@link AuthFailureRule}s
     */
    public void setRules(List<?> rules) {
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        loading = true;
        try {
            model.setRowCount(0);
            if (rules == null) {
                return;
            }
            for (Object rule : rules) {
                if (rule instanceof AuthSuccessRule successRule) {
                    model.addRow(new Object[]{
                            successRule.enabled(),
                            successRule.type(),
                            successRule.expression(),
                            successRule.expectedValue(),
                            successRule.id()});
                } else if (rule instanceof AuthFailureRule failureRule) {
                    model.addRow(new Object[]{
                            failureRule.enabled(),
                            failureRule.type(),
                            failureRule.expression(),
                            failureRule.expectedValue(),
                            failureRule.id()});
                }
            }
        } finally {
            loading = false;
        }
    }

    /** Commits an in-progress cell edit so the model holds the latest value. */
    public void stopEditing() {
        AccessTables.commit(table);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        table.setEnabled(enabled);
    }

    private void addRow() {
        if (!table.isEnabled()) {
            return;
        }
        stopEditing();
        model.addRow(new Object[]{true, AuthRuleType.STATUS_CODE, success ? "200" : "401", "", ""});
        int row = table.convertRowIndexToView(model.getRowCount() - 1);
        table.setRowSelectionInterval(row, row);
    }

    private void removeSelectedRow() {
        int row = table.getSelectedRow();
        if (row >= 0 && table.isEnabled()) {
            stopEditing();
            model.removeRow(table.convertRowIndexToModel(row));
        }
    }

    /** Removes every row like a single remove does; change listeners fire once. */
    void clearAllRows() {
        if (!table.isEnabled()) return;
        stopEditing();
        model.setRowCount(0);
    }

    /** HEADER_EXISTS only reads the header name in Expression. */
    private boolean usesExpectedValue(int row) {
        return ruleType(row) != AuthRuleType.HEADER_EXISTS;
    }

    private AuthRuleType ruleType(int row) {
        Object value = model.getValueAt(row, 1);
        if (value instanceof AuthRuleType type) return type;
        try {
            return AuthRuleType.valueOf(String.valueOf(value));
        } catch (IllegalArgumentException ignored) {
            return AuthRuleType.CUSTOM;
        }
    }

    private static String kind(AuthRuleType type) {
        return type == AuthRuleType.BODY_NOT_CONTAINS ? AuthRuleType.BODY_CONTAINS.name() : type.name();
    }

    private String stringAt(int row, int column) {
        Object value = AccessTables.liveValue(table, row, column);
        return value == null ? "" : value.toString().strip();
    }

    private boolean booleanAt(int row, int column) {
        Object value = AccessTables.liveValue(table, row, column);
        return value instanceof Boolean bool ? bool : Boolean.parseBoolean(String.valueOf(value));
    }

    private String idAt(int row, String prefix) {
        String id = stringAt(row, ID_COLUMN);
        if (id.isBlank()) {
            // Persist the generated id in the row so repeated reads return stable ids.
            id = prefix + "-" + UUID.randomUUID();
            boolean wasLoading = loading;
            loading = true;
            try {
                model.setValueAt(id, row, ID_COLUMN);
            } finally {
                loading = wasLoading;
            }
        }
        return id;
    }

    private <T extends Enum<T>> T enumAt(int row, int column, Class<T> enumType, T defaultValue) {
        Object value = AccessTables.liveValue(table, row, column);
        if (enumType.isInstance(value)) {
            return enumType.cast(value);
        }
        if (value != null) {
            try {
                return Enum.valueOf(enumType, value.toString());
            } catch (IllegalArgumentException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private static String nameFor(String prefix, String first, String second) {
        String value = first == null || first.isBlank() ? second : first;
        return value == null || value.isBlank() ? prefix : prefix + " " + value.strip();
    }
}
