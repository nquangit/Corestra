package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthRuleOptions;
import dev.nquangit.corestra.auth.AuthRuleScope;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.auth.runtime.AuthRuleMatcher;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.ui.access.AuthOutcomeRows.Cells;
import dev.nquangit.corestra.ui.access.AuthOutcomeRows.Row;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.ConditionGroups;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.WrapLayout;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Editor of Auth success or failure rules as condition groups. Shared by the Auth Provider drawer and the Session
 * Handler (standalone live re-login) so both edit the same rule model the same way.
 *
 * <p>Each condition reads one thing (status, a header, the body, a JSON path, the whole response, the body length or
 * an extracted variable) and compares it with an operator. A condition alone in its card matches on its own (stored
 * group 0); conditions sharing a card must all match (stored group 1-20). Rules saved before operators existed are
 * shown in the new form, keep their meaning, and are saved back untouched unless edited.</p>
 */
public final class AuthOutcomeRulesTable extends JPanel {
    private final boolean success;
    private final boolean showScope;
    private final ConditionGroups<Row> groups;
    private final List<Runnable> listeners = new ArrayList<>();
    private boolean editable = true;

    /**
     * Creates the editor without the "Applies to" choice.
     *
     * @param title rule kind (kept for callers; sections name the editor)
     * @param rules initial {@link AuthSuccessRule}s or {@link AuthFailureRule}s
     * @param success true for success rules (new rows default to 200), false for failure rules
     */
    public AuthOutcomeRulesTable(String title, List<?> rules, boolean success) {
        this(title, rules, success, false);
    }

    /**
     * Creates the editor.
     *
     * @param showScope show "Applies to" (Auth Provider failure rules: auth flow, target responses or both)
     */
    public AuthOutcomeRulesTable(String title, List<?> rules, boolean success, boolean showScope) {
        super(new BorderLayout());
        this.success = success;
        this.showScope = showScope;
        groups = new ConditionGroups<>(Row::group, Row::withGroup, this::rowEditor, () -> AuthOutcomeRows.blank(success))
                .loneGroup(0)
                .maxGroups(AuthRuleOptions.MAX_GROUP)
                .caption(success ? "Success when any card matches · all conditions in a card must match"
                        : "Matches when any card matches · all conditions in a card must match")
                .presets(presets(success));
        groups.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        groups.addChangeListener(rows -> List.copyOf(listeners).forEach(Runnable::run));
        JScrollPane scroll = new JScrollPane(groups);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        setRules(rules);
    }

    /** Replaces the muted line above the cards. */
    public AuthOutcomeRulesTable caption(String caption) {
        groups.caption(caption);
        applyEditable();
        return this;
    }

    /**
     * Calls {@code listener} after every user edit, add or removal (not after {@link #setRules}).
     *
     * @param listener change callback
     */
    public void addChangeListener(Runnable listener) {
        listeners.add(listener);
    }

    /** The rows as success rules, including a value still being typed; blank rows are skipped. */
    public List<AuthSuccessRule> successRules() {
        return groups.getRows().stream().filter(row -> !AuthOutcomeRows.blank(row)).map(AuthOutcomeRows::toSuccess).toList();
    }

    /** The rows as failure rules, including a value still being typed; blank rows are skipped. */
    public List<AuthFailureRule> failureRules() {
        return groups.getRows().stream().filter(row -> !AuthOutcomeRows.blank(row))
                .map(row -> AuthOutcomeRows.toFailure(row, success)).toList();
    }

    /** Number of rules (badges). */
    public int ruleCount() {
        return (int) groups.getRows().stream().filter(row -> !AuthOutcomeRows.blank(row)).count();
    }

    /**
     * Replaces all rows without notifying change listeners. Rules saved before operators existed are shown in the
     * current form (HEADER_EXISTS → HEADER exists, BODY_CONTAINS → BODY contains, ...) with the same meaning.
     *
     * @param rules {@link AuthSuccessRule}s or {@link AuthFailureRule}s
     */
    public void setRules(List<?> rules) {
        List<Row> rows = new ArrayList<>();
        if (rules != null) {
            for (Object rule : rules) {
                Row row = AuthOutcomeRows.of(rule);
                if (row != null) rows.add(row);
            }
        }
        groups.setRows(rows);
        applyEditable();
    }

    /** Values are committed as they are typed; kept for callers that end edits before saving. */
    public void stopEditing() {
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        editable = enabled;
        applyEditable();
    }

    /** Removes every row; change listeners fire once. */
    void clearAllRows() {
        if (!editable) return;
        groups.setRows(List.of());
        List.copyOf(listeners).forEach(Runnable::run);
    }

    private void applyEditable() {
        setTree(groups, editable);
    }

    private static void setTree(Container root, boolean enabled) {
        for (Component child : root.getComponents()) {
            if (child instanceof RowEditor editor) {
                editor.setEditable(enabled);
                continue;
            }
            child.setEnabled(enabled);
            if (child instanceof Container container) setTree(container, enabled);
        }
    }

    private static List<ConditionGroups.Preset<Row>> presets(boolean success) {
        if (success) {
            return List.of(
                    new ConditionGroups.Preset<>("Status 200", () -> List.of(AuthOutcomeRows.preset(true,
                            AuthRuleType.STATUS_CODE, "", StepConditionOperator.EQUALS, "200"))),
                    new ConditionGroups.Preset<>("Any 2xx status", () -> List.of(AuthOutcomeRows.preset(true,
                            AuthRuleType.STATUS_CODE, "", StepConditionOperator.MATCHES_REGEX, "^2\\d\\d$"))));
        }
        return List.of(
                new ConditionGroups.Preset<>("Status 401", () -> List.of(AuthOutcomeRows.preset(false,
                        AuthRuleType.STATUS_CODE, "", StepConditionOperator.EQUALS, "401"))),
                // 403 is opt-in: on most apps it is a correct denial, which would then re-login, resend and be a "dead session".
                new ConditionGroups.Preset<>("Status 401 or 403 (only if 403 means an expired session)", () -> List.of(
                        AuthOutcomeRows.preset(false, AuthRuleType.STATUS_CODE, "", StepConditionOperator.IN, "401,403"))),
                new ConditionGroups.Preset<>("WWW-Authenticate header present", () -> List.of(AuthOutcomeRows.preset(false,
                        AuthRuleType.HEADER, "WWW-Authenticate", StepConditionOperator.EXISTS, ""))),
                new ConditionGroups.Preset<>("Redirect to a login page", () -> List.of(
                        AuthOutcomeRows.preset(false, AuthRuleType.STATUS_CODE, "", StepConditionOperator.IN, "301,302,303,307"),
                        AuthOutcomeRows.preset(false, AuthRuleType.HEADER, "Location", StepConditionOperator.CONTAINS, "login"))));
    }

    private JComponent rowEditor(Row row, Consumer<Row> edited) {
        RowEditor editor = new RowEditor(row, edited);
        editor.setEditable(editable);
        return editor;
    }

    /** One condition: On · Type · Selector · Operator · Value · NOT · Aa · Applies to. */
    private final class RowEditor extends JPanel {
        private final Consumer<Row> edited;
        private Row row;
        private final JCheckBox on = new dev.nquangit.corestra.ui.component.SwitchBox();
        private final JComboBox<AuthRuleType> type = EnumLabels.combo(AuthOutcomeRows.TYPES);
        private final JTextField selector = new JTextField(14);
        private final JComboBox<StepConditionOperator> operator = EnumLabels.combo(StepConditionOperator.values());
        private final JTextField value = new JTextField(14);
        private final ChipField list = ChipField.free("Type a value, then Enter or comma").splitOnWhitespace(true);
        private final JToggleButton negate = new JToggleButton("NOT");
        private final JToggleButton caseSensitive = new JToggleButton("Aa"); // stored the other way round, as ignoreCase
        private final JComboBox<AuthRuleScope> scope = EnumLabels.combo(AuthRuleScope.values());
        private boolean updating;
        private boolean canEdit = true;

        RowEditor(Row initial, Consumer<Row> edited) {
            super(new WrapLayout(WrapLayout.LEFT, 4, 1));
            this.row = initial;
            this.edited = edited;
            setOpaque(false);
            on.setOpaque(false);
            on.setToolTipText("Enabled");
            on.getAccessibleContext().setAccessibleName("Enabled");
            selector.getAccessibleContext().setAccessibleName("Selector");
            value.getAccessibleContext().setAccessibleName("Value");
            negate.setToolTipText("NOT: the condition matches when the comparison is false");
            caseSensitive.setToolTipText("Compare case-sensitively (text and regex ignore case otherwise)");
            scope.setToolTipText("ANY = the auth flow's response and target/live responses; AUTH_FLOW or TARGET = only those");
            negate.setMargin(new java.awt.Insets(1, 4, 1, 4));
            caseSensitive.setMargin(new java.awt.Insets(1, 4, 1, 4));
            add(on);
            add(type);
            add(selector);
            add(operator);
            add(value);
            add(list);
            add(negate);
            add(caseSensitive);
            if (showScope) add(scope);
            show(initial.cells());

            on.addActionListener(e -> fire(cells(c -> c)));
            type.addActionListener(e -> {
                if (updating) return;
                Cells next = AuthOutcomeRows.withType(this.row.cells(), (AuthRuleType) type.getSelectedItem(), success);
                show(next);
                fire(next);
            });
            operator.addActionListener(e -> {
                if (updating) return;
                // Keep the value across the text field / IN-list switch (the old editor holds it).
                String kept = this.row.cells().value();
                Cells next = cells(c -> new Cells(c.enabled(), c.group(), c.type(), c.selector(), c.operator(), kept,
                        c.negate(), c.ignoreCase(), c.appliesTo()));
                show(next);
                fire(next);
            });
            negate.addActionListener(e -> fire(cells(c -> c)));
            caseSensitive.addActionListener(e -> fire(cells(c -> c)));
            scope.addActionListener(e -> fire(cells(c -> c)));
            list.addChangeListener(values -> fire(cells(c -> c)));
            DocumentListener typing = new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { fire(cells(c -> c)); }
                @Override public void removeUpdate(DocumentEvent e) { fire(cells(c -> c)); }
                @Override public void changedUpdate(DocumentEvent e) { }
            };
            selector.getDocument().addDocumentListener(typing);
            value.getDocument().addDocumentListener(typing);
        }

        /** The cells currently shown, passed through {@code adjust}. */
        private Cells cells(java.util.function.UnaryOperator<Cells> adjust) {
            StepConditionOperator op = (StepConditionOperator) operator.getSelectedItem();
            String shownValue = op == StepConditionOperator.IN ? String.join(",", list.getValues()) : value.getText();
            AuthRuleType t = (AuthRuleType) type.getSelectedItem();
            return adjust.apply(new Cells(on.isSelected(), row.cells().group(), t, selector.getText(), op, shownValue,
                    negate.isSelected(), !caseSensitive.isSelected(), (AuthRuleScope) scope.getSelectedItem()));
        }

        private void fire(Cells next) {
            if (updating) return;
            row = row.withCells(next);
            edited.accept(row);
        }

        /** Shows {@code c}: selector only where the type reads one, value only where the operator needs one. */
        private void show(Cells c) {
            updating = true;
            try {
                on.setSelected(c.enabled());
                type.setSelectedItem(c.type());
                operator.setSelectedItem(c.operator());
                if (!selector.getText().equals(c.selector())) selector.setText(c.selector());
                boolean inList = c.operator() == StepConditionOperator.IN;
                if (inList) {
                    list.setValues(Arrays.stream(c.value().split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList());
                } else if (!value.getText().equals(c.value())) {
                    value.setText(c.value());
                }
                negate.setSelected(c.negate());
                caseSensitive.setSelected(!c.ignoreCase());
                scope.setSelectedItem(c.appliesTo());
                boolean usesSelector = AuthRuleMatcher.usesSelector(c.type());
                selector.setVisible(usesSelector);
                selector.setToolTipText(Tooltips.text(switch (c.type()) {
                    case HEADER -> "Response header name, for example WWW-Authenticate";
                    case JSON_PATH -> "JSON path in the response body, for example $.data.token or $.errors[?(@.code=='EXPIRED')]";
                    case VARIABLE -> "Variable the auth flow extracted, for example auth.accessToken (auth. is optional)";
                    default -> null;
                }));
                value.setVisible(c.operator().needsValue() && !inList);
                list.setVisible(inList);
                value.setToolTipText(Tooltips.text(switch (c.operator()) {
                    case MATCHES_REGEX -> "Regular expression (found anywhere), for example ^2\\d\\d$";
                    case NUMERIC_GT, NUMERIC_GTE, NUMERIC_LT, NUMERIC_LTE -> "Number";
                    default -> c.type() == AuthRuleType.STATUS_CODE
                            ? "HTTP status code, for example " + (success ? "200" : "401") : "Text to compare";
                }));
                setEditable(canEdit);
            } finally {
                updating = false;
            }
            revalidate();
            repaint();
        }

        void setEditable(boolean enabled) {
            canEdit = enabled;
            for (Component c : List.of(on, type, selector, operator, value, list, negate, scope)) c.setEnabled(enabled);
            StepConditionOperator op = (StepConditionOperator) operator.getSelectedItem();
            caseSensitive.setEnabled(enabled);
            caseSensitive.setVisible(op != null && AuthOutcomeRows.textual(op)); // no meaning for a number, as in Global Retry
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }
}
