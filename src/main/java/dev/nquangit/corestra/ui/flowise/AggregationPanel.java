package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * The flow-level response aggregation page of ⚙ Flow settings (mode, final step, variables, per-step participation).
 *
 * @deprecated aggregation now belongs to each auto trigger ({@link dev.nquangit.corestra.flow.TriggerAggregation},
 * Trigger view "Live response"); older flow plans are migrated on load. Kept only until Flow settings drops the page.
 */
@Deprecated
public final class AggregationPanel extends JPanel {
    /** Which part of the aggregation settings a panel shows (only the flow page is left). */
    @Deprecated
    public enum Part { FLOW }

    private final FlowWorkspaceController controller;
    private final JComboBox<AggregationPlan.Mode> modeCombo = EnumLabels.combo(AggregationPlan.Mode.values());
    private final JComboBox<StepItem> finalStepCombo = new JComboBox<>();
    final ChipField varsField = ChipField.free("Variable name, then Enter");
    private final JLabel varsLabel = new JLabel("Variables:");
    private boolean refreshing = false;
    private final Part part;
    /** {@link Part#FLOW}: one check box per step (bound to {@link FlowStep#includeInAggregation()}). */
    final JPanel stepList = new JPanel(new GridBagLayout());
    private final JLabel stepCount = new JLabel(" ");

    public AggregationPanel(FlowWorkspaceController controller, Part part) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.part = Objects.requireNonNull(part, "part");
        varsField.splitOnWhitespace(true);
        varsField.suggestions(this::extractedVariables);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints lc = new GridBagConstraints();
        lc.anchor = GridBagConstraints.WEST; lc.insets = new Insets(2, 0, 2, 8); lc.gridx = 0;
        GridBagConstraints fc = new GridBagConstraints();
        fc.fill = GridBagConstraints.HORIZONTAL; fc.weightx = 1; fc.insets = new Insets(2, 0, 2, 0); fc.gridx = 1;
        lc.gridy = fc.gridy = 0; form.add(new JLabel("Mode:"), lc); form.add(modeCombo, fc);
        lc.gridy = fc.gridy = 1; form.add(new JLabel("Final step:"), lc); form.add(finalStepCombo, fc);
        lc.gridy = fc.gridy = 2; form.add(varsLabel, lc); form.add(varsField, fc);

        {
            stepList.setOpaque(false);
            stepList.setName("aggregationSteps");
            stepCount.setName("aggregationStepCount");
            dev.nquangit.corestra.ui.component.ThemeChanges.foreground(stepCount, () -> UiPalette.muted());
            JPanel steps = new JPanel(new BorderLayout(0, 4));
            steps.setOpaque(false);
            steps.add(stepCount, BorderLayout.NORTH);
            steps.add(stepList, BorderLayout.CENTER);
            JComponent content = Section.stack(Section.of("Live response aggregation",
                    "When the flow runs via auto-trigger, the live response gets the responses of the steps checked "
                            + "below.", form),
                    Section.of("Steps in the aggregation", "Same check box as the step's Trigger view.", steps));
            content.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
            JScrollPane scroll = new JScrollPane(content);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            add(scroll, BorderLayout.CENTER);
        }

        modeCombo.addActionListener(e -> { updateVarsVisibility(); saveAgg(); });
        finalStepCombo.addActionListener(e -> saveAgg());
        varsField.addChangeListener(values -> saveAgg());
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    private List<String> extractedVariables() {
        FlowDefinition active = controller.activeFlow();
        if (active == null) return List.of();
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (FlowStep step : active.steps()) for (ExtractRule rule : step.extractRules()) names.add(rule.targetVariableName());
        return List.copyOf(names);
    }

    private void refresh() {
        refreshing = true;
        try {
            FlowDefinition active = controller.activeFlow();
            boolean hasFlow = active != null;
            modeCombo.setEnabled(hasFlow);
            finalStepCombo.setEnabled(hasFlow);
            varsField.setEnabled(hasFlow);
            refreshSteps(active);
            if (!hasFlow) {
                modeCombo.setSelectedIndex(0);
                finalStepCombo.setModel(new DefaultComboBoxModel<>());
                varsField.setValues(List.of());
                return;
            }
            AggregationPlan plan = active.aggregation();
            modeCombo.setSelectedItem(plan.mode());
            DefaultComboBoxModel<StepItem> stepModel = new DefaultComboBoxModel<>();
            stepModel.addElement(new StepItem(null, "Triggered step (relative)", true));
            stepModel.addElement(new StepItem(null, "— none —", false));
            for (FlowStep s : active.steps()) stepModel.addElement(new StepItem(s.id(), FlowLabels.stepLabel(active, s.id()), false));
            finalStepCombo.setModel(stepModel);
            if (plan.useTriggeredStep()) {
                finalStepCombo.setSelectedIndex(0);
            } else {
                finalStepCombo.setSelectedIndex(1);
                for (int i = 2; i < stepModel.getSize(); i++) {
                    if (plan.finalStepId().equals(stepModel.getElementAt(i).id)) { finalStepCombo.setSelectedIndex(i); break; }
                }
            }
            if (!varsField.getValues().equals(plan.selectedExtractVariables())) varsField.setValues(plan.selectedExtractVariables());
        } finally {
            refreshing = false;
        }
        updateVarsVisibility();
    }

    private void refreshSteps(FlowDefinition flow) {
        stepList.removeAll();
        List<FlowStep> steps = flow == null ? List.of() : flow.steps();
        long included = steps.stream().filter(FlowStep::includeInAggregation).count();
        stepCount.setText(flow == null ? " " : steps.isEmpty() ? "No steps yet."
                : included + " of " + steps.size() + (steps.size() == 1 ? " step" : " steps") + " included");
        GridBagConstraints at = new GridBagConstraints();
        at.gridx = 0;
        at.anchor = GridBagConstraints.WEST;
        at.weightx = 1;
        for (int i = 0; i < steps.size(); i++) {
            FlowStep step = steps.get(i);
            String name = step.name() == null || step.name().isBlank() ? "Step " + (i + 1) : step.name();
            JCheckBox box = new JCheckBox((i + 1) + " · " + step.requestTemplate().method() + " · "
                    + dev.nquangit.corestra.ui.component.ChooserPopup.clip(name, 60), step.includeInAggregation());
            box.setOpaque(false);
            box.setName("aggregationStep." + step.id());
            if (name.length() > 60) box.setToolTipText(dev.nquangit.corestra.ui.component.Tooltips.text(name));
            box.addActionListener(e -> setIncluded(step.id(), box.isSelected()));
            stepList.add(box, at);
        }
        stepList.revalidate();
        stepList.repaint();
    }

    private void updateVarsVisibility() {
        boolean show = modeCombo.getSelectedItem() == AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS;
        varsLabel.setVisible(show);
        varsField.setVisible(show);
    }

    /** Sets one step's {@link FlowStep#includeInAggregation()} in one flow update (no-op when unchanged or missing). */
    void setIncluded(String stepId, boolean included) {
        FlowDefinition active = controller.activeFlow();
        if (refreshing || active == null) return;
        List<FlowStep> steps = new ArrayList<>(active.steps());
        int index = -1;
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).id().equals(stepId)) index = i;
        if (index < 0 || steps.get(index).includeInAggregation() == included) return;
        steps.set(index, steps.get(index).withIncludeInAggregation(included));
        controller.updateFlow(new FlowDefinition(active.id(), active.name(), active.description(), active.enabled(),
                steps, active.rules(), active.aggregation(), active.triggerConfig()));
    }

    private void saveAgg() {
        if (refreshing) return;
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;
        AggregationPlan.Mode mode = (AggregationPlan.Mode) modeCombo.getSelectedItem();
        StepItem sel = (StepItem) finalStepCombo.getSelectedItem();
        boolean useTriggeredStep = sel != null && sel.useTriggeredStep;
        String finalStepId = (sel != null && !sel.useTriggeredStep && sel.id != null) ? sel.id : "";
        boolean aggEnabled = useTriggeredStep || !finalStepId.isEmpty(); // enabled whenever a target is configured
        List<String> vars = varsField.getValues().stream().map(String::strip).filter(v -> !v.isEmpty()).toList();
        AggregationPlan next = new AggregationPlan(aggEnabled, mode, finalStepId, vars, useTriggeredStep);
        if (next.equals(active.aggregation())) return;
        controller.updateFlow(new FlowDefinition(active.id(), active.name(), active.description(), active.enabled(),
                active.steps(), active.rules(), next, active.triggerConfig()));
    }

    private static final class StepItem {
        final String id;
        final String name;
        final boolean useTriggeredStep;

        StepItem(String id, String name, boolean useTriggeredStep) {
            this.id = id; this.name = name; this.useTriggeredStep = useTriggeredStep;
        }

        @Override public String toString() { return name; }
    }
}
