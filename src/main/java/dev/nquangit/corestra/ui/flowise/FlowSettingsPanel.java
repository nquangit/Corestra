package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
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

/**
 * Flow settings of the active flow, shown in place of the step detail when the pinned "⚙ Flow settings" row is
 * selected: shared inject/extract rules (with excluded steps) and default variables. Every change is one
 * {@code controller.updateActiveFlowRules}. Call on the EDT.
 */
public final class FlowSettingsPanel extends JPanel {
    private static final String[] INJECT_COLUMNS = {"On", "Name", "Target", "Selector", "Value", "Skips steps"};
    private static final String[] EXTRACT_COLUMNS = {"On", "Name", "Type", "Selector", "→ Variable", "Skips steps"};

    private final FlowWorkspaceController controller;
    private final AccessUiController accessController;
    final RuleTransfer transfer;
    final DefaultTableModel injectModel = ruleModel(INJECT_COLUMNS);
    final DefaultTableModel extractModel = ruleModel(EXTRACT_COLUMNS);
    final DefaultTableModel variablesModel = new DefaultTableModel(new Object[]{"Key", "Value"}, 0);
    final JTable injectTable = table(injectModel);
    final JTable extractTable = table(extractModel);
    final JTable variablesTable = table(variablesModel);
    private boolean refreshing;

    public FlowSettingsPanel(FlowWorkspaceController controller, AccessUiController accessController) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        this.transfer = new RuleTransfer(controller);
        setName("flowSettingsPanel");
        for (JTable rules : List.of(injectTable, extractTable)) {
            rules.getColumnModel().getColumn(0).setMaxWidth(40);
        }

        RowActions.on(injectTable).add("Add inject rule", this::addInject).edit(this::editInject)
                .item("Exclude steps…", () -> excludeSteps(false))
                .item("Copy rule(s) to clipboard", RuleSummaryPanel.COPY_RULES_KEY, () -> copySelected(false)).group(MenuGroup.CLIPBOARD)
                .add("Paste rules", RuleSummaryPanel.PASTE_RULES_KEY, () -> transfer.pasteToSettings(this, false)).group(MenuGroup.CLIPBOARD)
                .item("Duplicate", () -> duplicate(false))
                .remove(() -> remove(false))
                .clearAll("shared inject rules", () -> saveRules(rules().sharedExtractRules(), List.of())).install();
        RowActions.on(extractTable).add("Add extract rule", this::addExtract).edit(this::editExtract)
                .item("Exclude steps…", () -> excludeSteps(true))
                .item("Copy rule(s) to clipboard", RuleSummaryPanel.COPY_RULES_KEY, () -> copySelected(true)).group(MenuGroup.CLIPBOARD)
                .add("Paste rules", RuleSummaryPanel.PASTE_RULES_KEY, () -> transfer.pasteToSettings(this, true)).group(MenuGroup.CLIPBOARD)
                .item("Duplicate", () -> duplicate(true))
                .remove(() -> remove(true))
                .clearAll("shared extract rules", () -> saveRules(List.of(), rules().sharedInjectRules())).install();
        RowActions.on(variablesTable).add("Add variable", this::addVariable)
                .copy("Copy placeholder", row -> "{{" + cell(variablesModel, row, 0) + "}}")
                .copyValue("Copy value", row -> cell(variablesModel, row, 1))
                .remove(this::removeVariables)
                .clearAll("default variables", () -> saveVariables(Map.of())).install();

        injectModel.addTableModelListener(event -> { if (!refreshing && event.getColumn() == 0) toggle(false, event.getFirstRow()); });
        extractModel.addTableModelListener(event -> { if (!refreshing && event.getColumn() == 0) toggle(true, event.getFirstRow()); });
        variablesModel.addTableModelListener(event -> { if (!refreshing) saveVariablesFromTable(); });

        JSplitPane rulesSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                section("Inject rules — applied to every step before the step's own rules; a step rule with the same target "
                        + "and selector wins", injectTable, "No shared inject rules. Right-click to add or paste (e.g. a User-Agent header)."),
                section("Extract rules — run on every step's response after the step's own extractors; a step extractor "
                        + "writing the same variable wins", extractTable, "No shared extract rules. Right-click to add or paste."));
        rulesSplit.setResizeWeight(0.5);
        rulesSplit.setBorder(BorderFactory.createEmptyBorder());

        JPanel variables = section("Initial values of every run. A Run Context or lane value wins over a default; values "
                + "extracted during the run win over both. Edit cells in place.", variablesTable,
                "No default variables. Right-click to add.");

        JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP);
        tabs.addTab("Header & rules", rulesSplit);
        tabs.addTab("Default variables", variables);
        add(tabs, BorderLayout.CENTER);

        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    /** Cards showing {@code settings} while the "Flow settings" row is selected, else {@code stepDetail}. */
    public static JPanel withStepDetail(FlowWorkspaceController controller, java.awt.Component stepDetail, FlowSettingsPanel settings) {
        java.awt.CardLayout cards = new java.awt.CardLayout();
        JPanel panel = new JPanel(cards);
        panel.add(stepDetail, "step");
        panel.add(settings, "settings");
        Runnable sync = () -> cards.show(panel, controller.flowSettingsSelected() ? "settings" : "step");
        controller.addFlowChangeListener(sync);
        sync.run();
        return panel;
    }

    // -------------------------------------------------------------------------
    // Refresh
    // -------------------------------------------------------------------------

    private void refresh() {
        if (variablesTable.isEditing()) return; // keep the cell being typed in
        FlowDefinition flow = controller.activeFlow();
        FlowRuleSet rules = flow == null ? FlowRuleSet.empty() : flow.rules();
        refreshing = true;
        try {
            injectModel.setRowCount(0);
            for (InjectRule rule : rules.sharedInjectRules()) {
                injectModel.addRow(new Object[]{rule.enabled(), rule.name(), rule.target(),
                        rule.target().usesTargetSelector() ? rule.targetSelector() : "", RuleSummaryPanel.valueText(rule),
                        skips(flow, rules.excludedSteps(rule.id()))});
            }
            extractModel.setRowCount(0);
            for (ExtractRule rule : rules.sharedExtractRules()) {
                extractModel.addRow(new Object[]{rule.enabled(), rule.name(), rule.extractorType(),
                        rule.extractorType().usesSourceSelector() ? rule.sourceSelector() : "", rule.targetVariableName(),
                        skips(flow, rules.excludedSteps(rule.id()))});
            }
            List<Object[]> rows = new ArrayList<>();
            rules.defaultVariables().forEach((key, value) -> rows.add(new Object[]{key, value}));
            if (!sameRows(rows)) {
                variablesModel.setRowCount(0);
                rows.forEach(variablesModel::addRow);
            }
        } finally {
            refreshing = false;
        }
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

    private void addInject() {
        if (controller.activeFlow() == null) return;
        RuleEditorDialog.openForInject(this, controller, contextStep(), null, accessController, saved -> {
            List<InjectRule> inject = new ArrayList<>(rules().sharedInjectRules());
            inject.add(saved);
            saveRules(rules().sharedExtractRules(), inject);
        });
    }

    private void editInject() {
        int row = injectTable.getSelectedRowCount() == 1 ? injectTable.getSelectedRow() : -1;
        if (row < 0 || row >= rules().sharedInjectRules().size()) return;
        InjectRule rule = rules().sharedInjectRules().get(row);
        RuleEditorDialog.openForInject(this, controller, contextStep(), rule, accessController, saved ->
                saveRules(rules().sharedExtractRules(), replace(rules().sharedInjectRules(), rule.id(), saved, InjectRule::id)));
    }

    private void addExtract() {
        if (controller.activeFlow() == null) return;
        RuleEditorDialog.openForExtract(this, controller, contextStep(), null, saved -> {
            List<ExtractRule> extract = new ArrayList<>(rules().sharedExtractRules());
            extract.add(saved);
            saveRules(extract, rules().sharedInjectRules());
        });
    }

    private void editExtract() {
        int row = extractTable.getSelectedRowCount() == 1 ? extractTable.getSelectedRow() : -1;
        if (row < 0 || row >= rules().sharedExtractRules().size()) return;
        ExtractRule rule = rules().sharedExtractRules().get(row);
        RuleEditorDialog.openForExtract(this, controller, contextStep(), rule, saved ->
                saveRules(replace(rules().sharedExtractRules(), rule.id(), saved, ExtractRule::id), rules().sharedInjectRules()));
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

    void remove(boolean extract) {
        FlowRuleSet rules = rules();
        Set<Integer> rows = new LinkedHashSet<>();
        Arrays.stream((extract ? extractTable : injectTable).getSelectedRows()).forEach(rows::add);
        if (rows.isEmpty()) return;
        if (extract) {
            List<ExtractRule> kept = new ArrayList<>();
            for (int i = 0; i < rules.sharedExtractRules().size(); i++) if (!rows.contains(i)) kept.add(rules.sharedExtractRules().get(i));
            saveRules(kept, rules.sharedInjectRules());
        } else {
            List<InjectRule> kept = new ArrayList<>();
            for (int i = 0; i < rules.sharedInjectRules().size(); i++) if (!rows.contains(i)) kept.add(rules.sharedInjectRules().get(i));
            saveRules(rules.sharedExtractRules(), kept);
        }
    }

    private void copySelected(boolean extract) {
        FlowRuleSet rules = rules();
        int[] rows = (extract ? extractTable : injectTable).getSelectedRows();
        if (extract) transfer.copy(this, Arrays.stream(rows).filter(r -> r < rules.sharedExtractRules().size())
                .mapToObj(rules.sharedExtractRules()::get).toList(), List.of());
        else transfer.copy(this, List.of(), Arrays.stream(rows).filter(r -> r < rules.sharedInjectRules().size())
                .mapToObj(rules.sharedInjectRules()::get).toList());
    }

    /** Opens a step checklist for the selected rule: checked steps get the rule, unchecked ones skip it. */
    private void excludeSteps(boolean extract) {
        FlowDefinition flow = controller.activeFlow();
        JTable table = extract ? extractTable : injectTable;
        int row = table.getSelectedRowCount() == 1 ? table.getSelectedRow() : -1;
        if (flow == null || row < 0) return;
        String ruleId = extract ? flow.rules().sharedExtractRules().get(row).id() : flow.rules().sharedInjectRules().get(row).id();
        String ruleName = extract ? flow.rules().sharedExtractRules().get(row).name() : flow.rules().sharedInjectRules().get(row).name();
        ExcludeForm form = new ExcludeForm(flow, ruleName, flow.rules().excludedSteps(ruleId));
        if (!FormDialogs.showForm(this, form.panel, "Steps using '" + dev.nquangit.corestra.ui.component.ChooserPopup.clip(ruleName, 40) + "'")) return;
        controller.updateActiveFlowRules(rules().withExcludedSteps(ruleId, form.excluded()));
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

    // -------------------------------------------------------------------------
    // Default variables
    // -------------------------------------------------------------------------

    private void addVariable() {
        if (controller.activeFlow() == null) return;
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
        LinkedHashMap<String, String> next = new LinkedHashMap<>(rules().defaultVariables());
        for (int row : rows) next.remove(cell(variablesModel, row, 0));
        saveVariables(next);
    }

    /** Saves the table as typed; blank keys are dropped, a repeated key keeps its first value. */
    void saveVariablesFromTable() {
        LinkedHashMap<String, String> next = new LinkedHashMap<>();
        boolean duplicate = false;
        for (int row = 0; row < variablesModel.getRowCount(); row++) {
            String key = cell(variablesModel, row, 0);
            if (key.isEmpty()) continue;
            if (next.containsKey(key)) { duplicate = true; continue; }
            next.put(key, Objects.toString(variablesModel.getValueAt(row, 1), ""));
        }
        if (duplicate) Toast.show(this, "Duplicate key ignored");
        saveVariables(next);
    }

    private void saveVariables(Map<String, String> variables) {
        FlowRuleSet current = rules();
        FlowRuleSet next = current.withDefaultVariables(variables);
        if (!next.equals(current)) controller.updateActiveFlowRules(next);
        else refresh();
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

    private static JPanel section(String help, JTable table, String emptyHint) {
        JPanel section = new JPanel(new BorderLayout(0, 4));
        section.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        section.add(new WrappedText(help, 640), BorderLayout.NORTH);
        section.add(EmptyHint.wrap(table, emptyHint), BorderLayout.CENTER);
        return section;
    }
}
