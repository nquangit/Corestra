package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthRuleOptions;
import dev.nquangit.corestra.access.auth.AuthRuleScope;
import dev.nquangit.corestra.access.auth.AuthRuleType;
import dev.nquangit.corestra.access.auth.AuthSuccessRule;
import dev.nquangit.corestra.access.auth.runtime.AuthRuleMatcher;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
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
import java.util.stream.IntStream;

/**
 * Editable table of Auth success or failure rules. Shared by the Auth Provider editor and the
 * Session Handler (standalone live re-login) so both edit the same rule model the same way.
 *
 * <p>Each row reads one thing (status, a header, the body, a JSON path, the whole response, the body length or an
 * extracted variable) and compares it with an operator. Rows with Group 0 count on their own; rows sharing a group
 * number 1-20 must all match. Rules saved before these columns existed are shown in the new form and keep their
 * meaning.</p>
 */
public final class AuthOutcomeRulesTable extends JPanel {
    static final int ENABLED = 0, GROUP = 1, TYPE = 2, SELECTOR = 3, OPERATOR = 4, VALUE = 5, NOT = 6, IGNORE_CASE = 7,
            APPLIES_TO = 8, ID = 9, ORIGINAL = 10;
    private static final AuthRuleType[] TYPES = {AuthRuleType.STATUS_CODE, AuthRuleType.HEADER, AuthRuleType.BODY,
            AuthRuleType.JSON_PATH, AuthRuleType.FULL_RESPONSE, AuthRuleType.BODY_LENGTH, AuthRuleType.VARIABLE};
    private final boolean success;
    private final DefaultTableModel model;
    private final JTable table;
    private boolean loading;

    /**
     * Creates the table without the "Applies to" column.
     *
     * @param title rule kind (kept for callers; tabs and borders name the table)
     * @param rules initial {@link AuthSuccessRule}s or {@link AuthFailureRule}s
     * @param success true for success rules (new rows default to 200), false for failure rules
     */
    public AuthOutcomeRulesTable(String title, List<?> rules, boolean success) {
        this(title, rules, success, false);
    }

    /**
     * Creates the table.
     *
     * @param showScope show "Applies to" (Auth Provider failure rules: auth flow, target responses or both)
     */
    public AuthOutcomeRulesTable(String title, List<?> rules, boolean success, boolean showScope) {
        super(new BorderLayout(6, 6));
        this.success = success;
        setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        model = new DefaultTableModel(new Object[]{"Enabled", "Group", "Type", "Selector", "Operator", "Value", "NOT",
                "Ignore case", "Applies to", "Id", "Original"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return switch (column) {
                    case SELECTOR -> AuthRuleMatcher.usesSelector(ruleType(row));
                    case VALUE -> operator(row).needsValue();
                    case IGNORE_CASE -> textual(row);
                    default -> true;
                };
            }

            @Override
            public void setValueAt(Object value, int row, int column) {
                AuthRuleType before = column == TYPE ? ruleType(row) : null;
                super.setValueAt(value, row, column);
                if (column != TYPE || before == ruleType(row)) return;
                // Another type reads something else: reset what belonged to the old one.
                AuthRuleType type = ruleType(row);
                super.setValueAt("", row, SELECTOR);
                super.setValueAt(defaultOperator(type), row, OPERATOR);
                super.setValueAt(defaultValue(type), row, VALUE);
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return switch (columnIndex) {
                    case ENABLED, NOT, IGNORE_CASE -> Boolean.class;
                    default -> Object.class;
                };
            }
        };
        table = AccessTables.table(model, "Right-click to add a rule");
        table.getColumnModel().getColumn(GROUP).setCellEditor(new DefaultCellEditor(new JComboBox<>(
                IntStream.rangeClosed(0, AuthRuleOptions.MAX_GROUP).boxed().toArray(Integer[]::new))));
        table.getColumnModel().getColumn(TYPE).setCellEditor(new DefaultCellEditor(new JComboBox<>(TYPES)));
        table.getColumnModel().getColumn(OPERATOR).setCellEditor(new DefaultCellEditor(
                new JComboBox<>(StepConditionOperator.values())));
        table.getColumnModel().getColumn(APPLIES_TO).setCellEditor(new DefaultCellEditor(
                new JComboBox<>(AuthRuleScope.values())));
        int[] widths = {55, 50, 105, 150, 110, 200, 40, 75, 85};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        ConditionalCells.install(table, GROUP, row -> true, (row, value) -> groupOf(row) == 0 ? "alone" : "AND " + groupOf(row),
                row -> "alone = this rule matches by itself; rows with the same number 1-20 must all match");
        ConditionalCells.install(table, SELECTOR, row -> AuthRuleMatcher.usesSelector(ruleType(row)), null,
                row -> switch (ruleType(row)) {
                    case HEADER -> "Response header name, for example WWW-Authenticate";
                    case JSON_PATH -> "JSON path in the response body, for example $.data.token or $.errors[?(@.code=='EXPIRED')]";
                    case VARIABLE -> "Variable the auth flow extracted, for example auth.accessToken (auth. is optional)";
                    default -> null;
                });
        ConditionalCells.install(table, VALUE, row -> operator(row).needsValue(), null, row -> switch (operator(row)) {
            case IN -> "Comma-separated list, for example 401,403";
            case MATCHES_REGEX -> "Regular expression (found anywhere), for example ^2\\d\\d$";
            case NUMERIC_GT, NUMERIC_GTE, NUMERIC_LT, NUMERIC_LTE -> "Number";
            default -> ruleType(row) == AuthRuleType.STATUS_CODE ? "HTTP status code, for example " + (success ? "200" : "401")
                    : "Text to compare";
        });
        ConditionalCells.install(table, IGNORE_CASE, this::textual, null, null);
        ConditionalCells.install(table, APPLIES_TO, row -> true, null,
                row -> "ANY = the auth flow's response and target/live responses; AUTH_FLOW or TARGET = only those");
        table.getColumnModel().getColumn(NOT).setHeaderValue("NOT");
        table.getTableHeader().setToolTipText("Group: alone, or AND group 1-20 (any matching group or lone rule counts)");
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ORIGINAL));
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID));
        if (!showScope) table.getColumnModel().removeColumn(table.getColumnModel().getColumn(APPLIES_TO));
        RowActions.on(table).add("Add rule", this::addRow).remove(this::removeSelectedRow)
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
            if (blank(row)) continue;
            if (unchanged(row) instanceof AuthSuccessRule original) { rules.add(original); continue; }
            rules.add(new AuthSuccessRule(idAt(row, "success"), name(row), booleanAt(row, ENABLED), ruleType(row),
                    selector(row), stringAt(row, VALUE), options(row)));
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
            if (blank(row)) continue;
            if (unchanged(row) instanceof AuthFailureRule original) { rules.add(original); continue; }
            rules.add(new AuthFailureRule(idAt(row, "failure"), name(row), booleanAt(row, ENABLED), ruleType(row),
                    selector(row), stringAt(row, VALUE), options(row)));
        }
        return List.copyOf(rules);
    }

    /**
     * Replaces all rows without notifying change listeners. Rules saved before operators existed are shown in the
     * current form (HEADER_EXISTS → HEADER exists, BODY_CONTAINS → BODY contains, ...) with the same meaning.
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
                if (rule instanceof AuthSuccessRule r) {
                    addRule(r, r.id(), r.enabled(), r.type(), r.expression(), r.expectedValue(), r.options());
                } else if (rule instanceof AuthFailureRule r) {
                    addRule(r, r.id(), r.enabled(), r.type(), r.expression(), r.expectedValue(), r.options());
                }
            }
        } finally {
            loading = false;
        }
    }

    private void addRule(Object original, String id, boolean enabled, AuthRuleType type, String expression, String expected,
                         AuthRuleOptions options) {
        StepConditionOperator operator = AuthRuleMatcher.operator(type, expected, options);
        boolean legacy = options.operator() == null;
        AuthRuleType shown = switch (type) {
            case HEADER_EXISTS -> AuthRuleType.HEADER;
            case BODY_CONTAINS, BODY_NOT_CONTAINS -> AuthRuleType.BODY;
            default -> type;
        };
        boolean selector = AuthRuleMatcher.usesSelector(type);
        String value = selector ? expected : !expected.isBlank() ? expected : expression;
        Object[] row = {enabled, options.group(), shown, selector ? expression : "", operator, value,
                options.negate(), !legacy && options.ignoreCase(), options.appliesTo(), id, null};
        // Untouched rows give back the stored rule as is, so opening and saving changes nothing.
        row[ORIGINAL] = new Original(original, java.util.Arrays.copyOf(row, ID));
        model.addRow(row);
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
        model.addRow(new Object[]{true, 0, AuthRuleType.STATUS_CODE, "",
                success ? StepConditionOperator.EQUALS : StepConditionOperator.IN, success ? "200" : "401,403",
                false, false, AuthRuleScope.ANY, "", null});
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

    private record Original(Object rule, Object[] cells) { }

    /** The stored rule when no cell of the row changed since {@link #setRules}, else null. */
    private Object unchanged(int row) {
        if (!(model.getValueAt(row, ORIGINAL) instanceof Original original)) return null;
        for (int column = 0; column < original.cells().length; column++) {
            Object now = AccessTables.liveValue(table, row, column);
            if (!java.util.Objects.equals(String.valueOf(now).strip(), String.valueOf(original.cells()[column]).strip())) return null;
        }
        return original.rule();
    }

    private StepConditionOperator defaultOperator(AuthRuleType type) {
        return switch (type) {
            case STATUS_CODE -> success ? StepConditionOperator.EQUALS : StepConditionOperator.IN;
            case BODY, FULL_RESPONSE -> StepConditionOperator.CONTAINS;
            case BODY_LENGTH -> StepConditionOperator.NUMERIC_GT;
            default -> StepConditionOperator.EXISTS;
        };
    }

    private String defaultValue(AuthRuleType type) {
        return switch (type) {
            case STATUS_CODE -> success ? "200" : "401,403";
            case BODY_LENGTH -> "0";
            default -> "";
        };
    }

    private boolean blank(int row) {
        return selector(row).isBlank() && stringAt(row, VALUE).isBlank();
    }

    private boolean textual(int row) {
        StepConditionOperator op = operator(row);
        return op.needsValue() && !op.isNumeric();
    }

    private String selector(int row) {
        return AuthRuleMatcher.usesSelector(ruleType(row)) ? stringAt(row, SELECTOR) : "";
    }

    private AuthRuleOptions options(int row) {
        AuthRuleScope scope = enumAt(row, APPLIES_TO, AuthRuleScope.class, AuthRuleScope.ANY);
        return new AuthRuleOptions(operator(row), groupOf(row), booleanAt(row, NOT), textual(row) && booleanAt(row, IGNORE_CASE),
                success ? AuthRuleScope.ANY : scope);
    }

    /** A readable name used in run reasons, e.g. {@code header[WWW-Authenticate] contains "expired"}. */
    private String name(int row) {
        AuthRuleType type = ruleType(row);
        String subject = switch (type) {
            case STATUS_CODE -> "status";
            case HEADER -> "header[" + selector(row) + "]";
            case BODY -> "body";
            case JSON_PATH -> "json[" + selector(row) + "]";
            case FULL_RESPONSE -> "response";
            case BODY_LENGTH -> "body.length";
            case VARIABLE -> "var[" + selector(row) + "]";
            default -> type.name().toLowerCase(java.util.Locale.ROOT);
        };
        StepConditionOperator op = operator(row);
        String value = stringAt(row, VALUE);
        String text = subject + " " + switch (op) {
            case EXISTS -> "exists";
            case NOT_EXISTS -> "missing";
            case EQUALS -> "= " + value;
            case NOT_EQUALS -> "!= " + value;
            case CONTAINS -> "contains \"" + value + "\"";
            case NOT_CONTAINS -> "not contains \"" + value + "\"";
            case MATCHES_REGEX -> "~ /" + value + "/";
            case IN -> "in [" + value + "]";
            case NUMERIC_GT -> "> " + value;
            case NUMERIC_GTE -> ">= " + value;
            case NUMERIC_LT -> "< " + value;
            case NUMERIC_LTE -> "<= " + value;
        };
        return booleanAt(row, NOT) ? "NOT (" + text + ")" : text;
    }

    private int groupOf(int row) {
        Object value = AccessTables.liveValue(table, row, GROUP);
        if (value instanceof Integer i) return Math.max(0, Math.min(AuthRuleOptions.MAX_GROUP, i));
        try {
            return Math.max(0, Math.min(AuthRuleOptions.MAX_GROUP, Integer.parseInt(String.valueOf(value).strip())));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private AuthRuleType ruleType(int row) {
        return enumAt(row, TYPE, AuthRuleType.class, AuthRuleType.CUSTOM);
    }

    private StepConditionOperator operator(int row) {
        return enumAt(row, OPERATOR, StepConditionOperator.class, StepConditionOperator.EQUALS);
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
        String id = stringAt(row, ID);
        if (id.isBlank()) {
            // Persist the generated id in the row so repeated reads return stable ids.
            id = prefix + "-" + UUID.randomUUID();
            boolean wasLoading = loading;
            loading = true;
            try {
                model.setValueAt(id, row, ID);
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
}
