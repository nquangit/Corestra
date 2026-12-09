package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion.MatchType;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.RowActions;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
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
import java.util.stream.IntStream;

/**
 * Step-level auto-trigger configuration panel.
 *
 * <p>Shows the auto-trigger rule for the currently selected step. All controls auto-save
 * on change — there is no Apply button. A {@code refreshing} flag prevents listener loops.</p>
 *
 * <p>When no step is selected the panel is disabled and shows a placeholder label.
 * Match rules are displayed in a table managed through {@link RowActions} (right-click, double-click, Delete).</p>
 */
public final class TriggerPanel extends JPanel {

    private static final String[][] TOOL_ENTRIES = {
            {"Proxy",    "PROXY"},
            {"Repeater", "REPEATER"},
            {"Scanner",  "SCANNER"},
            {"Intruder", "INTRUDER"},
            {"Target",   "TARGET"},
            {"Logger",   "LOGGER"},
            {"Extensions / Extender", "EXTENSIONS"},
    };

    private final FlowWorkspaceController controller;
    private final TriggerInputsPanel inputPanel;

    private final JLabel stepNameLabel = new JLabel("No step selected", SwingConstants.LEFT);
    private final JCheckBox enabledBox = new JCheckBox("Enable auto-trigger for this step");
    private final Map<String, JCheckBox> toolBoxes = new LinkedHashMap<>();
    private final DefaultTableModel criteriaModel = new DefaultTableModel(
            new String[]{"Match rule"}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable criteriaTable = new JTable(criteriaModel);
    private final JComboBox<String> matchModeCombo = new JComboBox<>(new String[]{"All rules must match", "Any rule matches"});
    private final JLabel criteriaHint = new JLabel(" ");

    private boolean refreshing = false;
    private String displayedFlowId;
    private String displayedStepId;

    // Scope controls
    private final JRadioButton scopeMatchedBtn  = new JRadioButton("Up to this step");
    private final JRadioButton scopeSpecificBtn = new JRadioButton("Up to step:");
    private final JRadioButton scopeFullBtn     = new JRadioButton("Full flow");
    private final JComboBox<ScopeStepEntry> scopeStepCombo = new JComboBox<>();
    private final JLabel scopeWarningLabel = new JLabel(" ");
    private final JCheckBox inheritSessionBox = new JCheckBox("Use session from triggering request for the entire execution");
    private final JTextField sessionOriginsField = new JTextField(32);

    /**
     * Creates a trigger panel wired to the supplied controller.
     *
     * @param controller the workspace controller that owns step selection state
     */
    public TriggerPanel(FlowWorkspaceController controller) {
        this(controller, null);
    }

    /** Creates a trigger editor with optional shared profile sources. */
    public TriggerPanel(FlowWorkspaceController controller, dev.nquangit.corestra.ui.access.AccessUiController access) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.inputPanel = new TriggerInputsPanel(access, this::saveTrigger);

        for (String[] e : TOOL_ENTRIES) {
            JCheckBox cb = new JCheckBox(e[0]);
            cb.setOpaque(false); cb.setFocusPainted(false);
            toolBoxes.put(e[1], cb);
        }
        toolBoxes.get("EXTENSIONS").setToolTipText("Requests reported by Burp as Extensions; Corestra's own sends are excluded. Enable explicitly and keep host/path criteria specific.");

        criteriaTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        criteriaTable.setFillsViewportHeight(true);
        criteriaTable.getTableHeader().setReorderingAllowed(false);
        criteriaTable.setPreferredScrollableViewportSize(new Dimension(0, 100));
        criteriaTable.setName("triggerCriteria");
        criteriaTable.setToolTipText("Right-click to add, edit, duplicate or remove; double-click to edit");
        RowActions.on(criteriaTable)
                .add("Add match rule", this::addCriterion)
                .edit(this::editCriterion)
                .item("Duplicate", this::duplicateCriterion)
                .remove(this::removeCriterion)
                .clearAll("match rules", this::clearAllCriteria)
                .install();

        JScrollPane content = new JScrollPane(buildContent());
        content.setBorder(BorderFactory.createEmptyBorder());
        content.getVerticalScrollBar().setUnitIncrement(16);
        add(content, BorderLayout.CENTER);
        wireListeners();
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Layout
    // ─────────────────────────────────────────────────────────────────────────

    private JPanel buildContent() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        Font base = UIManager.getFont("Label.font");
        stepNameLabel.setForeground(UIManager.getColor("Label.disabledForeground"));
        if (base != null) stepNameLabel.setFont(base.deriveFont(Font.ITALIC, base.getSize2D() - 0.5f));
        stepNameLabel.setAlignmentX(LEFT_ALIGNMENT);
        p.add(stepNameLabel);
        p.add(Box.createVerticalStrut(6));

        enabledBox.setOpaque(false); enabledBox.setFocusPainted(false);
        enabledBox.setAlignmentX(LEFT_ALIGNMENT);
        p.add(enabledBox);
        p.add(Box.createVerticalStrut(10));

        JLabel toolsLabel = dimLabel("Source tools:");
        toolsLabel.setToolTipText("No selection = never triggers; Extensions must be enabled explicitly");
        p.add(toolsLabel);
        p.add(Box.createVerticalStrut(3));
        // Four per row so the tool list wraps instead of forcing a wide panel.
        JPanel toolRow = new JPanel(new java.awt.GridLayout(0, 4, 6, 0));
        toolRow.setOpaque(false); toolRow.setAlignmentX(LEFT_ALIGNMENT);
        toolRow.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
        for (JCheckBox cb : toolBoxes.values()) toolRow.add(cb);
        toolRow.setMaximumSize(new Dimension(560, toolRow.getPreferredSize().height));
        p.add(toolRow);
        p.add(Box.createVerticalStrut(10));

        p.add(dimLabel("When triggered, execute:"));
        p.add(Box.createVerticalStrut(3));
        p.add(buildScopeRow());
        p.add(Box.createVerticalStrut(2));
        scopeWarningLabel.setForeground(new Color(0xF59E0B));
        scopeWarningLabel.setAlignmentX(LEFT_ALIGNMENT);
        Font warnFont = UIManager.getFont("Label.font");
        if (warnFont != null) scopeWarningLabel.setFont(warnFont.deriveFont(warnFont.getSize2D() - 1f));
        p.add(scopeWarningLabel);
        p.add(Box.createVerticalStrut(10));

        p.add(inputPanel);
        p.add(Box.createVerticalStrut(10));

        inheritSessionBox.setOpaque(false);
        inheritSessionBox.setAlignmentX(LEFT_ALIGNMENT);
        inheritSessionBox.setToolTipText("Pins the initiating Session Profile and tool across all executed steps; session changes stop the run");
        p.add(inheritSessionBox);
        p.add(Box.createVerticalStrut(3));
        p.add(dimLabel("Extra session origins (comma-separated):"));
        sessionOriginsField.setMaximumSize(new Dimension(Integer.MAX_VALUE, sessionOriginsField.getPreferredSize().height));
        sessionOriginsField.setAlignmentX(LEFT_ALIGNMENT);
        sessionOriginsField.setToolTipText("Empty = initiating origin only. Exact origins, e.g. https://api.example.test:443. Press Enter to save.");
        p.add(sessionOriginsField);
        p.add(Box.createVerticalStrut(10));

        JPanel matchHeader = new JPanel();
        matchHeader.setLayout(new BoxLayout(matchHeader, BoxLayout.X_AXIS));
        matchHeader.setOpaque(false); matchHeader.setAlignmentX(LEFT_ALIGNMENT);
        matchHeader.add(dimLabel("Match rules:"));
        matchHeader.add(Box.createHorizontalStrut(6));
        matchModeCombo.setName("triggerMatchMode");
        matchModeCombo.setMaximumSize(matchModeCombo.getPreferredSize());
        matchHeader.add(matchModeCombo);
        matchHeader.add(Box.createHorizontalGlue());
        p.add(matchHeader);
        p.add(Box.createVerticalStrut(3));

        JScrollPane scroll = new JScrollPane(criteriaTable);
        scroll.setAlignmentX(LEFT_ALIGNMENT);
        scroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 130));
        p.add(scroll);
        p.add(Box.createVerticalStrut(2));
        criteriaHint.setName("triggerCriteriaHint");
        criteriaHint.setForeground(UIManager.getColor("Label.disabledForeground"));
        criteriaHint.setAlignmentX(LEFT_ALIGNMENT);
        p.add(criteriaHint);

        return p;
    }

    private JLabel dimLabel(String text) {
        Font base = UIManager.getFont("Label.font");
        JLabel lbl = new JLabel(text);
        if (base != null) lbl.setFont(base.deriveFont(base.getSize2D() - 0.5f));
        lbl.setForeground(UIManager.getColor("Label.disabledForeground"));
        lbl.setAlignmentX(LEFT_ALIGNMENT);
        return lbl;
    }

    private JPanel buildScopeRow() {
        ButtonGroup bg = new ButtonGroup();
        bg.add(scopeMatchedBtn); bg.add(scopeSpecificBtn); bg.add(scopeFullBtn);
        scopeMatchedBtn.setOpaque(false);  scopeMatchedBtn.setFocusPainted(false);
        scopeSpecificBtn.setOpaque(false); scopeSpecificBtn.setFocusPainted(false);
        scopeFullBtn.setOpaque(false);     scopeFullBtn.setFocusPainted(false);

        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setOpaque(false); row.setAlignmentX(LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
        row.add(scopeMatchedBtn);
        row.add(Box.createHorizontalStrut(8));
        row.add(scopeSpecificBtn);
        row.add(Box.createHorizontalStrut(4));
        row.add(scopeStepCombo);
        row.add(Box.createHorizontalStrut(8));
        row.add(scopeFullBtn);
        return row;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Listeners
    // ─────────────────────────────────────────────────────────────────────────

    private void wireListeners() {
        // enabledBox and tool checkboxes save the trigger rule (enabled flag + tool filter).
        // Criteria are saved directly by add/edit/remove actions.
        inheritSessionBox.addActionListener(e -> { sessionOriginsField.setEnabled(inheritSessionBox.isSelected()); saveTrigger(); });
        sessionOriginsField.addActionListener(e -> saveTrigger());
        sessionOriginsField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusLost(java.awt.event.FocusEvent event) { saveTrigger(); }
        });
        enabledBox.addActionListener(e -> saveTrigger());
        for (JCheckBox cb : toolBoxes.values()) cb.addActionListener(e -> saveTrigger());
        scopeMatchedBtn.addActionListener(e -> { scopeStepCombo.setEnabled(false); saveTrigger(); });
        scopeSpecificBtn.addActionListener(e -> { scopeStepCombo.setEnabled(true); saveTrigger(); });
        scopeFullBtn.addActionListener(e -> { scopeStepCombo.setEnabled(false); saveTrigger(); });
        scopeStepCombo.addActionListener(e -> saveTrigger());
        matchModeCombo.addActionListener(e -> saveTrigger());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Criterion actions
    // ─────────────────────────────────────────────────────────────────────────

    private void addCriterion() {
        FlowStep step = controller.selectedStep();
        if (step == null) return;
        showCriterionDialog(null).ifPresent(c -> {
            List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
            updated.add(c);
            commitCriteria(step, updated);
        });
    }

    private void editCriterion() {
        FlowStep step = controller.selectedStep();
        int row = criteriaTable.getSelectedRow();
        if (step == null || row < 0 || row >= step.triggerRule().criteria().size()) return;
        showCriterionDialog(step.triggerRule().criteria().get(row)).ifPresent(c -> {
            List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
            updated.set(row, c);
            commitCriteria(step, updated);
        });
    }

    private void duplicateCriterion() {
        FlowStep step = controller.selectedStep();
        int row = criteriaTable.getSelectedRow();
        if (step == null || row < 0 || row >= step.triggerRule().criteria().size()) return;
        List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
        updated.add(row + 1, updated.get(row));
        commitCriteria(step, updated);
    }

    private void removeCriterion() {
        FlowStep step = controller.selectedStep();
        int row = criteriaTable.getSelectedRow();
        if (step == null || row < 0 || row >= step.triggerRule().criteria().size()) return;
        List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
        updated.remove(row);
        commitCriteria(step, updated);
    }

    /** Clear all: commits an empty criteria list, like removing each match rule. */
    void clearAllCriteria() {
        FlowStep step = controller.selectedStep();
        if (step == null || step.triggerRule().criteria().isEmpty()) return;
        commitCriteria(step, List.of());
    }

    private void commitCriteria(FlowStep step, List<MatchCriterion> newCriteria) {
        StepTriggerRule rule = step.triggerRule();
        StepTriggerRule updated = new StepTriggerRule(
                rule.enabled(), rule.allowedToolTypes(), List.copyOf(newCriteria),
                rule.scope(), rule.stopAtStepId(), rule.inheritSession(), rule.sessionOrigins(), rule.inputBindings(),
                rule.matchMode());
        commitRule(step, updated);
    }

    private Optional<MatchCriterion> showCriterionDialog(MatchCriterion existing) {
        CriterionForm form = new CriterionForm(existing);
        String title = existing == null ? "Add match rule" : "Edit match rule";
        while (FormDialogs.showForm(this, form.panel, title)) {
            Optional<MatchCriterion> result = form.read();
            if (result.isPresent()) return result;
        }
        return Optional.empty();
    }

    /** Criterion editor: method checkboxes for METHOD, a selector only where needed, NOT / ignore case. */
    static final class CriterionForm {
        private static final MatchType[] TYPES = {MatchType.METHOD, MatchType.HOST, MatchType.PATH, MatchType.QUERY,
                MatchType.URL, MatchType.HEADER, MatchType.COOKIE, MatchType.PARAMETER, MatchType.CONTENT_TYPE, MatchType.BODY,
                MatchType.JSON_PATH};
        private static final String[] TYPE_LABELS = {"Method", "Host", "Path", "Query string", "URL (path + query)",
                "Header", "Cookie", "Parameter (query or form)", "Content-Type", "Body",
                "JSON body (JSONPath)"};
        private static final String[] METHODS = {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"};

        final JPanel panel = new JPanel(new GridBagLayout());
        final JComboBox<String> typeCombo = new JComboBox<>(TYPE_LABELS);
        final JTextField selectorField = new JTextField(22);
        final JTextField patternField = new JTextField(22);
        final JCheckBox negateBox = new JCheckBox("NOT (match when this does not match)");
        final JCheckBox ignoreCaseBox = new JCheckBox("Ignore case");
        final Map<String, JCheckBox> methodBoxes = new LinkedHashMap<>();
        private final JLabel selectorLabel = new JLabel("Header name:");
        private final JLabel patternLabel = new JLabel("Pattern (regex):");
        private final JLabel methodsLabel = new JLabel("Methods:");
        private final JPanel methodPanel = new JPanel(new java.awt.GridLayout(0, 4, 4, 0));
        private final JLabel errorLabel = new JLabel(" ");

        CriterionForm(MatchCriterion existing) {
            MatchCriterion initial = existing != null ? existing : new MatchCriterion(MatchType.METHOD, "", "");
            for (int i = 0; i < TYPES.length; i++) if (TYPES[i] == initial.type()) typeCombo.setSelectedIndex(i);
            selectorField.setText(initial.selector());
            patternField.setText(initial.pattern());
            negateBox.setSelected(initial.negate());
            ignoreCaseBox.setSelected(initial.ignoreCase());
            List<String> chosen = StepTriggerRule.methodsFromPattern(initial.pattern());
            for (String method : METHODS) {
                JCheckBox box = new JCheckBox(method, chosen.contains(method));
                box.addActionListener(e -> patternField.setText(StepTriggerRule.methodPattern(
                        methodBoxes.values().stream().filter(JCheckBox::isSelected).map(JCheckBox::getText).toList())));
                methodBoxes.put(method, box);
                methodPanel.add(box);
            }
            errorLabel.setForeground(new Color(0xDC2626));

            GridBagConstraints lc = new GridBagConstraints();
            lc.anchor = GridBagConstraints.WEST; lc.insets = new Insets(3, 0, 3, 8); lc.gridx = 0;
            GridBagConstraints fc = new GridBagConstraints();
            fc.fill = GridBagConstraints.HORIZONTAL; fc.weightx = 1; fc.insets = new Insets(3, 0, 3, 0); fc.gridx = 1;
            int row = 0;
            lc.gridy = fc.gridy = row++; panel.add(new JLabel("Match on:"), lc); panel.add(typeCombo, fc);
            lc.gridy = fc.gridy = row++; panel.add(methodsLabel, lc); panel.add(methodPanel, fc);
            lc.gridy = fc.gridy = row++; panel.add(selectorLabel, lc); panel.add(selectorField, fc);
            lc.gridy = fc.gridy = row++; panel.add(patternLabel, lc); panel.add(patternField, fc);
            JPanel flags = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
            flags.add(negateBox); flags.add(Box.createHorizontalStrut(12)); flags.add(ignoreCaseBox);
            lc.gridy = fc.gridy = row++; panel.add(flags, fc);
            lc.gridy = fc.gridy = row; panel.add(errorLabel, fc);

            typeCombo.addActionListener(e -> {
                updateVisibility();
                java.awt.Window window = javax.swing.SwingUtilities.getWindowAncestor(panel);
                if (window != null) window.pack();
            });
            updateVisibility();
        }

        MatchType type() { return TYPES[typeCombo.getSelectedIndex()]; }

        private void updateVisibility() {
            MatchType type = type();
            boolean method = type == MatchType.METHOD;
            methodsLabel.setVisible(method);
            methodPanel.setVisible(method);
            selectorLabel.setVisible(type.needsSelector());
            selectorField.setVisible(type.needsSelector());
            selectorLabel.setText(switch (type) {
                case COOKIE -> "Cookie name:";
                case PARAMETER -> "Parameter name:";
                case JSON_PATH -> "JSON path:";
                default -> "Header name:";
            });
            patternLabel.setText(method ? "Or custom regex:" : "Pattern (regex):");
            patternField.setToolTipText(type == MatchType.JSON_PATH
                    ? "Regex over each selected value (any match counts); empty = the path only has to exist"
                    : type.needsSelector() ? "Empty = the " + selectorLabel.getText()
                    .replace(" name:", "").toLowerCase() + " only has to be present" : "Empty = matches anything");
            selectorField.setToolTipText(type == MatchType.JSON_PATH
                    ? "JSONPath, e.g. $.user.role, $..id, $.items[?(@.type=='admin')], $['a.b'] (a.b also works)" : null);
        }

        /** Validates the form; shows the problem inline and returns empty when it is not acceptable. */
        Optional<MatchCriterion> read() {
            MatchType type = type();
            String selector = type.needsSelector() ? selectorField.getText().strip() : "";
            String pattern = patternField.getText().strip();
            String error = null;
            if (type.needsSelector() && selector.isEmpty()) {
                error = selectorLabel.getText().replace(":", "") + " is required";
            } else if (type == MatchType.JSON_PATH && dev.nquangit.corestra.access.evaluate.JsonPathSelector.validate(selector).isPresent()) {
                error = dev.nquangit.corestra.access.evaluate.JsonPathSelector.validate(selector).get();
            } else if (type == MatchType.METHOD && pattern.isEmpty()) {
                error = "Select at least one method or enter a regex";
            } else {
                try {
                    java.util.regex.Pattern.compile(pattern);
                } catch (java.util.regex.PatternSyntaxException invalid) {
                    error = "Invalid regex: " + invalid.getDescription()
                            + (invalid.getIndex() >= 0 ? " near index " + invalid.getIndex() : "");
                }
            }
            errorLabel.setText(error == null ? " " : error);
            if (error != null) return Optional.empty();
            return Optional.of(new MatchCriterion(type, selector, pattern, negateBox.isSelected(), ignoreCaseBox.isSelected()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Refresh
    // ─────────────────────────────────────────────────────────────────────────

    private void refresh() {
        refreshing = true;
        try {
            FlowStep step = controller.selectedStep();
            FlowDefinition active = controller.activeFlow();
            boolean hasStep = step != null && active != null
                    && active.steps().stream().anyMatch(s -> s.id().equals(step.id()));

            displayedFlowId = hasStep ? active.id() : null;
            displayedStepId = hasStep ? step.id() : null;
            inputPanel.refresh(hasStep ? active : null, hasStep ? step : null);
            enabledBox.setEnabled(hasStep);
            inheritSessionBox.setEnabled(hasStep);
            sessionOriginsField.setEnabled(hasStep && inheritSessionBox.isSelected());
            toolBoxes.values().forEach(cb -> cb.setEnabled(hasStep));
            matchModeCombo.setEnabled(hasStep);
            criteriaTable.setEnabled(hasStep);

            if (!hasStep) {
                stepNameLabel.setText(active != null
                        ? "Select a step to configure its trigger" : "No flow selected");
                enabledBox.setSelected(false);
                inheritSessionBox.setSelected(false); sessionOriginsField.setText("");
                toolBoxes.values().forEach(cb -> cb.setSelected(false));
                criteriaModel.setRowCount(0);
                criteriaHint.setText(" ");
                scopeMatchedBtn.setSelected(true);
                scopeStepCombo.removeAllItems();
                scopeStepCombo.setEnabled(false);
                scopeWarningLabel.setText(" ");
                scopeMatchedBtn.setEnabled(false);
                scopeSpecificBtn.setEnabled(false);
                scopeFullBtn.setEnabled(false);
                return;
            }

            stepNameLabel.setText("Step: " + step.name());
            StepTriggerRule rule = step.triggerRule();
            enabledBox.setSelected(rule.enabled());
            inheritSessionBox.setSelected(rule.inheritSession());
            sessionOriginsField.setText(String.join(", ", rule.sessionOrigins()));
            sessionOriginsField.setEnabled(rule.inheritSession());

            List<String> allowed = rule.allowedToolTypes();
            toolBoxes.forEach((type, cb) ->
                    cb.setSelected("EXTENSIONS".equals(type)
                            ? allowed.contains(type) || allowed.contains("EXTENDER")
                            : allowed.isEmpty() || allowed.contains(type)));

            // Re-enable scope controls for a valid step.
            scopeMatchedBtn.setEnabled(true);
            scopeSpecificBtn.setEnabled(true);
            scopeFullBtn.setEnabled(true);

            // Populate scope combo with steps at or after the selected step.
            List<FlowStep> allSteps = active.steps();
            int matchedIdx = -1;
            for (int i = 0; i < allSteps.size(); i++) {
                if (allSteps.get(i).id().equals(step.id())) { matchedIdx = i; break; }
            }
            scopeStepCombo.removeAllItems();
            Map<String, Long> nameCounts = allSteps.stream().collect(java.util.stream.Collectors.groupingBy(
                    s -> s.name().strip(), java.util.stream.Collectors.counting()));
            for (int i = matchedIdx; i >= 0 && i < allSteps.size(); i++) {
                scopeStepCombo.addItem(new ScopeStepEntry(allSteps.get(i).id(), stepLabel(allSteps.get(i), i, nameCounts)));
            }

            // Set scope radio and combo from saved rule.
            StepTriggerRule.ExecutionScope savedScope = rule.scope();
            String savedStopId = rule.stopAtStepId();
            switch (savedScope) {
                case MATCHED_STEP -> { scopeMatchedBtn.setSelected(true); scopeStepCombo.setEnabled(false); }
                case FULL_FLOW    -> { scopeFullBtn.setSelected(true);    scopeStepCombo.setEnabled(false); }
                case STOP_AT_STEP -> {
                    scopeSpecificBtn.setSelected(true); scopeStepCombo.setEnabled(true);
                    for (int i = 0; i < scopeStepCombo.getItemCount(); i++) {
                        if (scopeStepCombo.getItemAt(i).id.equals(savedStopId)) {
                            scopeStepCombo.setSelectedIndex(i); break;
                        }
                    }
                }
            }

            // Reorder warning: savedStopId present but not in combo (step moved before match).
            boolean reorderWarning = savedScope == StepTriggerRule.ExecutionScope.STOP_AT_STEP
                    && !savedStopId.isEmpty()
                    && IntStream.range(0, scopeStepCombo.getItemCount())
                            .noneMatch(i -> scopeStepCombo.getItemAt(i).id.equals(savedStopId));
            scopeWarningLabel.setText(reorderWarning
                    ? "⚠ Stop step is no longer reachable — will fall back to \"Up to this step\""
                    : " ");

            matchModeCombo.setSelectedIndex(rule.matchMode() == StepTriggerRule.MatchMode.ANY ? 1 : 0);
            criteriaModel.setRowCount(0);
            for (MatchCriterion c : rule.criteria()) {
                criteriaModel.addRow(new Object[]{c.describe()});
            }
            criteriaHint.setText(rule.criteria().isEmpty()
                    ? "No rules: matches every request. Right-click to add." : " ");
        } finally {
            refreshing = false;
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Save
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Saves the enabled flag and tool filter from the UI controls.
     * Criteria changes go through {@link #commitCriteria} directly.
     */
    private void saveTrigger() {
        if (refreshing) return;
        FlowStep step = controller.selectedStep();
        FlowDefinition active = controller.activeFlow();
        if (step == null || active == null) return;
        if (!Objects.equals(displayedFlowId, active.id()) || !Objects.equals(displayedStepId, step.id())) return;
        if (active.steps().stream().noneMatch(s -> s.id().equals(step.id()))) return;

        List<String> selectedTools = new ArrayList<>();
        toolBoxes.forEach((type, cb) -> { if (cb.isSelected()) selectedTools.add(type); });
        // Empty legacy filters retain "all ordinary tools"; Extensions requires an explicit opt-in.
        List<String> allowedTools = selectedTools.isEmpty() ? List.of(StepTriggerRule.NO_TOOLS)
                : selectedTools.size() == TOOL_ENTRIES.length - 1 && !selectedTools.contains("EXTENSIONS")
                ? List.of() : List.copyOf(selectedTools);

        StepTriggerRule.ExecutionScope scope = scopeMatchedBtn.isSelected()
                ? StepTriggerRule.ExecutionScope.MATCHED_STEP
                : scopeFullBtn.isSelected()
                        ? StepTriggerRule.ExecutionScope.FULL_FLOW
                        : StepTriggerRule.ExecutionScope.STOP_AT_STEP;
        ScopeStepEntry selectedStop = (ScopeStepEntry) scopeStepCombo.getSelectedItem();
        String stopAtStepId = (scope == StepTriggerRule.ExecutionScope.STOP_AT_STEP && selectedStop != null)
                ? selectedStop.id : "";

        StepTriggerRule current = step.triggerRule();
        StepTriggerRule updated;
        try {
            List<String> origins = java.util.Arrays.stream(sessionOriginsField.getText().split(","))
                    .map(String::strip).filter(value -> !value.isEmpty()).toList();
            updated = new StepTriggerRule(enabledBox.isSelected(), allowedTools, current.criteria(), scope,
                    stopAtStepId, inheritSessionBox.isSelected(), origins, inputPanel.bindings(),
                    matchModeCombo.getSelectedIndex() == 1 ? StepTriggerRule.MatchMode.ANY : StepTriggerRule.MatchMode.ALL);
        } catch (IllegalArgumentException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Invalid session origin", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (updated.equals(current)) return;
        commitRule(step, updated);
    }

    private void commitRule(FlowStep step, StepTriggerRule newRule) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;
        FlowStep updated = step.withTriggerRule(newRule);
        List<FlowStep> steps = new ArrayList<>(active.steps());
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).id().equals(updated.id())) { steps.set(i, updated); break; }
        }
        controller.updateFlow(new FlowDefinition(
                active.id(), active.name(), active.description(), active.enabled(),
                steps, active.rules(), active.aggregation(), active.triggerConfig()));
        controller.setSelectedStep(updated);
    }

    /** Step name for the stop-at combo; duplicate names get "#position", never the step id. */
    static String stepLabel(FlowStep step, int index, Map<String, Long> nameCounts) {
        String name = step.name().strip();
        return nameCounts.getOrDefault(name, 1L) > 1 ? name + " #" + (index + 1) : name;
    }

    private static final class ScopeStepEntry {
        final String id;
        final String name;
        ScopeStepEntry(String id, String name) { this.id = id; this.name = name; }
        @Override public String toString() { return name; }
    }
}
