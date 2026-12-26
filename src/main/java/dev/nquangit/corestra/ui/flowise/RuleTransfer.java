package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.RuleClipboard;
import dev.nquangit.corestra.flow.rule.RuleCopy;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Rule copy/paste shared by the rule tables and the step list: clipboard JSON ({@link RuleClipboard}) and
 * "Copy rules to steps…" ({@link RuleCopy}). Every change is one {@code controller.updateFlow}. Call on the EDT.
 */
final class RuleTransfer {
    private final FlowWorkspaceController controller;
    Consumer<String> clipboardWriter = RuleTransfer::writeSystemClipboard;
    Supplier<String> clipboardReader = RuleTransfer::readSystemClipboard;
    /** Asks before raw STATIC values / SigV4 credentials go to the clipboard; replaceable in tests. */
    Predicate<Component> confirmSecrets = RuleTransfer::askSecrets;
    /** Shows paste problems; replaceable in tests. */
    java.util.function.BiConsumer<Component, String> problems = (parent, message) ->
            MessageDialogs.showMessageDialog(parent, message, "Paste rules", JOptionPane.WARNING_MESSAGE);
    String lastFeedback = "";

    RuleTransfer(FlowWorkspaceController controller) {
        this.controller = controller;
    }

    /** Copies the rules as clipboard JSON; returns false when the user declined or there was nothing to copy. */
    boolean copy(Component parent, List<ExtractRule> extract, List<InjectRule> inject) {
        if (extract.isEmpty() && inject.isEmpty()) {
            feedback(parent, "No rules to copy");
            return false;
        }
        if (RuleClipboard.hasSecrets(inject) && !confirmSecrets.test(parent)) return false;
        try {
            clipboardWriter.accept(RuleClipboard.write(extract, inject));
        } catch (IllegalStateException busy) {
            feedback(parent, "Clipboard is busy, try again");
            return false;
        }
        int count = extract.size() + inject.size();
        feedback(parent, "Copied " + count + (count == 1 ? " rule" : " rules"));
        return true;
    }

    /**
     * Pastes clipboard rules into a step of the active flow: only extract rules, only inject rules, or both. Name clashes
     * get "(copy)"; invalid rules are reported by name while valid ones are added.
     */
    void paste(Component parent, String stepId, boolean extract, boolean inject) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null || flow.steps().stream().noneMatch(step -> step.id().equals(stepId))) return;
        RuleClipboard.Parsed parsed;
        try {
            parsed = RuleClipboard.read(clipboardReader.get());
        } catch (IllegalArgumentException invalid) {
            problems.accept(parent, invalid.getMessage());
            feedback(parent, "Nothing pasted");
            return;
        }
        List<ExtractRule> extractRules = extract ? parsed.extract() : List.of();
        List<InjectRule> injectRules = inject ? parsed.inject() : List.of();
        RuleCopy.Result result = RuleCopy.apply(flow, Set.of(stepId), extractRules, injectRules, RuleCopy.Conflict.ADD_COPY);
        if (result.changedSteps() > 0) {
            controller.updateFlow(result.flow());
            result.flow().steps().stream().filter(step -> step.id().equals(stepId)).findFirst().ifPresent(controller::setSelectedStep);
        }
        List<String> notes = new ArrayList<>(parsed.errors().stream().map(error -> "Not pasted: " + error).toList());
        int ignored = (extract ? 0 : parsed.extract().size()) + (inject ? 0 : parsed.inject().size());
        if (ignored > 0) notes.add(ignored + " " + (extract ? "inject" : "extract") + " rule(s) ignored here; paste them in the "
                + (extract ? "Inject" : "Extract") + " table or on the step list.");
        if (!notes.isEmpty()) problems.accept(parent, String.join("\n", notes));
        feedback(parent, result.added() == 0 ? "Nothing pasted" : "Pasted " + result.added() + (result.added() == 1 ? " rule" : " rules"));
    }

    /** Pastes clipboard rules into the active flow's Flow settings (shared extract or inject rules), appended in order. */
    void pasteToSettings(Component parent, boolean extract) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null) return;
        RuleClipboard.Parsed parsed;
        try {
            parsed = RuleClipboard.read(clipboardReader.get());
        } catch (IllegalArgumentException invalid) {
            problems.accept(parent, invalid.getMessage());
            feedback(parent, "Nothing pasted");
            return;
        }
        List<ExtractRule> extractRules = new ArrayList<>(flow.rules().sharedExtractRules());
        List<InjectRule> injectRules = new ArrayList<>(flow.rules().sharedInjectRules());
        int added = extract ? parsed.extract().size() : parsed.inject().size();
        if (extract) extractRules.addAll(parsed.extract()); else injectRules.addAll(parsed.inject());
        if (added > 0) controller.updateActiveFlowRules(flow.rules().withSharedRules(extractRules, injectRules));
        List<String> notes = new ArrayList<>(parsed.errors().stream().map(error -> "Not pasted: " + error).toList());
        int ignored = extract ? parsed.inject().size() : parsed.extract().size();
        if (ignored > 0) notes.add(ignored + " " + (extract ? "inject" : "extract") + " rule(s) ignored here; paste them in the "
                + (extract ? "inject" : "extract") + " table.");
        if (!notes.isEmpty()) problems.accept(parent, String.join("\n", notes));
        feedback(parent, added == 0 ? "Nothing pasted" : "Pasted " + added + (added == 1 ? " rule" : " rules"));
    }

    /** Opens "Copy rules to steps…" for rules of {@code source}; applies the choice to the current flow in one update. */
    void openCopyToSteps(Component parent, FlowStep source, List<ExtractRule> extract, List<InjectRule> inject) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null || extract.isEmpty() && inject.isEmpty()) return;
        List<FlowStep> others = flow.steps().stream().filter(step -> !step.id().equals(source.id())).toList();
        if (others.isEmpty()) {
            MessageDialogs.showMessageDialog(parent, "This flow has no other step to copy to.", "Copy rules to steps",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        CopyForm form = new CopyForm(flow, others, extract, inject);
        if (!FormDialogs.showForm(parent, FormDialogs.pickOnly(form.panel), "Copy " + count(extract, inject) + " to steps")) return;
        FlowDefinition current = controller.flows().stream().filter(candidate -> candidate.id().equals(flow.id())).findFirst().orElse(null);
        if (current == null) return;
        RuleCopy.Result result = RuleCopy.apply(current, form.targets(), extract, inject, form.policy());
        if (result.changedSteps() > 0) {
            controller.updateFlow(result.flow());
            result.flow().steps().stream().filter(step -> step.id().equals(source.id())).findFirst().ifPresent(controller::setSelectedStep);
        }
        feedback(parent, summary(result));
    }

    static String summary(RuleCopy.Result result) {
        String text = result.added() + result.replaced() == 0 ? "Adds nothing"
                : "Adds to " + result.changedSteps() + (result.changedSteps() == 1 ? " step" : " steps");
        if (result.replaced() > 0) text += ", replaces " + result.replaced();
        if (result.skipped() > 0) text += ", skips " + result.skipped() + " on " + result.skippedSteps().size()
                + (result.skippedSteps().size() == 1 ? " step" : " steps");
        return text;
    }

    static String count(List<ExtractRule> extract, List<InjectRule> inject) {
        int count = extract.size() + inject.size();
        return count + (count == 1 ? " rule" : " rules");
    }

    /** The dialog's controls; the preview recomputes the copy on every change. */
    static final class CopyForm {
        final JPanel panel = new JPanel(new BorderLayout(0, 8));
        final JCheckBox all = new JCheckBox("All steps (except source)", true);
        final Map<String, JCheckBox> steps = new LinkedHashMap<>();
        final Map<RuleCopy.Conflict, JRadioButton> policies = new LinkedHashMap<>();
        final WrappedText preview = new WrappedText("", 520);
        private final FlowDefinition flow;
        private final List<ExtractRule> extract;
        private final List<InjectRule> inject;

        CopyForm(FlowDefinition flow, List<FlowStep> others, List<ExtractRule> extract, List<InjectRule> inject) {
            this.flow = flow;
            this.extract = extract;
            this.inject = inject;
            String names = java.util.stream.Stream.concat(extract.stream().map(ExtractRule::name), inject.stream().map(InjectRule::name))
                    .collect(Collectors.joining(" · "));
            JPanel top = new JPanel(new BorderLayout(0, 4));
            top.add(new WrappedText("Rules: " + names, 520), BorderLayout.NORTH);
            top.add(all, BorderLayout.SOUTH);

            JPanel list = new JPanel();
            list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
            for (FlowStep step : others) {
                JCheckBox box = new JCheckBox((flow.steps().indexOf(step) + 1) + ". " + FlowLabels.stepLabel(flow, step.id()), true);
                box.addActionListener(event -> { all.setSelected(steps.values().stream().allMatch(JCheckBox::isSelected)); update(); });
                steps.put(step.id(), box);
                list.add(box);
            }
            all.addActionListener(event -> { steps.values().forEach(box -> box.setSelected(all.isSelected())); update(); });
            JScrollPane scroll = new JScrollPane(list);
            scroll.setPreferredSize(new Dimension(520, Math.min(220, 8 + others.size() * 24)));

            JPanel conflict = new JPanel();
            conflict.setLayout(new BoxLayout(conflict, BoxLayout.Y_AXIS));
            conflict.add(new WrappedText("If a step already has a rule with the same target and selector (inject) or the same "
                    + "target variable (extract):", 520));
            ButtonGroup group = new ButtonGroup();
            for (RuleCopy.Conflict policy : RuleCopy.Conflict.values()) {
                JRadioButton button = new JRadioButton(policy.toString(), policy == RuleCopy.Conflict.SKIP);
                button.addActionListener(event -> update());
                group.add(button);
                policies.put(policy, button);
                conflict.add(button);
            }
            JPanel bottom = new JPanel(new BorderLayout(0, 6));
            bottom.add(conflict, BorderLayout.NORTH);
            preview.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
            bottom.add(preview, BorderLayout.SOUTH);

            panel.add(top, BorderLayout.NORTH);
            panel.add(scroll, BorderLayout.CENTER);
            panel.add(bottom, BorderLayout.SOUTH);
            update();
        }

        Set<String> targets() {
            Set<String> ids = new LinkedHashSet<>();
            steps.forEach((id, box) -> { if (box.isSelected()) ids.add(id); });
            return ids;
        }

        RuleCopy.Conflict policy() {
            return policies.entrySet().stream().filter(entry -> entry.getValue().isSelected()).map(Map.Entry::getKey)
                    .findFirst().orElse(RuleCopy.Conflict.SKIP);
        }

        void update() {
            RuleCopy.Result result = RuleCopy.apply(flow, targets(), extract, inject, policy());
            String skipped = result.skippedSteps().isEmpty() ? "" : " (" + result.skippedSteps().stream()
                    .map(id -> FlowLabels.stepLabel(flow, id)).collect(Collectors.joining(", ")) + ")";
            preview.setText("Preview: " + summary(result) + skipped + ".");
        }
    }

    private void feedback(Component parent, String text) {
        lastFeedback = text;
        Toast.show(parent, text);
    }

    private static boolean askSecrets(Component parent) {
        return MessageDialogs.showConfirmDialog(parent,
                "Some inject rules contain literal values (STATIC) or AWS SigV4 credentials. They are copied to the clipboard "
                        + "as plain text, where other applications can read them. Copy anyway?",
                "Copy rules with secrets", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
    }

    private static void writeSystemClipboard(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    private static String readSystemClipboard() {
        try {
            return (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
        } catch (UnsupportedFlavorException | IOException | IllegalStateException unreadable) {
            return "";
        }
    }
}
