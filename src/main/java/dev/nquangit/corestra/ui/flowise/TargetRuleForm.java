package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.Color;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Embeddable editor and deterministic preview for flow and step target rules. Auto-save: a text field commits on focus
 * loss or Enter, a combo or check box on change; {@link #onCommit} hears only valid rules that differ from the last one
 * committed or loaded. Invalid input shows its error in {@link #stateLine} and nothing is committed.
 */
final class TargetRuleForm extends JPanel implements UnsavedChanges {
    private static final String ANY = "Any";
    private static final String GLOB = "Host glob";
    private static final String REGEX = "Regex";
    private static final String[] HOST_LABELS = {"Follow connect host", "Keep original", "Custom"};
    private static final String[] SNI_LABELS = {"Burp default", "Same as Host header", "Custom"};

    private FlowDefinition flow;
    private FlowStep stepOrNull;
    private String id;
    private TargetRule saved;
    private boolean loading;
    private Consumer<TargetRule> onCommit = rule -> { };
    /** The question about an invalid edit; replaced in tests. */
    java.util.function.Function<String, RuleEditSession.Leave> leaveAsker = problem -> RuleEditSession.Leave.ask(this, problem);
    final JTextField nameField = new JTextField(12);
    final JCheckBox enabledBox = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled");
    final JComboBox<String> matchMode = new JComboBox<>(new String[]{ANY, GLOB, REGEX});
    final JTextField matchField = new JTextField(12);
    final JTextField connectField = new JTextField(16);
    final JCheckBox pathBox = new dev.nquangit.corestra.ui.component.SwitchBox("Take path + query from the URL");
    final JComboBox<String> hostMode = new JComboBox<>(HOST_LABELS);
    final JTextField hostField = new JTextField(12);
    final JComboBox<String> sniMode = new JComboBox<>(SNI_LABELS);
    final JTextField sniField = new JTextField(12);
    /** "Saved" (muted) or the validation error (red). */
    final WrappedText stateLine = new WrappedText(" ", 300) {
        @Override public Color getForeground() { return error() == null ? UiPalette.muted() : UiPalette.Tone.BAD.foreground(); }
    };
    private final JTextArea preview = new JTextArea(5, 20); // small preferred widths: the form lives in a drawer and fills it (fields stretch)

    TargetRuleForm(FlowDefinition flow, FlowStep stepOrNull, TargetRule existing) {
        super(new GridBagLayout());
        this.flow = Objects.requireNonNull(flow, "flow");
        this.stepOrNull = stepOrNull;
        setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));

        int row = 0;
        JPanel name = new JPanel(new GridBagLayout());
        name.add(nameField, constraints(0, 0, 1, 1, 1));
        name.add(enabledBox, constraints(1, 0, 1, 1, 0));
        enabledBox.setVisible(stepOrNull == null); // a step's override is switched by its own check box
        addRow(row++, "Name", name);
        JPanel match = new JPanel(new GridBagLayout());
        match.add(matchMode, constraints(0, 0, 1, 1, 0));
        match.add(matchField, constraints(1, 0, 1, 1, 1));
        JLabel matchLabel = addRow(row++, "Match", match);
        matchLabel.setVisible(stepOrNull == null);
        match.setVisible(stepOrNull == null);
        addRow(row++, "Connect to", connectField);
        addWide(row++, new WrappedText("Origin or full URL · {{var}} · {{var | urlOrigin}} · $1 from Regex", 300));
        addWide(row++, pathBox);

        JPanel host = new JPanel(new GridBagLayout());
        host.add(hostMode, constraints(0, 0, 1, 1, 0));
        host.add(hostField, constraints(1, 0, 1, 1, 1));
        addRow(row++, "Host header", host);
        JPanel sni = new JPanel(new GridBagLayout());
        sni.add(sniMode, constraints(0, 0, 1, 1, 0));
        sni.add(sniField, constraints(1, 0, 1, 1, 1));
        addRow(row++, "SNI", sni);
        addWide(row++, new WrappedText("Custom SNI needs the Standard send mode; Proxy Pipeline cannot set it.", 300));

        stateLine.setName("targetRuleState");
        addWide(row++, stateLine);
        preview.setEditable(false);
        preview.setLineWrap(true);
        preview.setWrapStyleWord(true);
        preview.setName("targetRulePreview");
        JPanel previewPanel = new JPanel(new BorderLayout(0, 4));
        previewPanel.add(dev.nquangit.corestra.ui.component.Section.header("Preview", null), BorderLayout.NORTH);
        previewPanel.add(new JScrollPane(preview), BorderLayout.CENTER);
        addWide(row, previewPanel);

        int comboWidth = java.util.stream.Stream.of(matchMode, hostMode, sniMode).mapToInt(combo -> combo.getPreferredSize().width).max().orElse(0);
        for (JComboBox<String> combo : List.of(matchMode, hostMode, sniMode)) // the fields beside them line up
            combo.setPreferredSize(new java.awt.Dimension(comboWidth, combo.getPreferredSize().height));
        wireListeners();
        load(flow, stepOrNull, existing);
    }

    /** Receives each valid edited rule (on the EDT). */
    void onCommit(Consumer<TargetRule> listener) {
        onCommit = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Rebinds the form. Fields are replaced unless {@code rule} is the rule being edited and the form holds edits not
     * committed yet (they are kept); null starts a new rule.
     */
    void load(FlowDefinition flow, FlowStep stepOrNull, TargetRule rule) {
        Objects.requireNonNull(flow, "flow");
        boolean sameOwner = this.flow.id().equals(flow.id()) && Objects.equals(stepId(this.stepOrNull), stepId(stepOrNull));
        boolean keepEdits = sameOwner && rule != null && rule.id().equals(id) && saved != null && !ruleValue().equals(saved);
        this.flow = flow;
        this.stepOrNull = stepOrNull;
        if (keepEdits && rule.enabled() != saved.enabled()) { // switched in the table meanwhile: that is stored already
            enabledBox.setSelected(rule.enabled());
            saved = saved.withEnabled(rule.enabled());
        }
        if (!keepEdits) {
            TargetRule initial = rule == null ? new TargetRule(UUID.randomUUID().toString(), "Target", true, "*", "", false,
                    TargetRule.HostMode.FOLLOW_CONNECT, "", TargetRule.SniMode.DEFAULT, "") : rule;
            loading = true;
            try {
                id = initial.id();
                nameField.setText(initial.name());
                enabledBox.setSelected(initial.enabled());
                setMatch(initial.match());
                connectField.setText(initial.connectTo());
                pathBox.setSelected(initial.pathFromUrl());
                hostMode.setSelectedIndex(initial.hostMode().ordinal());
                hostField.setText(initial.host());
                sniMode.setSelectedIndex(initial.sniMode().ordinal());
                sniField.setText(initial.sni());
            } finally {
                loading = false;
            }
            saved = ruleValue();
        }
        updateFields();
    }

    private static String stepId(FlowStep step) {
        return step == null ? null : step.id();
    }

    /** Commits the form when valid and changed; returns false while invalid. */
    boolean commit() {
        if (loading) return true;
        updatePreview();
        if (error() != null) return false;
        TargetRule rule = ruleValue();
        if (rule.equals(saved)) return true;
        onCommit.accept(rule); // throws when not saved: the edits then stay in the form, marked "Not saved yet"
        saved = rule;
        updatePreview();
        return true;
    }

    /** An edit of the rule on screen that is not stored (invalid, still being typed or refused by the store). */
    @Override public boolean hasUnsavedChanges() {
        return getParent() != null && getParent().isVisible() && !ruleValue().equals(saved);
    }

    @Override public boolean saveChanges() {
        try {
            return commit();
        } catch (IllegalStateException notSaved) { // the controller told the user; the state line stays "Not saved yet"
            return false;
        }
    }

    /** Before another rule or step is shown: saves a valid edit, asks about an invalid one; false = stay. */
    boolean mayLeave() {
        if (!hasUnsavedChanges()) return true;
        String error = error();
        if (error == null) return saveChanges();
        if (leaveAsker.apply("This target rule is not saved: " + error) != RuleEditSession.Leave.DISCARD) return false;
        saved = ruleValue(); // nothing left to keep: the next load replaces the fields
        return true;
    }

    /** The validation error of the current fields, or null when they make a valid rule. */
    String error() {
        if (id == null) return null; // during construction
        if (nameField.getText().isBlank()) return "Name is required.";
        return ruleValue().validate();
    }
    TargetRule ruleValue() {
        return new TargetRule(id, nameField.getText(), enabledBox.isSelected(), matchValue(), connectField.getText(),
                pathBox.isSelected(), TargetRule.HostMode.values()[hostMode.getSelectedIndex()], hostField.getText(),
                TargetRule.SniMode.values()[sniMode.getSelectedIndex()], sniField.getText());
    }

    /** Pure preview used by both target UIs and unit tests. */
    static List<String> previewLines(FlowDefinition flow, FlowStep stepOrNull, TargetRule rule) {
        if (flow == null) return List.of();
        if (rule == null) {
            if (stepOrNull == null) return List.of();
            StoredRequestTemplate template = stepOrNull.requestTemplate();
            int number = stepNumber(flow, stepOrNull);
            return List.of(number + ". " + FlowLabels.stepLabel(flow, stepOrNull.id()) + ": "
                    + origin(template) + " → " + origin(template) + " · Host " + hostHeader(template));
        }
        List<FlowStep> steps = stepOrNull == null ? flow.steps() : List.of(stepOrNull);
        Map<String, String> variables = flow.rules().defaultVariables();
        List<String> lines = new ArrayList<>();
        for (FlowStep step : steps) {
            int number = stepNumber(flow, step);
            String prefix = number + ". " + FlowLabels.stepLabel(flow, step.id()) + ": ";
            if (stepOrNull == null && step.targetRule() != null && step.targetRule().enabled()) {
                lines.add(prefix + "own step rule");
                continue;
            }
            if (stepOrNull == null && flow.rules().excludedSteps(rule.id()).contains(step.id())) {
                lines.add(prefix + "skipped");
                continue;
            }
            if (stepOrNull == null && !rule.matches(step.requestTemplate())) {
                lines.add(prefix + "not matched");
                continue;
            }
            String missing = rule.variableKeys().stream().filter(key -> !variables.containsKey(key)).findFirst().orElse(null);
            if (missing != null) {
                lines.add(prefix + "needs {{" + missing + "}} (filled at run time)");
                continue;
            }
            try {
                StoredRequestTemplate before = step.requestTemplate();
                TargetRule.Resolved resolved = rule.resolve(before, variables);
                StoredRequestTemplate after = resolved.template();
                String line = prefix + origin(before) + " → " + origin(after) + " · Host " + hostHeader(after);
                if (resolved.sni() != null) line += " · SNI " + resolved.sni();
                lines.add(line);
            } catch (IllegalArgumentException error) {
                lines.add(prefix + error.getMessage());
            }
        }
        return List.copyOf(lines);
    }

    private void setMatch(String match) {
        if (match == null || match.isBlank() || "*".equals(match)) {
            matchMode.setSelectedItem(ANY);
            matchField.setText("");
        } else if (match.startsWith("re:")) {
            matchMode.setSelectedItem(REGEX);
            matchField.setText(match.substring(3));
        } else {
            matchMode.setSelectedItem(GLOB);
            matchField.setText(match);
        }
    }

    private String matchValue() {
        if (stepOrNull != null) return "*";
        return switch (Objects.toString(matchMode.getSelectedItem(), ANY)) {
            case REGEX -> "re:" + matchField.getText().strip();
            case GLOB -> matchField.getText().strip();
            default -> "*";
        };
    }

    private void wireListeners() {
        DocumentListener update = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { updatePreview(); }
            @Override public void removeUpdate(DocumentEvent event) { updatePreview(); }
            @Override public void changedUpdate(DocumentEvent event) { updatePreview(); }
        };
        FocusAdapter commitOnLeave = new FocusAdapter() {
            @Override public void focusLost(FocusEvent event) { commit(); }
        };
        for (JTextField field : List.of(nameField, matchField, connectField, hostField, sniField)) {
            field.getDocument().addDocumentListener(update);
            field.addActionListener(event -> commit()); // Enter
            field.addFocusListener(commitOnLeave);
        }
        for (JComboBox<String> combo : List.of(matchMode, hostMode, sniMode))
            combo.addActionListener(event -> { updateFields(); commit(); });
        for (JCheckBox box : List.of(pathBox, enabledBox)) box.addActionListener(event -> commit());
    }

    private void updateFields() {
        matchField.setEnabled(!ANY.equals(matchMode.getSelectedItem()));
        hostField.setEnabled(hostMode.getSelectedIndex() == TargetRule.HostMode.CUSTOM.ordinal());
        sniField.setEnabled(sniMode.getSelectedIndex() == TargetRule.SniMode.CUSTOM.ordinal());
        matchField.setToolTipText(matchField.isEnabled() ? null : "Any host matches: pick Host glob or Regex to type one");
        hostField.setToolTipText(hostField.isEnabled() ? null : "Pick Custom to type a Host header");
        sniField.setToolTipText(sniField.isEnabled() ? null : "Pick Custom to type an SNI name");
        updatePreview();
    }

    private void updatePreview() {
        if (id == null) return;
        TargetRule rule = ruleValue();
        String error = error();
        boolean nameless = nameField.getText().isBlank();
        nameField.putClientProperty("JComponent.outline", nameless ? "error" : null);
        matchField.putClientProperty("JComponent.outline", error != null && !nameless ? "error" : null);
        stateLine.setText(error != null ? "Not saved: " + error : rule.equals(saved) ? "Saved · changes save when you leave a field or press Enter."
                : "Not saved yet · press Enter or leave the field.");
        List<String> lines = new ArrayList<>(previewLines(flow, stepOrNull, rule));
        if (rule.connectTo().isBlank() && rule.host().isBlank() && rule.sni().isBlank()
                && rule.hostMode() == TargetRule.HostMode.FOLLOW_CONNECT && rule.sniMode() == TargetRule.SniMode.DEFAULT) {
            lines.add("Note: This rule keeps the captured target unchanged.");
        }
        preview.setText(String.join("\n", lines));
        preview.setCaretPosition(0);
    }

    private JLabel addRow(int row, String label, Component field) {
        GridBagConstraints left = constraints(0, row, 1, 1, 0);
        left.anchor = GridBagConstraints.LINE_START;
        JLabel text = new JLabel(label);
        add(text, left);
        GridBagConstraints right = constraints(1, row, 1, 1, 1);
        right.fill = GridBagConstraints.HORIZONTAL;
        add(field, right);
        return text;
    }

    private void addWide(int row, Component component) {
        GridBagConstraints wide = constraints(0, row, 2, 1, 1);
        wide.fill = GridBagConstraints.HORIZONTAL;
        add(component, wide);
    }

    private static GridBagConstraints constraints(int x, int y, int width, int height, double weightX) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.gridwidth = width;
        c.gridheight = height;
        c.weightx = weightX;
        c.fill = weightX > 0 ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(3, 4, 3, 4);
        return c;
    }

    private static String origin(StoredRequestTemplate template) {
        return template.scheme() + "://" + template.host() + ":" + template.port();
    }

    private static int stepNumber(FlowDefinition flow, FlowStep step) {
        for (int i = 0; i < flow.steps().size(); i++)
            if (flow.steps().get(i).id().equals(step.id())) return i + 1;
        return 1;
    }

    private static String hostHeader(StoredRequestTemplate template) {
        return template.headerLines().stream().filter(line -> line.regionMatches(true, 0, "Host:", 0, 5))
                .map(line -> line.substring(5).strip()).findFirst().orElse(template.authority());
    }
}
