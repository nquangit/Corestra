package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion.MatchType;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.TableHeaderBar;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Step-level auto-trigger configuration in four sections — When (tools, match mode, match rules), What runs (steps),
 * As whom (profiles, session of the triggering request), Where (extra session origins) — under a one-line summary.
 * Every control auto-saves; a {@code refreshing} flag prevents listener loops.
 */
public final class TriggerPanel extends JPanel {

    private static final String[][] TOOL_ENTRIES = {
            {"Proxy",    "PROXY"},
            {"Repeater", "REPEATER"},
            {"Scanner",  "SCANNER"},
            {"Intruder", "INTRUDER"},
            {"Target",   "TARGET"},
            {"Logger",   "LOGGER"},
            {"Extensions", "EXTENSIONS"},
    };

    private final FlowWorkspaceController controller;
    private final AccessUiController access;
    private final TriggerInputsPanel inputPanel;

    private final WrappedText summary = new WrappedText(" ", 380);
    private final JCheckBox enabledBox = new JCheckBox("Enable auto-trigger for this step");
    final ChipField toolChips = ChipField.toggle(IntStream.range(0, TOOL_ENTRIES.length).mapToObj(i -> TOOL_ENTRIES[i][0]).toList());
    private final DefaultTableModel criteriaModel = new DefaultTableModel(new String[]{"Match rule"}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable criteriaTable = EnumLabels.install(new JTable(criteriaModel));
    private final SegmentedControl<StepTriggerRule.MatchMode> matchMode = new SegmentedControl<StepTriggerRule.MatchMode>()
            .addSegment(StepTriggerRule.MatchMode.ALL, "All rules", "Every match rule must match (AND)")
            .addSegment(StepTriggerRule.MatchMode.ANY, "Any rule", "At least one match rule matches (OR)");

    private boolean refreshing = false;
    private String displayedFlowId;
    private String displayedStepId;

    private final SegmentedControl<StepTriggerRule.ExecutionScope> scope = new SegmentedControl<StepTriggerRule.ExecutionScope>()
            .addSegment(StepTriggerRule.ExecutionScope.MATCHED_STEP, "Up to this step", "Earlier steps, then this step on the live request")
            .addSegment(StepTriggerRule.ExecutionScope.STOP_AT_STEP, "Up to step…", "Continue after this step until the chosen step")
            .addSegment(StepTriggerRule.ExecutionScope.FULL_FLOW, "Full flow", "Continue to the last step");
    private final JComboBox<ScopeStepEntry> scopeStepCombo = new JComboBox<>();
    private final JLabel scopeWarningLabel = new JLabel(" ");
    private final JCheckBox inheritSessionBox = new JCheckBox("Use the session of the triggering request for the whole run");
    final ChipField sessionOrigins = ChipField.free("Exact origin, e.g. https://api.example.test:443, then Enter").splitOnWhitespace(true);

    public TriggerPanel(FlowWorkspaceController controller) {
        this(controller, null);
    }

    /** Creates a trigger editor with optional shared profile sources. */
    public TriggerPanel(FlowWorkspaceController controller, AccessUiController access) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.access = access;
        this.inputPanel = new TriggerInputsPanel(access, this::saveTrigger);

        toolChips.setName("triggerTools");
        toolChips.setToolTipText("No tool = never triggers. Extensions must be enabled explicitly (Corestra's own sends are excluded); keep host/path rules specific.");
        criteriaTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        criteriaTable.setFillsViewportHeight(true);
        criteriaTable.getTableHeader().setReorderingAllowed(false);
        criteriaTable.setPreferredScrollableViewportSize(new Dimension(0, 90));
        criteriaTable.setName("triggerCriteria");
        TableHeaderBar criteriaBar = RowActions.on(criteriaTable)
                .add("Add match rule", this::addCriterion)
                .edit(this::editCriterion)
                .item("Duplicate", this::duplicateCriterion)
                .remove(this::removeCriterion)
                .clearAll("match rules", this::clearAllCriteria)
                .install().headerBar("Match rules");
        criteriaBar.addTrailing(matchMode);
        matchMode.setName("triggerMatchMode");
        summary.setName("triggerSummary");

        JComponent content = Section.stack(
                summaryStrip(),
                Section.of("When", "Which Burp tools and requests start this step.", whenBody(criteriaBar)),
                Section.of("What runs", null, whatBody()),
                Section.of("As whom", "Optional profile inputs; no login or session is injected automatically.", asWhomBody()),
                Section.of("Where", "Extra origins that may share the triggering session (empty = its own origin only).", sessionOrigins));
        content.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        // One column that follows the panel width: fits the ~450 px Flowise left column without scrolling sideways.
        dev.nquangit.corestra.ui.component.WidthTrackingPanel column = new dev.nquangit.corestra.ui.component.WidthTrackingPanel(new BorderLayout());
        column.add(content, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(column, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        wireListeners();
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Layout
    // ─────────────────────────────────────────────────────────────────────────

    private JComponent summaryStrip() {
        JPanel strip = new JPanel(new BorderLayout(10, 0));
        strip.setOpaque(false);
        enabledBox.setOpaque(false);
        strip.add(enabledBox, BorderLayout.WEST);
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(summary, () -> UiPalette.muted());
        strip.add(summary, BorderLayout.CENTER);
        return strip;
    }

    private JComponent whenBody(TableHeaderBar criteriaBar) {
        JPanel tools = new JPanel(new BorderLayout(8, 0));
        tools.setOpaque(false);
        tools.add(new JLabel("Tools"), BorderLayout.WEST);
        tools.add(toolChips, BorderLayout.CENTER);
        JPanel criteria = new JPanel(new BorderLayout(0, 2));
        criteria.setOpaque(false);
        criteria.add(criteriaBar, BorderLayout.NORTH);
        JComponent table = EmptyHint.wrap(criteriaTable, "No match rules: every request from the selected tools matches.",
                EmptyHint.action("+ Add match rule", this::addCriterion));
        table.setPreferredSize(new Dimension(0, 110));
        criteria.add(table, BorderLayout.CENTER);
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        body.add(tools, BorderLayout.NORTH);
        body.add(criteria, BorderLayout.CENTER);
        return body;
    }

    private JComponent whatBody() {
        // Scope, then the stop step on its own row: one column.
        JPanel scopeRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        scopeRow.setOpaque(false);
        scopeRow.add(scope);
        JPanel stopRow = new JPanel(new BorderLayout(6, 0));
        stopRow.setOpaque(false);
        stopRow.add(new JLabel("Stop after:"), BorderLayout.WEST);
        stopRow.add(scopeStepCombo, BorderLayout.CENTER);
        scopeStepCombo.setPrototypeDisplayValue(new ScopeStepEntry("", "A step name of moderate length"));
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(scopeWarningLabel, () -> UiPalette.Tone.WARN.foreground());
        JPanel body = new JPanel(new BorderLayout(0, 4));
        body.setOpaque(false);
        body.add(scopeRow, BorderLayout.NORTH);
        body.add(stopRow, BorderLayout.CENTER);
        body.add(scopeWarningLabel, BorderLayout.SOUTH);
        return body;
    }

    private JComponent asWhomBody() {
        inheritSessionBox.setOpaque(false);
        inheritSessionBox.setToolTipText("Pins the initiating Session Profile and tool across all executed steps; session changes stop the run");
        JPanel body = new JPanel(new BorderLayout(0, 4));
        body.setOpaque(false);
        body.add(inputPanel, BorderLayout.CENTER);
        body.add(inheritSessionBox, BorderLayout.SOUTH);
        return body;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Listeners
    // ─────────────────────────────────────────────────────────────────────────

    private void wireListeners() {
        inheritSessionBox.addActionListener(e -> { sessionOrigins.setEnabled(inheritSessionBox.isSelected()); saveTrigger(); });
        sessionOrigins.addChangeListener(values -> saveTrigger());
        enabledBox.addActionListener(e -> saveTrigger());
        toolChips.addChangeListener(values -> saveTrigger());
        scope.addChangeListener(value -> { scopeStepCombo.setEnabled(value == StepTriggerRule.ExecutionScope.STOP_AT_STEP); saveTrigger(); });
        scopeStepCombo.addActionListener(e -> saveTrigger());
        matchMode.addChangeListener(value -> saveTrigger());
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
        while (FormDialogs.showForm(this, form.panel, title, "flowise.triggerCriterion")) {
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
            dev.nquangit.corestra.ui.component.ThemeChanges.foreground(errorLabel, () -> UiPalette.Tone.BAD.foreground());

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
            patternField.setToolTipText(Tooltips.text(type == MatchType.JSON_PATH
                    ? "Regex over each selected value (any match counts); empty = the path only has to exist"
                    : type.needsSelector() ? "Empty = the " + selectorLabel.getText()
                    .replace(" name:", "").toLowerCase() + " only has to be present" : "Empty = matches anything"));
            selectorField.setToolTipText(Tooltips.text(type == MatchType.JSON_PATH
                    ? "JSONPath, e.g. $.user.role, $..id, $.items[?(@.type=='admin')], $['a.b'] (a.b also works)" : null));
        }

        /** Validates the form; shows the problem inline and returns empty when it is not acceptable. */
        Optional<MatchCriterion> read() {
            MatchType type = type();
            String selector = type.needsSelector() ? selectorField.getText().strip() : "";
            String pattern = patternField.getText().strip();
            String error = null;
            if (type.needsSelector() && selector.isEmpty()) {
                error = selectorLabel.getText().replace(":", "") + " is required";
            } else if (type == MatchType.JSON_PATH && dev.nquangit.corestra.http.json.JsonPathSelector.validate(selector).isPresent()) {
                error = dev.nquangit.corestra.http.json.JsonPathSelector.validate(selector).get();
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
            toolChips.setEnabled(hasStep);
            matchMode.setEnabled(hasStep);
            criteriaTable.setEnabled(hasStep);
            scope.setEnabled(hasStep);

            if (!hasStep) {
                summary.setText(active != null ? "Select a step to configure its trigger." : "No flow selected.");
                enabledBox.setSelected(false);
                inheritSessionBox.setSelected(false);
                sessionOrigins.setValues(List.of());
                sessionOrigins.setEnabled(false);
                toolChips.setValues(List.of());
                criteriaModel.setRowCount(0);
                scope.setSelected(StepTriggerRule.ExecutionScope.MATCHED_STEP);
                scopeStepCombo.removeAllItems();
                scopeStepCombo.setEnabled(false);
                scopeWarningLabel.setText(" ");
                return;
            }

            StepTriggerRule rule = step.triggerRule();
            enabledBox.setSelected(rule.enabled());
            inheritSessionBox.setSelected(rule.inheritSession());
            if (!sessionOrigins.getValues().equals(rule.sessionOrigins())) sessionOrigins.setValues(rule.sessionOrigins());
            sessionOrigins.setEnabled(rule.inheritSession());

            List<String> allowed = rule.allowedToolTypes();
            List<String> chosen = new ArrayList<>();
            for (String[] entry : TOOL_ENTRIES) {
                boolean on = "EXTENSIONS".equals(entry[1])
                        ? allowed.contains(entry[1]) || allowed.contains("EXTENDER")
                        : allowed.isEmpty() || allowed.contains(entry[1]);
                if (on) chosen.add(entry[0]);
            }
            toolChips.setValues(chosen);

            List<FlowStep> allSteps = active.steps();
            int matchedIdx = indexOf(active, step.id());
            scopeStepCombo.removeAllItems();
            Map<String, Long> nameCounts = allSteps.stream().collect(Collectors.groupingBy(s -> s.name().strip(), Collectors.counting()));
            for (int i = matchedIdx; i >= 0 && i < allSteps.size(); i++) {
                scopeStepCombo.addItem(new ScopeStepEntry(allSteps.get(i).id(), stepLabel(allSteps.get(i), i, nameCounts)));
            }
            scope.setSelected(rule.scope());
            scopeStepCombo.setEnabled(rule.scope() == StepTriggerRule.ExecutionScope.STOP_AT_STEP);
            if (rule.scope() == StepTriggerRule.ExecutionScope.STOP_AT_STEP) {
                for (int i = 0; i < scopeStepCombo.getItemCount(); i++) {
                    if (scopeStepCombo.getItemAt(i).id.equals(rule.stopAtStepId())) { scopeStepCombo.setSelectedIndex(i); break; }
                }
            }
            // Reorder warning: the stop step moved before the matched step.
            boolean reorderWarning = rule.scope() == StepTriggerRule.ExecutionScope.STOP_AT_STEP
                    && !rule.stopAtStepId().isEmpty()
                    && IntStream.range(0, scopeStepCombo.getItemCount()).noneMatch(i -> scopeStepCombo.getItemAt(i).id.equals(rule.stopAtStepId()));
            scopeWarningLabel.setText(reorderWarning ? "⚠ The stop step is no longer reachable; runs fall back to \"Up to this step\"." : " ");

            matchMode.setSelected(rule.matchMode());
            criteriaModel.setRowCount(0);
            for (MatchCriterion c : rule.criteria()) criteriaModel.addRow(new Object[]{c.describe()});
            summary.setText(summary(active, step, actorName(rule)));
        } finally {
            refreshing = false;
        }
    }

    private String actorName(StepTriggerRule rule) {
        String id = rule.inputBindings().authProfileId();
        if (access == null || id == null || id.isBlank()) return "";
        return access.authProfile(id).map(profile -> profile.name()).orElse("");
    }

    private static int indexOf(FlowDefinition flow, String stepId) {
        for (int i = 0; i < flow.steps().size(); i++) if (flow.steps().get(i).id().equals(stepId)) return i;
        return -1;
    }

    /**
     * One sentence describing the trigger, e.g. "Runs steps 1–3 as alice when Proxy/Repeater sends a request matching
     * all 2 rules."
     */
    static String summary(FlowDefinition flow, FlowStep step, String actor) {
        StepTriggerRule rule = step.triggerRule();
        if (!rule.enabled()) return "Off: this step never starts automatically.";
        List<String> tools = rule.allowedToolTypes();
        if (tools.contains(StepTriggerRule.NO_TOOLS)) return "Never fires: no source tool is selected.";
        String who = tools.isEmpty() ? "any Burp tool" : tools.stream().map(TriggerPanel::toolLabel).collect(Collectors.joining("/"));
        int matched = indexOf(flow, step.id());
        int stop = switch (rule.scope()) {
            case MATCHED_STEP -> matched;
            case FULL_FLOW -> flow.steps().size() - 1;
            case STOP_AT_STEP -> {
                int index = indexOf(flow, rule.stopAtStepId());
                yield index >= matched ? index : matched;
            }
        };
        String steps = stop <= 0 ? "step 1" : "steps 1–" + (stop + 1);
        String as = rule.inheritSession() ? " with the triggering request's session"
                : actor == null || actor.isBlank() ? "" : " as " + actor;
        int count = rule.criteria().size();
        String match = count == 0 ? "any request"
                : count == 1 ? "a request matching 1 rule"
                : "a request matching " + (rule.matchMode() == StepTriggerRule.MatchMode.ANY ? "any of " : "all ") + count + " rules";
        return "Runs " + steps + as + " when " + who + " sends " + match + ".";
    }

    /**
     * The summary card of a step's trigger: label/value lines (When, Runs, As, Also) for an enabled trigger; one "Off"
     * line otherwise.
     */
    static List<String[]> card(FlowDefinition flow, FlowStep step, String actor) {
        StepTriggerRule rule = step.triggerRule();
        List<String[]> lines = new ArrayList<>();
        if (!rule.enabled()) {
            lines.add(new String[]{"Off", "this step never starts automatically."});
            return lines;
        }
        List<String> tools = rule.allowedToolTypes();
        String who = tools.contains(StepTriggerRule.NO_TOOLS) ? "no tool"
                : tools.isEmpty() ? "any Burp tool" : tools.stream().map(TriggerPanel::toolLabel).collect(Collectors.joining(", "));
        String match = rule.criteria().isEmpty() ? "any request"
                : rule.criteria().stream().map(MatchCriterion::describe)
                .collect(Collectors.joining(rule.matchMode() == StepTriggerRule.MatchMode.ANY ? " or " : " and "));
        lines.add(new String[]{"When", who + " sends " + match});
        int matched = indexOf(flow, step.id());
        int stop = switch (rule.scope()) {
            case MATCHED_STEP -> matched;
            case FULL_FLOW -> flow.steps().size() - 1;
            case STOP_AT_STEP -> Math.max(matched, indexOf(flow, rule.stopAtStepId()));
        };
        lines.add(new String[]{"Runs", (stop <= 0 ? "step 1" : "steps 1–" + (stop + 1))
                + (stop > matched ? ", this step on the live request" : " (this step on the live request)")});
        lines.add(new String[]{"As", rule.inheritSession() ? "the triggering request's session"
                : actor == null || actor.isBlank() ? "no Auth Profile (values from earlier steps)" : actor});
        List<String> also = new ArrayList<>();
        if (rule.inheritSession() && !rule.sessionOrigins().isEmpty()) also.add("session shared with " + String.join(", ", rule.sessionOrigins()));
        int skipped = rule.inputBindings().excludedTargetRuleIds().size();
        if (skipped > 0) also.add("skips " + skipped + " inject rule" + (skipped == 1 ? "" : "s") + " on the live request");
        if (!also.isEmpty()) lines.add(new String[]{"Also", String.join("; ", also)});
        return lines;
    }

    /** Why an enabled trigger will not work as configured; empty when nothing is wrong. */
    static List<String> problems(FlowDefinition flow, FlowStep step) {
        StepTriggerRule rule = step.triggerRule();
        List<String> problems = new ArrayList<>();
        if (!rule.enabled()) return problems;
        if (rule.allowedToolTypes().contains(StepTriggerRule.NO_TOOLS)) problems.add("No source tool: it never fires");
        if (rule.scope() == StepTriggerRule.ExecutionScope.STOP_AT_STEP && indexOf(flow, rule.stopAtStepId()) < indexOf(flow, step.id()))
            problems.add("Stop step unreachable: runs only up to this step");
        if (!flow.enabled()) problems.add("Flow disabled in ⚙ Flow settings");
        return problems;
    }

    private static String toolLabel(String type) {
        if ("EXTENDER".equals(type)) return "Extensions";
        for (String[] entry : TOOL_ENTRIES) if (entry[1].equals(type)) return entry[0];
        return type;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Save
    // ─────────────────────────────────────────────────────────────────────────

    private void saveTrigger() {
        if (refreshing) return;
        FlowStep step = controller.selectedStep();
        FlowDefinition active = controller.activeFlow();
        if (step == null || active == null) return;
        if (!Objects.equals(displayedFlowId, active.id()) || !Objects.equals(displayedStepId, step.id())) return;
        if (active.steps().stream().noneMatch(s -> s.id().equals(step.id()))) return;

        List<String> chosen = toolChips.getValues();
        List<String> selectedTools = new ArrayList<>();
        for (String[] entry : TOOL_ENTRIES) if (chosen.contains(entry[0])) selectedTools.add(entry[1]);
        // Empty legacy filters retain "all ordinary tools"; Extensions requires an explicit opt-in.
        List<String> allowedTools = selectedTools.isEmpty() ? List.of(StepTriggerRule.NO_TOOLS)
                : selectedTools.size() == TOOL_ENTRIES.length - 1 && !selectedTools.contains("EXTENSIONS")
                ? List.of() : List.copyOf(selectedTools);

        StepTriggerRule.ExecutionScope chosenScope = Objects.requireNonNullElse(scope.getSelected(), StepTriggerRule.ExecutionScope.MATCHED_STEP);
        ScopeStepEntry selectedStop = (ScopeStepEntry) scopeStepCombo.getSelectedItem();
        String stopAtStepId = chosenScope == StepTriggerRule.ExecutionScope.STOP_AT_STEP && selectedStop != null ? selectedStop.id : "";

        StepTriggerRule current = step.triggerRule();
        StepTriggerRule updated;
        try {
            updated = new StepTriggerRule(enabledBox.isSelected(), allowedTools, current.criteria(), chosenScope,
                    stopAtStepId, inheritSessionBox.isSelected(), sessionOrigins.getValues(), inputPanel.bindings(),
                    Objects.requireNonNullElse(matchMode.getSelected(), StepTriggerRule.MatchMode.ALL));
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
        steps.replaceAll(s -> s.id().equals(updated.id()) ? updated : s);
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
