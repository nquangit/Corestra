package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.ThemeBorder;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.TriggerAggregation;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion.MatchType;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.ChipValues;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.TableHeaderBar;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Step-level auto-trigger configuration in five sections — When (tools, match rules edited inline, match mode), What
 * runs (steps), As whom (profiles, session of the triggering request), Where (extra session origins), Live response
 * (this trigger's aggregation) — under a one-line summary. Every control auto-saves; a {@code refreshing} flag prevents
 * listener loops. Enabling a trigger without match rules fills Method + Host + Path from the step's request.
 */
public final class TriggerPanel extends JPanel implements UnsavedChanges {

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
    private final JCheckBox enabledBox = new SwitchBox("Enable auto-trigger for this step");
    final ChipField toolChips = ChipField.toggle(IntStream.range(0, TOOL_ENTRIES.length).mapToObj(i -> TOOL_ENTRIES[i][0]).toList());
    private final DefaultTableModel criteriaModel = new DefaultTableModel(new String[]{"Match rule"}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable criteriaTable = EnumLabels.install(new JTable(criteriaModel));
    private final SegmentedControl<StepTriggerRule.MatchMode> matchMode = new SegmentedControl<StepTriggerRule.MatchMode>()
            .addSegment(StepTriggerRule.MatchMode.ALL, "All rules", "Every match rule must match (AND)")
            .addSegment(StepTriggerRule.MatchMode.ANY, "Any rule", "At least one match rule matches (OR)");
    final StyledButton fromRequest = StyledButton.ghost("↻ From request");
    /** Inline match rule editor (Apply/Cancel) under the list; hidden while no rule is being edited. */
    private final JPanel criterionEditorHost = new JPanel(new BorderLayout());
    CriterionForm criterionEditor;
    private int editingRow = -1;

    private final JCheckBox aggEnabled = new SwitchBox("Add the output of these steps to the live response");
    final SegmentedControl<AggregationPlan.Mode> aggMode = new SegmentedControl<AggregationPlan.Mode>()
            .addSegment(AggregationPlan.Mode.APPEND_RAW_RESPONSES, "Raw responses", "Each included step's response body, in step order")
            .addSegment(AggregationPlan.Mode.APPEND_NORMALIZED_SUMMARIES, "Summaries", "Per included step: step, status code, then the body")
            .addSegment(AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS, "Extracted variables", "name=value lines extracted by the included steps (no variable = all)");
    /** One check box per step of this trigger's run range, named {@code aggregationStep.<id>}. */
    final JPanel aggSteps = new JPanel(new GridBagLayout());
    private final JLabel aggCount = new JLabel(" ");
    final ChipField aggVars = ChipField.free("Variable name, then Enter").splitOnWhitespace(true);
    private final JPanel aggVarsRow = new JPanel(new BorderLayout(8, 0));

    private boolean refreshing = false;
    /** From this viewport width the sections sit in two columns. */
    static final int TWO_COLUMNS_WIDTH = 760;
    private final dev.nquangit.corestra.ui.component.WidthTrackingPanel column = new dev.nquangit.corestra.ui.component.WidthTrackingPanel(new BorderLayout());
    private JComponent strip, when, what, who, where, live;
    private boolean twoColumns;
    private String displayedFlowId;
    private String displayedStepId;

    private final SegmentedControl<StepTriggerRule.ExecutionScope> scope = new SegmentedControl<StepTriggerRule.ExecutionScope>()
            .addSegment(StepTriggerRule.ExecutionScope.MATCHED_STEP, "Up to this step", "Earlier steps, then this step on the live request")
            .addSegment(StepTriggerRule.ExecutionScope.STOP_AT_STEP, "Up to step…", "Continue after this step until the chosen step")
            .addSegment(StepTriggerRule.ExecutionScope.FULL_FLOW, "Full flow", "Continue to the last step");
    private final JComboBox<ScopeStepEntry> scopeStepCombo = new JComboBox<>();
    private final JLabel scopeWarningLabel = new JLabel(" ");
    private final JCheckBox inheritSessionBox = new SwitchBox("Use the session of the triggering request for the whole run");
    private final JCheckBox replaceSessionBox = new SwitchBox("Let this step's rules replace that session");
    /** Where the session comes from: the applied Session profile, or the request itself read by a provider's rules. */
    final JComboBox<SessionSource> sessionSource = new JComboBox<>();
    final ChipField sessionOrigins = ChipField.free("Exact origin, e.g. https://api.example.test:443, then Enter").splitOnWhitespace(true)
            .validator(TriggerPanel::originProblem);
    final JLabel originsProblem = new JLabel();

    public TriggerPanel(FlowWorkspaceController controller) {
        this(controller, null);
    }

    private final dev.nquangit.corestra.ui.component.UndoSlot criteriaUndo = new dev.nquangit.corestra.ui.component.UndoSlot();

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
        criteriaTable.setName("triggerCriteria");
        TableHeaderBar criteriaBar = RowActions.on(criteriaTable)
                .add("Add match rule", this::addCriterion)
                .edit(this::editCriterion)
                .item("Duplicate", this::duplicateCriterion)
                .remove(this::removeCriterion)
                .add("Clear all", this::clearAllCriteria).group(dev.nquangit.corestra.ui.component.MenuGroup.DELETE).hiddenWhen(() -> criteriaTable.getRowCount() == 0)
                .undo(criteriaUndo)
                .install().headerBar("Match rules");
        fromRequest.setName("triggerFromRequest");
        fromRequest.setToolTipText("Add the Method, Host and Path rules of this step's request that are missing");
        fromRequest.addActionListener(e -> addFromRequest());
        criteriaBar.addTrailing(fromRequest);
        matchMode.setName("triggerMatchMode");
        summary.setName("triggerSummary");
        criterionEditorHost.setOpaque(false);
        criterionEditorHost.setVisible(false);
        criteriaTable.getSelectionModel().addListSelectionListener(e -> {
            int row = criteriaTable.getSelectedRow();
            if (!e.getValueIsAdjusting() && !refreshing && row >= 0) openCriterionEditor(row);
        });

        strip = summaryStrip();
        when = keepHeight(Section.of("When", "Which Burp tools and requests start this step.", whenBody(criteriaBar)));
        what = keepHeight(Section.of("What runs", null, whatBody()));
        who = keepHeight(Section.of("As whom", "Optional profile inputs; no login or session is injected automatically.", asWhomBody()));
        where = keepHeight(Section.of("Where", "Extra origins that may share the triggering session (empty = its own origin only).", originsBody()));
        live = keepHeight(Section.of("Live response", "What this trigger adds to the response of the request that fired it.", liveBody()));
        // Follows the panel width: one column when narrow, When | the rest side by side when wide (rail drawer).
        JScrollPane scroll = new JScrollPane(column, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        layoutColumns(false);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) {
                layoutColumns(scroll.getViewport().getWidth() >= TWO_COLUMNS_WIDTH);
            }
        });
        wireListeners();
        controller.addSelectionVeto((flow, step) -> flow != null && step != null && flow.id().equals(displayedFlowId)
                && step.id().equals(displayedStepId) || mayLeave(hasUnsavedChanges()));
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Layout
    // ─────────────────────────────────────────────────────────────────────────

    /** Lays the sections out in one column, or When | What runs · As whom · Where (no-op when unchanged). */
    void layoutColumns(boolean two) {
        if (column.getComponentCount() > 0 && two == twoColumns) return;
        twoColumns = two;
        column.removeAll();
        JComponent content;
        if (two) {
            // Equal columns that never fall back to minimum sizes (GridBag does when the row is narrower than preferred).
            JPanel row = new JPanel(new java.awt.GridLayout(1, 2, 16, 0));
            row.setOpaque(false);
            row.add(top(Section.stack(when)));
            row.add(top(Section.stack(what, who, where, live)));
            content = Section.stack(strip, keepHeight(row));
        } else {
            content = Section.stack(strip, when, what, who, where, live);
        }
        content.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        column.add(content, BorderLayout.NORTH);
        column.revalidate();
        column.repaint();
    }

    boolean twoColumns() {
        return twoColumns;
    }

    /** The trigger view's header already shows the summary. */
    void hideSummary() {
        summary.setVisible(false);
    }

    /**
     * Keeps {@code component}'s preferred height as its minimum: a GridBag stack narrower than its preferred width lays
     * everything out at minimum size, which collapsed the match rules list and the chip fields.
     */
    private static JComponent keepHeight(JComponent component) {
        JPanel box = new JPanel(new BorderLayout()) {
            @Override public Dimension getMinimumSize() { return new Dimension(0, getPreferredSize().height); }
        };
        box.setOpaque(false);
        box.add(component, BorderLayout.CENTER);
        return box;
    }

    private static JComponent top(JComponent component) {
        JPanel box = new JPanel(new BorderLayout());
        box.setOpaque(false);
        box.add(component, BorderLayout.NORTH);
        return box;
    }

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
                EmptyHint.action("+ Add match rule", this::addCriterion), EmptyHint.action("↻ From request", this::addFromRequest));
        // At least 4 rows (up to 8) whatever the layout does with minimum sizes.
        JPanel tableBox = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                int rows = Math.min(8, Math.max(4, criteriaModel.getRowCount() + 1));
                return new Dimension(0, criteriaTable.getRowHeight() * rows
                        + criteriaTable.getTableHeader().getPreferredSize().height + 6);
            }
            @Override public Dimension getMinimumSize() { return getPreferredSize(); }
        };
        tableBox.setOpaque(false);
        tableBox.add(table, BorderLayout.CENTER);
        criteria.add(tableBox, BorderLayout.CENTER);
        JPanel combine = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0));
        combine.setOpaque(false);
        combine.add(new JLabel("Requests must match"));
        combine.add(matchMode);
        JPanel below = new JPanel(new BorderLayout(0, 6));
        below.setOpaque(false);
        below.add(criterionEditorHost, BorderLayout.NORTH);
        below.add(combine, BorderLayout.SOUTH);
        criteria.add(below, BorderLayout.SOUTH);
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        body.add(tools, BorderLayout.NORTH);
        body.add(criteria, BorderLayout.CENTER);
        return body;
    }

    private JComponent originsBody() {
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(originsProblem, () -> UiPalette.Tone.BAD.foreground());
        originsProblem.setVisible(false);
        JPanel body = new JPanel(new BorderLayout(0, 2));
        body.setOpaque(false);
        body.add(sessionOrigins, BorderLayout.CENTER);
        body.add(originsProblem, BorderLayout.SOUTH);
        return body;
    }

    /** Why {@code origin} is not one, or null. */
    private static String originProblem(String origin) {
        try {
            dev.nquangit.corestra.session.SessionExecutionBinding.normalizeOrigin(origin);
            return null;
        } catch (IllegalArgumentException invalid) {
            return invalid.getMessage();
        }
    }

    private JComponent whatBody() {
        // Scope, then the stop step on its own row: one column.
        JPanel scopeRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        scopeRow.setOpaque(false);
        scopeRow.add(scope);
        JPanel stopRow = new JPanel(new BorderLayout(6, 0));
        stopRow.setOpaque(false);
        stopRow.add(new JLabel("Stop after"), BorderLayout.WEST);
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

    private JComponent liveBody() {
        aggEnabled.setOpaque(false);
        aggEnabled.setName("triggerAggregationEnabled");
        aggMode.setName("triggerAggregationMode");
        aggSteps.setOpaque(false);
        aggSteps.setName("aggregationSteps");
        aggCount.setName("aggregationStepCount");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(aggCount, () -> UiPalette.muted());
        aggVars.setName("triggerAggregationVariables");
        aggVars.suggestions(this::rangeVariables);
        aggVarsRow.setOpaque(false);
        aggVarsRow.add(new JLabel("Variables"), BorderLayout.WEST);
        aggVarsRow.add(aggVars, BorderLayout.CENTER);
        JPanel modeRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        modeRow.setOpaque(false);
        modeRow.add(aggMode);
        JPanel steps = new JPanel(new BorderLayout(0, 2));
        steps.setOpaque(false);
        steps.add(aggCount, BorderLayout.NORTH);
        steps.add(aggSteps, BorderLayout.CENTER);
        steps.add(aggVarsRow, BorderLayout.SOUTH);
        JPanel body = new JPanel(new BorderLayout(0, 4));
        body.setOpaque(false);
        JPanel head = new JPanel(new BorderLayout(0, 4));
        head.setOpaque(false);
        head.add(aggEnabled, BorderLayout.NORTH);
        head.add(modeRow, BorderLayout.SOUTH);
        body.add(head, BorderLayout.NORTH);
        body.add(steps, BorderLayout.CENTER);
        return body;
    }

    private JComponent asWhomBody() {
        inheritSessionBox.setOpaque(false);
        inheritSessionBox.setToolTipText("Pins the triggering request's session and tool across all executed steps; session changes stop the run");
        JPanel body = new JPanel(new BorderLayout(0, 4));
        body.setOpaque(false);
        body.add(inputPanel, BorderLayout.CENTER);
        sessionSource.setName("triggerSessionSource");
        sessionSource.setPrototypeDisplayValue(new SessionSource("", "Own cookies/headers · a provider"));
        sessionSource.setToolTipText("Own cookies/headers: read from the request where that Auth Provider's injection rules"
                + " put them; the request is stopped when one is missing");
        JPanel source = new JPanel(new BorderLayout(6, 0));
        source.setOpaque(false);
        source.add(new JLabel("Session from"), BorderLayout.WEST);
        source.add(sessionSource, BorderLayout.CENTER);
        JPanel session = new JPanel(new BorderLayout(0, 4));
        session.setOpaque(false);
        session.add(inheritSessionBox, BorderLayout.NORTH);
        session.add(source, BorderLayout.CENTER);
        replaceSessionBox.setOpaque(false);
        replaceSessionBox.setName("triggerReplaceSession");
        replaceSessionBox.setToolTipText("Off: a request whose session's sign-in a rule here would replace is stopped with"
                + " the reason. On: the rule wins and the request may leave as another user");
        session.add(replaceSessionBox, BorderLayout.SOUTH);
        body.add(session, BorderLayout.SOUTH);
        return body;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Listeners
    // ─────────────────────────────────────────────────────────────────────────

    private void wireListeners() {
        inheritSessionBox.addActionListener(e -> {
            sessionOrigins.setEnabled(inheritSessionBox.isSelected());
            sessionSource.setEnabled(inheritSessionBox.isSelected());
            replaceSessionBox.setEnabled(!inheritSessionBox.isSelected());
            inputPanel.sessionSwitched(inheritSessionBox.isSelected());
            saveTrigger();
        });
        sessionSource.addActionListener(e -> saveTrigger());
        replaceSessionBox.addActionListener(e -> saveTrigger());
        // Providers may have been added, renamed or deleted since this step was selected.
        sessionSource.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                boolean before = refreshing;
                refreshing = true;
                try { reloadSessionSources(selectedSessionSource()); } finally { refreshing = before; }
            }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        sessionOrigins.addChangeListener(values -> saveTrigger());
        enabledBox.addActionListener(e -> saveTrigger());
        toolChips.addChangeListener(values -> saveTrigger());
        scope.addChangeListener(value -> { scopeStepCombo.setEnabled(value == StepTriggerRule.ExecutionScope.STOP_AT_STEP); saveTrigger(); });
        scopeStepCombo.addActionListener(e -> saveTrigger());
        matchMode.addChangeListener(value -> saveTrigger());
        aggEnabled.addActionListener(e -> saveAggregation());
        aggMode.addChangeListener(value -> saveAggregation());
        aggVars.addChangeListener(values -> saveAggregation());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Criterion actions
    // ─────────────────────────────────────────────────────────────────────────

    void addCriterion() {
        openCriterionEditor(-1);
    }

    private void editCriterion() {
        int row = criteriaTable.getSelectedRow();
        if (row >= 0) openCriterionEditor(row);
    }

    /** Opens the inline editor for rule {@code row}, or for a new rule when {@code row} is not a rule. */
    void openCriterionEditor(int row) {
        if (!mayLeaveCriterion()) {
            selectCriterion(editingRow);
            return;
        }
        selectCriterion(row);
        FlowStep step = displayedStep();
        if (step == null) return;
        List<MatchCriterion> criteria = step.triggerRule().criteria();
        MatchCriterion existing = row >= 0 && row < criteria.size() ? criteria.get(row) : null;
        editingRow = existing == null ? -1 : row;
        CriterionForm form = new CriterionForm(existing);
        criterionEditor = form;
        JPanel card = new JPanel(new BorderLayout(0, 6));
        card.setName("triggerCriterionEditor");
        card.setOpaque(false);
        card.setBorder(BorderFactory.createCompoundBorder(
                ThemeBorder.hairline(1, 1, 1, 1), BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        card.add(new JLabel(existing == null ? "New match rule" : "Edit match rule " + (row + 1)), BorderLayout.NORTH);
        card.add(form.panel, BorderLayout.CENTER);
        StyledButton apply = StyledButton.neutral("Save");
        apply.addActionListener(e -> applyCriterionEditor());
        StyledButton cancel = StyledButton.neutral("Cancel");
        cancel.addActionListener(e -> closeCriterionEditor());
        JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(apply);
        card.add(buttons, BorderLayout.SOUTH);
        card.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ENTER"), "criterionApply");
        card.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "criterionCancel");
        card.getActionMap().put("criterionApply", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { applyCriterionEditor(); }
        });
        card.getActionMap().put("criterionCancel", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { if (mayLeaveCriterion()) closeCriterionEditor(); }
        });
        criterionEditorHost.removeAll();
        criterionEditorHost.add(card, BorderLayout.CENTER);
        criterionEditorHost.setVisible(true);
        criterionEditorHost.revalidate();
        criterionEditorHost.repaint();
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (criterionEditor == form) (existing == null ? form.typeCombo : form.patternField).requestFocusInWindow();
        });
    }

    /** Saves the inline editor's rule when valid (errors stay inline); returns whether it saved. */
    boolean applyCriterionEditor() {
        CriterionForm form = criterionEditor;
        FlowStep step = displayedStep();
        if (form == null || step == null) return false;
        Optional<MatchCriterion> read = form.read();
        if (read.isEmpty()) return false;
        List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
        if (editingRow >= 0 && editingRow < updated.size()) updated.set(editingRow, read.get());
        else updated.add(read.get());
        commitCriteria(step, updated);
        return true;
    }

    /** The question before typed rule text is dropped; replaced in tests. */
    java.util.function.Supplier<RuleEditSession.Leave> leaveAsker = () -> RuleEditSession.Leave.ask(this,
            criterionEdited() ? null : originsProblem.getText()); // a bad origin cannot be saved, only corrected or dropped;

    @Override public boolean hasUnsavedChanges() {
        return criterionEdited() || originsProblem.isVisible();
    }

    private boolean criterionEdited() {
        return criterionEditor != null && criterionEditor.edited();
    }

    @Override public boolean saveChanges() {
        try {
            return (!criterionEdited() || applyCriterionEditor()) && !originsProblem.isVisible();
        } catch (IllegalStateException notSaved) { // the controller told the user; the typed rule stays open
            return false;
        }
    }

    /** Saves or drops the open rule as the user says; false = keep editing (or the save failed). */
    private boolean mayLeave(boolean edited) {
        if (!edited) return true;
        return switch (leaveAsker.get()) {
            case SAVE -> saveChanges();
            case DISCARD -> { closeCriterionEditor(); originsProblem.setVisible(false); yield true; }
            case KEEP -> false;
        };
    }

    /** As {@link #mayLeave} for the open rule only: the step stays, and with it a bad origin under its red line. */
    private boolean mayLeaveCriterion() {
        if (!criterionEdited()) return true;
        return switch (leaveAsker.get()) {
            case SAVE -> {
                try { yield applyCriterionEditor(); } catch (IllegalStateException notSaved) { yield false; } // the user was told
            }
            case DISCARD -> { closeCriterionEditor(); yield true; }
            case KEEP -> false;
        };
    }

    private void selectCriterion(int row) {
        boolean before = refreshing;
        refreshing = true;
        try {
            if (row >= 0 && row < criteriaTable.getRowCount()) criteriaTable.setRowSelectionInterval(row, row);
            else criteriaTable.clearSelection();
        } finally {
            refreshing = before;
        }
    }

    void closeCriterionEditor() {
        criterionEditor = null;
        editingRow = -1;
        criterionEditorHost.removeAll();
        criterionEditorHost.setVisible(false);
        criterionEditorHost.revalidate();
        criterionEditorHost.repaint();
    }

    /** "↻ From request": adds the generated Method/Host/Path rules that are missing. */
    void addFromRequest() {
        if (!mayLeaveCriterion()) return;
        FlowStep step = displayedStep();
        if (step == null) return;
        List<MatchCriterion> missing = missingCriteria(step.triggerRule().criteria(), step.requestTemplate());
        if (missing.isEmpty()) {
            Toast.info(this, "Match rules already cover this request");
            return;
        }
        List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
        updated.addAll(missing);
        commitCriteria(step, updated);
        Toast.info(this, addedText(missing.size()));
    }

    private static String addedText(int count) {
        return "Added " + count + " match rule" + (count == 1 ? "" : "s") + " from this step's request";
    }

    /**
     * The rules {@link StepTriggerRule#criteriaFromTemplate} generates for {@code template} that {@code existing} lacks
     * (same type, selector and pattern; NOT / ignore case are not compared).
     */
    static List<MatchCriterion> missingCriteria(List<MatchCriterion> existing, StoredRequestTemplate template) {
        List<MatchCriterion> missing = new ArrayList<>();
        for (MatchCriterion generated : StepTriggerRule.criteriaFromTemplate(template)) {
            Predicate<MatchCriterion> same = c -> c.type() == generated.type() && c.selector().equals(generated.selector())
                    && c.pattern().equals(generated.pattern());
            if (existing.stream().noneMatch(same)) missing.add(generated);
        }
        return missing;
    }

    private void duplicateCriterion() {
        int row = criteriaTable.getSelectedRow();
        if (!mayLeaveCriterion()) return;
        FlowStep step = displayedStep();
        if (step == null || row < 0 || row >= step.triggerRule().criteria().size()) return;
        List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
        updated.add(row + 1, updated.get(row));
        commitCriteria(step, updated);
    }

    private void removeCriterion() {
        int row = criteriaTable.getSelectedRow();
        if (!mayLeaveCriterion()) return;
        FlowStep step = displayedStep();
        if (step == null || row < 0 || row >= step.triggerRule().criteria().size()) return;
        List<MatchCriterion> updated = new ArrayList<>(step.triggerRule().criteria());
        updated.remove(row);
        removeCriteria(step, updated);
    }

    /** Clear all: commits an empty criteria list, like removing each match rule. */
    void clearAllCriteria() {
        if (!mayLeaveCriterion()) return;
        FlowStep step = controller.selectedStep();
        if (step == null || step.triggerRule().criteria().isEmpty()) return;
        removeCriteria(step, List.of());
    }

    private void removeCriteria(FlowStep step, List<MatchCriterion> left) {
        FlowDefinition before = controller.activeFlow();
        int removed = step.triggerRule().criteria().size() - left.size();
        commitCriteria(step, left);
        if (before != null) RemovalUndo.offer(criteriaUndo, this, controller, RemovalUndo.deleted(removed, "match rule", step.name()), before);
    }

    private void commitCriteria(FlowStep step, List<MatchCriterion> newCriteria) {
        commitRule(step, step.triggerRule().withCriteria(List.copyOf(newCriteria)));
        closeCriterionEditor(); // row positions changed; a failed save threw and keeps the typed rule open
    }

    /** Criterion editor: method chips for METHOD, a selector only where needed, NOT / ignore case. */
    static final class CriterionForm {
        private static final MatchType[] TYPES = {MatchType.METHOD, MatchType.HOST, MatchType.PATH, MatchType.QUERY,
                MatchType.URL, MatchType.HEADER, MatchType.COOKIE, MatchType.PARAMETER, MatchType.CONTENT_TYPE, MatchType.BODY,
                MatchType.JSON_PATH, MatchType.GRAPHQL_OPERATION};
        private static final String[] TYPE_LABELS = {"Method", "Host", "Path", "Query string", "URL (path + query)",
                "Header", "Cookie", "Parameter (query or form)", "Content-Type", "Body",
                "JSON body (JSONPath)", "GraphQL operation"};
        private static final String[] METHODS = {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"};

        final JPanel panel = new JPanel(new GridBagLayout());
        final JComboBox<String> typeCombo = new JComboBox<>(TYPE_LABELS);
        final JTextField selectorField = new JTextField(22);
        final JTextField patternField = new JTextField(22);
        final JCheckBox negateBox = new SwitchBox("NOT (match when this does not match)");
        final JCheckBox ignoreCaseBox = new SwitchBox("Ignore case");
        final ChipField methodChips = ChipField.toggle(List.of(METHODS)).casing(ChipValues.Case.UPPER);
        private final JLabel selectorLabel = new JLabel("Header name");
        private final JLabel patternLabel = new JLabel("Pattern (regex)");
        private final JLabel methodsLabel = new JLabel("Methods");
        private final JPanel methodPanel = new JPanel(new BorderLayout());
        final WrappedText errorLabel = new WrappedText(" ", 320);
        private final List<Object> opened;

        CriterionForm(MatchCriterion existing) {
            MatchCriterion initial = existing != null ? existing : new MatchCriterion(MatchType.METHOD, "", "");
            for (int i = 0; i < TYPES.length; i++) if (TYPES[i] == initial.type()) typeCombo.setSelectedIndex(i);
            selectorField.setText(initial.selector());
            patternField.setText(initial.pattern());
            negateBox.setSelected(initial.negate());
            ignoreCaseBox.setSelected(initial.ignoreCase());
            List<String> chosen = StepTriggerRule.methodsFromPattern(initial.pattern());
            methodChips.setValues(chosen);
            methodChips.addChangeListener(values -> patternField.setText(StepTriggerRule.methodPattern(
                    List.of(METHODS).stream().filter(values::contains).toList())));
            methodPanel.add(methodChips, BorderLayout.CENTER);
            dev.nquangit.corestra.ui.component.ThemeChanges.foreground(errorLabel, () -> UiPalette.Tone.BAD.foreground());
            errorLabel.setVisible(false);
            panel.setOpaque(false);
            methodPanel.setOpaque(false);

            GridBagConstraints lc = new GridBagConstraints();
            lc.anchor = GridBagConstraints.WEST; lc.insets = new Insets(3, 0, 3, 8); lc.gridx = 0;
            GridBagConstraints fc = new GridBagConstraints();
            fc.fill = GridBagConstraints.HORIZONTAL; fc.weightx = 1; fc.insets = new Insets(3, 0, 3, 0); fc.gridx = 1;
            int row = 0;
            lc.gridy = fc.gridy = row++; panel.add(new JLabel("Match on"), lc); panel.add(typeCombo, fc);
            lc.gridy = fc.gridy = row++; panel.add(methodsLabel, lc); panel.add(methodPanel, fc);
            lc.gridy = fc.gridy = row++; panel.add(selectorLabel, lc); panel.add(selectorField, fc);
            lc.gridy = fc.gridy = row++; panel.add(patternLabel, lc); panel.add(patternField, fc);
            JPanel flags = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(java.awt.FlowLayout.LEFT, 0, 0)); // a narrow drawer: the second switch goes below, never out of sight
            flags.setOpaque(false);
            flags.add(negateBox); flags.add(Box.createHorizontalStrut(12)); flags.add(ignoreCaseBox);
            lc.gridy = fc.gridy = row++; panel.add(flags, fc);
            lc.gridy = fc.gridy = row; panel.add(errorLabel, fc);

            typeCombo.addActionListener(e -> {
                updateVisibility();
                panel.revalidate();
                panel.repaint();
            });
            updateVisibility();
            opened = values();
        }

        private List<Object> values() {
            return List.of(typeCombo.getSelectedIndex(), selectorField.getText(), patternField.getText(), negateBox.isSelected(), ignoreCaseBox.isSelected());
        }

        boolean edited() { return !values().equals(opened); }

        MatchType type() { return TYPES[typeCombo.getSelectedIndex()]; }

        private void updateVisibility() {
            MatchType type = type();
            boolean method = type == MatchType.METHOD;
            methodsLabel.setVisible(method);
            methodPanel.setVisible(method);
            selectorLabel.setVisible(type.needsSelector());
            selectorField.setVisible(type.needsSelector());
            selectorLabel.setText(switch (type) {
                case COOKIE -> "Cookie name";
                case PARAMETER -> "Parameter name";
                case JSON_PATH -> "JSON path";
                default -> "Header name";
            });
            patternLabel.setText(method ? "Or custom regex" : "Pattern (regex)");
            patternField.setToolTipText(Tooltips.text(type == MatchType.JSON_PATH
                    ? "Regex over each selected value (any match counts); empty = the path only has to exist"
                    : type.needsSelector() ? "Empty = the " + selectorLabel.getText()
                    .replace(" name", "").toLowerCase() + " only has to be present" : "Empty = matches anything"));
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
                error = selectorLabel.getText() + " is required";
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
            errorLabel.setVisible(error != null);
            panel.revalidate();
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

            if (!hasStep || !Objects.equals(displayedFlowId, active.id()) || !Objects.equals(displayedStepId, step.id())) {
                closeCriterionEditor(); // another step: never apply an edit to it
                originsProblem.setVisible(false);
            }
            displayedFlowId = hasStep ? active.id() : null;
            displayedStepId = hasStep ? step.id() : null;
            inputPanel.refresh(hasStep ? active : null, hasStep ? step : null);
            enabledBox.setEnabled(hasStep);
            inheritSessionBox.setEnabled(hasStep);
            toolChips.setEnabled(hasStep);
            matchMode.setEnabled(hasStep);
            criteriaTable.setEnabled(hasStep);
            fromRequest.setEnabled(hasStep);
            scope.setEnabled(hasStep);
            aggEnabled.setEnabled(hasStep);

            if (!hasStep) {
                summary.setText(active != null ? "Select a step to configure its trigger." : "No flow selected.");
                enabledBox.setSelected(false);
                inheritSessionBox.setSelected(false);
                replaceSessionBox.setSelected(false);
                replaceSessionBox.setEnabled(false);
                sessionOrigins.setValues(List.of());
                sessionOrigins.setEnabled(false);
                reloadSessionSources("");
                sessionSource.setEnabled(false);
                toolChips.setValues(List.of());
                criteriaModel.setRowCount(0);
                scope.setSelected(StepTriggerRule.ExecutionScope.MATCHED_STEP);
                scopeStepCombo.removeAllItems();
                scopeStepCombo.setEnabled(false);
                scopeWarningLabel.setText(" ");
                refreshAggregation(null, null);
                return;
            }

            StepTriggerRule rule = step.triggerRule();
            enabledBox.setSelected(rule.enabled());
            inheritSessionBox.setSelected(rule.inheritSession());
            replaceSessionBox.setSelected(rule.replaceSession());
            replaceSessionBox.setEnabled(!rule.inheritSession());
            if (!originsProblem.isVisible() && !sessionOrigins.getValues().equals(rule.sessionOrigins())) sessionOrigins.setValues(rule.sessionOrigins());
            sessionOrigins.setEnabled(rule.inheritSession());
            reloadSessionSources(rule.sessionProviderId());
            sessionSource.setEnabled(rule.inheritSession());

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
            refreshAggregation(active, step);
        } finally {
            refreshing = false;
        }
    }

    /** Fills the session sources and selects {@code providerId} (a deleted provider stays listed as missing). */
    private void reloadSessionSources(String providerId) {
        sessionSource.removeAllItems();
        sessionSource.addItem(new SessionSource("", "The Session profile applied to it"));
        if (access != null) access.authProviders().stream()
                .filter(provider -> !provider.archived() || provider.id().equals(providerId))
                .forEach(provider -> sessionSource.addItem(new SessionSource(provider.id(), "Own cookies/headers · "
                        + provider.name() + (provider.archived() ? " (archived)" : ""))));
        for (int i = 0; i < sessionSource.getItemCount(); i++) {
            if (sessionSource.getItemAt(i).providerId().equals(providerId)) { sessionSource.setSelectedIndex(i); return; }
        }
        SessionSource missing = new SessionSource(providerId, "[missing] Auth Provider was deleted");
        sessionSource.addItem(missing);
        sessionSource.setSelectedItem(missing);
    }

    private String selectedSessionSource() {
        return sessionSource.getSelectedItem() instanceof SessionSource source ? source.providerId() : "";
    }

    record SessionSource(String providerId, String label) {
        @Override public String toString() { return label; }
    }

    private void refreshAggregation(FlowDefinition flow, FlowStep step) {
        aggSteps.removeAll();
        TriggerAggregation agg = step == null ? TriggerAggregation.disabled() : step.triggerRule().aggregation();
        aggEnabled.setSelected(agg.enabled());
        aggMode.setSelected(agg.mode());
        aggMode.setEnabled(agg.enabled());
        if (!aggVars.getValues().equals(agg.selectedExtractVariables())) aggVars.setValues(agg.selectedExtractVariables());
        aggVars.setEnabled(agg.enabled());
        aggVarsRow.setVisible(agg.mode() == AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS);
        if (step == null) {
            aggCount.setText(" ");
        } else {
            int stop = stopIndex(flow, step);
            GridBagConstraints at = new GridBagConstraints();
            at.gridx = 0;
            at.anchor = GridBagConstraints.WEST;
            at.weightx = 1;
            int included = 0;
            for (int i = 0; i <= stop; i++) {
                FlowStep s = flow.steps().get(i);
                String name = s.name() == null || s.name().isBlank() ? "Step " + (i + 1) : s.name();
                JCheckBox box = new JCheckBox((i + 1) + " · " + s.requestTemplate().method() + " · "
                        + dev.nquangit.corestra.ui.component.ChooserPopup.clip(name, 60), agg.includedStepIds().contains(s.id()));
                if (box.isSelected()) included++;
                box.setOpaque(false);
                box.setEnabled(agg.enabled());
                box.setName("aggregationStep." + s.id());
                if (name.length() > 60) box.setToolTipText(Tooltips.text(name));
                box.addActionListener(e -> saveAggregation());
                aggSteps.add(box, at);
            }
            int total = stop + 1;
            aggCount.setText(included + " of " + total + (total == 1 ? " step" : " steps") + " included"
                    + (stop > indexOf(flow, step.id()) ? " (this trigger's run range)" : ""));
        }
        aggSteps.revalidate();
        aggSteps.repaint();
    }

    /** Extract variable names of the steps in this trigger's run range (suggestions for Extracted variables). */
    private List<String> rangeVariables() {
        FlowStep step = displayedStep();
        FlowDefinition flow = controller.activeFlow();
        if (step == null || flow == null) return List.of();
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (int i = 0; i <= stopIndex(flow, step); i++) {
            for (ExtractRule rule : flow.steps().get(i).extractRules()) names.add(rule.targetVariableName());
        }
        return List.copyOf(names);
    }

    /** The selected step as shown (fresh from the active flow), or null when the panel shows another step. */
    private FlowStep displayedStep() {
        FlowStep step = controller.selectedStep();
        FlowDefinition active = controller.activeFlow();
        if (step == null || active == null) return null;
        if (!Objects.equals(displayedFlowId, active.id()) || !Objects.equals(displayedStepId, step.id())) return null;
        return active.steps().stream().filter(s -> s.id().equals(step.id())).findFirst().orElse(null);
    }

    /** Index of the last step a run of {@code step}'s trigger reaches (an unreachable stop step = this step). */
    static int stopIndex(FlowDefinition flow, FlowStep step) {
        StepTriggerRule rule = step.triggerRule();
        int matched = indexOf(flow, step.id());
        return switch (rule.scope()) {
            case MATCHED_STEP -> matched;
            case FULL_FLOW -> flow.steps().size() - 1;
            case STOP_AT_STEP -> Math.max(matched, indexOf(flow, rule.stopAtStepId()));
        };
    }

    private String actorName(StepTriggerRule rule) {
        if (rule.inputBindings().sameUserAsSession()) return "the session's user";
        String id = rule.inputBindings().authProfileId();
        if (access == null || id == null || id.isBlank()) return "";
        return access.authProfile(id).map(profile -> profile.label()).orElse("");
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
        int stop = stopIndex(flow, step);
        String steps = stop <= 0 ? "step 1" : "steps 1–" + (stop + 1);
        String as = rule.inheritSession() ? rule.inheritsProfileSession() ? " with the triggering request's session" : " with the triggering request's own cookies/headers"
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
        int stop = stopIndex(flow, step);
        lines.add(new String[]{"Runs", (stop <= 0 ? "step 1" : "steps 1–" + (stop + 1))
                + (stop > matched ? ", this step on the live request" : " (this step on the live request)")});
        lines.add(new String[]{"As", rule.inheritSession() ? rule.inheritsProfileSession() ? "the triggering request's session" : "the triggering request's own cookies/headers"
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
        else if (rule.criteria().isEmpty()) problems.add("Matches every request from the selected tools");
        if (rule.scope() == StepTriggerRule.ExecutionScope.STOP_AT_STEP && indexOf(flow, rule.stopAtStepId()) < indexOf(flow, step.id()))
            problems.add("Stop step unreachable: runs only up to this step");
        String own = ownSignIn(flow, step);
        if (!own.isEmpty()) problems.add(own);
        if (!flow.enabled()) problems.add("Flow disabled in ⚙ Flow settings");
        return problems;
    }

    /** Warns that the step brings its own sign-in, so a request that already has a session is stopped or leaves as another user. */
    private static String ownSignIn(FlowDefinition flow, FlowStep step) {
        StepTriggerRule rule = step.triggerRule();
        if (rule.inheritSession() || !rule.inputBindings().authProfileId().isEmpty()) return "";
        var identity = new dev.nquangit.corestra.http.inject.IdentityScrubber();
        return dev.nquangit.corestra.flow.FlowStepEffective.of(flow, step).injectRules().stream()
                .filter(inject -> inject.enabled() && !rule.inputBindings().excludedTargetRuleIds().contains(inject.id())
                        && (inject.target() == dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_HEADER && identity.isIdentityHeader(inject.targetSelector())
                        || inject.target() == dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_COOKIE && identity.isIdentityCookie(inject.targetSelector())))
                .findFirst().map(inject -> rule.replaceSession()
                        ? "A rule sets " + inject.targetSelector() + ": requests may leave as another user than their session"
                        : "A rule sets " + inject.targetSelector() + ": requests that have a session are stopped").orElse("");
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
        FlowStep step = displayedStep();
        if (step == null) return;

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
        List<MatchCriterion> criteria = current.criteria();
        // Turning on a trigger without match rules would fire on every request: start from this step's request.
        boolean generate = enabledBox.isSelected() && !current.enabled() && criteria.isEmpty();
        if (generate) criteria = missingCriteria(List.of(), step.requestTemplate());
        String badOrigin = sessionOrigins.getValues().stream().filter(origin -> originProblem(origin) != null).findFirst().orElse(null);
        originsProblem.setVisible(badOrigin != null); // the chips stay as typed; the good ones are in use
        if (badOrigin != null) originsProblem.setText("Not saved: " + originProblem(badOrigin));
        StepTriggerRule updated = new StepTriggerRule(enabledBox.isSelected(), allowedTools, criteria, chosenScope,
                    stopAtStepId, inheritSessionBox.isSelected(), sessionOrigins.getValues().stream().filter(origin -> originProblem(origin) == null).toList(), inputPanel.bindings(),
                    Objects.requireNonNullElse(matchMode.getSelected(), StepTriggerRule.MatchMode.ALL), current.aggregation(),
                    selectedSessionSource(), replaceSessionBox.isSelected());
        if (updated.equals(current)) return;
        commitRule(step, updated);
        if (generate && !criteria.isEmpty()) Toast.info(this, addedText(criteria.size()));
    }

    /** Saves the Live response section into this trigger's aggregation. */
    private void saveAggregation() {
        if (refreshing) return;
        FlowStep step = displayedStep();
        if (step == null) return;
        TriggerAggregation current = step.triggerRule().aggregation();
        List<String> included = new ArrayList<>();
        for (Component box : aggSteps.getComponents()) {
            if (box instanceof JCheckBox check && check.isSelected()) included.add(check.getName().substring("aggregationStep.".length()));
        }
        boolean enabled = aggEnabled.isSelected();
        if (enabled && !current.enabled() && included.isEmpty()) { // first time on: every step of the run range
            FlowDefinition flow = controller.activeFlow();
            for (int i = 0; i <= stopIndex(flow, step); i++) included.add(flow.steps().get(i).id());
        }
        TriggerAggregation next = new TriggerAggregation(enabled,
                Objects.requireNonNullElse(aggMode.getSelected(), AggregationPlan.Mode.APPEND_RAW_RESPONSES), included,
                aggVars.getValues());
        if (next.equals(current)) return;
        commitRule(step, step.triggerRule().withAggregation(next));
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
