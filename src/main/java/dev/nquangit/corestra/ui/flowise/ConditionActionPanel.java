package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepAction;
import dev.nquangit.corestra.flow.control.StepCondition;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.HotkeyBinder;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.TableHeaderBar;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UnsavedChanges;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Displays and edits post-step If/Then (condition &amp; action) rules for the selected flow step: one line per rule
 * ({@link ConditionActionText}), a check box toggles it, a pill shows what it did in the last run of the flow. Add and
 * edit swap the list for the inline {@link ConditionActionEditorPage}. The flow's ⚙ Flow settings If/Then rules follow
 * under "⚙ From flow settings", their check box applying or skipping them for this step.
 *
 * <p>{@link #forFlowSettings} edits those flow-wide rules instead (Flow settings › If/Then page).</p>
 */
public final class ConditionActionPanel extends JPanel implements UnsavedChanges {
    private static final String[] COLUMNS = {"Rule"};

    private final FlowWorkspaceController controller;
    /** True on the Flow settings page: the list holds the flow's shared rules, not a step's. */
    private final boolean flowSettings;
    private final dev.nquangit.corestra.ui.component.UndoSlot undo = new dev.nquangit.corestra.ui.component.UndoSlot();
    private final java.util.function.Consumer<StepConditionActionRule> excludeSteps;
    private final DefaultTableModel model;
    private final JTable table;
    private final TableHeaderBar bar;
    private final JPanel cards = new JPanel(new CardLayout());
    private ConditionActionEditorPage page;
    private Supplier<RuleEditSession.Leave> leaveAsker = this::askLeave;

    /**
     * Creates a condition/action editor panel.
     *
     * @param controller workspace controller
     */
    public ConditionActionPanel(FlowWorkspaceController controller) {
        this(controller, false, rule -> { });
    }

    /** The Flow settings page: the flow's shared rules; {@code excludeSteps} opens the steps checklist of a rule. */
    public static ConditionActionPanel forFlowSettings(FlowWorkspaceController controller,
                                                       java.util.function.Consumer<StepConditionActionRule> excludeSteps) {
        return new ConditionActionPanel(controller, true, Objects.requireNonNull(excludeSteps, "excludeSteps"));
    }

    private ConditionActionPanel(FlowWorkspaceController controller, boolean flowSettings,
                                 java.util.function.Consumer<StepConditionActionRule> excludeSteps) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.flowSettings = flowSettings;
        this.excludeSteps = excludeSteps;
        this.model = readOnlyModel();
        this.table = new JTable(model) {
            @Override public javax.swing.JToolTip createToolTip() {
                javax.swing.JToolTip tip = new dev.nquangit.corestra.ui.component.MultiLineToolTip();
                tip.setComponent(this);
                return tip;
            }

            @Override public String getToolTipText(java.awt.event.MouseEvent event) {
                int row = rowAtPoint(event.getPoint());
                return row < 0 ? null : tooltip(row);
            }
        };
        javax.swing.ToolTipManager.sharedInstance().registerComponent(table);
        RuleRowRenderer renderer = new RuleRowRenderer();
        table.setDefaultRenderer(Object.class, renderer);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setTableHeader(null);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setRowHeight(renderer.rowHeight(table));
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                if (row < 0 || !javax.swing.SwingUtilities.isLeftMouseButton(event) || event.getClickCount() != 1
                        || event.getX() > RuleRowRenderer.CHECK_WIDTH) return;
                table.setRowSelectionInterval(row, row);
                toggleRule();
                event.consume();
            }
        });
        RowActions actions = RowActions.on(table).add("Add rule", this::addRule).edit(this::editRule)
                .item("Duplicate", this::duplicateRule)
                .item("Enable / disable", this::toggleRule);
        if (flowSettings) {
            actions.item("Exclude steps…", () -> selectedOwn().ifPresent(excludeSteps))
                    .add("Enable all", () -> setAllEnabled(true)).group(dev.nquangit.corestra.ui.component.MenuGroup.EDIT)
                    .add("Disable all", () -> setAllEnabled(false)).group(dev.nquangit.corestra.ui.component.MenuGroup.EDIT);
        }
        bar = actions.item("Move up", dev.nquangit.corestra.actions.HotkeyAction.MOVE_UP, () -> moveRule(-1))
                .item("Move down", dev.nquangit.corestra.actions.HotkeyAction.MOVE_DOWN, () -> moveRule(1))
                .remove(this::removeRule)
                .add("Clear all", this::clearAllRules).group(dev.nquangit.corestra.ui.component.MenuGroup.DELETE).hiddenWhen(() -> own().isEmpty())
                .undo(undo).install().headerBar("If / Then · 0");
        bar.setToolTipText(Tooltips.text(flowSettings
                ? "Rules run after every step's response, after the step's own If/Then rules. Untick one in a step's If/Then "
                + "view (or Exclude steps…) to skip it there."
                : "Rules run after this step's response, top to bottom: retry, sleep, stop or run another flow. "
                + "Click the check box to turn one off; double-click edits."));
        JPanel content = new JPanel(new BorderLayout(0, 2));
        content.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
        content.add(bar, BorderLayout.NORTH);
        content.add(EmptyHint.wrap(table, flowSettings
                ? "No flow-wide If/Then rules (e.g. stop the flow on 401)."
                : "No If/Then rules: the flow continues after this step's response."), BorderLayout.CENTER);
        cards.add(content, "list");
        add(cards, BorderLayout.CENTER);
        cards.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "corestra.ifThenCancel");
        cards.getActionMap().put("corestra.ifThenCancel", pageAction(this::confirmLeaveEditor));
        HotkeyBinder.bind(cards, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.RULE_EDITOR_SAVE, "corestra.ifThenSave");
        cards.getActionMap().put("corestra.ifThenSave", pageAction(this::saveEditor));
        // Ask before another flow/step is shown, so an edit is never written to (or shown over) the wrong step.
        controller.addSelectionVeto((flow, step) -> {
            ConditionActionEditorPage current = page;
            if (current == null || (flow != null && flow.id().equals(current.flowId)
                    && (current.stepId == null || step != null && step.id().equals(current.stepId)))) {
                return true;
            }
            return confirmLeaveEditor();
        });
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    // ---- Inline editor page ------------------------------------------------------------------------------------

    @Override
    public boolean hasUnsavedChanges() {
        return page != null && page.dirty();
    }

    @Override
    public boolean confirmLeave() {
        return confirmLeaveEditor();
    }

    /** An action enabled only while the page is open, so the keys reach the list otherwise. */
    private javax.swing.Action pageAction(Runnable action) {
        return new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { if (page != null) action.run(); }
            @Override public boolean isEnabled() { return page != null; }
        };
    }

    private void openEditor(StepConditionActionRule rule) {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        if (flow == null || !flowSettings && step == null || !confirmLeaveEditor()) return;
        page = new ConditionActionEditorPage(flow.id(), flowSettings ? null : step.id(), rule, controller.flows(),
                this::confirmLeaveEditor, this::saveEditor);
        cards.add(page, "editor");
        ((CardLayout) cards.getLayout()).show(cards, "editor");
        cards.revalidate();
        page.focusFirstField();
    }

    /** Selects rule {@code row} of the list; for tests. */
    void selectRow(int row) {
        table.setRowSelectionInterval(row, row);
    }

    /** The open editor page, or null; for tests. */
    ConditionActionEditorPage editorPage() {
        return page;
    }

    /**
     * Validates the page and writes the rule to its own step (or the flow's settings), found again by id (a deleted rule
     * is added as new).
     */
    void saveEditor() {
        ConditionActionEditorPage current = page;
        if (current == null) return;
        Optional<StepConditionActionRule> saved = current.validated();
        if (saved.isEmpty()) return;
        StepConditionActionRule rule = saved.get();
        FlowDefinition flow = controller.flows().stream().filter(f -> f.id().equals(current.flowId)).findFirst().orElse(null);
        FlowStep step = flow == null || current.stepId == null ? null
                : flow.steps().stream().filter(s -> s.id().equals(current.stepId)).findFirst().orElse(null);
        if (flow == null || current.stepId != null && step == null) {
            current.showError("The request of this rule was deleted while you were editing it.");
            return;
        }
        List<StepConditionActionRule> rules = new ArrayList<>(step == null
                ? flow.rules().sharedConditionActionRules() : step.conditionActionRules());
        int index = -1;
        for (int i = 0; i < rules.size(); i++) if (rules.get(i).id().equals(rule.id())) index = i;
        if (index >= 0) rules.set(index, rule); else rules.add(rule);
        try {
            controller.updateFlow(step == null ? withRules(flow, flow.rules().withSharedConditionActionRules(rules))
                    : withStep(flow, step.withConditionActionRules(rules)));
        } catch (IllegalStateException notSaved) {
            current.showError(notSaved.getMessage());
            return;
        }
        closeEditor();
        int row = rules.indexOf(rule);
        if (row >= 0 && row < table.getRowCount()) table.setRowSelectionInterval(row, row);
    }

    /** Asks before leaving a page with unsaved changes; true when the page is closed (saved, discarded or clean). */
    public boolean confirmLeaveEditor() {
        ConditionActionEditorPage current = page;
        if (current == null) return true;
        if (!current.dirty()) {
            closeEditor();
            return true;
        }
        switch (leaveAsker.get()) {
            case SAVE -> saveEditor();
            case DISCARD -> closeEditor();
            case KEEP -> { }
        }
        return page == null;
    }

    private RuleEditSession.Leave askLeave() {
        Object[] options = {"Save", "Discard", "Keep editing"};
        int choice = MessageDialogs.showOptionDialog(this, "This If/Then rule has unsaved changes.", "Unsaved rule",
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        return choice == 0 ? RuleEditSession.Leave.SAVE : choice == 1 ? RuleEditSession.Leave.DISCARD : RuleEditSession.Leave.KEEP;
    }

    /** Replaces the Save / Discard / Keep editing question; for tests. */
    void setLeaveAsker(Supplier<RuleEditSession.Leave> asker) {
        leaveAsker = Objects.requireNonNull(asker, "asker");
    }

    private void closeEditor() {
        ConditionActionEditorPage current = page;
        if (current == null) return;
        page = null;
        cards.remove(current);
        ((CardLayout) cards.getLayout()).show(cards, "list");
        cards.revalidate();
        cards.repaint();
    }

    private static DefaultTableModel readOnlyModel() {
        return new DefaultTableModel(COLUMNS, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private void refresh() {
        int selected = table.getSelectedRow();
        model.setRowCount(0);
        List<StepConditionActionRule> own = own();
        bar.setTitle("If / Then · " + own.size());
        FlowDefinition flow = controller.activeFlow();
        if (flowSettings) {
            for (StepConditionActionRule rule : own) {
                Set<String> skipped = flow.rules().excludedSteps(rule.id());
                model.addRow(new Object[]{new RuleRowRenderer.Row(rule, ConditionActionText.line(rule, this::flowName), rule.enabled(),
                        false, false, skipped.isEmpty() ? null : "skips " + skipped.size() + (skipped.size() == 1 ? " step" : " steps"),
                        UiPalette.Tone.MUTED)});
            }
        } else {
            FlowStep step = controller.selectedStep();
            if (step == null) return;
            var result = controller.lastExecutionResult();
            boolean sameFlow = flow != null && result != null && result.flowId().equals(flow.id());
            for (StepConditionActionRule rule : own) {
                ConditionActionText.LastRun last = sameFlow && rule.enabled() ? ConditionActionText.lastRun(rule, step.id(), result) : null;
                UiPalette.Tone tone = last == null ? null : switch (last.outcome()) {
                    case FIRED -> UiPalette.Tone.OK;
                    case FAILED -> UiPalette.Tone.BAD;
                    case NOT_MATCHED -> UiPalette.Tone.MUTED;
                };
                model.addRow(new Object[]{new RuleRowRenderer.Row(rule, ConditionActionText.line(rule, this::flowName), rule.enabled(),
                        false, false, last == null ? null : last.text(), tone)});
            }
            List<StepConditionActionRule> shared = flow == null ? List.of()
                    : flow.rules().sharedConditionActionRules().stream().filter(StepConditionActionRule::enabled).toList();
            if (!shared.isEmpty()) model.addRow(new Object[]{RuleRowRenderer.Row.SHARED_HEADER});
            for (StepConditionActionRule rule : shared) {
                model.addRow(new Object[]{RuleRowRenderer.Row.shared(rule, ConditionActionText.line(rule, this::flowName),
                        !flow.rules().excludedSteps(rule.id()).contains(step.id()), false)});
            }
        }
        if (selected >= 0 && selected < model.getRowCount()) table.setRowSelectionInterval(selected, selected);
    }

    /** The rules this panel edits: the selected step's, or the flow's shared ones on the Flow settings page. */
    private List<StepConditionActionRule> own() {
        if (flowSettings) {
            FlowDefinition flow = controller.activeFlow();
            return flow == null ? List.of() : flow.rules().sharedConditionActionRules();
        }
        FlowStep step = controller.selectedStep();
        return step == null ? List.of() : step.conditionActionRules();
    }

    /** The selected row's own rule (not a Flow settings row of a step). */
    private Optional<StepConditionActionRule> selectedOwn() {
        int row = table.getSelectedRow();
        List<StepConditionActionRule> own = own();
        return row < 0 || row >= own.size() ? Optional.empty() : Optional.of(own.get(row));
    }

    /** Saves the rules this panel edits. */
    private void saveOwn(List<StepConditionActionRule> rules) {
        FlowDefinition flow = controller.activeFlow();
        if (flowSettings) {
            if (flow != null) controller.updateActiveFlowRules(flow.rules().withSharedConditionActionRules(rules));
            return;
        }
        FlowStep step = controller.selectedStep();
        if (step != null) saveStep(step.withConditionActionRules(rules));
    }

    /** Flow settings: turns every shared rule on or off. */
    void setAllEnabled(boolean enabled) {
        saveOwn(own().stream().map(rule -> rule.enabled() == enabled ? rule : new StepConditionActionRule(
                rule.id(), rule.name(), enabled, rule.matchPolicy(), rule.conditions(), rule.actions())).toList());
    }

    private String flowName(String flowId) {
        return FlowLabels.flowLabels(controller.flows()).get(flowId);
    }

    /** Name, then each enabled condition and action on its own line. */
    private String tooltip(int row) {
        if (row >= model.getRowCount() || !(model.getValueAt(row, 0) instanceof RuleRowRenderer.Row shown)) return null;
        if (shown.header()) return "If/Then rules from ⚙ Flow settings, run after this step's own; untick one to skip it here";
        if (!(shown.rule() instanceof StepConditionActionRule rule)) return null;
        List<String> lines = new ArrayList<>();
        lines.add(rule.name() + (shown.shared() ? shown.enabled() ? " (from ⚙ Flow settings)" : " (from ⚙ Flow settings, skipped here)"
                : rule.enabled() ? "" : " (off)"));
        List<StepCondition> conditions = rule.conditions().stream().filter(StepCondition::enabled).toList();
        lines.add(conditions.isEmpty() ? "When: always" : "When " + (rule.matchPolicy() == ConditionMatchPolicy.ANY ? "any" : "all") + " of:");
        conditions.forEach(condition -> lines.add("  " + ConditionActionText.condition(condition)));
        lines.add("Then:");
        rule.actions().stream().filter(StepAction::enabled).forEach(action -> lines.add("  " + ConditionActionText.action(action, this::flowName)));
        if (!shown.shared() && !flowSettings && shown.pill() != null) lines.add("Last run: " + shown.pill());
        return String.join("\n", lines);
    }

    private void moveRule(int direction) {
        List<StepConditionActionRule> own = own();
        int row = table.getSelectedRow();
        int target = row + direction;
        if (row < 0 || row >= own.size() || target < 0 || target >= own.size()) {
            return;
        }
        List<StepConditionActionRule> rules = new ArrayList<>(own);
        rules.add(target, rules.remove(row));
        saveOwn(rules);
        table.setRowSelectionInterval(target, target);
    }

    void addRule() {
        openEditor(null);
    }

    void editRule() {
        int row = table.getSelectedRow();
        if (row >= own().size() && row < model.getRowCount()) {
            controller.showFlowSettings(true); // a Flow settings rule: edit it there
            return;
        }
        selectedOwn().ifPresent(this::openEditor);
    }

    /** Turns the selected rule on or off; on a Flow settings row of a step, applies it to or skips it for this step. */
    void toggleRule() {
        int row = table.getSelectedRow();
        List<StepConditionActionRule> own = own();
        if (row < 0 || row >= model.getRowCount()) {
            return;
        }
        if (row >= own.size()) {
            FlowDefinition flow = controller.activeFlow();
            FlowStep step = controller.selectedStep();
            if (flow != null && step != null && model.getValueAt(row, 0) instanceof RuleRowRenderer.Row shown
                    && !shown.header() && shown.rule() instanceof StepConditionActionRule rule) {
                controller.updateActiveFlowRules(RuleSummaryPanel.withApplies(flow.rules(), rule.id(), step.id(), !shown.enabled()));
            }
            return;
        }
        StepConditionActionRule rule = own.get(row);
        saveOwn(replace(own, row, new StepConditionActionRule(
                rule.id(), rule.name(), !rule.enabled(), rule.matchPolicy(), rule.conditions(), rule.actions())));
    }

    private void duplicateRule() {
        int row = table.getSelectedRow();
        List<StepConditionActionRule> own = own();
        if (row < 0 || row >= own.size()) {
            return;
        }
        saveOwn(RuleDuplicates.conditionAction(own, row));
        if (row + 1 < table.getRowCount()) table.setRowSelectionInterval(row + 1, row + 1);
    }

    private void removeRule() {
        int row = table.getSelectedRow();
        List<StepConditionActionRule> own = own();
        if (row < 0 || row >= own.size()) {
            return;
        }
        removeOwn(remove(own, row));
    }

    /** Clear all: saves with no rules, like removing each one. */
    void clearAllRules() {
        if (own().isEmpty()) {
            return;
        }
        removeOwn(List.of());
    }

    /** Saves only the rules {@code left} and offers the undo. */
    private void removeOwn(List<StepConditionActionRule> left) {
        FlowDefinition before = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        int removed = own().size() - left.size();
        saveOwn(left);
        RemovalUndo.offer(undo, this, controller, RemovalUndo.deleted(removed, "If/Then rule", flowSettings ? "Flow settings" : step.name()), before);
    }

    private void saveStep(FlowStep updatedStep) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) {
            return;
        }
        controller.updateFlow(withStep(active, updatedStep));
        controller.setSelectedStep(updatedStep);
    }

    private static FlowDefinition withStep(FlowDefinition flow, FlowStep updatedStep) {
        List<FlowStep> steps = flow.steps().stream().map(s -> s.id().equals(updatedStep.id()) ? updatedStep : s).toList();
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                steps, flow.rules(), flow.aggregation(), flow.triggerConfig());
    }

    private static FlowDefinition withRules(FlowDefinition flow, dev.nquangit.corestra.flow.FlowRuleSet rules) {
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                flow.steps(), rules, flow.aggregation(), flow.triggerConfig());
    }

    private static <T> List<T> replace(List<T> values, int index, T value) {
        List<T> updated = new ArrayList<>(values);
        updated.set(index, value);
        return updated;
    }

    private static <T> List<T> remove(List<T> values, int index) {
        List<T> updated = new ArrayList<>(values);
        updated.remove(index);
        return updated;
    }

    /** Rail badge: enabled condition/action rules that run for {@code step}, Flow settings ones included (0 without a step). */
    public static int count(FlowDefinition flow, FlowStep step) {
        if (step == null) return 0;
        FlowStep effective = flow == null ? step : dev.nquangit.corestra.flow.FlowStepEffective.of(flow, step);
        return (int) effective.conditionActionRules().stream().filter(StepConditionActionRule::enabled).count();
    }
}
