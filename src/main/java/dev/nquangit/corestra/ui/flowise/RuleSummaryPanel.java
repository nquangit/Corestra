package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.inject.InjectionSuggestionService;
import dev.nquangit.corestra.intel.RawHttpMessages;
import dev.nquangit.corestra.intel.SuggestionConfidence;
import dev.nquangit.corestra.intel.flow.CorrelationApplier;
import dev.nquangit.corestra.intel.flow.CorrelationSuggestion;
import dev.nquangit.corestra.intel.flow.ValueCorrelationService;

import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.TableHeaderBar;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;
import dev.nquangit.corestra.ui.access.AccessUiController;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Displays the extract and inject rules for the currently selected {@link FlowStep}.
 *
 * <p>Inject rules (top) and extract rules (bottom) each have a one-line-per-rule table; they sit side by side when the
 * panel is at least {@link #STACK_BELOW_WIDTH} px wide. The header ("Inject · N [Suggest] [+] [⋯]") holds the
 * suggestion action; a right-click menu adds, edits, copies and removes rules; double-click (or Enter) opens the
 * {@link RuleEditorDialog}, or, after {@link #useInlineEditor()} (Flowise), the inline {@link RuleEditorPage} in place of
 * the tables. Flow settings rules that apply to the step are listed under "⚙ From flow settings".
 * Rules are persisted via the {@link FlowWorkspaceController} on every add, edit, or remove action.</p>
 *
 * <p>This class is not thread-safe. All mutations must occur on the Swing Event Dispatch Thread.</p>
 */
public final class RuleSummaryPanel extends JPanel {

    /** One column holding a {@link RuleRowRenderer.Row}; the renderer draws it as a one-line row. */
    private static final String[] RULE_COLUMN = {"Rule"};

    private final FlowWorkspaceController controller;
    private final Supplier<Optional<dev.nquangit.corestra.http.extract.RegexSelection>> regexSelectionSupplier;
    private final AccessUiController accessController;
    private final Supplier<Optional<burp.api.montoya.http.message.responses.HttpResponse>> responseSupplier;

    /** Below this width the inject and extract tables stack vertically. */
    static final int STACK_BELOW_WIDTH = 620;
    final RuleTransfer transfer;
    private boolean runHints;
    private java.util.function.BooleanSupplier beforeBulkEdit = () -> true;
    private final DefaultTableModel extractModel;
    private final DefaultTableModel injectModel;
    private final JTable extractTable;
    private final JTable injectTable;
    private final UndoSlot extractUndo = new UndoSlot();
    private final UndoSlot injectUndo = new UndoSlot();
    private final TableHeaderBar extractHeader;
    private final TableHeaderBar injectHeader;
    final JSplitPane splitPane;
    private String shownStepId;
    /** "list" = the rule tables, "editor" = the inline {@link RuleEditorPage}. */
    private final JPanel cards = new JPanel(new java.awt.CardLayout());
    private boolean inlineEditor;
    private RuleEditorPage page;
    private boolean saveAsNewPending;
    private boolean restoring;
    private String seenFlowId;
    private String seenStepId;
    private Supplier<RuleEditSession.Leave> leaveAsker = this::askLeave;

    /**
     * Creates a rule summary panel wired to the supplied controller.
     *
     * @param controller the workspace controller that owns flow and step state
     * @throws NullPointerException if {@code controller} is {@code null}
     */
    public RuleSummaryPanel(FlowWorkspaceController controller) {
        this(controller, Optional::empty, null);
    }

    /**
     * Creates a rule panel with access to the current native response-editor selection.
     *
     * @param controller workspace controller
     * @param regexSelectionSupplier response selection supplier
     */
    public RuleSummaryPanel(
            FlowWorkspaceController controller,
            Supplier<Optional<dev.nquangit.corestra.http.extract.RegexSelection>> regexSelectionSupplier) {
        this(controller, regexSelectionSupplier, null);
    }

    /** Creates a rule panel with Access Testing variable/profile integration. */
    public RuleSummaryPanel(
            FlowWorkspaceController controller,
            Supplier<Optional<dev.nquangit.corestra.http.extract.RegexSelection>> regexSelectionSupplier,
            AccessUiController accessController) {
        this(controller, regexSelectionSupplier, accessController, Optional::empty);
    }

    /** Creates a rule panel using the currently displayed response for optional extraction discovery. */
    public RuleSummaryPanel(FlowWorkspaceController controller,
            Supplier<Optional<dev.nquangit.corestra.http.extract.RegexSelection>> regexSelectionSupplier,
            AccessUiController accessController,
            Supplier<Optional<burp.api.montoya.http.message.responses.HttpResponse>> responseSupplier) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.regexSelectionSupplier = Objects.requireNonNull(regexSelectionSupplier, "regexSelectionSupplier");
        this.accessController = accessController;
        this.responseSupplier = Objects.requireNonNull(responseSupplier, "responseSupplier");
        this.transfer = new RuleTransfer(controller);

        extractModel = readOnlyModel(RULE_COLUMN);
        injectModel  = readOnlyModel(RULE_COLUMN);
        extractTable = buildTable(extractModel);
        injectTable  = buildTable(injectModel);
        installToggle(extractTable, true);
        installToggle(injectTable, false);

        RowActions extractRows = RowActions.on(extractTable).add("Add extract rule", this::addExtractRule).edit(this::editSelectedExtractRule)
                .copy("Copy placeholder", row -> extractRuleAt(row).map(ExtractRule::targetVariableName)
                        .filter(name -> !name.isBlank()).map(name -> "{{" + name + "}}").orElse(null))
                .copyValue("Copy selector", row -> extractRuleAt(row).map(ExtractRule::sourceSelector).orElse(""))
                .item("Go to the step that uses it", () -> goToOther(selectedRule(extractTable)))
                .shownAs(() -> "Go to " + dev.nquangit.corestra.ui.component.ChooserPopup.clip(otherStep(selectedRule(extractTable)), 40))
                .hiddenWhen(() -> otherStep(selectedRule(extractTable)) == null)
                .item("Enable / disable", () -> toggleSelected(true))
                .item("Copy rule(s) to clipboard", dev.nquangit.corestra.actions.HotkeyAction.COPY_RULES, () -> copySelectedRules(true)).group(MenuGroup.CLIPBOARD)
                .add("Paste rules", dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES, () -> pasteRules(true)).group(MenuGroup.CLIPBOARD)
                .item("Copy rule(s) to steps…", () -> copySelectedToSteps(true)).group(MenuGroup.CLIPBOARD)
                .item("Duplicate", () -> duplicateSelected(extractTable, true))
                .remove(this::removeSelectedExtractRule)
                .add("Clear all", this::clearAllExtractRules).group(MenuGroup.DELETE).hiddenWhen(() -> !hasOwnRules(true))
                .undo(extractUndo).install();
        RowActions injectRows = RowActions.on(injectTable).add("Add inject rule", this::addInjectRule).edit(this::editSelectedInjectRule)
                .item("Go to the step it comes from", () -> goToOther(selectedRule(injectTable)))
                .shownAs(() -> "Go to " + dev.nquangit.corestra.ui.component.ChooserPopup.clip(otherStep(selectedRule(injectTable)), 40))
                .hiddenWhen(() -> otherStep(selectedRule(injectTable)) == null)
                .item("Enable / disable", () -> toggleSelected(false))
                .item("Copy rule(s) to clipboard", dev.nquangit.corestra.actions.HotkeyAction.COPY_RULES, () -> copySelectedRules(false)).group(MenuGroup.CLIPBOARD)
                .add("Paste rules", dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES, () -> pasteRules(false)).group(MenuGroup.CLIPBOARD)
                .item("Copy rule(s) to steps…", () -> copySelectedToSteps(false)).group(MenuGroup.CLIPBOARD)
                .item("Duplicate", () -> duplicateSelected(injectTable, false))
                .remove(this::removeSelectedInjectRule)
                .add("Clear all", this::clearAllInjectRules).group(MenuGroup.DELETE).hiddenWhen(() -> !hasOwnRules(false))
                .undo(injectUndo).install();

        extractHeader = extractRows.headerBar("Extract");
        injectHeader = injectRows.headerBar("Inject");
        JPanel extractSection = buildSection(extractHeader, true, extractTable, this::suggestExtractRules, "No extract rules.");
        JPanel injectSection = buildSection(injectHeader, false, injectTable, this::suggestInjectRules, "No inject rules.");

        // Equal preferred sizes → resetToPreferredSizes() places the divider in the middle.
        Dimension equalPref = new Dimension(100, 100);
        extractSection.setPreferredSize(equalPref);
        injectSection.setPreferredSize(equalPref);

        splitPane = new dev.nquangit.corestra.ui.component.ProportionalSplitPane(
                JSplitPane.HORIZONTAL_SPLIT, injectSection, extractSection, 0.5);
        splitPane.setDividerSize(5);
        splitPane.setBorder(BorderFactory.createEmptyBorder());
        // Narrow (the Flowise left column): Inject over Extract, both stay visible and rows keep their width.
        splitPane.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) {
                int orientation = splitPane.getWidth() < STACK_BELOW_WIDTH ? JSplitPane.VERTICAL_SPLIT : JSplitPane.HORIZONTAL_SPLIT;
                if (splitPane.getOrientation() != orientation) {
                    splitPane.setOrientation(orientation);
                    splitPane.setDividerLocation(0.5);
                }
            }
        });

        cards.add(splitPane, "list");
        add(cards, BorderLayout.CENTER);

        controller.addFlowChangeListener(this::refresh);
        controller.addFlowChangeListener(this::checkLeave);
        refresh();
    }

    // -------------------------------------------------------------------------
    // Internal builders
    // -------------------------------------------------------------------------

    private Optional<ExtractRule> extractRuleAt(int row) {
        return row >= 0 && row < extractModel.getRowCount() && extractModel.getValueAt(row, 0) instanceof RuleRowRenderer.Row shown
                && shown.rule() instanceof ExtractRule rule ? Optional.of(rule) : Optional.empty();
    }

    // ---- Highlight view links (kept together and self-contained) ----------------------------------------------

    /** Receives the ids of the rules selected in both tables whenever the selection settles. */
    public void addRuleSelectionListener(java.util.function.Consumer<java.util.Set<String>> listener) {
        javax.swing.event.ListSelectionListener fire = event -> {
            if (event.getValueIsAdjusting()) return;
            java.util.Set<String> ids = new java.util.LinkedHashSet<>();
            for (JTable table : new JTable[] {extractTable, injectTable}) {
                for (int row : table.getSelectedRows()) {
                    String id = ruleIdAt(table, row);
                    if (id != null) ids.add(id);
                }
            }
            listener.accept(ids);
        };
        extractTable.getSelectionModel().addListSelectionListener(fire);
        injectTable.getSelectionModel().addListSelectionListener(fire);
    }

    /** Receives the id of the rule row under the mouse, or null when the mouse leaves the rows. */
    public void addRuleHoverListener(java.util.function.Consumer<String> listener) {
        for (JTable table : new JTable[] {extractTable, injectTable}) {
            java.awt.event.MouseAdapter hover = new java.awt.event.MouseAdapter() {
                @Override public void mouseMoved(java.awt.event.MouseEvent event) {
                    listener.accept(ruleIdAt(table, table.rowAtPoint(event.getPoint())));
                }

                @Override public void mouseExited(java.awt.event.MouseEvent event) {
                    listener.accept(null);
                }
            };
            table.addMouseMotionListener(hover);
            table.addMouseListener(hover);
        }
    }

    /** Selects and reveals the step rule with this id; false when it is not a row here (e.g. a shared flow rule). */
    public boolean selectRule(String ruleId) {
        for (JTable table : new JTable[] {extractTable, injectTable}) {
            for (int row = 0; row < table.getRowCount(); row++) {
                if (Objects.equals(ruleId, ruleIdAt(table, row))) {
                    (table == extractTable ? injectTable : extractTable).clearSelection();
                    table.setRowSelectionInterval(row, row);
                    table.scrollRectToVisible(table.getCellRect(row, 0, true));
                    table.requestFocusInWindow();
                    return true;
                }
            }
        }
        return false;
    }

    private static String ruleIdAt(JTable table, int row) {
        if (row < 0 || row >= table.getRowCount()) return null;
        Object value = table.getValueAt(row, 0);
        if (value instanceof RuleRowRenderer.Row shown) value = shown.rule(); // rows wrap the rule since the one-line layout
        return value instanceof ExtractRule extract ? extract.id() : value instanceof InjectRule inject ? inject.id() : null;
    }

    private static DefaultTableModel readOnlyModel(String[] columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private JTable buildTable(DefaultTableModel model) {
        JTable table = new JTable(model) {
            @Override public javax.swing.JToolTip createToolTip() {
                javax.swing.JToolTip tip = new dev.nquangit.corestra.ui.component.MultiLineToolTip();
                tip.setComponent(this);
                return tip;
            }

            @Override public String getToolTipText(java.awt.event.MouseEvent event) {
                int row = rowAtPoint(event.getPoint());
                return row < 0 ? null : rowTooltip(getValueAt(row, 0));
            }
        };
        javax.swing.ToolTipManager.sharedInstance().registerComponent(table);
        RuleRowRenderer renderer = new RuleRowRenderer();
        table.setDefaultRenderer(Object.class, renderer);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setFillsViewportHeight(true);
        table.setTableHeader(null);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setRowHeight(renderer.rowHeight(table));
        table.setPreferredScrollableViewportSize(new java.awt.Dimension(0, 80));
        return table;
    }

    /** Clicking the leading check box toggles that rule; Space toggles the selected rules. */
    private void installToggle(JTable table, boolean extract) {
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                if (row < 0 || !javax.swing.SwingUtilities.isLeftMouseButton(event) || event.getClickCount() != 1
                        || event.getX() > RuleRowRenderer.CHECK_WIDTH) return;
                toggle(extract, new int[]{row});
                event.consume();
            }
        });
        table.getInputMap(JComponent.WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke("SPACE"), "corestra.toggleRule");
        table.getActionMap().put("corestra.toggleRule", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                toggleSelected(extract);
            }
        });
    }

    void toggleSelected(boolean extract) {
        toggle(extract, (extract ? extractTable : injectTable).getSelectedRows());
    }

    /**
     * Flips the enabled flag of {@code rows} (all to the opposite of the first) through the same immutable save as the editor.
     * When the first row is a Flow settings rule, flips whether those rules apply to this step instead.
     */
    void toggle(boolean extract, int[] rows) {
        FlowStep step = controller.selectedStep();
        List<?> rules = step == null ? List.of() : extract ? step.extractRules() : step.injectRules();
        if (rows.length == 0) return;
        if (rows[0] >= rules.size()) {
            toggleShared(extract, rows);
            return;
        }
        boolean enable = !(extract ? step.extractRules().get(rows[0]).enabled() : step.injectRules().get(rows[0]).enabled());
        if (extract) {
            List<ExtractRule> next = new ArrayList<>(step.extractRules());
            for (int row : rows) if (row < next.size()) next.set(row, next.get(row).copyAs(next.get(row).id(), next.get(row).name(), enable));
            saveStep(withExtractRules(step, next));
        } else {
            List<InjectRule> next = new ArrayList<>(step.injectRules());
            for (int row : rows) if (row < next.size()) next.set(row, next.get(row).copyAs(next.get(row).id(), next.get(row).name(), enable));
            saveStep(withInjectRules(step, next));
        }
    }

    /** Flips whether the selected Flow settings rules apply to this step (all to the opposite of the first). */
    private void toggleShared(boolean extract, int[] rows) {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        if (flow == null || step == null) return;
        DefaultTableModel model = extract ? extractModel : injectModel;
        List<RuleRowRenderer.Row> shared = new ArrayList<>();
        for (int row : rows) {
            if (row < model.getRowCount() && model.getValueAt(row, 0) instanceof RuleRowRenderer.Row shown
                    && shown.shared() && !shown.header()) shared.add(shown);
        }
        if (shared.isEmpty()) return;
        boolean apply = !shared.getFirst().enabled();
        var next = flow.rules();
        for (RuleRowRenderer.Row shown : shared) next = withApplies(next, ruleId(shown.rule()), step.id(), apply);
        controller.updateActiveFlowRules(next);
    }

    private static String ruleId(Object rule) {
        return rule instanceof ExtractRule extract ? extract.id() : rule instanceof InjectRule inject ? inject.id()
                : ((dev.nquangit.corestra.flow.control.StepConditionActionRule) rule).id();
    }

    /** Ids of every Flow settings rule a step can apply or skip: shared inject/extract, target and If/Then rules. */
    static List<String> sharedRuleIds(dev.nquangit.corestra.flow.FlowRuleSet rules) {
        List<String> ids = new ArrayList<>();
        rules.sharedInjectRules().forEach(rule -> ids.add(rule.id()));
        rules.sharedExtractRules().forEach(rule -> ids.add(rule.id()));
        rules.targetRules().forEach(rule -> ids.add(rule.id()));
        rules.sharedConditionActionRules().forEach(rule -> ids.add(rule.id()));
        return ids;
    }

    /**
     * {@code rules} where every current Flow settings rule applies to (or skips) step {@code stepId}; rules added later
     * apply to it again.
     */
    static dev.nquangit.corestra.flow.FlowRuleSet withAllApplied(dev.nquangit.corestra.flow.FlowRuleSet rules, String stepId,
                                                                boolean applies) {
        for (String id : sharedRuleIds(rules)) rules = withApplies(rules, id, stepId, applies);
        return rules;
    }

    /** {@code rules} where Flow settings rule {@code ruleId} applies to (or skips) step {@code stepId}. */
    static dev.nquangit.corestra.flow.FlowRuleSet withApplies(dev.nquangit.corestra.flow.FlowRuleSet rules, String ruleId,
                                                             String stepId, boolean applies) {
        java.util.LinkedHashSet<String> excluded = new java.util.LinkedHashSet<>(rules.excludedSteps().getOrDefault(ruleId, List.of()));
        if (applies) excluded.remove(stepId); else excluded.add(stepId);
        return rules.withExcludedSteps(ruleId, List.copyOf(excluded));
    }

    /** Every field of the rule (multi-line), plus what its pill means. */
    private String rowTooltip(Object value) {
        if (!(value instanceof RuleRowRenderer.Row row)) return null;
        if (row.header()) return "Rules from ⚙ Flow settings that also run for this step; edit them there";
        String text = row.rule() instanceof ExtractRule extract ? RuleRowText.tooltip(extract)
                : row.rule() instanceof InjectRule inject ? RuleRowText.tooltip(inject) : "";
        if (row.shared() && !row.enabled()) text += "\nSkipped for this step: switch it on to apply it here";
        else if (row.overridden()) text += "\nOverridden: a rule of this step writes the same target";
        else if (row.shared()) text += "\nFrom ⚙ Flow settings (double-click to open them; untick to skip it on this step)";
        List<String> others = otherSteps(row.rule()).stream().map(i -> ValueLinks.stepName(controller.activeFlow(), i)).toList();
        boolean extracts = row.rule() instanceof ExtractRule;
        if (!others.isEmpty()) text += (extracts ? "\nUsed by " : "\nFrom ") + String.join(", ", others.subList(0, Math.min(5, others.size())))
                + (others.size() > 5 ? " and " + (others.size() - 5) + " more" : "");
        if (extracts && !row.shared() && row.pill() != null) text += "\nLast run: " + row.pill();
        return text;
    }

    private static JPanel buildSection(TableHeaderBar header, boolean extract, JTable table, Runnable onSuggest, String emptyHint) {
        JPanel section = new JPanel(new BorderLayout(0, 2));
        section.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
        header.setToolTipText(Tooltips.text("Right-click or ⋯ to add, edit, copy or remove; double-click or Enter edits; Delete removes; "
                + "Ctrl+Alt+C copies the selected rules, Ctrl+V pastes rules"));
        StyledButton suggestBtn = StyledButton.neutral(extract ? "Auto extract" : "Suggest");
        suggestBtn.setToolTipText(Tooltips.text(extract ? "Analyze the displayed response and choose fields to extract; no request is sent"
                : "Suggest extract/inject rules by matching values captured from earlier steps, and by extractor names"));
        suggestBtn.addActionListener(event -> onSuggest.run());
        header.addTrailing(suggestBtn);
        section.add(header, BorderLayout.NORTH);
        section.add(EmptyHint.wrap(table, emptyHint), BorderLayout.CENTER);
        return section;
    }

    // -------------------------------------------------------------------------
    // Refresh
    // -------------------------------------------------------------------------

    // ---- Inline rule editor page (Flowise) ------------------------------------------------------------------

    /**
     * Edits rules on an inline page in place of the tables instead of the modal dialog (Flowise). Esc cancels and
     * {@link dev.nquangit.corestra.actions.HotkeyAction#RULE_EDITOR_SAVE} saves while focus is in the page.
     */
    public void useInlineEditor() {
        inlineEditor = true;
        cards.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(javax.swing.KeyStroke.getKeyStroke("ESCAPE"), "corestra.ruleEditorCancel");
        cards.getActionMap().put("corestra.ruleEditorCancel", pageAction(this::confirmLeaveEditor));
        dev.nquangit.corestra.ui.component.HotkeyBinder.bind(cards, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,
                dev.nquangit.corestra.actions.HotkeyAction.RULE_EDITOR_SAVE, "corestra.ruleEditorSave");
        cards.getActionMap().put("corestra.ruleEditorSave", pageAction(this::saveEditor));
        // Ask before another step/flow is selected, so Keep editing never shows the other step first.
        controller.addSelectionVeto((flow, step) -> {
            RuleEditorPage current = page;
            if (current == null || restoring || !current.session.leftBy(flow == null ? null : flow.id(), step == null ? null : step.id())) return true;
            return confirmLeaveEditor();
        });
    }

    /** An action enabled only while the page is open, so the keys reach the tables otherwise. */
    private javax.swing.Action pageAction(Runnable action) {
        return new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { if (page != null) action.run(); }
            @Override public boolean isEnabled() { return page != null; }
        };
    }

    private void openPage(FlowStep step, Object rule, boolean extract) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null || !confirmLeaveEditor()) return;
        String ruleId = rule instanceof ExtractRule e ? e.id() : rule instanceof InjectRule i ? i.id() : null;
        RuleEditSession session = new RuleEditSession(flow.id(), step.id(), ruleId, extract);
        JPanel form = extract
                ? RuleEditorDialog.buildExtractForm(step, (ExtractRule) rule, regexSelectionSupplier, responseSupplier, this::commit, true)
                : RuleEditorDialog.buildInjectForm(flow, step, (InjectRule) rule, accessController, this::commit, true,
                        regexSelectionSupplier);
        page = new RuleEditorPage(session, form, this::confirmLeaveEditor, this::saveEditor, this::saveEditorAsNew);
        cards.add(page, "editor");
        ((java.awt.CardLayout) cards.getLayout()).show(cards, "editor");
        cards.revalidate();
        page.focusFirstField();
    }

    /** Whether rules open in the inline {@link RuleEditorPage} (Flowise, Manual Testing) rather than a dialog. */
    public boolean usesInlineEditor() {
        return inlineEditor;
    }

    /** The open inline editor page, or null; for tests and the detail tabs. */
    RuleEditorPage editorPage() {
        return page;
    }

    void saveEditor() {
        if (page != null) page.submit(); // valid → commit(rule); invalid → the form's error line says why
    }

    private void saveEditorAsNew() {
        saveAsNewPending = true;
        try { saveEditor(); } finally { saveAsNewPending = false; }
    }

    /** The form's onSave: re-resolves step and rule by id against the flows as they are now. */
    private void commit(Object rule) {
        RuleEditorPage current = page;
        if (current == null) return;
        RuleEditSession session = current.session;
        RuleEditSession.Outcome outcome = saveAsNewPending
                ? session.saveAsNew(controller.flows(), controller.activeFlow(), controller.selectedStep(), rule)
                : session.save(controller.flows(), rule);
        if (!outcome.saved()) {
            showSaveProblem(current, outcome.problem());
            return;
        }
        List<?> rules = session.extract() ? outcome.step().extractRules() : outcome.step().injectRules();
        Object saved = saveAsNewPending ? rules.getLast() : rule;
        try {
            controller.updateFlow(outcome.flow());
        } catch (IllegalStateException notSaved) {
            current.showProblem(notSaved.getMessage(), null);
            return;
        }
        closeEditor();
        selectRule(saved instanceof ExtractRule e ? e.id() : ((InjectRule) saved).id());
    }

    private void showSaveProblem(RuleEditorPage current, RuleEditSession.Problem problem) {
        if (problem == RuleEditSession.Problem.RULE_GONE) {
            current.showProblem("This rule was deleted while you were editing it.", "Save as new rule");
            return;
        }
        FlowStep shown = controller.selectedStep();
        current.showProblem("The request of this rule was deleted while you were editing it.",
                shown == null ? null : "Save as new rule in “" + dev.nquangit.corestra.ui.component.ChooserPopup.clip(shown.name(), 40) + "”");
    }

    /** Asks before leaving a page with unsaved changes; true when the page is closed (saved, discarded or clean). */
    public boolean confirmLeaveEditor() {
        RuleEditorPage current = page;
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
        int choice = MessageDialogs.showOptionDialog(this, "This rule has unsaved changes.", "Unsaved rule",
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        return choice == 0 ? RuleEditSession.Leave.SAVE : choice == 1 ? RuleEditSession.Leave.DISCARD : RuleEditSession.Leave.KEEP;
    }

    /** Replaces the Save / Discard / Keep editing question; for tests. */
    void setLeaveAsker(Supplier<RuleEditSession.Leave> asker) {
        leaveAsker = Objects.requireNonNull(asker, "asker");
    }

    private void closeEditor() {
        RuleEditorPage current = page;
        if (current == null) return;
        page = null;
        current.close();
        cards.remove(current);
        ((java.awt.CardLayout) cards.getLayout()).show(cards, "list");
        cards.revalidate();
        cards.repaint();
    }

    /** Another step or flow got selected while editing: ask (after the change settles), or put the selection back. */
    private void checkLeave() {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        String flowId = flow == null ? null : flow.id();
        String stepId = step == null ? null : step.id();
        boolean moved = !Objects.equals(flowId, seenFlowId) || !Objects.equals(stepId, seenStepId);
        seenFlowId = flowId;
        seenStepId = stepId;
        RuleEditorPage asked = page;
        if (!moved || asked == null || restoring || !asked.session.leftBy(flowId, stepId)) return;
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (page != asked || !asked.session.leftBy(seenFlowId, seenStepId)) return;
            if (!confirmLeaveEditor()) restoreSelection(asked.session);
        });
    }

    private void restoreSelection(RuleEditSession session) {
        FlowDefinition flow = controller.flows().stream().filter(f -> f.id().equals(session.flowId())).findFirst().orElse(null);
        FlowStep step = flow == null ? null : flow.steps().stream().filter(s -> s.id().equals(session.stepId())).findFirst().orElse(null);
        if (step == null) {
            if (page != null) showSaveProblem(page, RuleEditSession.Problem.STEP_GONE);
            return;
        }
        restoring = true;
        try {
            if (controller.activeFlow() == null || !controller.activeFlow().id().equals(flow.id())) controller.setActiveFlow(flow);
            controller.setSelectedStep(step);
        } finally {
            restoring = false;
        }
    }

    /** Shows last-run values / "no match" on extract rows and "missing x" on inject rows (Flowise; off by default). */
    public void showRunHints(boolean show) {
        runHints = show;
        refresh();
    }

    private void refresh() {
        FlowStep step = controller.selectedStep();
        FlowDefinition flow = controller.activeFlow();
        // Saves (toggle, edit) rebuild the rows: keep the selection while the same step is shown.
        boolean sameStep = step != null && step.id().equals(shownStepId);
        int[] extractSelection = sameStep ? extractTable.getSelectedRows() : new int[0];
        int[] injectSelection = sameStep ? injectTable.getSelectedRows() : new int[0];
        shownStepId = step == null ? null : step.id();
        extractModel.setRowCount(0);
        injectModel.setRowCount(0);
        if (step != null) {
            StepExecutionRecord record = runHints ? lastRecord(flow, step) : null;
            step.injectRules().forEach(rule -> injectModel.addRow(new Object[]{injectRow(flow, step, rule)}));
            step.extractRules().forEach(rule -> extractModel.addRow(new Object[]{extractRow(rule, false, false, record)}));
            if (flow != null) {
                SharedRules shared = sharedRules(flow, step);
                if (!shared.inject().isEmpty()) {
                    injectModel.addRow(new Object[]{RuleRowRenderer.Row.SHARED_HEADER});
                    shared.inject().forEach(row -> injectModel.addRow(new Object[]{
                            RuleRowRenderer.Row.shared(row.rule(), RuleRowText.line(row.rule()), row.applies(), row.overridden())}));
                }
                if (!shared.extract().isEmpty()) {
                    extractModel.addRow(new Object[]{RuleRowRenderer.Row.SHARED_HEADER});
                    shared.extract().forEach(row -> extractModel.addRow(new Object[]{
                            RuleRowRenderer.Row.shared(row.rule(), RuleRowText.line(row.rule()), row.applies(), row.overridden())}));
                }
            }
        }
        injectHeader.setTitle("Inject · " + (step == null ? 0 : step.injectRules().size()));
        extractHeader.setTitle("Extract · " + (step == null ? 0 : step.extractRules().size()));
        reselect(extractTable, extractSelection);
        reselect(injectTable, injectSelection);
    }

    private RuleRowRenderer.Row injectRow(FlowDefinition flow, FlowStep step, InjectRule rule) {
        List<String> missing = runHints && flow != null && rule.enabled() ? RuleRowText.missingVariables(flow, step, rule) : List.of();
        if (!missing.isEmpty()) return RuleRowRenderer.Row.of(rule, false, false, "missing " + String.join(", ", missing), UiPalette.Tone.WARN);
        List<Integer> from = runHints ? otherSteps(rule) : List.of();
        return RuleRowRenderer.Row.of(rule, false, false, from.isEmpty() ? null : "from step " + String.join(", ", from.stream().map(i -> "" + (i + 1)).toList()),
                UiPalette.Tone.MUTED);
    }

    /** Steps the selected step's {@code rule} takes its values from (inject), or that read its value (extract); indexes, in order. */
    private List<Integer> otherSteps(Object rule) {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        int index = flow == null || step == null ? -1 : flow.steps().stream().map(FlowStep::id).toList().indexOf(step.id());
        if (index < 0) return List.of();
        if (linkedFlow != flow) { // flows are immutable: the links change only with the flow
            linkedFlow = flow;
            graph = ValueGraph.of(flow);
        }
        if (rule instanceof InjectRule inject) return !inject.enabled() ? List.of() : graph.into(index).stream()
                .filter(edge -> edge.from() >= 0 && inject.referencedVariableKeys().contains(edge.variable())).map(ValueGraph.Edge::from).distinct().sorted().toList();
        return rule instanceof ExtractRule extract && extract.enabled() ? graph.outOf(index).stream()
                .filter(edge -> edge.variable().equals(extract.targetVariableName())).map(ValueGraph.Edge::to).distinct().toList() : List.of();
    }

    private FlowDefinition linkedFlow;
    private ValueGraph graph;

    /** "step 6 · Transfer page"; {@code null} = there is no such step. */
    private String otherStep(Object rule) {
        List<Integer> steps = otherSteps(rule);
        return steps.isEmpty() ? null : ValueLinks.stepName(controller.activeFlow(), steps.getFirst());
    }

    private void goToOther(Object rule) {
        List<Integer> steps = otherSteps(rule);
        if (!steps.isEmpty()) controller.setSelectedStep(controller.activeFlow().steps().get(steps.getFirst()));
    }

    private Object selectedRule(JTable table) {
        int row = table.getSelectedRowCount() == 1 ? table.getSelectedRow() : -1;
        return row >= 0 && table.getValueAt(row, 0) instanceof RuleRowRenderer.Row shown ? shown.rule() : null;
    }

    private static RuleRowRenderer.Row extractRow(ExtractRule rule, boolean shared, boolean overridden, StepExecutionRecord record) {
        if (record == null || !rule.enabled() || record.responseStatusCode() <= 0) return RuleRowRenderer.Row.of(rule, shared, overridden, null, null);
        String value = record.extractedVariables().get(rule.targetVariableName());
        return value == null ? RuleRowRenderer.Row.of(rule, shared, overridden, "no match", UiPalette.Tone.BAD)
                : RuleRowRenderer.Row.of(rule, shared, overridden, RuleRowText.clipValue(value), UiPalette.Tone.MUTED);
    }

    /** The last run's record of {@code step} when that run was of {@code flow}. */
    private StepExecutionRecord lastRecord(FlowDefinition flow, FlowStep step) {
        ExecutionResult result = controller.lastExecutionResult();
        if (flow == null || result == null || !result.flowId().equals(flow.id())) return null;
        return result.stepRecords().stream().filter(record -> record.stepId().equals(step.id())).reduce((a, b) -> b).orElse(null);
    }

    private static void reselect(JTable table, int[] rows) {
        for (int row : rows) if (row < table.getRowCount()) table.addRowSelectionInterval(row, row);
    }

    /** One enabled Flow settings rule as a step sees it: whether it applies there and whether a step rule overrides it. */
    record Shared<R>(R rule, boolean applies, boolean overridden) {
    }

    /** Enabled Flow settings rules in order, including those {@code step} skips. */
    record SharedRules(List<Shared<InjectRule>> inject, List<Shared<ExtractRule>> extract) {
    }

    static SharedRules sharedRules(FlowDefinition flow, FlowStep step) {
        FlowStep effective = dev.nquangit.corestra.flow.FlowStepEffective.of(flow, step);
        var rules = flow.rules();
        List<Shared<InjectRule>> inject = new ArrayList<>();
        for (InjectRule rule : rules.sharedInjectRules()) {
            boolean applies = !rules.excludedSteps(rule.id()).contains(step.id());
            if (rule.enabled()) inject.add(new Shared<>(rule, applies, applies && !effective.injectRules().contains(rule)));
        }
        List<Shared<ExtractRule>> extract = new ArrayList<>();
        for (ExtractRule rule : rules.sharedExtractRules()) {
            boolean applies = !rules.excludedSteps(rule.id()).contains(step.id());
            if (rule.enabled()) extract.add(new Shared<>(rule, applies, applies && !effective.extractRules().contains(rule)));
        }
        return new SharedRules(inject, extract);
    }

    /** How an inject rule's value reads in rule tables. */
    static String valueText(InjectRule rule) {
        if (rule.target() == InjectRule.Target.REQUEST_AWS_SIGV4)
            return dev.nquangit.corestra.ui.component.AwsSigV4Form.displaySummary(rule.staticValue());
        if (rule.target() == InjectRule.Target.REQUEST_REMOVE_HEADER) return "(removes header)";
        if (rule.valueSourceType() == InjectRule.ValueSourceType.INTERACTIVE) return "Interactive input";
        return rule.valueSourceType() != InjectRule.ValueSourceType.VARIABLE
                ? "\"" + rule.staticValue() + "\"" : "$" + rule.valueSourceKey();
    }

    // -------------------------------------------------------------------------
    // Copy / paste
    // -------------------------------------------------------------------------
    /** Hook run before paste and "Copy rules to steps…"; returning false aborts (Manual Testing saves its editor first). */
    public void setBeforeBulkEdit(java.util.function.BooleanSupplier hook) {
        beforeBulkEdit = Objects.requireNonNull(hook, "hook");
    }

    private <T> List<T> selected(JTable table, List<T> rules) {
        return java.util.Arrays.stream(table.getSelectedRows()).filter(row -> row < rules.size()).mapToObj(rules::get).toList();
    }

    void copySelectedRules(boolean extract) {
        FlowStep step = controller.selectedStep();
        if (step == null) return;
        transfer.copy(this, extract ? selected(extractTable, step.extractRules()) : List.of(),
                extract ? List.of() : selected(injectTable, step.injectRules()));
    }

    void pasteRules(boolean extract) {
        FlowStep step = controller.selectedStep();
        if (step == null || !beforeBulkEdit.getAsBoolean()) return;
        transfer.paste(this, step.id(), extract, !extract);
    }

    private void copySelectedToSteps(boolean extract) {
        FlowStep step = controller.selectedStep();
        if (step == null || !beforeBulkEdit.getAsBoolean()) return;
        step = controller.selectedStep();
        transfer.openCopyToSteps(this, step, extract ? selected(extractTable, step.extractRules()) : List.of(),
                extract ? List.of() : selected(injectTable, step.injectRules()));
    }

    /** The row shown at {@code row} of the extract (or inject) table; for tests. */
    RuleRowRenderer.Row rowAt(boolean extract, int row) {
        return (RuleRowRenderer.Row) (extract ? extractModel : injectModel).getValueAt(row, 0);
    }

    /** Row count of the extract (or inject) table, sub-header and Flow settings rows included; for tests. */
    int rowCount(boolean extract) {
        return (extract ? extractModel : injectModel).getRowCount();
    }

    /** Title of the extract (or inject) header, e.g. "Inject · 2"; for tests. */
    String headerTitle(boolean extract) {
        return (extract ? extractHeader : injectHeader).getTitle();
    }

    /** Selects the given rows of the extract (or inject) table; for tests. */
    void selectRows(boolean extract, int first, int last) {
        (extract ? extractTable : injectTable).setRowSelectionInterval(first, last);
    }
    // -------------------------------------------------------------------------
    // Extract rule actions
    // -------------------------------------------------------------------------

    void addExtractRule() {
        FlowStep step = controller.selectedStep();
        if (step == null) return;
        if (inlineEditor) { openPage(step, null, true); return; }

        RuleEditorDialog.openForExtract(this, controller, step, null, regexSelectionSupplier.get(), responseSupplier, saved -> {
            FlowStep updated = withExtractRules(step, appendRule(step.extractRules(), saved));
            saveStep(updated);
        });
    }

    void editSelectedExtractRule() {
        FlowStep step = controller.selectedStep();
        int row = extractTable.getSelectedRowCount() == 1 ? extractTable.getSelectedRow() : -1;
        if (step == null || row < 0) return;
        if (row >= step.extractRules().size()) { controller.showFlowSettings(true); return; } // a Flow settings rule

        ExtractRule rule = step.extractRules().get(row);
        if (inlineEditor) { openPage(step, rule, true); return; }
        RuleEditorDialog.openForExtract(this, controller, step, rule, regexSelectionSupplier.get(), responseSupplier, saved -> {
            List<ExtractRule> updated = replaceAt(step.extractRules(), row, saved);
            saveStep(withExtractRules(step, updated));
        });
    }

    void clearAllExtractRules() {
        FlowStep step = controller.selectedStep();
        if (step == null || step.extractRules().isEmpty()) return;
        removeRules(true, step, List.of());
    }

    private void duplicateSelected(JTable table, boolean extract) {
        FlowStep step = controller.selectedStep();
        int row = table.getSelectedRow();
        if (step == null || row < 0 || row >= (extract ? step.extractRules() : step.injectRules()).size()) return;
        saveStep(extract
                ? withExtractRules(step, RuleDuplicates.extract(step.extractRules(), row))
                : withInjectRules(step, RuleDuplicates.inject(step.injectRules(), row)));
        if (row + 1 < table.getRowCount()) table.setRowSelectionInterval(row + 1, row + 1);
    }

    private void removeSelectedExtractRule() {
        FlowStep step = controller.selectedStep();
        if (step == null || extractTable.getSelectedRowCount() == 0) return;

        removeRules(true, step, removeRows(step.extractRules(), extractTable.getSelectedRows()));
    }

    /** Saves {@code step} with only the rules {@code left} on one side and offers the undo. */
    @SuppressWarnings("unchecked")
    private void removeRules(boolean extract, FlowStep step, List<?> left) {
        FlowDefinition before = controller.activeFlow();
        int removed = (extract ? step.extractRules() : step.injectRules()).size() - left.size();
        if (before == null || removed == 0) return; // only Flow settings rows were selected
        saveStep(extract ? withExtractRules(step, (List<ExtractRule>) left) : withInjectRules(step, (List<InjectRule>) left));
        RemovalUndo.offer(extract ? extractUndo : injectUndo, this, controller,
                RemovalUndo.deleted(removed, extract ? "extract rule" : "inject rule", step.name()), before);
    }

    private boolean hasOwnRules(boolean extract) {
        FlowStep step = controller.selectedStep();
        return step != null && !(extract ? step.extractRules() : step.injectRules()).isEmpty();
    }

    // -------------------------------------------------------------------------
    // Inject rule actions
    // -------------------------------------------------------------------------

    void addInjectRule() {
        FlowStep step = controller.selectedStep();
        if (step == null) return;
        if (inlineEditor) { openPage(step, null, false); return; }

        RuleEditorDialog.openForInject(this, controller, step, null, accessController, saved -> {
            FlowStep updated = withInjectRules(step, appendRule(step.injectRules(), saved));
            saveStep(updated);
        });
    }

    void editSelectedInjectRule() {
        FlowStep step = controller.selectedStep();
        int row = injectTable.getSelectedRowCount() == 1 ? injectTable.getSelectedRow() : -1;
        if (step == null || row < 0) return;
        if (row >= step.injectRules().size()) { controller.showFlowSettings(true); return; } // a Flow settings rule

        InjectRule rule = step.injectRules().get(row);
        if (inlineEditor) { openPage(step, rule, false); return; }
        RuleEditorDialog.openForInject(this, controller, step, rule, accessController, saved -> {
            List<InjectRule> updated = replaceAt(step.injectRules(), row, saved);
            saveStep(withInjectRules(step, updated));
        });
    }

    void clearAllInjectRules() {
        FlowStep step = controller.selectedStep();
        if (step == null || step.injectRules().isEmpty()) return;
        removeRules(false, step, List.of());
    }

    private void removeSelectedInjectRule() {
        FlowStep step = controller.selectedStep();
        if (step == null || injectTable.getSelectedRowCount() == 0) return;

        removeRules(false, step, removeRows(step.injectRules(), injectTable.getSelectedRows()));
    }

    private void suggestInjectRules() {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        if (flow == null || step == null) return;
        // Read profiles on the EDT; the worker only sees this immutable copy.
        java.util.Map<String, String> stored = new InjectionVariableCatalog(accessController).storedValues();
        // Analysis parses captured responses of every earlier step; keep it off the EDT.
        new javax.swing.SwingWorker<List<SuggestionEntry>, Void>() {
            @Override
            protected List<SuggestionEntry> doInBackground() {
                return suggestionEntries(flow, step, stored);
            }

            @Override
            protected void done() {
                try {
                    showSuggestions(flow.id(), step.id(), get());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException exception) {
                    MessageDialogs.showMessageDialog(RuleSummaryPanel.this,
                            "Suggestion analysis failed: " + exception.getCause().getMessage(),
                            "Injection suggestions", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    void showSuggestions(String flowId, String stepId, List<SuggestionEntry> entries) {
        if (entries.isEmpty()) {
            MessageDialogs.showMessageDialog(this,
                    "No new correlations were found. Suggestions need an earlier enabled step whose captured "
                            + "response (or extractor) produces a value that this request sends literally, "
                            + "or a request field named like an earlier extractor variable or a stored "
                            + "credentials/auth/data key (or holding its stored value).",
                    "Injection suggestions", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        // Checkbox rows (click to toggle), like Auto extract: no Ctrl-click multi-selection.
        boolean[] checked = new boolean[entries.size()];
        for (int i = 0; i < entries.size(); i++) checked[i] = entries.get(i).preselected();
        JList<SuggestionEntry> list = new JList<>(entries.toArray(SuggestionEntry[]::new));
        list.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((values, value, index, selected, focus) -> {
            // Measure at the visible width: rows measured wider than shown were cut off (long tokens).
            int width = values.getParent() instanceof javax.swing.JViewport viewport && viewport.getWidth() > 0
                    ? viewport.getWidth() : 700;
            javax.swing.JCheckBox box = new javax.swing.JCheckBox();
            box.setSelected(checked[index]);
            box.setOpaque(false);
            WrappedText label = new WrappedText(value.label(), Math.max(100, width - box.getPreferredSize().width - 8));
            label.setOpaque(false);
            label.setForeground(values.getForeground());
            JPanel boxColumn = new JPanel(new BorderLayout());
            boxColumn.setOpaque(false);
            boxColumn.add(box, BorderLayout.NORTH);
            JPanel row = new JPanel(new BorderLayout(4, 0));
            row.setBorder(BorderFactory.createEmptyBorder(3, 2, 3, 4));
            row.setToolTipText(Tooltips.text(value.tooltip()));
            row.setBackground(values.getBackground());
            row.add(boxColumn, BorderLayout.WEST);
            row.add(label, BorderLayout.CENTER);
            return row;
        });
        JPanel content = new JPanel(new BorderLayout(0, 6));
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent event) {
                int index = list.locationToIndex(event.getPoint());
                java.awt.Rectangle cell = index < 0 ? null : list.getCellBounds(index, index);
                if (cell == null || !cell.contains(event.getPoint())) return;
                checked[index] = !checked[index];
                FormDialogs.markChanged(content); // painted ticks: the dialog cannot see them itself
                list.repaint(cell);
            }
        });
        JLabel hint = new JLabel("Tick the correlations to apply. New extractors are added to their producer step.");
        hint.setToolTipText(Tooltips.text("Matched by value against earlier steps' captured responses and by name. "
                + "LOW items are not pre-selected; point at one to see why."));
        content.add(hint, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(list, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setPreferredSize(new Dimension(720, Math.min(420, 40 + entries.size() * 48)));
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                list.setFixedCellHeight(10); // JList caches row heights; toggling forces a re-measure at the new width
                list.setFixedCellHeight(-1);
            }
        });
        content.add(scroll, BorderLayout.CENTER);
        List<SuggestionEntry> chosen = new ArrayList<>();
        if (!FormDialogs.showForm(this, content, "Review injection suggestions")) return;
        for (int i = 0; i < entries.size(); i++) if (checked[i]) chosen.add(entries.get(i));
        if (chosen.isEmpty()) return;

        // Apply to the flow as it is now: the user may have edited it while the analysis ran.
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = flow == null ? null : flow.steps().stream()
                .filter(candidate -> candidate.id().equals(stepId)).findFirst().orElse(null);
        if (flow == null || step == null || !flow.id().equals(flowId)) {
            MessageDialogs.showMessageDialog(this, "The flow or step changed; run Suggest again.",
                    "Injection suggestions", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<InjectRule> byName = new ArrayList<>(step.injectRules());
        List<CorrelationSuggestion> byValue = new ArrayList<>();
        for (SuggestionEntry entry : chosen) {
            if (entry.byName() != null) byName.add(entry.byName().rule());
            if (entry.byValue() != null) byValue.add(entry.byValue());
        }
        FlowStep withNameRules = step.withInjectRules(byName);
        List<FlowStep> steps = new ArrayList<>(flow.steps());
        steps.replaceAll(candidate -> candidate.id().equals(step.id()) ? withNameRules : candidate);
        FlowDefinition base = new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                steps, flow.rules(), flow.aggregation(), flow.triggerConfig());
        try {
            FlowDefinition updated = new CorrelationApplier().apply(base, step.id(), byValue);
            controller.updateFlow(updated);
            updated.steps().stream().filter(candidate -> candidate.id().equals(step.id())).findFirst()
                    .ifPresent(controller::setSelectedStep);
        } catch (IllegalArgumentException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Injection suggestions",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Combines value-based correlations with name-based suggestions; a name match wins when both
     * target the same request slot, so no slot is injected twice. Exception: a page value (regex over a form
     * field or redirect) wins over an extractor that only shares its name, because each page carries its own
     * {@code __VIEWSTATE} or CSRF token and the named one may be from an older page.
     */
    static List<SuggestionEntry> suggestionEntries(FlowDefinition flow, FlowStep step) {
        return suggestionEntries(flow, step, java.util.Map.of());
    }

    static List<SuggestionEntry> suggestionEntries(FlowDefinition flow, FlowStep step,
                                                   java.util.Map<String, String> storedValues) {
        List<SuggestionEntry> entries = new ArrayList<>();
        java.util.Set<String> slots = new java.util.HashSet<>();
        List<CorrelationSuggestion> correlations = new ValueCorrelationService().suggest(flow, step);
        java.util.Map<String, CorrelationSuggestion> responses = new java.util.HashMap<>(); // slot -> response read
        java.util.Set<String> pages = new java.util.HashSet<>(); // slots a page value fills
        List<String> stepIds = flow.steps().stream().map(FlowStep::id).toList();
        for (CorrelationSuggestion correlation : correlations) {
            ExtractRule extractor = correlation.newExtractRule() != null ? correlation.newExtractRule()
                    : flow.steps().stream().filter(candidate -> candidate.id().equals(correlation.producerStepId()))
                    .flatMap(candidate -> candidate.extractRules().stream())
                    .filter(rule -> rule.targetVariableName().equals(correlation.variableName())).findFirst().orElse(null);
            if (extractor != null && extractor.sourceSide() == ExtractRule.SourceSide.RESPONSE) {
                responses.put(slot(correlation.injectRule()), correlation);
                if (extractor.extractorType() == ExtractRule.ExtractorType.REGEX) {
                    pages.add(slot(correlation.injectRule()));
                }
            }
        }
        for (InjectionSuggestionService.Suggestion suggestion
                : new InjectionSuggestionService().suggest(flow, step, storedValues)) {
            boolean stored = storedValues.containsKey(suggestion.rule().valueSourceKey());
            String slot = slot(suggestion.rule());
            // A second rule for the field would overwrite the value of the first one.
            if (!stored && step.injectRules().stream().anyMatch(rule -> rule.enabled() && slot(rule).equals(slot))) continue;
            CorrelationSuggestion response = stored ? null : responses.get(slot);
            if (response != null && !response.variableName().equalsIgnoreCase(suggestion.rule().valueSourceKey())) {
                // The value sent comes from another response than the one the name match reads.
                FlowStep named = producer(flow, step, suggestion.rule().valueSourceKey());
                boolean later = named != null && stepIds.indexOf(response.producerStepId()) > stepIds.indexOf(named.id());
                boolean low = response.confidence() == SuggestionConfidence.LOW;
                if (low ? later && named.lastResponseRaw() != null && !named.lastResponseRaw().isBlank() : later || pages.contains(slot)) continue;
            }
            String newer = stored ? null : newerResponse(flow, step, suggestion);
            if (!slots.add(slot)) continue;
            if (newer != null) {
                String why = "Step '" + newer + "' returned the value this request sends, {{"
                        + suggestion.rule().valueSourceKey() + "}} reads an older page";
                entries.add(new SuggestionEntry("[NAME] " + suggestion.displayLabel() + "  " + why, why + ": not ticked.",
                        false, suggestion, null));
                continue;
            }
            entries.add(new SuggestionEntry((stored ? "[STORED] " : "[NAME] ") + suggestion.displayLabel(),
                    stored ? "Request field " + (suggestion.sourceRuleName().startsWith("value") ? "value equals" : "name equals the last segment of")
                            + " stored variable {{" + suggestion.rule().valueSourceKey() + "}}"
                            : "Request field name equals an earlier extractor variable",
                    true, suggestion, null));
        }
        for (CorrelationSuggestion suggestion : correlations) {
            if (!slots.add(slot(suggestion.injectRule()))) continue;
            entries.add(new SuggestionEntry(suggestion.displayLabel(), suggestion.reason(),
                    suggestion.confidence() != SuggestionConfidence.LOW, null, suggestion));
        }
        return entries;
    }

    /** The last enabled step before {@code target} that extracts the variable, or null. */
    private static FlowStep producer(FlowDefinition flow, FlowStep target, String variable) {
        FlowStep producer = null;
        for (FlowStep step : flow.steps()) {
            if (step.id().equals(target.id())) break;
            if (step.enabled() && step.extractRules().stream()
                    .anyMatch(rule -> rule.enabled() && rule.targetVariableName().equalsIgnoreCase(variable))) {
                producer = step;
            }
        }
        return producer;
    }

    /**
     * Name of a step after the page a name match reads whose response holds the value the request sends, in a form
     * Corestra does not extract (an ASP.NET UpdatePanel answer); null when there is none.
     */
    private static String newerResponse(FlowDefinition flow, FlowStep target, InjectionSuggestionService.Suggestion suggestion) {
        String sent = Objects.requireNonNullElse(suggestion.currentValue(), "").replaceAll("^\"|\"$", "");
        String newer = null;
        boolean readsPage = false;
        for (FlowStep step : flow.steps()) {
            if (step.id().equals(target.id())) break;
            if (!step.enabled()) continue;
            Optional<ExtractRule> producer = step.extractRules().stream().filter(rule -> rule.enabled()
                    && rule.targetVariableName().equalsIgnoreCase(suggestion.rule().valueSourceKey())).findFirst();
            boolean holds = sent.length() >= 8 && (producer.isPresent() || readsPage)
                    && RawHttpMessages.responseFromBase64(step.lastResponseRaw())
                    .filter(response -> response.body().contains(sent)).isPresent();
            if (producer.isPresent()) {
                newer = null;
                readsPage = !holds && producer.get().sourceSide() == ExtractRule.SourceSide.RESPONSE
                        && producer.get().extractorType() == ExtractRule.ExtractorType.REGEX;
            } else if (holds) {
                newer = step.name();
            }
        }
        return newer;
    }

    private static String slot(InjectRule rule) {
        String selector = rule.target() == InjectRule.Target.REQUEST_HEADER
                ? rule.targetSelector().toLowerCase(java.util.Locale.ROOT)
                : rule.targetSelector();
        return rule.target() + "\u0000" + selector;
    }

    /** One reviewable suggestion row: either a name-based rule or a value correlation. */
    record SuggestionEntry(
            String label,
            String tooltip,
            boolean preselected,
            InjectionSuggestionService.Suggestion byName,
            CorrelationSuggestion byValue) {
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void saveStep(FlowStep updatedStep) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;

        List<FlowStep> newSteps = new ArrayList<>(active.steps());
        for (int i = 0; i < newSteps.size(); i++) {
            if (newSteps.get(i).id().equals(updatedStep.id())) {
                newSteps.set(i, updatedStep);
                break;
            }
        }

        FlowDefinition updated = new FlowDefinition(
                active.id(), active.name(), active.description(), active.enabled(),
                newSteps, active.rules(), active.aggregation(), active.triggerConfig());
        controller.updateFlow(updated);
        controller.setSelectedStep(updatedStep);
    }

    private static FlowStep withExtractRules(FlowStep step, List<ExtractRule> rules) {
        return step.withExtractRules(rules);
    }

    private static FlowStep withInjectRules(FlowStep step, List<InjectRule> rules) {
        return step.withInjectRules(rules);
    }

    private static <T> List<T> appendRule(List<T> existing, T added) {
        List<T> result = new ArrayList<>(existing);
        result.add(added);
        return result;
    }

    private static <T> List<T> replaceAt(List<T> existing, int index, T replacement) {
        List<T> result = new ArrayList<>(existing);
        result.set(index, replacement);
        return result;
    }

    private static <T> List<T> removeRows(List<T> existing, int[] rows) {
        java.util.Set<Integer> drop = java.util.Arrays.stream(rows).boxed().collect(java.util.stream.Collectors.toSet());
        List<T> result = new ArrayList<>();
        for (int i = 0; i < existing.size(); i++) if (!drop.contains(i)) result.add(existing.get(i));
        return result;
    }
    private void suggestExtractRules() {
        FlowDefinition flow = controller.activeFlow(); FlowStep step = controller.selectedStep();
        if (flow == null || step == null) return;
        var snapshot = responseSupplier.get();
        if (snapshot.isEmpty()) {
            MessageDialogs.showMessageDialog(this, "No response is displayed for this request. Capture or run it first.", "Auto extract", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        var message = snapshot.get();
        ResponseExtractionDialog.open(this, () -> ResponseExtractionDialog.snapshot(message).orElseThrow(), step.extractRules(), selected -> {
            FlowDefinition current = controller.flows().stream().filter(f -> f.id().equals(flow.id())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("The source flow no longer exists"));
            FlowStep currentStep = current.steps().stream().filter(s -> s.id().equals(step.id())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("The source request no longer exists"));
            var rules = new dev.nquangit.corestra.http.extract.ResponseExtractionSuggestionService().merge(currentStep.extractRules(), selected);
            FlowStep updated = currentStep.withExtractRules(rules);
            controller.updateFlow(new FlowDefinition(current.id(), current.name(), current.description(), current.enabled(),
                    current.steps().stream().map(s -> s.id().equals(updated.id()) ? updated : s).toList(), current.rules(), current.aggregation(), current.triggerConfig()));
        });
    }
}
