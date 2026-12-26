package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Target of the selected Flowise step, edited in place: the step and a pill (Captured / Flow rule / Own rule), an
 * "Override the target for this step" check box, then either the embedded {@link TargetRuleForm} of the step's own rule
 * (auto-saved while valid) or a muted line and preview of the flow rule / captured origin used instead. Without an
 * override, "Use the flow target on this step" (shown when the flow has target rules) makes the step skip them all.
 */
public final class StepTargetPanel extends JPanel {
    private final FlowWorkspaceController controller;
    final JLabel title = new JLabel(" ");
    final StatusPill source = new StatusPill("Captured", UiPalette.Tone.MUTED);
    final JCheckBox overrideBox = new dev.nquangit.corestra.ui.component.SwitchBox("Override the target for this step");
    final JCheckBox useFlowBox = new dev.nquangit.corestra.ui.component.SwitchBox("Use the flow target on this step");
    final WrappedText status = new WrappedText("No step selected.", 420) {
        @Override public Color getForeground() { return UiPalette.muted(); }
    };
    private final WrappedText preview = new WrappedText("", 420) {
        @Override public Color getForeground() { return UiPalette.muted(); }
    };
    private final JPanel formHost = new JPanel(new BorderLayout());
    TargetRuleForm form;
    /** Asks before an enabled override is removed; replaced in tests. */
    Predicate<String> confirm = message -> MessageDialogs.confirm(this, message, "Use flow target",
            "Use flow target", "Keep override");
    private boolean refreshing;
    private String displayedFlowId;
    private String displayedStepId;

    /** Creates target controls bound to the selected step in {@code controller}. */
    public StepTargetPanel(FlowWorkspaceController controller) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        JPanel head = new JPanel(new BorderLayout(6, 0));
        head.setAlignmentX(LEFT_ALIGNMENT);
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        head.add(title, BorderLayout.CENTER);
        JPanel pill = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 2));
        pill.add(source);
        head.add(pill, BorderLayout.EAST);
        content.add(head);
        content.add(Box.createVerticalStrut(6));
        overrideBox.setAlignmentX(LEFT_ALIGNMENT);
        content.add(overrideBox);
        useFlowBox.setAlignmentX(LEFT_ALIGNMENT);
        useFlowBox.setToolTipText("Unticked: this step skips every Flow settings target rule and sends to the captured origin");
        content.add(useFlowBox);
        content.add(Box.createVerticalStrut(2));
        status.setAlignmentX(LEFT_ALIGNMENT);
        content.add(status);
        content.add(Box.createVerticalStrut(8));
        preview.setAlignmentX(LEFT_ALIGNMENT);
        content.add(preview);
        formHost.setAlignmentX(LEFT_ALIGNMENT);
        content.add(formHost);
        add(content, BorderLayout.NORTH);

        overrideBox.addActionListener(event -> setOverride(overrideBox.isSelected()));
        useFlowBox.addActionListener(event -> setUseFlow(useFlowBox.isSelected()));
        controller.addSelectionVeto((flow, step) -> form == null || flow != null && step != null
                && flow.id().equals(displayedFlowId) && step.id().equals(displayedStepId) || form.mayLeave());
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    private void setOverride(boolean on) {
        if (refreshing) return;
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = currentStep();
        if (flow == null || step == null) return;
        TargetRule own = step.targetRule();
        if (on) {
            controller.setSelectedStepTargetRule(own != null ? own.withEnabled(true) : prefill(flow, step));
        } else if (own != null && own.enabled()) {
            if (confirm.test("Use the flow target instead? The step's own target rule '" + own.name() + "' is removed."))
                controller.setSelectedStepTargetRule(null);
        }
        refresh(); // a cancelled confirm puts the check box back
    }

    /** Applies every Flow settings target rule to this step, or makes it skip them all. */
    private void setUseFlow(boolean use) {
        if (refreshing) return;
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = currentStep();
        if (flow == null || step == null) return;
        var rules = flow.rules();
        for (TargetRule rule : rules.targetRules()) rules = RuleSummaryPanel.withApplies(rules, rule.id(), step.id(), use);
        controller.updateActiveFlowRules(rules);
    }

    /** A new own rule that sends where the step goes now: a copy of the matching flow rule, else the captured origin. */
    static TargetRule prefill(FlowDefinition flow, FlowStep step) {
        TargetRule inherited = flow.rules().targetRuleFor(step.id(), step.requestTemplate());
        String id = UUID.randomUUID().toString();
        if (inherited != null) return new TargetRule(id, inherited.name(), true, "*", inherited.connectTo(),
                inherited.pathFromUrl(), inherited.hostMode(), inherited.host(), inherited.sniMode(), inherited.sni());
        StoredRequestTemplate template = step.requestTemplate();
        return new TargetRule(id, "Step target", true, "*", template.scheme() + "://" + template.authority(), false,
                TargetRule.HostMode.FOLLOW_CONNECT, "", TargetRule.SniMode.DEFAULT, "");
    }

    /** Saves an edited own rule, only into the step the form was showing. */
    private void save(TargetRule rule) {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = currentStep();
        if (refreshing || flow == null || step == null || !flow.id().equals(displayedFlowId) || !step.id().equals(displayedStepId)) return;
        controller.setSelectedStepTargetRule(rule.withEnabled(true));
    }

    private void refresh() {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = currentStep();
        boolean selected = flow != null && step != null;
        TargetRule own = selected ? step.targetRule() : null;
        TargetRule inherited = selected ? flow.rules().targetRuleFor(step.id(), step.requestTemplate()) : null;
        boolean overriding = own != null && own.enabled();
        refreshing = true;
        try {
            displayedFlowId = selected ? flow.id() : null;
            displayedStepId = selected ? step.id() : null;
            title.setText(selected ? (flow.steps().indexOf(step) + 1) + ". " + FlowLabels.stepLabel(flow, step.id()) : " ");
            overrideBox.setEnabled(selected);
            overrideBox.setSelected(overriding);
            boolean flowTargets = selected && flow.rules().targetRules().stream().anyMatch(TargetRule::enabled);
            useFlowBox.setVisible(flowTargets && !overriding);
            useFlowBox.setSelected(flowTargets && flow.rules().targetRules().stream()
                    .filter(TargetRule::enabled).noneMatch(rule -> flow.rules().excludedSteps(rule.id()).contains(step.id())));
            TargetRule effective = overriding ? own : inherited;
            source.setText(effective == null ? "Captured" : effective == own ? "Own rule" : "Flow rule");
            source.setTone(effective == null ? UiPalette.Tone.MUTED : effective == own ? UiPalette.Tone.WARN : UiPalette.Tone.INFO);
            source.setVisible(selected);
            status.setText(status(own, inherited, selected));
            if (overriding) {
                if (form == null) {
                    form = new TargetRuleForm(flow, step, own);
                    form.onCommit(this::save);
                    formHost.add(form, BorderLayout.CENTER);
                } else {
                    form.load(flow, step, own);
                }
            }
            formHost.setVisible(overriding);
            preview.setVisible(selected && !overriding);
            List<String> lines = selected && !overriding ? TargetRuleForm.previewLines(flow, step, effective) : List.of();
            preview.setText(String.join("\n", lines));
            preview.setCaretPosition(0);
        } finally {
            refreshing = false;
        }
        revalidate();
        repaint();
    }

    /** The selected step as stored in the active flow (the selection may still hold the instance before a save). */
    private FlowStep currentStep() {
        FlowDefinition flow = controller.activeFlow();
        FlowStep selected = controller.selectedStep();
        if (flow == null || selected == null) return null;
        return flow.steps().stream().filter(step -> step.id().equals(selected.id())).findFirst().orElse(null);
    }

    static String status(TargetRule own, TargetRule inherited, boolean selected) {
        if (!selected) return "No step selected.";
        if (own != null && own.enabled()) return "Override '" + own.name() + "' (replaces the flow's rules).";
        if (own != null && inherited != null)
            return "Override '" + own.name() + "' is off; uses flow rule '" + inherited.name() + "'.";
        if (own != null) return "Override '" + own.name() + "' is off; sends to the captured origin.";
        if (inherited != null) return "Uses flow rule '" + inherited.name() + "'.";
        return "Sends to the captured origin.";
    }

    /** Rail badge: 1 when an enabled target rule applies to {@code step} (its own, else the flow's matching one), else 0. */
    static int count(FlowDefinition flow, FlowStep step) {
        if (flow == null || step == null) return 0;
        TargetRule own = step.targetRule();
        return own != null && own.enabled() || flow.rules().targetRuleFor(step.id(), step.requestTemplate()) != null ? 1 : 0;
    }
}
