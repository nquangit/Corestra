package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.ConditionValueSource;
import dev.nquangit.corestra.flow.control.StepAction;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepCondition;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.flow.control.StepConditionSource;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.ThemeBorder;
import dev.nquangit.corestra.ui.component.ThemeChanges;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WidthTrackingPanel;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.ScrollPaneConstants;
import javax.swing.SpinnerNumberModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The inline If/Then rule editor of {@link ConditionActionPanel}: header "← If/Then · name" with Cancel and Save, then
 * Name, the "When" conditions as compact cards (All / Any) and the "Then" actions as one-line cards. Built to fit a
 * 420 px drawer: vertical scrolling only, small preferred widths so no field is squeezed to nothing.
 */
final class ConditionActionEditorPage extends JPanel {

    final String flowId;
    final String stepId;
    /** The edited rule's id; null for a new rule. */
    final String ruleId;
    private final String id;
    private final JTextField name = new JTextField(8);
    private final JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled");
    private final SegmentedControl<ConditionMatchPolicy> matchPolicy = new SegmentedControl<ConditionMatchPolicy>()
            .addSegment(ConditionMatchPolicy.ALL, "All", "Every enabled condition must match (AND)")
            .addSegment(ConditionMatchPolicy.ANY, "Any", "At least one enabled condition matches (OR)");
    private final List<FlowOption> flowOptions;
    private final List<ConditionCard> conditionCards = new ArrayList<>();
    private final List<ActionCard> actionCards = new ArrayList<>();
    private final JPanel conditionList = column();
    private final JPanel actionList = column();
    private final WrappedText error = new WrappedText("", 200);
    private final JPanel content = new WidthTrackingPanel(new BorderLayout());
    private final List<String> baseline;

    ConditionActionEditorPage(String flowId, String stepId, StepConditionActionRule initial, List<FlowDefinition> flows,
                              Runnable onCancel, Runnable onSave) {
        super(new BorderLayout());
        this.flowId = flowId;
        this.stepId = stepId;
        this.ruleId = initial == null ? null : initial.id();
        this.id = initial == null ? UUID.randomUUID().toString() : initial.id();
        this.flowOptions = flowOptions(flows);
        setName("conditionActionEditorPage");
        name.setText(initial == null ? "New Condition Action Rule" : initial.name());
        name.setName("ifThenName");
        enabled.setSelected(initial == null || initial.enabled());
        matchPolicy.setSelected(initial == null ? ConditionMatchPolicy.ALL : initial.matchPolicy());
        matchPolicy.setToolTipText(Tooltips.text("For HTTP 403 or 429 use one Response status IN 403,429 condition, or two equals conditions with Any."));
        if (initial != null) {
            initial.conditions().forEach(condition -> conditionCards.add(new ConditionCard(condition)));
            initial.actions().forEach(action -> actionCards.add(new ActionCard(action)));
        }

        add(header(initial, onCancel, onSave), BorderLayout.NORTH);
        JPanel body = column();
        body.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        body.add(nameRow());
        body.add(sectionHeader("When", matchPolicy));
        body.add(conditionList);
        body.add(link("+ Add condition", this::addCondition));
        body.add(sectionHeader("Then, top to bottom", null));
        body.add(actionList);
        body.add(link("+ Add action", this::addAction));
        error.setName("ifThenError");
        error.setOpaque(false);
        ThemeChanges.foreground(error, () -> UiPalette.Tone.BAD.foreground());
        error.setVisible(false);
        body.add(row(error));
        content.add(body, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        rebuild();
        baseline = state();
    }

    private JPanel header(StepConditionActionRule initial, Runnable onCancel, Runnable onSave) {
        StyledButton back = StyledButton.ghost("← If/Then");
        back.setToolTipText("Back to the rule list (asks first when there are unsaved changes)");
        back.addActionListener(event -> onCancel.run());
        JLabel title = new JLabel("· " + (initial == null ? "New rule" : ChooserPopup.clip(initial.name(), 28)));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        left.setOpaque(false);
        left.add(back);
        left.add(title);
        StyledButton cancel = StyledButton.neutral("Cancel");
        cancel.addActionListener(event -> onCancel.run());
        StyledButton save = StyledButton.neutral("Save"); // Run flow is the orange one on this screen
        save.setName("ifThenSave");
        save.addActionListener(event -> onSave.run());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        right.setOpaque(false);
        right.add(cancel);
        right.add(save);
        JPanel header = new JPanel(new BorderLayout());
        header.setBorder(BorderFactory.createEmptyBorder(4, 2, 2, 6));
        header.add(left, BorderLayout.CENTER);
        header.add(right, BorderLayout.EAST);
        return header;
    }

    private JPanel nameRow() {
        JPanel row = new JPanel(new GridBagLayout());
        row.add(new JLabel("Name"), cell(0, 0, 0, GridBagConstraints.NONE));
        row.add(name, cell(1, 0, 1, GridBagConstraints.HORIZONTAL));
        row.add(enabled, cell(2, 0, 0, GridBagConstraints.NONE));
        return row;
    }

    private static JPanel sectionHeader(String title, JComponent trailing) {
        JLabel label = new JLabel(title);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setBorder(BorderFactory.createEmptyBorder(10, 0, 4, 0));
        row.add(label, BorderLayout.WEST);
        if (trailing != null) {
            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            right.add(trailing);
            row.add(right, BorderLayout.EAST);
        }
        return row;
    }

    private static JPanel link(String text, Runnable action) {
        StyledButton button = StyledButton.ghost(text);
        button.addActionListener(event -> action.run());
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
        row.add(button);
        return row;
    }

    // ---- Lists -------------------------------------------------------------------------------------------------

    void addCondition() {
        conditionCards.add(new ConditionCard(new StepCondition(UUID.randomUUID().toString(), "Status", true,
                StepConditionSource.RESPONSE_STATUS, "", StepConditionOperator.EQUALS, ConditionValueSource.STATIC, "200", false, false)));
        rebuild();
        conditionCards.getLast().source.requestFocusInWindow();
    }

    void addAction() {
        actionCards.add(new ActionCard(new StepAction(UUID.randomUUID().toString(), actionName(StepActionType.BREAK_FLOW), true,
                StepActionType.BREAK_FLOW, Map.of())));
        rebuild();
        actionCards.getLast().type.requestFocusInWindow();
    }

    List<ConditionCard> conditionCards() {
        return List.copyOf(conditionCards);
    }

    List<ActionCard> actionCards() {
        return List.copyOf(actionCards);
    }

    JTextField nameField() {
        return name;
    }

    private void rebuild() {
        fill(conditionList, conditionCards, "No conditions: the actions always run.");
        fill(actionList, actionCards, "No actions.");
        content.revalidate();
        content.repaint();
    }

    private static void fill(JPanel list, List<? extends JPanel> cards, String empty) {
        list.removeAll();
        if (cards.isEmpty()) {
            JLabel hint = new JLabel(empty);
            ThemeChanges.foreground(hint, UiPalette::muted);
            list.add(row(hint));
        }
        for (JPanel card : cards) {
            list.add(card);
            list.add(javax.swing.Box.createVerticalStrut(4));
        }
    }

    private <T> void moveCard(List<T> cards, T card, int direction) {
        int index = cards.indexOf(card);
        int target = index + direction;
        if (index < 0 || target < 0 || target >= cards.size()) return;
        cards.add(target, cards.remove(index));
        rebuild();
    }

    private void showMenu(JComponent anchor, List<MenuGroup.Entry> entries) {
        MenuGroup.popup(entries).show(anchor, 0, anchor.getHeight());
    }

    private static MenuGroup.Entry entry(MenuGroup group, String label, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(event -> action.run());
        return new MenuGroup.Entry(group, item);
    }

    // ---- Save --------------------------------------------------------------------------------------------------

    /** The rule as edited, or empty after showing why it cannot be saved (under the offending card, else at the bottom). */
    Optional<StepConditionActionRule> validated() {
        clearErrors();
        String trimmedName = name.getText().strip();
        if (trimmedName.isBlank()) return fail("Rule name must not be blank");
        List<StepCondition> conditions = conditionCards.stream().map(ConditionCard::condition).toList();
        if (enabled.isSelected()) {
            try {
                validateConditions(matchPolicy.getSelected(), conditions);
            } catch (ConditionProblem problem) {
                for (ConditionCard card : conditionCards) if (card.id.equals(problem.conditionId)) card.showError(problem.getMessage());
                return Optional.empty();
            } catch (IllegalArgumentException problem) {
                return fail(problem.getMessage());
            }
        }
        List<StepAction> actions = new ArrayList<>();
        for (ActionCard card : actionCards) {
            try {
                actions.add(card.action());
            } catch (IllegalArgumentException problem) {
                card.showError(problem.getMessage());
                return Optional.empty();
            }
        }
        return Optional.of(new StepConditionActionRule(id, trimmedName, enabled.isSelected(), matchPolicy.getSelected(), conditions, actions));
    }

    private Optional<StepConditionActionRule> fail(String message) {
        showError(message);
        return Optional.empty();
    }

    /** Shows {@code message} at the bottom of the page. */
    void showError(String message) {
        error.setText(message);
        error.setVisible(true);
        content.revalidate();
        content.repaint();
    }

    /** Every error shown on the page, bottom line last; empty when none. */
    String errorText() {
        List<String> shown = new ArrayList<>();
        conditionCards.stream().filter(card -> card.error.isVisible()).forEach(card -> shown.add(card.error.getText()));
        actionCards.stream().filter(card -> card.error.isVisible()).forEach(card -> shown.add(card.error.getText()));
        if (error.isVisible()) shown.add(error.getText());
        return String.join("\n", shown);
    }

    private void clearErrors() {
        error.setVisible(false);
        conditionCards.forEach(card -> card.error.setVisible(false));
        actionCards.forEach(card -> card.error.setVisible(false));
    }

    /** Whether anything differs from when the page opened. */
    boolean dirty() {
        return !state().equals(baseline);
    }

    private List<String> state() {
        List<String> values = new ArrayList<>(RuleEditorPage.state(content));
        conditionCards.forEach(card -> values.add(card.id + "=" + card.on));
        actionCards.forEach(card -> values.add(card.id + "=" + card.on));
        return values;
    }

    void focusFirstField() {
        name.requestFocusInWindow();
    }

    // ---- Cards -------------------------------------------------------------------------------------------------

    /** Bordered card; a disabled one is muted (inputs off, ⋮ stays usable). */
    private abstract static class Card extends JPanel {
        final String id;
        boolean on;
        final WrappedText error = new WrappedText("", 200);
        final StyledButton more = StyledButton.icon("⋮", "More: enable / disable, duplicate, move, remove");

        Card(String id, boolean on) {
            super(new GridBagLayout());
            this.id = id;
            this.on = on;
            error.setOpaque(false);
            error.setVisible(false);
            ThemeChanges.foreground(error, () -> UiPalette.Tone.BAD.foreground());
        }

        void showError(String message) {
            error.setText(message);
            error.setVisible(true);
            revalidate();
        }

        void toggle() {
            on = !on;
            paintState();
        }

        void paintState() {
            setBorder(BorderFactory.createCompoundBorder(
                    new ThemeBorder(1, 1, 1, 1, on ? UiPalette::line : UiPalette::hairline),
                    BorderFactory.createEmptyBorder(3, 5, 3, 3)));
            for (Component child : getComponents()) {
                if (child != more && child != error) child.setEnabled(on);
            }
            setToolTipText(on ? null : "Off: skipped when the rule runs");
        }
    }

    final class ConditionCard extends Card {
        final JComboBox<StepConditionSource> source = combo(StepConditionSource.values(), 170);
        final JTextField selector = new JTextField(4);
        final JComboBox<StepConditionOperator> operator = combo(StepConditionOperator.values(), 110);
        final JComboBox<ConditionValueSource> valueSource = combo(ConditionValueSource.values(), 80);
        final JTextField expected = new JTextField(3);
        final JToggleButton caseSensitive = toggleButton("Aa", "Case-sensitive comparison");
        final JToggleButton negate = toggleButton("¬", "Negate: the condition matches when the comparison does not");

        ConditionCard(StepCondition condition) {
            super(condition.id(), condition.enabled());
            source.setSelectedItem(condition.source());
            selector.setText(condition.selector());
            operator.setSelectedItem(condition.operator());
            valueSource.setSelectedItem(condition.expectedValueSource());
            expected.setText(condition.expectedValue());
            caseSensitive.setSelected(condition.caseSensitive());
            negate.setSelected(condition.negate());
            source.setToolTipText(Tooltips.text("EXECUTION_FAILURE / EQUALS / true matches failed execution, not HTTP 403/429. "
                    + "FAILURE_TYPE: TIMEOUT, CONNECTION_ERROR, CONNECTION_REFUSED, DNS_ERROR, TLS_ERROR, NO_RESPONSE, "
                    + "TRANSPORT_ERROR (IN for a list). RESPONSE_STATUS / NOT_EXISTS = no HTTP response."));
            valueSource.setToolTipText("Static compares with the value as typed; Variable reads the variable named in it");
            add(source, cell(0, 0, 0, GridBagConstraints.HORIZONTAL, 3));
            add(selector, cell(3, 0, 1, GridBagConstraints.HORIZONTAL, 4));
            add(operator, cell(0, 1, 0, GridBagConstraints.HORIZONTAL));
            add(valueSource, cell(1, 1, 0, GridBagConstraints.HORIZONTAL));
            add(expected, cell(2, 1, 1, GridBagConstraints.HORIZONTAL, 2));
            add(caseSensitive, cell(4, 1, 0, GridBagConstraints.NONE));
            add(negate, cell(5, 1, 0, GridBagConstraints.NONE));
            add(more, cell(6, 1, 0, GridBagConstraints.NONE));
            add(error, cell(0, 2, 1, GridBagConstraints.HORIZONTAL, 7));
            source.addActionListener(event -> follow());
            operator.addActionListener(event -> follow());
            valueSource.addActionListener(event -> follow());
            more.addActionListener(event -> showMenu(more, List.of(
                    entry(MenuGroup.EDIT, on ? "Disable" : "Enable", this::toggle),
                    entry(MenuGroup.CREATE, "Duplicate", () -> {
                        StepCondition copy = condition();
                        conditionCards.add(conditionCards.indexOf(this) + 1, new ConditionCard(new StepCondition(UUID.randomUUID().toString(),
                                copy.name(), copy.enabled(), copy.source(), copy.selector(), copy.operator(),
                                copy.expectedValueSource(), copy.expectedValue(), copy.caseSensitive(), copy.negate())));
                        rebuild();
                    }),
                    entry(MenuGroup.EDIT, "Move up", () -> moveCard(conditionCards, this, -1)),
                    entry(MenuGroup.EDIT, "Move down", () -> moveCard(conditionCards, this, 1)),
                    entry(MenuGroup.DELETE, "Remove", () -> { conditionCards.remove(this); rebuild(); }))));
            follow();
            paintState();
        }

        private StepConditionSource sourceValue() {
            return (StepConditionSource) Objects.requireNonNullElse(source.getSelectedItem(), StepConditionSource.RESPONSE_STATUS);
        }

        private StepConditionOperator operatorValue() {
            return (StepConditionOperator) Objects.requireNonNullElse(operator.getSelectedItem(), StepConditionOperator.EQUALS);
        }

        private ConditionValueSource valueSourceValue() {
            return (ConditionValueSource) Objects.requireNonNullElse(valueSource.getSelectedItem(), ConditionValueSource.STATIC);
        }

        /** Selector only for named lookups; value and Case only where the operator compares (Case not for regex/numbers). */
        private void follow() {
            StepConditionOperator op = operatorValue();
            boolean usesSelector = sourceValue().usesSelector();
            boolean needsValue = op.needsValue();
            boolean usesCase = needsValue && !op.isNumeric() && op != StepConditionOperator.MATCHES_REGEX;
            if (!usesSelector) selector.setText("");
            if (!needsValue) { valueSource.setSelectedItem(ConditionValueSource.STATIC); expected.setText(""); }
            if (!usesCase) caseSensitive.setSelected(false);
            selector.setVisible(usesSelector);
            valueSource.setVisible(needsValue);
            expected.setVisible(needsValue);
            caseSensitive.setVisible(usesCase);
            selector.putClientProperty("JTextField.placeholderText", switch (sourceValue()) {
                case RESPONSE_HEADER, REQUEST_HEADER -> "Header name";
                case RESPONSE_FORM_FIELD, REQUEST_FORM_FIELD -> "Form field name";
                case VARIABLE -> "Variable name";
                default -> "JSON path, e.g. data.status";
            });
            expected.putClientProperty("JTextField.placeholderText", valueSourceValue() == ConditionValueSource.VARIABLE
                    ? "Variable name" : switch (op) {
                case IN -> "403,429";
                case MATCHES_REGEX -> "Regular expression";
                case NUMERIC_GT, NUMERIC_GTE, NUMERIC_LT, NUMERIC_LTE -> "Number";
                default -> "Value";
            });
            revalidate();
            repaint();
        }

        StepCondition condition() {
            StepConditionSource src = sourceValue();
            String sel = selector.getText().strip();
            StepConditionOperator op = operatorValue();
            return new StepCondition(id, conditionName(src, sel, op), on, src, sel, op, valueSourceValue(),
                    expected.getText().strip(), caseSensitive.isSelected(), negate.isSelected());
        }
    }

    final class ActionCard extends Card {
        final StepAction original;
        final JComboBox<StepActionType> type = combo(StepActionType.values(), 150);
        final JSpinner seconds = spinner(FlowEngine.MAX_SLEEP_SECONDS,
                "Seconds to wait (0–" + FlowEngine.MAX_SLEEP_SECONDS + "). Actions run top to bottom: place Sleep before Retry.");
        final JSpinner retries = spinner(FlowEngine.MAX_RETRY_LIMIT, "Additional attempts (0–" + FlowEngine.MAX_RETRY_LIMIT
                + ", default " + FlowEngine.DEFAULT_RETRY_LIMIT + "). Exhausted retries stop the flow.");
        final JComboBox<FlowOption> flow;
        private final JLabel unit = new JLabel();
        private StepActionType shownType;

        ActionCard(StepAction action) {
            super(action.id(), action.enabled());
            this.original = action;
            List<FlowOption> options = new ArrayList<>(flowOptions);
            String flowId = action.type() == StepActionType.TRIGGER_FLOW ? action.parameters().getOrDefault("flowId", "") : "";
            // A deleted target keeps its id so saving does not retarget it.
            if (!flowId.isBlank() && options.stream().noneMatch(option -> option.id().equals(flowId))) {
                options.add(new FlowOption(flowId, "(missing flow)"));
            }
            flow = combo(options.toArray(FlowOption[]::new), 400);
            flow.setToolTipText("Flow to run");
            type.setSelectedItem(action.type());
            shownType = action.type();
            seconds.setValue(number(action.parameters().get("seconds"), 1, FlowEngine.MAX_SLEEP_SECONDS));
            retries.setValue(number(action.parameters().get("maxAttempts"), FlowEngine.DEFAULT_RETRY_LIMIT, FlowEngine.MAX_RETRY_LIMIT));
            options.stream().filter(option -> option.id().equals(flowId)).findFirst().ifPresent(flow::setSelectedItem);
            add(type, cell(0, 0, 0, GridBagConstraints.HORIZONTAL));
            add(seconds, cell(1, 0, 0, GridBagConstraints.NONE));
            add(retries, cell(2, 0, 0, GridBagConstraints.NONE));
            add(flow, cell(3, 0, 1, GridBagConstraints.HORIZONTAL));
            add(unit, cell(4, 0, 0, GridBagConstraints.NONE));
            JPanel filler = new JPanel();
            filler.setOpaque(false);
            filler.setPreferredSize(new Dimension(0, 0));
            add(filler, cell(5, 0, 0.001, GridBagConstraints.HORIZONTAL));
            add(more, cell(6, 0, 0, GridBagConstraints.NONE));
            add(error, cell(0, 1, 1, GridBagConstraints.HORIZONTAL, 7));
            type.addActionListener(event -> follow());
            more.addActionListener(event -> showMenu(more, List.of(
                    entry(MenuGroup.EDIT, on ? "Disable" : "Enable", this::toggle),
                    entry(MenuGroup.CREATE, "Duplicate", () -> {
                        StepAction copy;
                        try {
                            copy = action();
                        } catch (IllegalArgumentException invalid) { showError(invalid.getMessage()); return; }
                        actionCards.add(actionCards.indexOf(this) + 1, new ActionCard(new StepAction(UUID.randomUUID().toString(),
                                copy.name(), copy.enabled(), copy.type(), copy.parameters())));
                        rebuild();
                    }),
                    entry(MenuGroup.EDIT, "Move up", () -> moveCard(actionCards, this, -1)),
                    entry(MenuGroup.EDIT, "Move down", () -> moveCard(actionCards, this, 1)),
                    entry(MenuGroup.DELETE, "Remove", () -> { actionCards.remove(this); rebuild(); }))));
            follow();
            paintState();
        }

        private StepActionType typeValue() {
            return (StepActionType) Objects.requireNonNullElse(type.getSelectedItem(), StepActionType.BREAK_FLOW);
        }

        /** Shows the parameter control of the type; a type change starts from that type's default. */
        private void follow() {
            StepActionType current = typeValue();
            if (current != shownType) {
                seconds.setValue(1);
                retries.setValue(FlowEngine.DEFAULT_RETRY_LIMIT);
                if (flow.getItemCount() > 0) flow.setSelectedIndex(0);
                shownType = current;
            }
            seconds.setVisible(current == StepActionType.SLEEP);
            retries.setVisible(current == StepActionType.RETRY_CURRENT_STEP || current == StepActionType.RETRY_FLOW_FROM_START);
            flow.setVisible(current == StepActionType.TRIGGER_FLOW);
            unit.setText(switch (current) {
                case SLEEP -> "s";
                case RETRY_CURRENT_STEP, RETRY_FLOW_FROM_START -> "retries max";
                case TRIGGER_FLOW -> flow.getItemCount() == 0 ? "no other flow" : "";
                case BREAK_FLOW -> "";
            });
            revalidate();
            repaint();
        }

        StepAction action() {
            StepActionType current = typeValue();
            Object value = switch (current) {
                case SLEEP -> RuleEditorPage.typedNumber(seconds, rangeProblem("Sleep seconds", FlowEngine.MAX_SLEEP_SECONDS));
                case RETRY_CURRENT_STEP, RETRY_FLOW_FROM_START ->
                        RuleEditorPage.typedNumber(retries, rangeProblem("Additional retry attempts", FlowEngine.MAX_RETRY_LIMIT));
                case TRIGGER_FLOW -> flow.getSelectedItem();
                case BREAK_FLOW -> "";
            };
            Map<String, String> parameters = new LinkedHashMap<>();
            boolean sameType = original.type() == current;
            if (sameType) parameters.putAll(original.parameters());
            parameters.putAll(parametersFor(current, value));
            return new StepAction(id, sameType ? original.name() : actionName(current), on, current, parameters);
        }
    }

    // ---- Small widgets -----------------------------------------------------------------------------------------

    /** A combo capped at {@code maxWidth} and allowed to shrink, so GridBag never drops to minimum sizes. */
    private static <E> JComboBox<E> combo(E[] values, int maxWidth) {
        JComboBox<E> combo = new JComboBox<>(values) {
            @Override public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                return new Dimension(Math.min(size.width, maxWidth), size.height);
            }

            @Override public Dimension getMinimumSize() {
                return new Dimension(48, super.getMinimumSize().height);
            }
        };
        EnumLabels.install(combo);
        return combo;
    }

    private static JSpinner spinner(long maximum, String tooltip) {
        JSpinner spinner = RuleEditorPage.keepsTyped(new JSpinner(new SpinnerNumberModel(0, 0, (int) maximum, 1)));
        spinner.setToolTipText(Tooltips.text(tooltip));
        return spinner;
    }

    private static int number(String text, int fallback, long maximum) {
        try {
            return (int) Math.max(0, Math.min(maximum, Long.parseLong(Objects.toString(text, "").strip())));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static JToggleButton toggleButton(String text, String tooltip) {
        JToggleButton button = new JToggleButton(text);
        button.setMargin(new Insets(1, 4, 1, 4));
        button.setFocusPainted(false);
        button.setToolTipText(tooltip);
        button.getAccessibleContext().setAccessibleName(tooltip);
        return button;
    }

    private static JPanel column() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        return panel;
    }

    private static JPanel row(JComponent component) {
        JPanel row = new JPanel(new BorderLayout());
        row.add(component, BorderLayout.CENTER);
        return row;
    }

    private static GridBagConstraints cell(int x, int y, double weightX, int fill) {
        return cell(x, y, weightX, fill, 1);
    }

    private static GridBagConstraints cell(int x, int y, double weightX, int fill, int width) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = x;
        constraints.gridy = y;
        constraints.gridwidth = width;
        constraints.weightx = weightX;
        constraints.insets = new Insets(1, 1, 1, 3);
        constraints.anchor = GridBagConstraints.WEST;
        constraints.fill = fill;
        return constraints;
    }

    // ---- Rule logic (moved from the former dialog) -------------------------------------------------------------

    private static String conditionName(StepConditionSource source, String selector, StepConditionOperator operator) {
        String suffix = selector == null || selector.isBlank() ? "" : " " + selector.strip();
        return source + suffix + " " + operator;
    }

    static String actionName(StepActionType type) {
        return switch (type) {
            case BREAK_FLOW -> "Break flow";
            case SLEEP -> "Sleep";
            case RETRY_CURRENT_STEP -> "Retry current step";
            case RETRY_FLOW_FROM_START -> "Retry flow from start";
            case TRIGGER_FLOW -> "Trigger flow";
        };
    }

    static Map<String, String> parametersFor(StepActionType type, Object value) {
        String text = value instanceof FlowOption option
                ? option.id()
                : Objects.toString(value, "").strip();
        return switch (type) {
            case SLEEP -> Map.of("seconds", boundedInteger(text, FlowEngine.MAX_SLEEP_SECONDS, "Sleep seconds"));
            case RETRY_CURRENT_STEP, RETRY_FLOW_FROM_START -> Map.of("maxAttempts",
                    boundedInteger(text, FlowEngine.MAX_RETRY_LIMIT, "Additional retry attempts"));
            case TRIGGER_FLOW -> Map.of("flowId", text);
            case BREAK_FLOW -> Map.of();
        };
    }

    private static String boundedInteger(String text, long maximum, String label) {
        try {
            long value = Long.parseLong(text);
            if (value >= 0 && value <= maximum) return Long.toString(value);
        } catch (NumberFormatException ignored) { }
        throw new IllegalArgumentException(rangeProblem(label, maximum));
    }

    private static String rangeProblem(String label, long maximum) {
        return label + " must be a whole number between 0 and " + maximum;
    }

    /** A problem of one condition (shown under its card). */
    static final class ConditionProblem extends IllegalArgumentException {
        final String conditionId;

        ConditionProblem(String conditionId, String message) {
            super(message);
            this.conditionId = conditionId;
        }
    }

    static void validateConditions(ConditionMatchPolicy policy, List<StepCondition> conditions) {
        var statusEquals = new java.util.LinkedHashSet<String>();
        for (StepCondition condition : conditions) {
            if (!condition.enabled() || condition.source() != StepConditionSource.RESPONSE_STATUS
                    || condition.expectedValueSource() != ConditionValueSource.STATIC) continue;
            String expected = condition.expectedValue().strip();
            if (condition.operator() == StepConditionOperator.EQUALS) {
                if (expected.contains(",") || expected.contains("|")) {
                    throw new ConditionProblem(condition.id(), "Response status EQUALS accepts one code. For 403 or 429, use IN with 403,429, or separate EQUALS conditions with Match = ANY.");
                }
                if (!condition.negate() && expected.matches("[0-9]{3}")) statusEquals.add(expected);
            }
            if (condition.operator() == StepConditionOperator.IN && !expected.matches("[0-9]{3}(\\s*,\\s*[0-9]{3})*")) {
                throw new ConditionProblem(condition.id(), "Response status IN uses comma-separated codes, for example 403,429.");
            }
        }
        if (policy == ConditionMatchPolicy.ALL && statusEquals.size() > 1) {
            throw new IllegalArgumentException("ALL cannot match different response status codes at once (" + String.join(", ", statusEquals)
                    + "). Choose ANY, or use one IN condition with comma-separated codes.");
        }
    }

    private static List<FlowOption> flowOptions(List<FlowDefinition> flows) {
        List<FlowOption> options = new ArrayList<>();
        FlowLabels.flowLabels(flows).forEach((flowId, label) -> options.add(new FlowOption(flowId, label)));
        return List.copyOf(options);
    }

    record FlowOption(String id, String name) {
        @Override
        public String toString() {
            return name;
        }
    }
}
