package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnabledToggle;

import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.flow.FlowMatrixRowsFromFlowRequest;
import dev.nquangit.corestra.access.flow.FlowMatrixRowsFromFlowResult;
import dev.nquangit.corestra.access.flow.FlowStepMatrixSelection;
import dev.nquangit.corestra.access.flow.FlowTargetHasher;
import dev.nquangit.corestra.access.flow.FlowTargetRunMode;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UndoSlot;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Manages saved Access Testing flow targets.
 */
final class FlowTargetsPanel extends JPanel implements AccessTabPanel {
    private static final String STALE = "Stale";
    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final UndoSlot removed = new UndoSlot();
    private final JTable table;
    private final JTextArea preview = new JTextArea();
    private final FlowTargetHasher hasher = new FlowTargetHasher();
    private final RowActions actions;

    FlowTargetsPanel(AccessUiController controller) {
        super(new BorderLayout(8, 4));
        this.controller = Objects.requireNonNull(controller, "controller");
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        this.tableModel = new DefaultTableModel(
                new Object[]{"Name", "Source Flow", "Target Step", "Run Mode", "Steps", "Snapshot", "Enabled", "Id"},
                0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 6 ? Boolean.class : columnIndex == 4 ? Integer.class : Object.class;
            }
        };
        this.table = AccessTables.table(tableModel, null);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(7));
        table.getTableHeader().setToolTipText(Tooltips.text("Flow targets are snapshots: later edits to the source flow do not update them"
                + " (Snapshot = Stale)."));
        AccessTables.widths(table, 300, 160, 150, 100, 50, 75, 90);
        for (int column = 0; column < 3; column++) table.getColumnModel().getColumn(column).setCellRenderer(AccessTables.cutText(false));
        table.getColumnModel().getColumn(5).setCellRenderer(StatusPill.renderer(
                value -> STALE.equals(value) ? UiPalette.Tone.WARN : UiPalette.Tone.MUTED, String::valueOf));
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                showPreview();
            }
        });
        actions = RowActions.on(table)
                .add("Add flow target…", this::showAddDialog)
                .edit("Edit…", () -> selectedTarget().ifPresent(this::showEditDialog))
                .item("Duplicate", () -> selectedTarget().ifPresent(target -> AccessTables.duplicate(
                        table, 7, "Flow Target",
                        () -> controller.duplicateFlowTarget(target.id()).id(), this::refresh)))
                .item("Add as Matrix row…", () -> selectedTarget().ifPresent(this::showMatrixDialog)).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                .remove("Delete", () -> selectedTarget().ifPresent(this::deleteTarget))
                .undo(removed)
                .clearAll("flow targets", this::deleteAllTargets)
                .install();
        EnabledToggle.install(table, 6, "flow target", () -> true, "",
                modelRow -> controller.flowTargets().stream()
                        .filter(target -> target.id().equals(tableModel.getValueAt(modelRow, 7))).findFirst()
                        .map(target -> EnabledToggle.row(target.name(), target.enabled(),
                                () -> DisableConsequences.flowTarget(target.id(), controller.testCases()),
                                enabled -> controller.saveFlowTarget(target.withEnabled(enabled)))),
                this::refresh);
        preview.setEditable(false);
        preview.setLineWrap(true);
        preview.setWrapStyleWord(true);
        add(toolbar(), BorderLayout.NORTH);
        add(content(), BorderLayout.CENTER);
        refresh();
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    private JPanel toolbar() {
        JButton createRows = StyledButton.primary("Create Matrix rows from flow…");
        createRows.setToolTipText("Create disabled Matrix rows for several steps of a Flowise flow. No HTTP is sent.");
        createRows.addActionListener(event -> showCreateRowsFromFlowDialog());
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        panel.add(actions.headerBar("Flow targets").addTrailing(AccessTables.filter(table, this, "Filter flow targets")), BorderLayout.CENTER);
        panel.add(createRows, BorderLayout.EAST);
        return panel;
    }

    private JSplitPane content() {
        JComponent previewPanel = Section.of("Executed steps", "* marks the target step; snapshots do not follow later"
                + " edits of the source flow.", new JScrollPane(preview));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                AccessTables.filteredRows(table, EmptyHint.wrap(table, "No flow targets. A flow target snapshots a Flowise flow for Matrix rows.",
                        EmptyHint.action("+ Add flow target", this::showAddDialog),
                        EmptyHint.action("Create Matrix rows from flow…", this::showCreateRowsFromFlowDialog))),
                previewPanel);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setResizeWeight(0.6);
        return split;
    }

    private void refresh() {
        List<FlowDefinition> flows = AccessUi.safeFlows(controller);
        AccessTables.sync(tableModel, 7, controller.flowTargets().stream().map(target -> new Object[]{
                target.name(),
                sourceFlowName(target, flows),
                stepName(target),
                target.runMode(),
                enabledStepsThroughTarget(target),
                stale(target, flows) ? STALE : "Current",
                target.enabled(),
                target.id()}).toList());
        showPreview();
    }

    private static String sourceFlowName(AccessFlowTarget target, List<FlowDefinition> flows) {
        if (!target.sourceFlowName().isBlank()) {
            return target.sourceFlowName();
        }
        return flows.stream().filter(flow -> flow.id().equals(target.sourceFlowId()))
                .map(FlowDefinition::name).findFirst().orElse(target.flowSnapshot().name());
    }

    private Optional<AccessFlowTarget> selectedTarget() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, 7);
        return controller.flowTargets().stream().filter(target -> target.id().equals(id)).findFirst();
    }

    private void showPreview() {
        preview.setText(selectedTarget().map(this::previewText).orElse(""));
        preview.setCaretPosition(0);
    }

    private String previewText(AccessFlowTarget target) {
        StringBuilder text = new StringBuilder();
        if (stale(target, AccessUi.safeFlows(controller))) {
            text.append("Warning: source flow has changed since this snapshot was created.").append('\n');
        }
        text.append("Run mode: ").append(EnumLabels.label(target.runMode())).append('\n');
        for (FlowStep step : target.flowSnapshot().steps()) {
            if (!step.enabled()) {
                continue;
            }
            text.append(step.id().equals(target.targetStepId()) ? "* " : "  ");
            text.append(step.name()).append("  ")
                    .append(step.requestTemplate().method()).append(' ')
                    .append(step.requestTemplate().pathAndQuery()).append('\n');
            if (step.id().equals(target.targetStepId())
                    && target.runMode() == FlowTargetRunMode.STOP_AT_STEP) {
                break;
            }
        }
        if (!target.injectionOverrides().isEmpty()) {
            text.append('\n').append("Overrides: ").append(target.injectionOverrides().size()).append('\n');
        }
        return text.toString();
    }

    private void showAddDialog() {
        FlowTargetFormPanel form = new FlowTargetFormPanel(AccessUi.safeFlows(controller));
        if (form.empty()) {
            MessageDialogs.showMessageDialog(this,
                    "Create at least one Flowise flow before adding a flow target.",
                    "Add Flow Target",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        AccessDrawers.editor(this, "Add Flow Target", padded(Section.stack(form)),
                () -> controller.createFlowTargetFromFlow(form.flow(), form.targetStepId(), List.of()), this::refresh);
    }

    private void showEditDialog(AccessFlowTarget target) {
        JTextField name = new JTextField(target.name(), 24);
        JComboBox<AccessUi.Option> step = AccessUi.combo(AccessUi.stepOptions(target.flowSnapshot()), null,
                target.targetStepId());
        JComboBox<FlowTargetRunMode> runMode = EnumLabels.combo(FlowTargetRunMode.values());
        runMode.setSelectedItem(target.runMode());
        JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", target.enabled());
        JPanel form = AccessUi.grid(2,
                "Name", name, "Run mode", runMode,
                "Target step", step, "", enabled);
        AccessDrawers.editor(this, "Edit " + target.name(), padded(Section.stack(form)), List.of(), () -> controller.flowTargets().stream()
                .filter(stored -> stored.id().equals(target.id())).findFirst(), () -> controller.saveFlowTarget(new AccessFlowTarget(
                    target.id(),
                    name.getText(),
                    target.flowSnapshot(),
                    target.sourceFlowId(),
                    target.sourceFlowName(),
                    target.sourceFlowHash(),
                    AccessUi.id(step),
                    (FlowTargetRunMode) runMode.getSelectedItem(),
                    enabled.isSelected(),
                    target.injectionOverrides(),
                    target.inlineTemplates())), this::refresh);
    }

    private void showCreateRowsFromFlowDialog() {
        FlowRowsFromFlowPanel form = new FlowRowsFromFlowPanel(controller);
        if (form.empty()) {
            MessageDialogs.showMessageDialog(this,
                    "Create at least one Flowise flow and one Auth Profile before creating Matrix rows.",
                    "Create Matrix Rows from Flow",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        AccessDrawers.action(this, "Create Matrix Rows from Flow", padded(form), List.of(), "Create rows", () -> {
            FlowMatrixRowsFromFlowResult created = controller.createMatrixRowsFromFlow(form.toRequest());
            if (!created.warnings().isEmpty()) {
                MessageDialogs.showMessageDialog(this, AccessUi.humanize(String.join("\n", created.warnings()),
                        AccessUi.namesById(controller)), "Matrix Rows Created", JOptionPane.WARNING_MESSAGE);
            }
            return "Created " + created.rows().size() + " disabled Matrix row(s)"
                    + (created.duplicateCount() > 0 ? ", " + created.duplicateCount() + " duplicate(s) skipped" : "");
        }, this::refresh);
    }

    private void showMatrixDialog(AccessFlowTarget target) {
        JComboBox<AccessUi.Option> auth = AccessUi.combo(AccessUi.authProfileOptions(controller), null, "");
        JComboBox<AccessUi.Option> data = AccessUi.combo(AccessUi.dataProfileOptions(controller), "None", "");
        JComboBox<ExpectedResult> expected = EnumLabels.combo(ExpectedResult.values());
        expected.setSelectedItem(ExpectedResult.REVIEW);
        JPanel form = AccessUi.grid(1, "Target auth", auth, "Data profile", data, "Expected", expected);
        AccessDrawers.action(this, "Add \"" + target.name() + "\" as Matrix Row", padded(Section.stack(form)), List.of(),
                "Create row", () -> {
                    controller.addFlowTargetAsMatrixTarget(
                            target,
                            AccessUi.id(auth),
                            AccessUi.id(data),
                            (ExpectedResult) expected.getSelectedItem());
                    return "Created a disabled Matrix row for \"" + target.name() + "\"";
                }, null);
    }

    private void deleteTarget(AccessFlowTarget target) {
        Deletions.delete(table, 7, removed, controller, List.of(target), this::refresh);
    }

    /** Clear all: deletes every flow target like Delete does, skipping refused ones. */
    void deleteAllTargets() {
        BulkDelete.each(this, "Cannot delete Flow Target", controller.flowTargets(), AccessFlowTarget::name,
                target -> controller.deleteFlowTarget(target.id()));
        refresh();
    }

    /** Drawer page: the form at the top with the usual margins. */
    private static JComponent padded(JComponent form) {
        JPanel page = new JPanel(new BorderLayout());
        page.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        page.add(form, BorderLayout.CENTER);
        return page;
    }

    private static String stepName(AccessFlowTarget target) {
        return target.flowSnapshot().steps().stream()
                .filter(step -> step.id().equals(target.targetStepId()))
                .map(FlowStep::name)
                .findFirst()
                .orElse(AccessUi.MISSING);
    }

    private static int enabledStepsThroughTarget(AccessFlowTarget target) {
        int count = 0;
        for (FlowStep step : target.flowSnapshot().steps()) {
            if (step.enabled()) {
                count++;
            }
            if (step.id().equals(target.targetStepId())) {
                return count;
            }
        }
        return count;
    }

    private boolean stale(AccessFlowTarget target, List<FlowDefinition> flows) {
        return flows.stream()
                .filter(flow -> flow.id().equals(target.sourceFlowId()))
                .findFirst()
                .map(flow -> !hasher.hash(flow).equals(target.sourceFlowHash()))
                .orElse(false);
    }

    private static final class FlowTargetFormPanel extends JPanel {
        private final JComboBox<FlowOption> flow = new JComboBox<>();
        private final JComboBox<StepOption> step = new JComboBox<>();

        private FlowTargetFormPanel(List<FlowDefinition> flows) {
            super(new BorderLayout());
            for (FlowDefinition item : flows) {
                flow.addItem(new FlowOption(item));
            }
            flow.addActionListener(event -> refreshSteps());
            add(AccessUi.grid(1, "Flow", flow, "Target step", step), BorderLayout.CENTER);
            refreshSteps();
        }

        private boolean empty() {
            return flow.getItemCount() == 0;
        }

        private FlowDefinition flow() {
            FlowOption option = (FlowOption) flow.getSelectedItem();
            if (option == null) {
                throw new IllegalArgumentException("Flow is required");
            }
            return option.flow();
        }

        private String targetStepId() {
            StepOption option = (StepOption) step.getSelectedItem();
            return option == null ? "" : option.step().id();
        }

        private void refreshSteps() {
            step.removeAllItems();
            if (flow.getSelectedItem() instanceof FlowOption option) {
                for (FlowStep item : option.flow().steps()) {
                    if (item.enabled()) {
                        step.addItem(new StepOption(item));
                    }
                }
                if (step.getItemCount() > 0) {
                    step.setSelectedIndex(step.getItemCount() - 1);
                }
            }
        }
    }

    private static final class FlowRowsFromFlowPanel extends JPanel {
        private static final String[] COLUMNS = {"Use", "Step", "Method", "Path", "Expected", "Run Mode", "Step Id"};

        private final JComboBox<FlowOption> flow = new JComboBox<>();
        private final JComboBox<AccessUi.Option> auth;
        private final JComboBox<AccessUi.Option> data;
        private final JComboBox<ExpectedResult> defaultExpected = EnumLabels.combo(ExpectedResult.values());
        private final JComboBox<FlowTargetRunMode> defaultRunMode = EnumLabels.combo(FlowTargetRunMode.values());
        private final DefaultTableModel model = new DefaultTableModel(COLUMNS, 0) {
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 0 ? Boolean.class : Object.class;
            }

            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 0 || column == 4 || column == 5;
            }
        };
        private final JTable table = AccessTables.table(model, "This flow has no enabled step.");

        private FlowRowsFromFlowPanel(AccessUiController controller) {
            super(new BorderLayout(8, 8));
            for (FlowDefinition item : AccessUi.safeFlows(controller)) {
                flow.addItem(new FlowOption(item));
            }
            auth = AccessUi.combo(AccessUi.authProfileOptions(controller), null, "");
            data = AccessUi.combo(AccessUi.dataProfileOptions(controller), "None", "");
            defaultExpected.setSelectedItem(ExpectedResult.REVIEW);
            defaultRunMode.setSelectedItem(FlowTargetRunMode.STOP_AT_STEP);
            flow.addActionListener(event -> refreshSteps());

            table.getColumnModel().getColumn(4).setCellEditor(new javax.swing.DefaultCellEditor(
                    EnumLabels.combo(ExpectedResult.values())));
            table.getColumnModel().getColumn(5).setCellEditor(new javax.swing.DefaultCellEditor(
                    EnumLabels.combo(FlowTargetRunMode.values())));
            table.getColumnModel().removeColumn(table.getColumnModel().getColumn(6));
            AccessTables.widths(table, 40, 160, 60, 260, 110, 130);
            table.getColumnModel().getColumn(1).setCellRenderer(AccessTables.cutText(false));
            table.getColumnModel().getColumn(3).setCellRenderer(AccessTables.cutText(true));

            add(AccessUi.grid(2,
                    "Flow", flow, "Target auth", auth,
                    "Data profile", data, "", new JPanel(),
                    "Default expected", defaultExpected, "Default run mode", defaultRunMode), BorderLayout.NORTH);
            JScrollPane scroll = new JScrollPane(table);
            scroll.setPreferredSize(new java.awt.Dimension(640, 220));
            add(scroll, BorderLayout.CENTER);
            add(buttonPanel(), BorderLayout.SOUTH);
            refreshSteps();
        }

        private boolean empty() {
            return flow.getItemCount() == 0 || auth.getItemCount() == 0;
        }

        private JPanel buttonPanel() {
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
            JButton selectAll = StyledButton.neutral("Select all");
            JButton clear = StyledButton.neutral("Select none");
            JButton applyDefaults = StyledButton.neutral("Apply defaults to all");
            applyDefaults.setToolTipText(Tooltips.text("Set every row's Expected and Run mode to the defaults above."
                    + " Rows are created disabled; no HTTP is sent."));
            selectAll.addActionListener(event -> setSelectedForAll(true));
            clear.addActionListener(event -> setSelectedForAll(false));
            applyDefaults.addActionListener(event -> applyDefaults());
            buttons.add(selectAll);
            buttons.add(clear);
            buttons.add(applyDefaults);
            return buttons;
        }

        private void refreshSteps() {
            stopEditing();
            model.setRowCount(0);
            if (!(flow.getSelectedItem() instanceof FlowOption selected)) {
                return;
            }
            ExpectedResult expected = (ExpectedResult) defaultExpected.getSelectedItem();
            FlowTargetRunMode runMode = (FlowTargetRunMode) defaultRunMode.getSelectedItem();
            for (FlowStep step : selected.flow().steps()) {
                if (!step.enabled()) {
                    continue;
                }
                model.addRow(new Object[]{
                        true,
                        step.name(),
                        step.requestTemplate().method(),
                        step.requestTemplate().pathAndQuery(),
                        expected == null ? ExpectedResult.REVIEW : expected,
                        runMode == null ? FlowTargetRunMode.STOP_AT_STEP : runMode,
                        step.id()});
            }
        }

        private void setSelectedForAll(boolean selected) {
            stopEditing();
            for (int row = 0; row < model.getRowCount(); row++) {
                model.setValueAt(selected, row, 0);
            }
        }

        private void applyDefaults() {
            stopEditing();
            ExpectedResult expected = (ExpectedResult) defaultExpected.getSelectedItem();
            FlowTargetRunMode runMode = (FlowTargetRunMode) defaultRunMode.getSelectedItem();
            for (int row = 0; row < model.getRowCount(); row++) {
                model.setValueAt(expected == null ? ExpectedResult.REVIEW : expected, row, 4);
                model.setValueAt(runMode == null ? FlowTargetRunMode.STOP_AT_STEP : runMode, row, 5);
            }
        }

        private FlowMatrixRowsFromFlowRequest toRequest() {
            stopEditing();
            FlowOption flowOption = (FlowOption) flow.getSelectedItem();
            if (flowOption == null) {
                throw new IllegalArgumentException("Flow is required");
            }
            if (AccessUi.id(auth).isBlank()) {
                throw new IllegalArgumentException("Target auth profile is required");
            }
            ArrayList<FlowStepMatrixSelection> selections = new ArrayList<>();
            for (int row = 0; row < model.getRowCount(); row++) {
                selections.add(new FlowStepMatrixSelection(
                        Objects.toString(model.getValueAt(row, 6), ""),
                        expectedAt(row),
                        runModeAt(row),
                        Boolean.TRUE.equals(model.getValueAt(row, 0))));
            }
            return new FlowMatrixRowsFromFlowRequest(
                    flowOption.flow().id(),
                    AccessUi.id(auth),
                    AccessUi.id(data),
                    selections,
                    true);
        }

        private ExpectedResult expectedAt(int row) {
            Object value = model.getValueAt(row, 4);
            if (value instanceof ExpectedResult expected) {
                return expected;
            }
            try {
                return ExpectedResult.valueOf(Objects.toString(value, ExpectedResult.REVIEW.name()));
            } catch (IllegalArgumentException exception) {
                return ExpectedResult.REVIEW;
            }
        }

        private FlowTargetRunMode runModeAt(int row) {
            Object value = model.getValueAt(row, 5);
            if (value instanceof FlowTargetRunMode mode) {
                return mode;
            }
            try {
                return FlowTargetRunMode.valueOf(Objects.toString(value, FlowTargetRunMode.STOP_AT_STEP.name()));
            } catch (IllegalArgumentException exception) {
                return FlowTargetRunMode.STOP_AT_STEP;
            }
        }

        private void stopEditing() {
            FormDialogs.commitEdits(table);
        }
    }

    private record FlowOption(FlowDefinition flow) {
        @Override
        public String toString() {
            return flow.name();
        }
    }

    private record StepOption(FlowStep step) {
        @Override
        public String toString() {
            return step.name();
        }
    }
}
