package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.TableHeaderBar;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.util.Duplicates;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Flow settings of the active flow, opened as an overlay {@link Drawer} from the pinned "⚙ Flow settings" row: shared
 * inject/extract rules, default variables, ordered target rules and flow switches (enable, session-handling
 * prerequisite, Organizer log). The step detail stays visible behind it. Rule changes are one
 * {@code controller.updateActiveFlowRules}. This panel only holds the pages; {@link #withStepDetail} shows them.
 * Call on the EDT.
 */
public final class FlowSettingsPanel extends JPanel {
    private static final String[] INJECT_COLUMNS = {"On", "Name", "Target", "Selector", "Value", "Skips steps"};
    private static final String[] EXTRACT_COLUMNS = {"On", "Name", "Type", "Selector", "→ Variable", "Skips steps"};
    private static final String[] TARGET_COLUMNS = {"On", "Name", "Match", "Connect to", "Path", "Host", "SNI", "Skips steps"};

    private final FlowWorkspaceController controller;
    private final AccessUiController accessController;
    final RuleTransfer transfer;
    final DefaultTableModel injectModel = ruleModel(INJECT_COLUMNS);
    final DefaultTableModel extractModel = ruleModel(EXTRACT_COLUMNS);
    final DefaultTableModel variablesModel = new DefaultTableModel(new Object[]{"Key", "Value"}, 0);
    final DefaultTableModel targetModel = ruleModel(TARGET_COLUMNS);
    final JTable injectTable = table(injectModel);
    final JTable extractTable = table(extractModel);
    final JTable variablesTable = table(variablesModel);
    final JTable targetTable = table(targetModel);
    private boolean refreshing;
    private final JComboBox<dev.nquangit.corestra.flow.OrganizerLogMode> organizerLog = OrganizerLogControl.flowSelector();
    final JCheckBox flowEnabledBox = new dev.nquangit.corestra.ui.component.SwitchBox("Enable this flow");
    final JCheckBox sessionHandlingBox = new dev.nquangit.corestra.ui.component.SwitchBox("Register as session-handling prerequisite");
    private final JComponent rulesPage;
    /** Shared rules page: the tables, or the inline rule editor (as on Flowise steps). */
    final RulesHost rulesHost;
    private final JComponent ifThenPage;
    final ConditionActionPanel ifThen;
    private final JComponent variablesPage;
    private final JComponent targetPage;
    private final JComponent flowPage;
    private final JComponent flowSwitches;
    final InlineExclude sharedExclude = new InlineExclude();
    final InlineExclude targetExclude = new InlineExclude();
    final InlineExclude ifThenExclude = new InlineExclude();
    /** Embedded editor of the selected target rule; created with the first selection (it needs a flow). */
    TargetRuleForm targetForm;
    private final JPanel targetFormHost = new JPanel(new BorderLayout());
    private final WrappedText targetFormHint = new WrappedText("Select a target rule to edit it here.", 620) {
        @Override public java.awt.Color getForeground() { return dev.nquangit.corestra.ui.component.UiPalette.muted(); }
    };
    private String targetFormFlowId;
    final JLabel variablesProblem = new JLabel();
    private String variablesFlowId; // the flow whose variables the table shows, and the only one it saves to
    private Map<String, String> variablesLoaded = Map.of();
    private String selectedTargetId;

    private final UndoSlot injectUndo = new UndoSlot(), extractUndo = new UndoSlot(), targetUndo = new UndoSlot(), variablesUndo = new UndoSlot();

    public FlowSettingsPanel(FlowWorkspaceController controller, AccessUiController accessController) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        this.transfer = new RuleTransfer(controller);
        setName("flowSettingsPanel");
        for (JTable rules : List.of(injectTable, extractTable, targetTable)) {
            rules.getColumnModel().getColumn(0).setMaxWidth(40);
        }

        TableHeaderBar injectBar = RowActions.on(injectTable).add("Add inject rule", this::addInject).edit(this::editInject)
                .item("Exclude steps…", () -> excludeSteps(false))
                .add("Enable all", () -> setAllEnabled(false, true)).group(MenuGroup.EDIT)
                .add("Disable all", () -> setAllEnabled(false, false)).group(MenuGroup.EDIT)
                .item("Copy rule(s) to clipboard", dev.nquangit.corestra.actions.HotkeyAction.COPY_RULES, () -> copySelected(false)).group(MenuGroup.CLIPBOARD)
                .add("Paste rules", dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES, () -> transfer.pasteToSettings(this, false)).group(MenuGroup.CLIPBOARD)
                .item("Duplicate", () -> duplicate(false))
                .remove(() -> remove(false))
                .add("Clear all", () -> removing(injectUndo, rules().sharedInjectRules().size(), "shared inject rule", () -> saveRules(rules().sharedExtractRules(), List.of()))).group(MenuGroup.DELETE).hiddenWhen(() -> rules().sharedInjectRules().isEmpty())
                .undo(injectUndo).install()
                .headerBar("Inject rules");
        TableHeaderBar extractBar = RowActions.on(extractTable).add("Add extract rule", this::addExtract).edit(this::editExtract)
                .item("Exclude steps…", () -> excludeSteps(true))
                .add("Enable all", () -> setAllEnabled(true, true)).group(MenuGroup.EDIT)
                .add("Disable all", () -> setAllEnabled(true, false)).group(MenuGroup.EDIT)
                .item("Copy rule(s) to clipboard", dev.nquangit.corestra.actions.HotkeyAction.COPY_RULES, () -> copySelected(true)).group(MenuGroup.CLIPBOARD)
                .add("Paste rules", dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES, () -> transfer.pasteToSettings(this, true)).group(MenuGroup.CLIPBOARD)
                .item("Duplicate", () -> duplicate(true))
                .remove(() -> remove(true))
                .add("Clear all", () -> removing(extractUndo, rules().sharedExtractRules().size(), "shared extract rule", () -> saveRules(List.of(), rules().sharedInjectRules()))).group(MenuGroup.DELETE).hiddenWhen(() -> rules().sharedExtractRules().isEmpty())
                .undo(extractUndo).install()
                .headerBar("Extract rules");
        TableHeaderBar variablesBar = RowActions.on(variablesTable).add("Add variable", this::addVariable)
                .copy("Copy placeholder", row -> "{{" + cell(variablesModel, row, 0) + "}}")
                .copyValue("Copy value", row -> cell(variablesModel, row, 1))
                .remove(this::removeVariables)
                .add("Clear all", this::clearVariables).group(MenuGroup.DELETE).hiddenWhen(() -> rules().defaultVariables().isEmpty())
                .undo(variablesUndo).install()
                .headerBar("Default variables");
        TableHeaderBar targetBar = RowActions.on(targetTable).add("Add target rule", this::addTarget).edit(this::editTarget)
                .item("Exclude steps…", this::excludeTargetSteps)
                .add("Enable all", () -> setAllTargetsEnabled(true)).group(MenuGroup.EDIT)
                .add("Disable all", () -> setAllTargetsEnabled(false)).group(MenuGroup.EDIT)
                .item("Duplicate", this::duplicateTarget)
                .item("Move up", () -> moveTarget(-1)).group(MenuGroup.EDIT)
                .item("Move down", () -> moveTarget(1)).group(MenuGroup.EDIT)
                .remove(this::removeTargets)
                .add("Clear all", () -> removing(targetUndo, rules().targetRules().size(), "target rule", () -> saveTargets(List.of()))).group(MenuGroup.DELETE).hiddenWhen(() -> rules().targetRules().isEmpty())
                .undo(targetUndo).install()
                .headerBar("Target rules");

        injectModel.addTableModelListener(event -> { if (!refreshing && event.getColumn() == 0) saveCell(() -> toggle(false, event.getFirstRow())); });
        extractModel.addTableModelListener(event -> { if (!refreshing && event.getColumn() == 0) saveCell(() -> toggle(true, event.getFirstRow())); });
        variablesModel.addTableModelListener(event -> { if (!refreshing) saveCell(this::saveVariablesFromTable); });
        targetModel.addTableModelListener(event -> { if (!refreshing && event.getColumn() == 0) saveCell(() -> toggleTarget(event.getFirstRow())); });

        JSplitPane rulesSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                page(injectBar, "Applied to every step before the step's own rules; a step rule with the same target and selector wins.",
                        EmptyHint.wrap(injectTable, "No shared inject rules (e.g. a User-Agent header).",
                                EmptyHint.action("+ Add inject rule", this::addInject),
                                EmptyHint.action("Paste rules", () -> transfer.pasteToSettings(this, false)))),
                page(extractBar, "Run on every step's response after its own extractors; a step extractor of the same variable wins.",
                        EmptyHint.wrap(extractTable, "No shared extract rules.",
                                EmptyHint.action("+ Add extract rule", this::addExtract),
                                EmptyHint.action("Paste rules", () -> transfer.pasteToSettings(this, true)))));
        rulesSplit.setResizeWeight(0.5);
        rulesSplit.setBorder(BorderFactory.createEmptyBorder());
        JPanel rules = new JPanel(new BorderLayout());
        rules.add(rulesSplit, BorderLayout.CENTER);
        rules.add(sharedExclude, BorderLayout.SOUTH);
        rulesHost = new RulesHost(rules);
        rulesPage = rulesHost;
        ifThen = ConditionActionPanel.forFlowSettings(controller, rule -> {
            FlowDefinition flow = controller.activeFlow();
            if (flow != null) ifThenExclude.open(flow, rule.id(), rule.name());
        });
        JPanel ifThenPanel = new JPanel(new BorderLayout());
        ifThenPanel.add(ifThen, BorderLayout.CENTER);
        ifThenPanel.add(ifThenExclude, BorderLayout.SOUTH);
        ifThenPage = ifThenPanel;
        variablesProblem.setVisible(false);
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(variablesProblem, () -> dev.nquangit.corestra.ui.component.UiPalette.Tone.BAD.foreground());
        JPanel variables = new VariablesHost();
        // Hidden with a cell still open (drawer closed by a click outside): the typed text is saved, not left behind.
        variablesTable.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && !variablesTable.isShowing()) stopVariableEdit();
        });
        controller.addSelectionVeto((flow, step) -> flow != null && flow.id().equals(variablesFlowId) || mayLeaveVariables());
        variables.add(variablesProblem, BorderLayout.NORTH);
        variables.add(EmptyHint.wrap(variablesTable, "No default variables.", EmptyHint.action("+ Add variable", this::addVariable)),
                BorderLayout.CENTER);
        variablesPage = page(variablesBar, "Initial values of every run. Run Context or lane values win; values extracted during "
                + "the run win over both. Edit cells in place.", variables);
        JComponent targetList = page(targetBar, "The first enabled rule whose Match fits a step's captured host decides where it "
                + "connects; a step's own target rule wins. Fields render at send time ({{var}}, pipes, $1).",
                EmptyHint.wrap(targetTable, "No target rules (e.g. dev → prod).", EmptyHint.action("+ Add target rule", this::addTarget)));
        JPanel targetEditor = new JPanel();
        targetEditor.setLayout(new BoxLayout(targetEditor, BoxLayout.Y_AXIS));
        targetEditor.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
        for (JComponent part : List.<JComponent>of(targetExclude, targetFormHint, targetFormHost)) {
            part.setAlignmentX(LEFT_ALIGNMENT);
            targetEditor.add(part);
        }
        // Tracks the viewport width so fields and the preview never run past the drawer.
        JPanel targetEditorTop = new dev.nquangit.corestra.ui.component.WidthTrackingPanel(new BorderLayout());
        targetEditorTop.add(targetEditor, BorderLayout.NORTH);
        JScrollPane targetEditorScroll = new JScrollPane(targetEditorTop,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        targetEditorScroll.setBorder(BorderFactory.createEmptyBorder());
        targetEditorScroll.getVerticalScrollBar().setUnitIncrement(16);
        JSplitPane targetSplit = new dev.nquangit.corestra.ui.component.ProportionalSplitPane(
                JSplitPane.VERTICAL_SPLIT, targetList, targetEditorScroll, 0.3);
        targetSplit.setBorder(BorderFactory.createEmptyBorder());
        targetPage = targetSplit;
        targetFormHost.setVisible(false);
        targetTable.getSelectionModel().addListSelectionListener(event -> {
            if (refreshing || event.getValueIsAdjusting()) return;
            TargetRule rule = selectedTarget();
            String next = rule == null ? null : rule.id();
            if (targetForm != null && !Objects.equals(next, selectedTargetId) && targetForm.hasUnsavedChanges()) {
                if (!targetForm.mayLeave()) next = selectedTargetId;
                selectTarget(next); // the question or its save moved the selection
            }
            selectedTargetId = next;
            bindTargetForm();
        });
        controller.addSelectionVeto((flow, step) -> targetForm == null || flow != null && flow.id().equals(targetFormFlowId)
                || targetForm.mayLeave());

        flowEnabledBox.setToolTipText("Master switch — when disabled this flow is skipped by session handling and auto-trigger");
        flowEnabledBox.addActionListener(event -> saveFlowSwitches());
        sessionHandlingBox.addActionListener(event -> saveFlowSwitches());
        JPanel switches = new JPanel();
        switches.setLayout(new BoxLayout(switches, BoxLayout.Y_AXIS));
        switches.setOpaque(false);
        switches.add(flowEnabledBox);
        switches.add(sessionHandlingBox);
        flowSwitches = Section.of("Flow", "Disabled flows are skipped by session handling and auto-trigger.", switches);
        flowSwitches.setVisible(false); // Flowise only; Manual Testing flows are never triggered
        JLabel organizerLabel = new JLabel("Steps without their own");
        organizerLabel.setLabelFor(organizerLog);
        organizerLabel.setToolTipText(Tooltips.text(OrganizerLogControl.HINT));
        JPanel organizer = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0));
        organizer.setOpaque(false);
        organizer.add(organizerLabel);
        organizer.add(organizerLog);
        organizerLog.addActionListener(event -> {
            if (refreshing || controller.activeFlow() == null) return;
            var mode = (dev.nquangit.corestra.flow.OrganizerLogMode) organizerLog.getSelectedItem();
            if (mode != null && mode != rules().organizerLog()) controller.updateActiveFlowRules(rules().withOrganizerLog(mode));
        });
        JComponent flowStack = Section.stack(flowSwitches, Section.of("Organizer log", OrganizerLogControl.HINT, organizer));
        flowStack.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
        flowPage = flowStack;

        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    /** Flowise: shows "Enable this flow" and "Register as session-handling prerequisite" on the Flow page. */
    public void showFlowSwitches() {
        flowSwitches.setVisible(true);
    }

    /** The overlay pages: Shared rules, If/Then, Default variables, Target, Flow. */
    List<Drawer.Section> drawerSections() {
        return List.of(
                new Drawer.Section("Shared rules", () -> badge(rules().sharedInjectRules().size() + rules().sharedExtractRules().size()), rulesPage),
                new Drawer.Section("If/Then", () -> badge(rules().sharedConditionActionRules().size()), ifThenPage),
                new Drawer.Section("Default variables", () -> badge(rules().defaultVariables().size()), variablesPage),
                new Drawer.Section("Target", () -> badge(rules().targetRules().size()), targetPage),
                new Drawer.Section("Flow", null, flowPage));
    }

    private static String badge(int count) {
        return count == 0 ? null : Integer.toString(count);
    }

    /**
     * Returns {@code stepDetail} wrapped so that the Flow settings overlay opens over it whenever the controller asks
     * for it ({@link FlowWorkspaceController#showFlowSettings} or {@link FlowWorkspaceController#selectFlowSettings});
     * closing the overlay restores the previous step when the settings row had taken the selection.
     */
    public static JPanel withStepDetail(FlowWorkspaceController controller, java.awt.Component stepDetail, FlowSettingsPanel settings) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(stepDetail, BorderLayout.CENTER);
        Drawer.Handle[] drawer = {null};
        String[] lastStep = {null};
        int[] reveals = {controller.flowSettingsReveals()};
        Runnable sync = () -> {
            FlowStep step = controller.selectedStep();
            if (step != null) lastStep[0] = step.id();
            boolean open = drawer[0] != null && drawer[0].isOpen();
            boolean wanted = controller.flowSettingsShown();
            boolean reveal = reveals[0] != controller.flowSettingsReveals();
            reveals[0] = controller.flowSettingsReveals();
            if (wanted && open && reveal && drawer[0].isStashed()) {
                drawer[0].restore(); // asked again while hidden by a click outside: the same overlay comes back
                drawer[0].refresh();
            } else if (wanted && !open && panel.isShowing()) {
                FlowDefinition flow = controller.activeFlow();
                drawer[0] = Drawer.open(panel, new Drawer.Spec("Flow settings · " + ChooserPopup.clip(flow.name(), 40))
                        .sections(settings.drawerSections())
                        .footerText("Saved automatically · Esc to close")
                        .width(0.7, 520, 1100).key("flowise.flowSettings")
                        .onClosed(() -> {
                            controller.showFlowSettings(false);
                            if (controller.flowSettingsSelected()) {
                                FlowDefinition active = controller.activeFlow();
                                controller.setSelectedStep(active == null ? null : active.steps().stream()
                                        .filter(s -> s.id().equals(lastStep[0])).findFirst()
                                        .orElse(active.steps().isEmpty() ? null : active.steps().getFirst()));
                            }
                        }));
            } else if (!wanted && open) {
                drawer[0].dispose();
            } else if (open) {
                drawer[0].refresh();
            }
        };
        controller.addFlowChangeListener(sync);
        // An empty flow shows this panel only once Flow settings is asked for (card switch after sync ran): open then.
        panel.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && panel.isShowing()) sync.run();
        });
        return panel;
    }

    // -------------------------------------------------------------------------
    // Refresh
    // -------------------------------------------------------------------------

    private void refresh() {
        if (rulesHost != null) rulesHost.sync();
        FlowDefinition flow = controller.activeFlow();
        if (variablesTable.isEditing()) {
            if (flow != null && flow.id().equals(variablesFlowId)) return; // keep the cell being typed in
            variablesTable.getCellEditor().cancelCellEditing(); // its flow is gone: never write it into this one
        }
        FlowRuleSet rules = flow == null ? FlowRuleSet.empty() : flow.rules();
        refreshing = true;
        try {
            injectModel.setRowCount(0);
            for (InjectRule rule : rules.sharedInjectRules()) {
                injectModel.addRow(new Object[]{rule.enabled(), rule.name(), EnumLabels.label(rule.target()),
                        rule.target().usesTargetSelector() ? rule.targetSelector() : "", RuleSummaryPanel.valueText(rule),
                        skips(flow, rules.excludedSteps(rule.id()))});
            }
            extractModel.setRowCount(0);
            for (ExtractRule rule : rules.sharedExtractRules()) {
                extractModel.addRow(new Object[]{rule.enabled(), rule.name(), EnumLabels.label(rule.extractorType()),
                        rule.extractorType().usesSourceSelector() ? rule.sourceSelector() : "", rule.targetVariableName(),
                        skips(flow, rules.excludedSteps(rule.id()))});
            }
            organizerLog.setSelectedItem(rules.organizerLog());
            organizerLog.setEnabled(flow != null);
            flowEnabledBox.setEnabled(flow != null);
            sessionHandlingBox.setEnabled(flow != null);
            flowEnabledBox.setSelected(flow != null && flow.enabled());
            sessionHandlingBox.setSelected(flow != null && flow.triggerConfig().sessionHandlingIntegrationEnabled());
            targetModel.setRowCount(0);
            if (flow == null || !flow.id().equals(targetFormFlowId)) selectedTargetId = null; // another flow: nothing kept
            for (TargetRule rule : rules.targetRules()) {
                if (rule.id().equals(selectedTargetId)) {
                    int row = targetModel.getRowCount();
                    targetModel.addRow(targetRow(flow, rules, rule));
                    targetTable.setRowSelectionInterval(row, row);
                } else {
                    targetModel.addRow(targetRow(flow, rules, rule));
                }
            }
            sharedExclude.sync(flow);
            targetExclude.sync(flow);
            ifThenExclude.sync(flow);
            boolean keepTyped = variablesProblem.isVisible() && flow != null && flow.id().equals(variablesFlowId)
                    && rules.defaultVariables().equals(variablesLoaded); // stored anew (Undo, import): the typed rows are outdated
            variablesFlowId = flow == null ? null : flow.id();
            variablesLoaded = rules.defaultVariables();
            variablesProblem.setVisible(keepTyped);
            List<Object[]> rows = new ArrayList<>();
            rules.defaultVariables().forEach((key, value) -> rows.add(new Object[]{key, value}));
            if (!keepTyped && !sameRows(rows)) {
                variablesModel.setRowCount(0);
                rows.forEach(variablesModel::addRow);
            }
        } finally {
            refreshing = false;
        }
        bindTargetForm();
    }

    private static Object[] targetRow(FlowDefinition flow, FlowRuleSet rules, TargetRule rule) {
        return new Object[]{rule.enabled(), rule.name(), targetMatch(rule), targetConnect(rule),
                rule.pathFromUrl() ? "URL" : "Template", targetHost(rule), targetSni(rule),
                skips(flow, rules.excludedSteps(rule.id()))};
    }

    private boolean sameRows(List<Object[]> rows) {
        if (rows.size() != variablesModel.getRowCount()) return false;
        for (int i = 0; i < rows.size(); i++) {
            if (!Objects.equals(rows.get(i)[0], cell(variablesModel, i, 0))
                    || !Objects.equals(rows.get(i)[1], Objects.toString(variablesModel.getValueAt(i, 1), ""))) return false;
        }
        return true;
    }

    /** "—" when the rule applies everywhere, else the skipped steps' labels. */
    static String skips(FlowDefinition flow, Set<String> excluded) {
        if (flow == null || excluded.isEmpty()) return "—";
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < flow.steps().size(); i++) {
            FlowStep step = flow.steps().get(i);
            if (excluded.contains(step.id())) labels.add((i + 1) + ". " + FlowLabels.stepLabel(flow, step.id()));
        }
        return labels.isEmpty() ? "—" : String.join(", ", labels);
    }

    // -------------------------------------------------------------------------
    // Rules
    // -------------------------------------------------------------------------

    private FlowRuleSet rules() {
        FlowDefinition flow = controller.activeFlow();
        return flow == null ? FlowRuleSet.empty() : flow.rules();
    }

    /** Saves a cell edit; when it is not saved (the controller said why) the edit still ends and the stored value is shown. */
    private void saveCell(Runnable save) {
        try {
            save.run();
        } catch (IllegalStateException notSaved) {
            javax.swing.SwingUtilities.invokeLater(this::refresh); // refresh skips a table still in its cell edit
        }
    }

    private void saveRules(List<ExtractRule> extract, List<InjectRule> inject) {
        controller.updateActiveFlowRules(rules().withSharedRules(extract, inject));
    }

    /** The rule editors need a step for context; shared rules have none, so they get a blank one (last step's sample). */
    private FlowStep contextStep() {
        FlowDefinition flow = controller.activeFlow();
        FlowStep sample = flow == null || flow.steps().isEmpty() ? null : flow.steps().getLast();
        return new FlowStep("flow-settings", "Flow settings", true, "",
                sample == null ? new StoredRequestTemplate("GET", "https", "", 443, "/", List.of(), "") : sample.requestTemplate(),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)
                .withLastResponseRaw(sample == null ? null : sample.lastResponseRaw());
    }

    void addInject() {
        if (controller.activeFlow() == null) return;
        rulesHost.open(null, false);
    }

    void editInject() {
        int row = injectTable.getSelectedRowCount() == 1 ? injectTable.getSelectedRow() : -1;
        if (row < 0 || row >= rules().sharedInjectRules().size()) return;
        rulesHost.open(rules().sharedInjectRules().get(row), false);
    }

    void addExtract() {
        if (controller.activeFlow() == null) return;
        rulesHost.open(null, true);
    }

    void editExtract() {
        int row = extractTable.getSelectedRowCount() == 1 ? extractTable.getSelectedRow() : -1;
        if (row < 0 || row >= rules().sharedExtractRules().size()) return;
        rulesHost.open(rules().sharedExtractRules().get(row), true);
    }

    /**
     * The Shared rules page: the rule tables, or {@link RuleEditorPage} in their place while a rule is edited. Same
     * Save / Discard / Keep editing questions as Flowise steps (Cancel, Esc, another flow). As {@link
     * dev.nquangit.corestra.ui.component.UnsavedChanges} it makes the Flow settings drawer stash instead of close, show
     * "Not saved" and save on Ctrl+S.
     */
    final class RulesHost extends JPanel implements dev.nquangit.corestra.ui.component.UnsavedChanges {
        private final java.awt.CardLayout cards = new java.awt.CardLayout();
        private RuleEditorPage page;
        private boolean saveAsNewPending;
        private java.util.function.Supplier<RuleEditSession.Leave> leaveAsker = () -> RuleEditSession.Leave.ask(this,
                editedFlow() == null ? "This rule cannot be saved: its flow was deleted or replaced." : null);

        RulesHost(JComponent list) {
            setLayout(cards);
            add(list, "list");
            getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("ESCAPE"), "corestra.sharedRuleCancel");
            getActionMap().put("corestra.sharedRuleCancel", pageAction(this::confirmLeave));
            dev.nquangit.corestra.ui.component.HotkeyBinder.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,
                    dev.nquangit.corestra.actions.HotkeyAction.RULE_EDITOR_SAVE, "corestra.sharedRuleSave");
            getActionMap().put("corestra.sharedRuleSave", pageAction(this::save));
            // Another flow while editing: ask first; Keep editing keeps this flow selected. When the edited flow is
            // gone (removed, or replaced by an import/undo) the edit cannot be saved anywhere: close it, never block.
            controller.addSelectionVeto((flow, step) -> {
                if (page == null || flow != null && flow.id().equals(page.session.flowId())) return true;
                if (editedFlow() == null) { close(); return true; }
                return confirmLeave();
            });
        }

        private javax.swing.Action pageAction(Runnable action) {
            return new javax.swing.AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent event) { if (page != null) action.run(); }
                @Override public boolean isEnabled() { return page != null; }
            };
        }

        /** Opens the editor for {@code rule} (null = a new one) in place of the tables. */
        void open(Object rule, boolean extract) {
            FlowDefinition flow = controller.activeFlow();
            if (flow == null || !confirmLeave()) return;
            String ruleId = rule instanceof ExtractRule e ? e.id() : rule instanceof InjectRule i ? i.id() : null;
            FlowStep context = contextStep();
            JPanel form = extract
                    ? RuleEditorDialog.buildExtractForm(context, (ExtractRule) rule, java.util.Optional::empty,
                            java.util.Optional::empty, saved -> commit(saved), true)
                    : RuleEditorDialog.buildInjectForm(flow, context, (InjectRule) rule, accessController, saved -> commit(saved), true);
            page = new RuleEditorPage(new RuleEditSession(flow.id(), context.id(), ruleId, extract), form,
                    this::confirmLeave, this::save, this::saveAsNew);
            add(page, "editor");
            cards.show(this, "editor");
            revalidate();
            page.focusFirstField();
        }

        RuleEditorPage page() { return page; }

        void save() { if (page != null) page.submit(); }

        private void saveAsNew() {
            saveAsNewPending = true;
            try { save(); } finally { saveAsNewPending = false; }
        }

        /** The flow the open page edits, as it is now (by id: import/undo may change the active flow unasked), or null. */
        private FlowDefinition editedFlow() {
            RuleEditorPage current = page;
            if (current == null) return null;
            return controller.flows().stream().filter(f -> f.id().equals(current.session.flowId())).findFirst().orElse(null);
        }

        /** The form's onSave: replaces the rule by id in the edited flow as it is now, or appends a new one. */
        private void commit(Object saved) {
            RuleEditorPage current = page;
            if (current == null) return;
            FlowDefinition flow = editedFlow();
            if (flow == null) {
                current.showProblem("The flow of this rule was deleted while you were editing it.", null);
                return;
            }
            RuleEditSession session = current.session;
            FlowRuleSet now = flow.rules();
            List<ExtractRule> extract = new ArrayList<>(now.sharedExtractRules());
            List<InjectRule> inject = new ArrayList<>(now.sharedInjectRules());
            boolean append = session.ruleId() == null || saveAsNewPending;
            if (saved instanceof ExtractRule rule) {
                if (append) extract.add(session.ruleId() != null ? rule.copyAs(java.util.UUID.randomUUID().toString(), rule.name(), rule.enabled()) : rule);
                else if (extract.stream().noneMatch(r -> r.id().equals(session.ruleId()))) { gone(current); return; }
                else extract = replace(extract, session.ruleId(), rule, ExtractRule::id);
            } else if (saved instanceof InjectRule rule) {
                if (append) inject.add(session.ruleId() != null ? rule.copyAs(java.util.UUID.randomUUID().toString(), rule.name(), rule.enabled()) : rule);
                else if (inject.stream().noneMatch(r -> r.id().equals(session.ruleId()))) { gone(current); return; }
                else inject = replace(inject, session.ruleId(), rule, InjectRule::id);
            }
            try {
                controller.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), flow.steps(),
                        now.withSharedRules(extract, inject), flow.aggregation(), flow.triggerConfig()));
            } catch (IllegalStateException notSaved) {
                current.showProblem(notSaved.getMessage(), null);
                return;
            }
            close();
        }

        /** After a flow change (import, undo, another view): the open page reacts now, not on its next Save. */
        void sync() {
            RuleEditorPage current = page;
            if (current == null) return;
            FlowDefinition flow = editedFlow();
            if (flow == null) {
                if (!current.dirty()) close();
                else current.showProblem("The flow of this rule was deleted or replaced (import, undo) while you were "
                        + "editing it; it cannot be saved.", null);
            } else if (current.session.ruleId() != null && !hasRule(flow.rules(), current.session.ruleId())) {
                if (!current.dirty()) close();
                else gone(current);
            }
        }

        private void gone(RuleEditorPage current) {
            current.showProblem("This rule was deleted while you were editing it.", "Save as new rule");
        }

        /** Asks before leaving a page with unsaved changes; true when the page is closed (saved, discarded or clean). */
        @Override public boolean confirmLeave() {
            RuleEditorPage current = page;
            if (current == null) return true;
            if (!current.dirty()) {
                close();
                return true;
            }
            switch (leaveAsker.get()) {
                case SAVE -> save();
                case DISCARD -> close();
                case KEEP -> RuleEditSession.Leave.keepFocusIn(page, page::focusFirstField);
            }
            return page == null;
        }

        /** Replaces the Save / Discard / Keep editing question; for tests. */
        void setLeaveAsker(java.util.function.Supplier<RuleEditSession.Leave> asker) {
            leaveAsker = Objects.requireNonNull(asker, "asker");
        }

        private void close() {
            RuleEditorPage current = page;
            if (current == null) return;
            page = null;
            current.close();
            remove(current);
            cards.show(this, "list");
            revalidate();
            repaint();
        }

        @Override public boolean hasUnsavedChanges() {
            return page != null && page.dirty();
        }

        @Override public boolean saveChanges() {
            save();
            return page == null;
        }
    }

    private static <T> List<T> replace(List<T> rules, String id, T saved, java.util.function.Function<T, String> ids) {
        return rules.stream().map(rule -> ids.apply(rule).equals(id) ? saved : rule).toList();
    }

    void toggle(boolean extract, int row) {
        FlowRuleSet rules = rules();
        Object value = (extract ? extractModel : injectModel).getValueAt(row, 0);
        boolean enabled = Boolean.TRUE.equals(value);
        if (extract && row < rules.sharedExtractRules().size()) {
            List<ExtractRule> next = new ArrayList<>(rules.sharedExtractRules());
            ExtractRule rule = next.get(row);
            next.set(row, rule.copyAs(rule.id(), rule.name(), enabled));
            saveRules(next, rules.sharedInjectRules());
        } else if (!extract && row < rules.sharedInjectRules().size()) {
            List<InjectRule> next = new ArrayList<>(rules.sharedInjectRules());
            InjectRule rule = next.get(row);
            next.set(row, rule.copyAs(rule.id(), rule.name(), enabled));
            saveRules(rules.sharedExtractRules(), next);
        }
    }

    private void duplicate(boolean extract) {
        FlowRuleSet rules = rules();
        JTable table = extract ? extractTable : injectTable;
        int row = table.getSelectedRow();
        if (row < 0 || row >= (extract ? rules.sharedExtractRules() : rules.sharedInjectRules()).size()) return;
        if (extract) saveRules(RuleDuplicates.extract(rules.sharedExtractRules(), row), rules.sharedInjectRules());
        else saveRules(rules.sharedExtractRules(), RuleDuplicates.inject(rules.sharedInjectRules(), row));
    }

    /** Runs a removal of {@code count} Flow settings records and offers its undo. */
    private void removing(UndoSlot slot, int count, String one, Runnable save) {
        FlowDefinition before = controller.activeFlow();
        if (before == null) return;
        save.run();
        RemovalUndo.offer(slot, this, controller, RemovalUndo.deleted(count, one, ""), before);
    }

    void remove(boolean extract) {
        FlowRuleSet rules = rules();
        Set<Integer> rows = new LinkedHashSet<>();
        Arrays.stream((extract ? extractTable : injectTable).getSelectedRows()).forEach(rows::add);
        if (rows.isEmpty()) return;
        if (extract) {
            List<ExtractRule> kept = new ArrayList<>();
            for (int i = 0; i < rules.sharedExtractRules().size(); i++) if (!rows.contains(i)) kept.add(rules.sharedExtractRules().get(i));
            removing(extractUndo, rules.sharedExtractRules().size() - kept.size(), "shared extract rule", () -> saveRules(kept, rules.sharedInjectRules()));
        } else {
            List<InjectRule> kept = new ArrayList<>();
            for (int i = 0; i < rules.sharedInjectRules().size(); i++) if (!rows.contains(i)) kept.add(rules.sharedInjectRules().get(i));
            removing(injectUndo, rules.sharedInjectRules().size() - kept.size(), "shared inject rule", () -> saveRules(rules.sharedExtractRules(), kept));
        }
    }

    /** Turns every shared extract (or inject) rule on or off. */
    void setAllEnabled(boolean extract, boolean enabled) {
        FlowRuleSet rules = rules();
        if (extract) saveRules(rules.sharedExtractRules().stream().map(rule -> rule.enabled() == enabled ? rule
                : rule.copyAs(rule.id(), rule.name(), enabled)).toList(), rules.sharedInjectRules());
        else saveRules(rules.sharedExtractRules(), rules.sharedInjectRules().stream().map(rule -> rule.enabled() == enabled ? rule
                : rule.copyAs(rule.id(), rule.name(), enabled)).toList());
    }

    private void copySelected(boolean extract) {
        FlowRuleSet rules = rules();
        int[] rows = (extract ? extractTable : injectTable).getSelectedRows();
        if (extract) transfer.copy(this, Arrays.stream(rows).filter(r -> r < rules.sharedExtractRules().size())
                .mapToObj(rules.sharedExtractRules()::get).toList(), List.of());
        else transfer.copy(this, List.of(), Arrays.stream(rows).filter(r -> r < rules.sharedInjectRules().size())
                .mapToObj(rules.sharedInjectRules()::get).toList());
    }

    /** Opens the step checklist of the selected rule in place: checked steps get the rule, unchecked ones skip it. */
    void excludeSteps(boolean extract) {
        FlowDefinition flow = controller.activeFlow();
        JTable table = extract ? extractTable : injectTable;
        int row = table.getSelectedRowCount() == 1 ? table.getSelectedRow() : -1;
        if (flow == null || row < 0) return;
        String ruleId = extract ? flow.rules().sharedExtractRules().get(row).id() : flow.rules().sharedInjectRules().get(row).id();
        String ruleName = extract ? flow.rules().sharedExtractRules().get(row).name() : flow.rules().sharedInjectRules().get(row).name();
        sharedExclude.open(flow, ruleId, ruleName);
    }

    // -------------------------------------------------------------------------
    // Target rules
    // -------------------------------------------------------------------------

    /** Adds an enabled catch-all rule, selects it and puts the caret in its name. */
    void addTarget() {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null) return;
        if (targetForm != null && !targetForm.mayLeave()) return;
        List<String> names = rules().targetRules().stream().map(TargetRule::name).toList();
        String name = "Target";
        for (int n = 2; names.contains(name); n++) name = "Target " + n;
        TargetRule rule = new TargetRule(UUID.randomUUID().toString(), name, true, "*", "", false,
                TargetRule.HostMode.FOLLOW_CONNECT, "", TargetRule.SniMode.DEFAULT, "");
        List<TargetRule> next = new ArrayList<>(rules().targetRules());
        next.add(rule);
        selectedTargetId = rule.id();
        targetFormFlowId = flow.id();
        saveTargets(next);
        focusTargetName();
    }

    private void editTarget() {
        if (selectedTarget() != null) focusTargetName();
    }

    private void focusTargetName() {
        if (targetForm == null || !targetFormHost.isVisible()) return;
        targetForm.nameField.requestFocusInWindow();
        targetForm.nameField.selectAll();
    }

    private void selectTarget(String id) {
        List<TargetRule> targets = rules().targetRules();
        refreshing = true;
        try {
            targetTable.clearSelection();
            for (int row = 0; row < targets.size(); row++) if (targets.get(row).id().equals(id)) targetTable.setRowSelectionInterval(row, row);
        } finally {
            refreshing = false;
        }
    }

    /** The single selected target rule, or null. */
    private TargetRule selectedTarget() {
        int row = targetTable.getSelectedRowCount() == 1 ? targetTable.getSelectedRow() : -1;
        List<TargetRule> targets = rules().targetRules();
        return row < 0 || row >= targets.size() ? null : targets.get(row);
    }

    /** Shows the selected target rule in the embedded form, or the hint when none (or several) is selected. */
    private void bindTargetForm() {
        FlowDefinition flow = controller.activeFlow();
        TargetRule rule = flow == null ? null : selectedTarget();
        if (rule != null) {
            if (targetForm == null) {
                targetForm = new TargetRuleForm(flow, null, rule);
                targetForm.onCommit(this::saveTarget);
                targetFormHost.add(targetForm, BorderLayout.CENTER);
            } else {
                targetForm.load(flow, null, rule);
            }
            targetFormFlowId = flow.id();
        }
        targetFormHost.setVisible(rule != null);
        targetFormHint.setVisible(rule == null);
        targetFormHost.revalidate();
    }

    /** Saves an edited rule into the flow the form was showing, replacing the rule with its id (gone = dropped). */
    private void saveTarget(TargetRule rule) {
        FlowDefinition flow = controller.activeFlow();
        if (refreshing || flow == null || !flow.id().equals(targetFormFlowId)
                || flow.rules().targetRules().stream().noneMatch(existing -> existing.id().equals(rule.id()))) return;
        saveTargets(replace(flow.rules().targetRules(), rule.id(), rule, TargetRule::id));
    }

    private void excludeTargetSteps() {
        FlowDefinition flow = controller.activeFlow();
        TargetRule rule = selectedTarget();
        if (flow == null || rule == null) return;
        targetExclude.open(flow, rule.id(), rule.name());
    }

    private void duplicateTarget() {
        int row = targetTable.getSelectedRowCount() == 1 ? targetTable.getSelectedRow() : -1;
        List<TargetRule> targets = rules().targetRules();
        if (row < 0 || row >= targets.size()) return;
        TargetRule source = targets.get(row);
        TargetRule copy = new TargetRule(UUID.randomUUID().toString(),
                Duplicates.copyName(source.name(), targets.stream().map(TargetRule::name).toList()), source.enabled(),
                source.match(), source.connectTo(), source.pathFromUrl(), source.hostMode(), source.host(),
                source.sniMode(), source.sni());
        saveTargets(Duplicates.insertAfter(targets, row, copy));
    }

    private void moveTarget(int delta) {
        int row = targetTable.getSelectedRowCount() == 1 ? targetTable.getSelectedRow() : -1;
        List<TargetRule> next = new ArrayList<>(rules().targetRules());
        int destination = row + delta;
        if (row < 0 || destination < 0 || destination >= next.size()) return;
        TargetRule moved = next.remove(row);
        next.add(destination, moved);
        saveTargets(next);
        targetTable.setRowSelectionInterval(destination, destination);
    }

    private void removeTargets() {
        Set<Integer> rows = new LinkedHashSet<>();
        Arrays.stream(targetTable.getSelectedRows()).forEach(rows::add);
        if (rows.isEmpty()) return;
        List<TargetRule> kept = new ArrayList<>();
        for (int i = 0; i < rules().targetRules().size(); i++)
            if (!rows.contains(i)) kept.add(rules().targetRules().get(i));
        removing(targetUndo, rules().targetRules().size() - kept.size(), "target rule", () -> saveTargets(kept));
    }

    private void toggleTarget(int row) {
        List<TargetRule> next = new ArrayList<>(rules().targetRules());
        if (row < 0 || row >= next.size()) return;
        next.set(row, next.get(row).withEnabled(Boolean.TRUE.equals(targetModel.getValueAt(row, 0))));
        saveTargets(next);
    }

    void setAllTargetsEnabled(boolean enabled) {
        saveTargets(rules().targetRules().stream().map(rule -> rule.withEnabled(enabled)).toList());
    }

    private void saveTargets(List<TargetRule> targets) {
        controller.updateActiveFlowRules(rules().withTargetRules(targets));
    }

    private static String targetMatch(TargetRule rule) {
        if (rule.match().isBlank() || "*".equals(rule.match())) return "Any";
        return rule.match().startsWith("re:") ? "Regex: " + rule.match().substring(3) : rule.match();
    }

    private static String targetConnect(TargetRule rule) {
        return rule.connectTo().isBlank() ? "Captured origin" : rule.connectTo();
    }

    private static String targetHost(TargetRule rule) {
        return switch (rule.hostMode()) {
            case FOLLOW_CONNECT -> "Follow connect";
            case KEEP -> "Keep original";
            case CUSTOM -> rule.host();
        };
    }

    private static String targetSni(TargetRule rule) {
        return switch (rule.sniMode()) {
            case DEFAULT -> "Burp default";
            case FOLLOW_HOST -> "Same as Host";
            case CUSTOM -> rule.sni();
        };
    }

    /** Checklist of the flow's steps; unchecked = excluded. */
    static final class ExcludeForm {
        final JPanel panel = new JPanel(new BorderLayout(0, 6));
        final Map<String, JCheckBox> boxes = new LinkedHashMap<>();

        ExcludeForm(FlowDefinition flow, String ruleName, Set<String> excluded) {
            panel.add(new WrappedText("Rule '" + ruleName + "' applies to the checked steps; unchecked steps skip it.", 480),
                    BorderLayout.NORTH);
            JPanel list = new JPanel();
            list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
            for (int i = 0; i < flow.steps().size(); i++) {
                FlowStep step = flow.steps().get(i);
                JCheckBox box = new JCheckBox((i + 1) + ". " + FlowLabels.stepLabel(flow, step.id()), !excluded.contains(step.id()));
                boxes.put(step.id(), box);
                list.add(box);
            }
            if (flow.steps().isEmpty()) list.add(new JLabel("This flow has no steps yet."));
            JScrollPane scroll = new JScrollPane(list);
            scroll.setPreferredSize(new Dimension(480, Math.min(260, 12 + flow.steps().size() * 24)));
            panel.add(scroll, BorderLayout.CENTER);
        }

        List<String> excluded() {
            return boxes.entrySet().stream().filter(entry -> !entry.getValue().isSelected()).map(Map.Entry::getKey).toList();
        }
    }

    /**
     * "Steps using '…'" opened in place under a page's rules: one check box per step, each toggle saves the rule's
     * excluded steps at once. Closes itself when the rule or the flow goes away; rebuilt when the steps change.
     */
    final class InlineExclude extends JPanel {
        private String flowId;
        private String ruleId;
        private String ruleName;
        private List<String> stepIds = List.of();
        ExcludeForm form;

        InlineExclude() {
            super(new BorderLayout(0, 4));
            setBorder(BorderFactory.createEmptyBorder(4, 8, 6, 8));
            setVisible(false);
        }

        void open(FlowDefinition flow, String ruleId, String ruleName) {
            this.flowId = flow.id();
            this.ruleId = ruleId;
            this.ruleName = ruleName;
            this.stepIds = flow.steps().stream().map(FlowStep::id).toList();
            removeAll();
            form = new ExcludeForm(flow, ruleName, flow.rules().excludedSteps(ruleId));
            form.boxes.values().forEach(box -> box.addActionListener(event -> apply()));
            JPanel head = new JPanel(new BorderLayout(6, 0));
            head.setOpaque(false);
            head.add(Section.header("Steps using '" + ChooserPopup.clip(ruleName, 40) + "'", null), BorderLayout.CENTER);
            dev.nquangit.corestra.ui.component.StyledButton close = dev.nquangit.corestra.ui.component.StyledButton.ghost("Done");
            close.addActionListener(event -> close());
            head.add(close, BorderLayout.EAST);
            add(head, BorderLayout.NORTH);
            add(form.panel, BorderLayout.CENTER);
            setVisible(true);
            revalidate();
            repaint();
        }

        void close() {
            ruleId = null;
            form = null;
            removeAll();
            setVisible(false);
            revalidate();
        }

        boolean isOpen() {
            return ruleId != null;
        }

        private void apply() {
            FlowDefinition flow = controller.activeFlow();
            if (refreshing || form == null || flow == null || !flow.id().equals(flowId)) return;
            controller.updateActiveFlowRules(flow.rules().withExcludedSteps(ruleId, form.excluded()));
        }

        void sync(FlowDefinition flow) {
            if (ruleId == null) return;
            if (flow == null || !flow.id().equals(flowId) || !hasRule(flow.rules(), ruleId)) close();
            else if (!stepIds.equals(flow.steps().stream().map(FlowStep::id).toList())) open(flow, ruleId, ruleName);
            else form.boxes.forEach((id, box) -> box.setSelected(!flow.rules().excludedSteps(ruleId).contains(id)));
        }
    }

    private static boolean hasRule(FlowRuleSet rules, String id) {
        return rules.sharedInjectRules().stream().anyMatch(rule -> rule.id().equals(id))
                || rules.sharedExtractRules().stream().anyMatch(rule -> rule.id().equals(id))
                || rules.targetRules().stream().anyMatch(rule -> rule.id().equals(id))
                || rules.sharedConditionActionRules().stream().anyMatch(rule -> rule.id().equals(id));
    }

    // -------------------------------------------------------------------------
    // Default variables
    // -------------------------------------------------------------------------

    private void addVariable() {
        if (controller.activeFlow() == null || variablesProblem.isVisible()) return; // the red line says what to do first
        LinkedHashMap<String, String> next = new LinkedHashMap<>(rules().defaultVariables());
        String key = "variable";
        for (int n = 2; next.containsKey(key); n++) key = "variable" + n;
        next.put(key, "");
        saveVariables(next);
        int row = variablesModel.getRowCount() - 1;
        if (row >= 0) {
            variablesTable.setRowSelectionInterval(row, row);
            variablesTable.editCellAt(row, 0);
        }
    }

    private void removeVariables() {
        int[] rows = variablesTable.getSelectedRows();
        if (rows.length == 0) return;
        removing(variablesUndo, rows.length, "default variable", () -> {
            refreshing = true;
            for (int i = rows.length - 1; i >= 0; i--) variablesModel.removeRow(rows[i]);
            refreshing = false;
            saveVariablesFromTable();
        });
    }

    /** Saves the table as typed; blank keys are dropped. A repeated key saves nothing: the rows stay as typed under a red line. */
    void saveVariablesFromTable() {
        LinkedHashMap<String, String> next = new LinkedHashMap<>();
        for (int row = 0; row < variablesModel.getRowCount(); row++) {
            String key = cell(variablesModel, row, 0);
            if (key.isEmpty()) continue;
            if (next.containsKey(key)) {
                variablesProblem.setText("Two variables are named \"" + ChooserPopup.clip(key, 40) + "\". Rename or delete one; the table is not saved until then.");
                variablesProblem.setVisible(true);
                return;
            }
            next.put(key, Objects.toString(variablesModel.getValueAt(row, 1), ""));
        }
        variablesProblem.setVisible(false);
        saveVariables(next);
    }

    /** Saves into the flow the table was loaded from, whichever is active by now. */
    private void saveVariables(Map<String, String> variables) {
        FlowDefinition flow = variablesFlow();
        if (flow == null) return;
        FlowRuleSet next = flow.rules().withDefaultVariables(variables);
        if (next.equals(flow.rules())) refresh();
        else controller.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), flow.steps(), next,
                flow.aggregation(), flow.triggerConfig()));
    }

    private FlowDefinition variablesFlow() {
        return controller.flows().stream().filter(flow -> flow.id().equals(variablesFlowId)).findFirst().orElse(null);
    }

    void clearVariables() {
        if (variablesTable.isEditing()) variablesTable.getCellEditor().cancelCellEditing();
        variablesProblem.setVisible(false); // the rows typed under it go too
        removing(variablesUndo, rules().defaultVariables().size(), "default variable", () -> saveVariables(Map.of()));
    }

    private void stopVariableEdit() {
        if (variablesTable.isEditing() && !variablesTable.getCellEditor().stopCellEditing()) variablesTable.getCellEditor().cancelCellEditing();
    }

    java.util.function.Supplier<RuleEditSession.Leave> variablesAsker = () -> RuleEditSession.Leave.ask(this, variablesProblem.getText());

    /** Before another flow is shown: saves the open cell, asks about rows that cannot be saved; false = stay. */
    private boolean mayLeaveVariables() {
        stopVariableEdit();
        if (!variablesProblem.isVisible() || variablesFlow() == null) return true;
        return switch (variablesAsker.get()) {
            case SAVE -> { saveVariablesFromTable(); yield !variablesProblem.isVisible(); }
            case DISCARD -> { variablesProblem.setVisible(false); yield true; }
            case KEEP -> false;
        };
    }

    /** Tells the drawer about rows typed under the red line. */
    private final class VariablesHost extends JPanel implements dev.nquangit.corestra.ui.component.UnsavedChanges {
        VariablesHost() { super(new BorderLayout(0, 4)); }
        @Override public boolean hasUnsavedChanges() { return variablesProblem.isVisible(); }
        @Override public boolean saveChanges() { saveVariablesFromTable(); return !variablesProblem.isVisible(); }
    }

    // -------------------------------------------------------------------------
    // Builders
    // -------------------------------------------------------------------------

    private static String cell(DefaultTableModel model, int row, int column) {
        return Objects.toString(model.getValueAt(row, column), "").strip();
    }

    private static DefaultTableModel ruleModel(String[] columns) {
        return new DefaultTableModel(columns, 0) {
            @Override public boolean isCellEditable(int row, int column) { return column == 0; }
            @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : Object.class; }
        };
    }

    private static JTable table(DefaultTableModel model) {
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.setPreferredScrollableViewportSize(new Dimension(0, 80));
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        return table;
    }

    /** A header bar, a muted one-line help and the table. */
    private static JComponent page(TableHeaderBar bar, String help, JComponent table) {
        JPanel top = new JPanel(new BorderLayout(0, 2));
        top.setOpaque(false);
        top.add(bar, BorderLayout.NORTH);
        WrappedText text = new WrappedText(help, 640) {
            @Override public java.awt.Color getForeground() { return dev.nquangit.corestra.ui.component.UiPalette.muted(); }
        };
        top.add(text, BorderLayout.CENTER);
        JPanel page = new JPanel(new BorderLayout(0, 4));
        page.setBorder(BorderFactory.createEmptyBorder(4, 8, 6, 8));
        page.add(top, BorderLayout.NORTH);
        page.add(table, BorderLayout.CENTER);
        return page;
    }

    private void saveFlowSwitches() {
        FlowDefinition active = controller.activeFlow();
        if (refreshing || active == null) return;
        dev.nquangit.corestra.flow.FlowTriggerConfig old = active.triggerConfig();
        controller.updateFlow(new FlowDefinition(active.id(), active.name(), active.description(), flowEnabledBox.isSelected(),
                active.steps(), active.rules(), active.aggregation(), new dev.nquangit.corestra.flow.FlowTriggerConfig(
                old.prerequisiteStepIds(), old.prerequisiteFlowIds(), old.recoveryFlowId(), sessionHandlingBox.isSelected(),
                old.followUpHooks())));
    }
}
