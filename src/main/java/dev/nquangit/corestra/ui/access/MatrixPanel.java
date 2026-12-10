package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.dependency.SetupSuggestionResult;
import dev.nquangit.corestra.access.flow.AccessTargetType;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.GeneratedMatrixRow;
import dev.nquangit.corestra.access.matrix.MatrixGenerationRequest;
import dev.nquangit.corestra.access.matrix.MatrixGenerationResult;
import dev.nquangit.corestra.access.matrix.MatrixGenerationStrategy;
import dev.nquangit.corestra.access.matrix.ScenarioPolicy;
import dev.nquangit.corestra.access.matrix.SetupAuthBinding;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertion;
import dev.nquangit.corestra.access.postcheck.PostCheckAssertionType;
import dev.nquangit.corestra.access.postcheck.PostCheckAuthBinding;
import dev.nquangit.corestra.access.postcheck.PostCheckRequest;
import dev.nquangit.corestra.access.race.RaceAuthMode;
import dev.nquangit.corestra.access.race.RaceRunConfig;
import dev.nquangit.corestra.access.race.RaceRunResult;
import dev.nquangit.corestra.access.race.RaceScenarioMode;
import dev.nquangit.corestra.access.race.RaceWorkerResult;
import dev.nquangit.corestra.access.teardown.TeardownAuthBinding;
import dev.nquangit.corestra.access.teardown.TeardownConfig;
import dev.nquangit.corestra.access.teardown.TeardownMode;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.runner.AccessPlanListener;
import dev.nquangit.corestra.access.runner.AccessPlanPreview;
import dev.nquangit.corestra.access.runner.AccessPlanRunConfig;
import dev.nquangit.corestra.access.runner.AccessPlanSummary;
import dev.nquangit.corestra.access.runner.AccessRunResult;
import dev.nquangit.corestra.access.runner.PlanSafetySummary;
import dev.nquangit.corestra.access.runner.PlanValidationIssue;
import dev.nquangit.corestra.access.variable.RenderMode;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.ui.component.ConditionalCells;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.JButton;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.DefaultCellEditor;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class MatrixPanel extends JPanel implements AccessTabPanel {
    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;
    private final JButton generateButton;
    private final JButton runSelectedButton;
    private final JButton startPlanButton;
    private final JButton stopButton;
    private final JButton copySummaryButton;
    private final JCheckBox dryRunCheckBox;
    private final JLabel progressLabel = new JLabel("Idle");
    private String lastSummaryText = "";
    private boolean running;
    private SwingWorker<AccessPlanSummary, Void> planWorker;
    private SwingWorker<AccessTestResult, Void> selectedRunWorker;

    MatrixPanel(AccessUiController controller) {
        super(new BorderLayout(8, 8));
        this.controller = controller;
        generateButton = StyledButton.primary("Generate Matrix…");
        runSelectedButton = StyledButton.success("Run Selected");
        startPlanButton = StyledButton.success("Start Plan");
        stopButton = StyledButton.danger("Stop");
        copySummaryButton = StyledButton.neutral("Copy Summary");
        dryRunCheckBox = new JCheckBox("Dry run");

        tableModel = new DefaultTableModel(
                new Object[]{"Name", "Target", "Target Auth", "Data Profile", "Expected", "Enabled", "Status", "Id"},
                0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 5 ? Boolean.class : Object.class;
            }
        };
        table = new JTable(tableModel);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(7));
        RowActions.on(table)
                .add("Add row…", whenIdle(() -> showEditor(null)))
                .edit("Edit…", whenIdle(() -> selectedTestCase().ifPresent(this::showEditor)))
                .item("Duplicate", whenIdle(() -> selectedTestCase().ifPresent(testCase -> AccessTables.duplicate(
                        table, 7, "Matrix row", () -> controller.duplicateTestCase(testCase.id()).id(), this::refresh))))
                .item("Suggest setup from flow…", whenIdle(() -> selectedTestCase().ifPresent(this::showSuggestSetupDialog))).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                .item("Run", whenIdle(() -> selectedTestCase().ifPresent(this::runSelected))).group(dev.nquangit.corestra.ui.component.MenuGroup.RUN)
                .item("Run race…", whenIdle(() -> selectedTestCase().ifPresent(this::showRaceDialog))).group(dev.nquangit.corestra.ui.component.MenuGroup.RUN)
                .remove("Delete", whenIdle(() -> selectedTestCase().ifPresent(this::deleteTestCase)))
                .clearAll("Matrix rows", whenIdle(this::deleteAllTestCases))
                .install();

        add(toolbar(), BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No Matrix rows. Use Generate Matrix…, or right-click to add a row."),
                BorderLayout.CENTER);
        controller.latestPlanSummary().ifPresent(summary -> {
            lastSummaryText = summaryText(summary);
            copySummaryButton.setEnabled(true);
            progressLabel.setText(summary.stopped()
                    ? "Last plan stopped " + summary.attempted() + " / " + summary.total()
                    : "Last plan finished " + summary.attempted() + " / " + summary.total());
        });
        refresh();
    }

    private JPanel toolbar() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        generateButton.setToolTipText("Generate disabled rows from templates, data profiles and actors; previewed first.");
        runSelectedButton.setToolTipText("Run the selected row (right-click a row for race runs and more).");
        startPlanButton.setToolTipText("Run all enabled rows sequentially.");
        stopButton.setToolTipText("Stop before the next row starts.");
        dryRunCheckBox.setToolTipText("Render target, setup and post-check requests without sending HTTP.");
        copySummaryButton.setToolTipText("Copy the most recent plan summary.");
        stopButton.setEnabled(false);
        copySummaryButton.setEnabled(false);
        generateButton.addActionListener(event -> showGenerateDialog());
        runSelectedButton.addActionListener(event -> selectedTestCase().ifPresentOrElse(this::runSelected,
                () -> MessageDialogs.showMessageDialog(this, "Select a Matrix row first.", "Run Selected",
                        JOptionPane.INFORMATION_MESSAGE)));
        startPlanButton.addActionListener(event -> startPlan());
        copySummaryButton.addActionListener(event -> copySummary());
        stopButton.addActionListener(event -> {
            controller.requestStopPlan();
            progressLabel.setText("Stopping after current row...");
            stopButton.setEnabled(false);
        });
        panel.add(generateButton);
        panel.add(runSelectedButton);
        panel.add(dryRunCheckBox);
        panel.add(startPlanButton);
        panel.add(stopButton);
        panel.add(copySummaryButton);
        panel.add(progressLabel);
        return panel;
    }

    private void runSelected(AccessTestCase testCase) {
        if (selectedRunWorker != null && !selectedRunWorker.isDone()) {
            return;
        }
        String testCaseId = testCase.id();
        boolean dryRun = dryRunCheckBox.isSelected();
        setRunningState(true);
        progressLabel.setText(dryRun ? "Rendering selected row..." : "Running selected row...");
        selectedRunWorker = new SwingWorker<>() {
            @Override
            protected AccessTestResult doInBackground() {
                return controller.runTestCase(
                        testCaseId,
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        RenderMode.STRICT,
                        dryRun);
            }

            @Override
            protected void done() {
                try {
                    AccessTestResult result = get();
                    progressLabel.setText(dryRun ? "Selected row rendered" : "Selected row finished");
                    refresh();
                    MessageDialogs.showMessageDialog(
                            MatrixPanel.this,
                            result.runStatus() + " / " + result.verdict() + "\n" + result.reason(),
                            dryRun ? "Access Test Dry Run" : "Access Test Result",
                            JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception exception) {
                    progressLabel.setText(dryRun ? "Selected dry run failed" : "Selected row failed");
                    MessageDialogs.showMessageDialog(
                            MatrixPanel.this,
                            rootMessage(exception),
                            "Run Failed",
                            JOptionPane.ERROR_MESSAGE);
                    refresh();
                } finally {
                    selectedRunWorker = null;
                    setRunningState(false);
                    refresh();
                }
            }
        };
        selectedRunWorker.execute();
    }

    private static String rootMessage(Exception exception) {
        Throwable current = exception;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.toString() : current.getMessage();
    }

    private void startPlan() {
        if (planWorker != null && !planWorker.isDone()) {
            return;
        }
        AccessPlanRunConfig config = new AccessPlanRunConfig(
                RenderMode.STRICT,
                Map.of(),
                Map.of(),
                Map.of(),
                false,
                false,
                dryRunCheckBox.isSelected());
        AccessPlanPreview preview;
        try {
            preview = controller.previewPlan(config);
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Plan Preview Failed", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!confirmPlanStart(config, preview)) {
            return;
        }
        setRunningState(true);
        progressLabel.setText("Starting...");
        planWorker = new SwingWorker<>() {
            @Override
            protected AccessPlanSummary doInBackground() {
                return controller.runPlan(config, listener());
            }

            @Override
            protected void done() {
                try {
                    AccessPlanSummary summary = get();
                    lastSummaryText = summaryText(summary);
                    copySummaryButton.setEnabled(true);
                    progressLabel.setText(summary.stopped()
                            ? "Stopped " + summary.attempted() + " / " + summary.total()
                            : "Finished " + summary.attempted() + " / " + summary.total());
                    MessageDialogs.showMessageDialog(
                            MatrixPanel.this,
                            lastSummaryText,
                            "Plan Summary",
                            JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception exception) {
                    progressLabel.setText("Plan failed");
                    MessageDialogs.showMessageDialog(MatrixPanel.this,
                            exception.getMessage(),
                            "Plan Failed",
                            JOptionPane.ERROR_MESSAGE);
                } finally {
                    setRunningState(false);
                    refresh();
                }
            }
        };
        planWorker.execute();
    }

    private boolean confirmPlanStart(AccessPlanRunConfig config, AccessPlanPreview preview) {
        PlanConfirmationPanel panel = new PlanConfirmationPanel(preview, config.dryRun(),
                AccessUi.namesById(controller));
        int result = MessageDialogs.showConfirmDialog(
                this,
                panel,
                config.dryRun() ? "Confirm Dry Run" : "Confirm Access Plan",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        return result == JOptionPane.OK_OPTION;
    }

    private void copySummary() {
        if (lastSummaryText.isBlank()) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(lastSummaryText), null);
    }

    private static String summaryText(AccessPlanSummary summary) {
        return "Total: " + summary.total()
                + "\nOK: " + summary.ok()
                + "\nSuspicious: " + summary.suspicious()
                + "\nReview: " + summary.review()
                + "\nError: " + summary.error()
                + "\nInvalid: " + summary.invalid()
                + "\nSkipped: " + summary.skipped()
                + "\nFailed: " + summary.failed()
                + "\nStopped: " + (summary.stopped() ? "yes" : "no");
    }

    private AccessPlanListener listener() {
        return new AccessPlanListener() {
            @Override
            public void onPlanStarted(int totalRows) {
                SwingUtilities.invokeLater(() -> progressLabel.setText("Running 0 / " + totalRows));
            }

            @Override
            public void onRowStarted(String testCaseId, int index, int total) {
                SwingUtilities.invokeLater(() -> {
                    progressLabel.setText("Running " + index + " / " + total);
                    refresh();
                });
            }

            @Override
            public void onRowFinished(String testCaseId, AccessRunResult result, int index, int total) {
                SwingUtilities.invokeLater(() -> {
                    progressLabel.setText("Running " + index + " / " + total);
                    refresh();
                });
            }

            @Override
            public void onPlanStopped(AccessPlanSummary summary) {
                SwingUtilities.invokeLater(() ->
                        progressLabel.setText("Stopped " + summary.attempted() + " / " + summary.total()));
            }

            @Override
            public void onPlanFinished(AccessPlanSummary summary) {
                SwingUtilities.invokeLater(() ->
                        progressLabel.setText("Finished " + summary.attempted() + " / " + summary.total()));
            }
        };
    }

    /** Wraps a row action so it is ignored while a plan or selected-row run is in progress. */
    private Runnable whenIdle(Runnable action) {
        return () -> {
            if (!running) {
                action.run();
            }
        };
    }

    private void setRunningState(boolean running) {
        this.running = running;
        generateButton.setEnabled(!running);
        runSelectedButton.setEnabled(!running);
        startPlanButton.setEnabled(!running);
        dryRunCheckBox.setEnabled(!running);
        copySummaryButton.setEnabled(!running && !lastSummaryText.isBlank());
        stopButton.setEnabled(running);
    }

    private void showEditor(AccessTestCase existing) {
        MatrixRowFormPanel form = new MatrixRowFormPanel(controller, existing == null
                ? null
                : MatrixRowFormModel.from(existing));
        if (!FormDialogs.showForm(this, form, existing == null ? "Add Matrix Row" : "Edit Matrix Row")) {
            return;
        }
        try {
            controller.saveTestCase(existing == null ? "" : existing.id(), form.toModel());
            refresh();
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Invalid Matrix Row", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void showGenerateDialog() {
        MatrixGenerationOptionsPanel options = new MatrixGenerationOptionsPanel(controller);
        if (!FormDialogs.showForm(this, options, "Generate Matrix")) {
            return;
        }

        MatrixGenerationResult generated = controller.generateMatrix(options.toRequest());
        if (generated.empty()) {
            MessageDialogs.showMessageDialog(
                    this,
                    generationSummary(generated),
                    "Generate Matrix",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        MatrixGenerationPreviewPanel preview = new MatrixGenerationPreviewPanel(controller, generated.generatedRows());
        if (!FormDialogs.showForm(this, preview, "Preview Generated Rows")) {
            return;
        }

        MatrixGenerationResult saved = controller.saveGeneratedMatrixRows(preview.selectedRows());
        refresh();
        MessageDialogs.showMessageDialog(
                this,
                generationSummary(saved),
                "Generated Matrix Rows",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void showRaceDialog(AccessTestCase testCase) {
        if (testCase.targetType() == AccessTargetType.FLOW_TARGET) {
            MessageDialogs.showMessageDialog(
                    this,
                    "Race runs currently support request-template targets only.",
                    "Run Race",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        RaceOptionsPanel options = new RaceOptionsPanel(testCase);
        if (!FormDialogs.showForm(this, options, "Configure Race Run")) {
            return;
        }

        RaceRunConfig config;
        try {
            config = options.toConfig(testCase.id());
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Invalid Race Config", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!config.dryRun() && !confirmRaceRun(testCase, config)) {
            return;
        }
        try {
            RaceRunResult result = controller.runRace(config);
            refresh();
            MessageDialogs.showMessageDialog(
                    this,
                    new RaceResultPanel(result),
                    "Race Result",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Race Run Failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    private boolean confirmRaceRun(AccessTestCase testCase, RaceRunConfig config) {
        JTextArea warning = new JTextArea(raceConfirmationText(testCase, config), 10, 72);
        warning.setEditable(false);
        warning.setLineWrap(true);
        warning.setWrapStyleWord(true);
        int result = MessageDialogs.showConfirmDialog(
                this,
                new JScrollPane(warning),
                "Confirm Race Run",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        return result == JOptionPane.OK_OPTION;
    }

    private String raceConfirmationText(AccessTestCase testCase, RaceRunConfig config) {
        StringBuilder text = new StringBuilder();
        text.append("You are about to send ").append(config.totalTargetRequests())
                .append(" target requests using ").append(config.concurrency()).append(" concurrent workers.").append('\n');
        text.append("Use only in authorized testing environments. This may modify server-side state.").append('\n');
        templateFor(testCase).ifPresent(template -> {
            if (template.operationMetadata().stateChanging()
                    || template.operationMetadata().operationType()
                    == dev.nquangit.corestra.access.template.OperationType.STATE_CHANGING) {
                text.append("Warning: target template is marked state-changing.").append('\n');
            }
            if (template.operationMetadata().consumable()
                    || template.operationMetadata().operationType()
                    == dev.nquangit.corestra.access.template.OperationType.CONSUMABLE) {
                text.append("Warning: target template is marked consumable or one-time-use.").append('\n');
            }
        });
        if (config.runPostChecksAfterBatch() && testCase.postChecks().stream().anyMatch(PostCheckRequest::enabled)) {
            text.append("Enabled post-checks will send additional requests after the target batch.").append('\n');
        }
        if (testCase.teardown().mode() == TeardownMode.NONE) {
            text.append("Warning: selected row has no teardown configured.").append('\n');
        }
        if (config.scenarioMode() == RaceScenarioMode.REUSE_SINGLE_SCENARIO) {
            text.append("Scenario mode reuses one scenario across workers.").append('\n');
        }
        return text.toString();
    }

    private void showSuggestSetupDialog(AccessTestCase testCase) {
        if (controller.flows().isEmpty()) {
            MessageDialogs.showMessageDialog(this, "No flows are available.", "Setup Suggestion", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        SetupSuggestionOptionsPanel options = new SetupSuggestionOptionsPanel(controller, testCase);
        if (!FormDialogs.showForm(this, options, "Suggest Setup from Flow")) {
            return;
        }

        SetupSuggestionResult suggestion = controller.suggestSetupFromFlow(
                options.flowId(),
                options.stepId(),
                RenderMode.STRICT);
        SetupSuggestionDetailsPanel details = new SetupSuggestionDetailsPanel(suggestion,
                AccessUi.namesById(controller));
        int detailsResult = MessageDialogs.showConfirmDialog(
                this,
                details,
                suggestion.success() ? "Apply Setup Suggestion" : "Setup Suggestion",
                suggestion.success() ? JOptionPane.OK_CANCEL_OPTION : JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE);
        if (suggestion.success() && detailsResult == JOptionPane.OK_OPTION) {
            controller.applySetupSuggestion(testCase.id(), suggestion);
            refresh();
        }
    }

    private String generationSummary(MatrixGenerationResult result) {
        Map<String, String> names = AccessUi.namesById(controller);
        StringBuilder message = new StringBuilder();
        message.append("Rows: ").append(result.rows().size());
        if (result.duplicateCount() > 0) {
            message.append("\nDuplicates skipped: ").append(result.duplicateCount());
        }
        if (result.skippedCount() > 0) {
            message.append("\nCandidates skipped: ").append(result.skippedCount());
        }
        for (String warning : result.warnings()) {
            message.append('\n').append(AccessUi.humanize(warning, names));
        }
        result.skipReasons().stream().limit(8).forEach(skip ->
                message.append('\n')
                        .append(skip.objectType().isBlank() ? "Skipped" : skip.objectType())
                        .append(skip.objectId().isBlank() ? "" : " " + AccessUi.name(names, skip.objectId()))
                        .append(": ")
                        .append(AccessUi.humanize(skip.reason(), names)));
        if (result.skipReasons().size() > 8) {
            message.append('\n').append("Additional skipped candidates omitted from this summary.");
        }
        return message.toString();
    }

    private static final class PlanConfirmationPanel extends JPanel {
        PlanConfirmationPanel(AccessPlanPreview preview, boolean dryRun, Map<String, String> names) {
            super(new BorderLayout(8, 8));
            JTextArea summary = new JTextArea(summary(preview.summary(), preview.hasErrors(), dryRun), 7, 60);
            summary.setEditable(false);
            summary.setLineWrap(true);
            summary.setWrapStyleWord(true);

            DefaultTableModel model = new DefaultTableModel(
                    new Object[]{"Row", "Severity", "Category", "Message"},
                    0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return false;
                }
            };
            for (PlanValidationIssue issue : preview.issues()) {
                model.addRow(new Object[]{
                        issue.testCaseName().isBlank() ? AccessUi.name(names, issue.testCaseId()) : issue.testCaseName(),
                        issue.severity(),
                        issue.category(),
                        AccessUi.humanize(issue.message(), names)});
            }
            JTable diagnostics = new JTable(model);
            JComponent diagnosticsView = EmptyHint.wrap(diagnostics, "No diagnostics.");
            diagnosticsView.setPreferredSize(new Dimension(640, 180));
            add(summary, BorderLayout.NORTH);
            add(diagnosticsView, BorderLayout.CENTER);
        }

        private static String summary(PlanSafetySummary summary, boolean hasErrors, boolean dryRun) {
            StringBuilder text = new StringBuilder();
            text.append("Mode: ").append(dryRun ? "Dry Run / Render Only" : "Live HTTP Run").append('\n');
            text.append("Enabled rows: ").append(summary.enabledRows()).append('\n');
            text.append("Rows with setup: ").append(summary.setupRows()).append('\n');
            text.append("Rows with post-checks: ").append(summary.postCheckRows()).append('\n');
            text.append("State-changing or consumable rows: ")
                    .append(summary.stateChangingOrConsumableRows()).append('\n');
            if (summary.stateChangingOrConsumableRows() > 0) {
                text.append("Warning: state-changing or consumable target templates are included.").append('\n');
            }
            if (summary.postCheckRows() > 0 && !dryRun) {
                text.append("Warning: post-checks will send additional HTTP requests.").append('\n');
            }
            if (dryRun) {
                text.append("Dry run will render requests and send zero HTTP traffic.").append('\n');
            }
            if (hasErrors) {
                text.append("Diagnostics include errors. Confirm only if this is intentional.");
            }
            return text.toString();
        }
    }

    private void deleteTestCase(AccessTestCase testCase) {
        int result = MessageDialogs.showConfirmDialog(
                this,
                "Delete matrix row \"" + testCase.name() + "\"?",
                "Delete Matrix Row",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            controller.deleteTestCase(testCase.id());
            refresh();
        }
    }

    /** Clear all: deletes every Matrix row like Delete does, skipping refused ones. */
    void deleteAllTestCases() {
        BulkDelete.each(this, "Delete Matrix Row", controller.testCases(), AccessTestCase::name,
                testCase -> controller.deleteTestCase(testCase.id()));
        refresh();
    }

    private java.util.Optional<AccessTestCase> selectedTestCase() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return java.util.Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, 7);
        return controller.testCases().stream().filter(testCase -> testCase.id().equals(id)).findFirst();
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    private void refresh() {
        String selected = selectedTestCase().map(AccessTestCase::id).orElse("");
        tableModel.setRowCount(0);
        Map<String, String> names = AccessUi.namesById(controller);
        for (AccessTestCase testCase : controller.testCases()) {
            tableModel.addRow(new Object[]{
                    testCase.name(),
                    testCase.targetType() == AccessTargetType.FLOW_TARGET
                            ? "Flow: " + AccessUi.name(names, testCase.flowTargetId())
                            : AccessUi.name(names, testCase.templateId()),
                    AccessUi.name(names, testCase.target().targetAuthProfileId()),
                    AccessUi.name(names, testCase.target().dataProfileId()),
                    testCase.expected(),
                    testCase.enabled(),
                    testCase.status(),
                    testCase.id()});
            if (testCase.id().equals(selected)) {
                int row = tableModel.getRowCount() - 1;
                table.setRowSelectionInterval(row, row);
            }
        }
    }

    private java.util.Optional<AccessRequestTemplate> templateFor(AccessTestCase testCase) {
        return controller.templates().stream()
                .filter(template -> template.id().equals(testCase.templateId()))
                .findFirst();
    }

    static final class RaceOptionsPanel extends JPanel {
        private final JSpinner concurrency = new JSpinner(
                new SpinnerNumberModel(2, 1, RaceRunConfig.MAX_CONCURRENCY, 1));
        private final JSpinner iterations = new JSpinner(
                new SpinnerNumberModel(1, 1, RaceRunConfig.MAX_ITERATIONS, 1));
        private final JCheckBox synchronize = new JCheckBox("Synchronize start", true);
        private final JCheckBox dryRun = new JCheckBox("Dry-run / render only", false);
        private final JCheckBox postChecks = new JCheckBox("Run post-checks after batch", true);
        private final JCheckBox teardown = new JCheckBox("Run teardown after batch", true);
        private final JComboBox<RaceScenarioMode> scenarioMode = new JComboBox<>(RaceScenarioMode.values());
        private final JComboBox<RaceAuthMode> authMode = new JComboBox<>(RaceAuthMode.values());
        private final JLabel total = new JLabel();

        RaceOptionsPanel(AccessTestCase testCase) {
            super(new BorderLayout(8, 8));
            scenarioMode.setSelectedItem(RaceScenarioMode.REUSE_SINGLE_SCENARIO);
            authMode.setSelectedItem(RaceAuthMode.ENSURE_AUTH_BEFORE_GATE);
            concurrency.addChangeListener(event -> refreshTotal());
            iterations.addChangeListener(event -> refreshTotal());

            JPanel checks = new JPanel(new GridLayout(0, 2, 6, 2));
            checks.add(synchronize);
            checks.add(dryRun);
            checks.add(postChecks);
            checks.add(teardown);

            add(AccessUi.grid(2,
                    "Matrix row", new JLabel(testCase.name()), "Total requests", total,
                    "Concurrency", concurrency, "Iterations", iterations,
                    "Scenario mode", scenarioMode, "Auth mode", authMode), BorderLayout.NORTH);
            add(checks, BorderLayout.CENTER);
            setToolTipText("Race runs are never automatic. Live runs need a second confirmation and use conservative caps.");
            refreshTotal();
        }

        RaceRunConfig toConfig(String testCaseId) {
            return new RaceRunConfig(
                    testCaseId,
                    (Integer) concurrency.getValue(),
                    (Integer) iterations.getValue(),
                    synchronize.isSelected(),
                    0L,
                    0L,
                    RaceRunConfig.DEFAULT_PREPARATION_TIMEOUT_MILLIS,
                    (RaceScenarioMode) scenarioMode.getSelectedItem(),
                    (RaceAuthMode) authMode.getSelectedItem(),
                    dryRun.isSelected(),
                    postChecks.isSelected(),
                    teardown.isSelected(),
                    false);
        }

        private void refreshTotal() {
            int count = ((Integer) concurrency.getValue()) * ((Integer) iterations.getValue());
            total.setText(String.valueOf(count));
        }
    }

    private static final class RaceResultPanel extends JPanel {
        RaceResultPanel(RaceRunResult result) {
            super(new BorderLayout(8, 8));
            JTextArea summary = new JTextArea(summary(result), 8, 80);
            summary.setEditable(false);
            summary.setLineWrap(true);
            summary.setWrapStyleWord(true);

            DefaultTableModel model = new DefaultTableModel(
                    new Object[]{"Worker", "Iteration", "Status Code", "Verdict", "Duration ms", "Reason"},
                    0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return false;
                }
            };
            for (RaceWorkerResult worker : result.workerResults()) {
                model.addRow(new Object[]{
                        worker.workerIndex(),
                        worker.iteration(),
                        worker.statusCode(),
                        worker.verdict(),
                        Math.max(0L, worker.finishedAtEpochMillis() - worker.releasedAtEpochMillis()),
                        worker.reason()});
            }
            JTable table = new JTable(model);
            table.setFillsViewportHeight(true);
            add(summary, BorderLayout.NORTH);
            add(new JScrollPane(table), BorderLayout.CENTER);
        }

        private static String summary(RaceRunResult result) {
            StringBuilder text = new StringBuilder();
            text.append("Status: ").append(result.status()).append('\n');
            text.append("Concurrency: ").append(result.concurrency()).append('\n');
            text.append("Iterations: ").append(result.iterations()).append('\n');
            text.append("2xx: ").append(result.twoXxCount())
                    .append("   4xx: ").append(result.fourXxCount())
                    .append("   5xx: ").append(result.fiveXxCount()).append('\n');
            text.append("Workers: ").append(result.workerResults().size()).append('\n');
            if (!result.warnings().isEmpty()) {
                text.append('\n').append("Warnings").append('\n');
                result.warnings().forEach(warning -> text.append("- ").append(warning).append('\n'));
            }
            return text.toString();
        }
    }

    private static final class SetupSuggestionOptionsPanel extends JPanel {
        private final JComboBox<AccessUi.Option> flow;
        private final JComboBox<AccessUi.Option> step = new JComboBox<>();
        private final List<FlowDefinition> flows;

        SetupSuggestionOptionsPanel(AccessUiController controller, AccessTestCase testCase) {
            super(new BorderLayout());
            flows = AccessUi.safeFlows(controller);
            flow = AccessUi.combo(AccessUi.flowOptions(controller), null, testCase.flowId());
            flow.addActionListener(event -> refreshSteps(""));
            refreshSteps(testCase.targetStepId());
            add(AccessUi.grid(1, "Flow", flow, "Target step", step), BorderLayout.CENTER);
        }

        String flowId() {
            return AccessUi.id(flow);
        }

        String stepId() {
            return AccessUi.id(step);
        }

        private void refreshSteps(String preferredStepId) {
            FlowDefinition selected = flows.stream().filter(candidate -> candidate.id().equals(flowId()))
                    .findFirst().orElse(null);
            List<AccessUi.Option> steps = AccessUi.stepOptions(selected);
            boolean known = steps.stream().anyMatch(option -> option.id().equals(preferredStepId));
            AccessUi.fill(step, steps, null, known ? preferredStepId : "");
        }
    }

    private static final class SetupSuggestionDetailsPanel extends JPanel {
        SetupSuggestionDetailsPanel(SetupSuggestionResult suggestion, Map<String, String> names) {
            super(new BorderLayout(8, 8));
            JTextArea text = new JTextArea(details(suggestion, names), 14, 60);
            text.setEditable(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            add(new JScrollPane(text), BorderLayout.CENTER);
        }

        private static String details(SetupSuggestionResult suggestion, Map<String, String> names) {
            StringBuilder text = new StringBuilder();
            text.append("Result: ").append(suggestion.success() ? "Ready" : "Manual setup required").append('\n');
            text.append("Reason: ").append(AccessUi.humanize(suggestion.reason(), names)).append('\n');
            text.append("Setup Mode: ").append(suggestion.suggestedSetup().mode()).append('\n');
            text.append("Setup Flow: ").append(AccessUi.name(names, suggestion.suggestedSetup().setupFlowId())).append('\n');
            text.append("Until Before Step: ")
                    .append(AccessUi.name(names, suggestion.suggestedSetup().untilBeforeStepId())).append('\n');
            text.append("Scenario Policy: ").append(suggestion.suggestedSetup().scenarioPolicy()).append('\n');
            text.append('\n').append("Required Scenario Variables").append('\n');
            if (suggestion.requiredScenarioVariables().isEmpty()) {
                text.append("- none").append('\n');
            } else {
                suggestion.requiredScenarioVariables().forEach(ref ->
                        text.append("- ").append(ref.scopedKey()).append('\n'));
            }
            text.append('\n').append("Producer Steps").append('\n');
            if (suggestion.producerStepIds().isEmpty()) {
                text.append("- none").append('\n');
            } else {
                suggestion.producerStepIds().forEach((ref, stepId) ->
                        text.append("- ").append(ref.scopedKey()).append(" -> ")
                                .append(AccessUi.name(names, stepId)).append('\n'));
            }
            if (!suggestion.warnings().isEmpty()) {
                text.append('\n').append("Warnings").append('\n');
                suggestion.warnings().forEach(warning ->
                        text.append("- ").append(AccessUi.humanize(warning, names)).append('\n'));
            }
            return text.toString();
        }
    }

    private static final class MatrixGenerationOptionsPanel extends JPanel {
        private final JComboBox<MatrixGenerationStrategy> strategy =
                new JComboBox<>(MatrixGenerationStrategy.values());
        private final JComboBox<ExpectedResult> adminExpected =
                new JComboBox<>(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.ALLOW});
        private final JComboBox<ExpectedResult> roleEscalationExpected =
                new JComboBox<>(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.DENY});
        private final JComboBox<ExpectedResult> crossTenantExpected =
                new JComboBox<>(new ExpectedResult[]{ExpectedResult.DENY, ExpectedResult.REVIEW});
        private final JComboBox<ExpectedResult> crossBranchExpected =
                new JComboBox<>(new ExpectedResult[]{ExpectedResult.DENY, ExpectedResult.REVIEW});
        private final JComboBox<ExpectedResult> makerSelfExpected =
                new JComboBox<>(new ExpectedResult[]{ExpectedResult.DENY, ExpectedResult.REVIEW});
        private final JComboBox<ExpectedResult> checkerApprovalExpected =
                new JComboBox<>(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.ALLOW, ExpectedResult.DENY});
        private final JComboBox<ExpectedResult> defaultReviewExpected =
                new JComboBox<>(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.DENY, ExpectedResult.ALLOW});
        private final JTextField tenantKey = new JTextField("tenantId", 10);
        private final JTextField branchKey = new JTextField("branchId", 10);
        private final JTextField makerRole = new JTextField("MAKER", 10);
        private final JTextField checkerRole = new JTextField("CHECKER", 10);
        private final JTextField adminRole = new JTextField("ADMIN", 10);
        private final JCheckBox sameRoleOnly = new JCheckBox("Same role only", true);
        private final JCheckBox sameTenantOnly = new JCheckBox("Same tenant only");
        private final JCheckBox sameBranchOnly = new JCheckBox("Same branch only");
        private final JCheckBox includeCrossTenant = new JCheckBox("Cross-tenant pairs");
        private final JCheckBox includeCrossBranch = new JCheckBox("Cross-branch pairs");
        private final JList<AccessUi.Option> templates;
        private final JList<AccessUi.Option> dataProfiles;
        private final JList<AccessUi.Option> authProfiles;

        MatrixGenerationOptionsPanel(AccessUiController controller) {
            super(new BorderLayout(8, 8));
            templates = new JList<>(AccessUi.templateOptions(controller).toArray(AccessUi.Option[]::new));
            dataProfiles = new JList<>(AccessUi.dataProfileOptions(controller).toArray(AccessUi.Option[]::new));
            authProfiles = new JList<>(AccessUi.authProfileOptions(controller).toArray(AccessUi.Option[]::new));
            templates.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            dataProfiles.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            authProfiles.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            selectAll(templates);
            selectAll(dataProfiles);
            selectAll(authProfiles);

            JPanel expected = AccessUi.grid(4,
                    "Admin", adminExpected, "Role escalation", roleEscalationExpected,
                    "Cross tenant", crossTenantExpected, "Cross branch", crossBranchExpected,
                    "Maker self", makerSelfExpected, "Checker approval", checkerApprovalExpected,
                    "Default review", defaultReviewExpected);
            expected.setBorder(BorderFactory.createTitledBorder("Expected result"));
            JPanel keys = AccessUi.grid(4,
                    "Tenant key", tenantKey, "Branch key", branchKey,
                    "Maker role", makerRole, "Checker role", checkerRole,
                    "Admin role", adminRole);
            keys.setBorder(BorderFactory.createTitledBorder("Keys and roles"));
            JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            filters.add(sameRoleOnly);
            filters.add(sameTenantOnly);
            filters.add(sameBranchOnly);
            filters.add(includeCrossTenant);
            filters.add(includeCrossBranch);

            JPanel north = new JPanel(new BorderLayout(4, 4));
            north.add(AccessUi.grid(1, "Strategy", strategy), BorderLayout.NORTH);
            north.add(expected, BorderLayout.CENTER);
            north.add(keys, BorderLayout.SOUTH);

            JPanel lists = new JPanel(new GridLayout(1, 3, 6, 6));
            lists.add(labeledList("Templates", templates));
            lists.add(labeledList("Data Profiles", dataProfiles));
            lists.add(labeledList("Auth Profiles", authProfiles));

            strategy.addActionListener(event -> updateStrategyDefaults());
            updateStrategyDefaults();

            add(north, BorderLayout.NORTH);
            add(lists, BorderLayout.CENTER);
            add(filters, BorderLayout.SOUTH);
        }

        MatrixGenerationRequest toRequest() {
            MatrixGenerationStrategy selectedStrategy = (MatrixGenerationStrategy) strategy.getSelectedItem();
            return new MatrixGenerationRequest(
                    selectedStrategy,
                    selectedIds(templates),
                    selectedIds(dataProfiles),
                    selectedIds(authProfiles),
                    tenantKey.getText(),
                    branchKey.getText(),
                    makerRole.getText(),
                    checkerRole.getText(),
                    adminRole.getText(),
                    (ExpectedResult) adminExpected.getSelectedItem(),
                    (ExpectedResult) roleEscalationExpected.getSelectedItem(),
                    (ExpectedResult) crossTenantExpected.getSelectedItem(),
                    (ExpectedResult) crossBranchExpected.getSelectedItem(),
                    (ExpectedResult) makerSelfExpected.getSelectedItem(),
                    (ExpectedResult) checkerApprovalExpected.getSelectedItem(),
                    (ExpectedResult) defaultReviewExpected.getSelectedItem(),
                    sameRoleOnly.isSelected(),
                    sameTenantOnly.isSelected(),
                    sameBranchOnly.isSelected(),
                    includeCrossTenant.isSelected() || selectedStrategy == MatrixGenerationStrategy.CROSS_TENANT,
                    includeCrossBranch.isSelected() || selectedStrategy == MatrixGenerationStrategy.CROSS_BRANCH,
                    false);
        }

        private void updateStrategyDefaults() {
            MatrixGenerationStrategy selectedStrategy = (MatrixGenerationStrategy) strategy.getSelectedItem();
            includeCrossTenant.setSelected(selectedStrategy == MatrixGenerationStrategy.CROSS_TENANT);
            includeCrossBranch.setSelected(selectedStrategy == MatrixGenerationStrategy.CROSS_BRANCH);
        }

        private static JPanel labeledList(String label, JList<AccessUi.Option> list) {
            JPanel panel = new JPanel(new BorderLayout(4, 4));
            panel.add(new JLabel(label), BorderLayout.NORTH);
            list.setVisibleRowCount(6);
            panel.add(new JScrollPane(list), BorderLayout.CENTER);
            return panel;
        }

        private static void selectAll(JList<AccessUi.Option> list) {
            if (list.getModel().getSize() > 0) {
                list.setSelectionInterval(0, list.getModel().getSize() - 1);
            }
        }

        private static Set<String> selectedIds(JList<AccessUi.Option> list) {
            LinkedHashSet<String> ids = new LinkedHashSet<>();
            for (AccessUi.Option item : list.getSelectedValuesList()) {
                ids.add(item.id());
            }
            return Set.copyOf(ids);
        }
    }

    private static final class MatrixGenerationPreviewPanel extends JPanel {
        private final AccessUiController controller;
        private final List<GeneratedMatrixRow> rows;
        private final DefaultTableModel model;

        MatrixGenerationPreviewPanel(AccessUiController controller, List<GeneratedMatrixRow> rows) {
            super(new BorderLayout(8, 8));
            this.controller = controller;
            this.rows = List.copyOf(rows);
            model = new DefaultTableModel(
                    new Object[]{
                            "Add",
                            "Name",
                            "Template",
                            "Target Auth",
                            "Data Profile",
                            "Expected",
                            "Strategy",
                            "Reason",
                            "Confidence",
                            "Enabled"},
                    0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return column == 0 || column == 5;
                }

                @Override
                public Class<?> getColumnClass(int columnIndex) {
                    if (columnIndex == 0 || columnIndex == 9) {
                        return Boolean.class;
                    }
                    if (columnIndex == 5) {
                        return ExpectedResult.class;
                    }
                    return String.class;
                }
            };
            JTable previewTable = new JTable(model);
            previewTable.setFillsViewportHeight(true);
            previewTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            previewTable.getColumnModel().getColumn(5)
                    .setCellEditor(new DefaultCellEditor(new JComboBox<>(ExpectedResult.values())));
            for (GeneratedMatrixRow generatedRow : this.rows) {
                AccessTestCase row = generatedRow.row();
                model.addRow(new Object[]{
                        Boolean.TRUE,
                        row.name(),
                        templateName(row.templateId()),
                        authName(row.target().targetAuthProfileId()),
                        dataName(row.target().dataProfileId()),
                        row.expected(),
                        generatedRow.generationStrategy(),
                        generatedRow.generationReason(),
                        generatedRow.confidence(),
                        row.enabled()});
            }
            JScrollPane previewScroll = new JScrollPane(previewTable);
            previewScroll.setPreferredSize(new Dimension(760, 300));
            add(previewScroll, BorderLayout.CENTER);
        }

        List<AccessTestCase> selectedRows() {
            ArrayList<AccessTestCase> selected = new ArrayList<>();
            for (int rowIndex = 0; rowIndex < model.getRowCount(); rowIndex++) {
                if (!Boolean.TRUE.equals(model.getValueAt(rowIndex, 0))) {
                    continue;
                }
                AccessTestCase original = rows.get(rowIndex).row();
                ExpectedResult expected = (ExpectedResult) model.getValueAt(rowIndex, 5);
                selected.add(copyWithExpected(original, expected));
            }
            return List.copyOf(selected);
        }

        private AccessTestCase copyWithExpected(AccessTestCase original, ExpectedResult expected) {
            return new AccessTestCase(
                    original.id(),
                    original.name(),
                    original.targetType(),
                    original.templateId(),
                    original.flowTargetId(),
                    original.flowId(),
                    original.targetStepId(),
                    original.setup(),
                    original.target(),
                    expected,
                    original.evaluationProfileId(),
                    original.assertions(),
                    original.postChecks(),
                    original.teardown(),
                    original.enabled(),
                    original.status(),
                    original.lastRunAtEpochMillis());
        }

        private String templateName(String id) {
            return controller.templates().stream()
                    .filter(template -> template.id().equals(id))
                    .map(AccessRequestTemplate::name)
                    .findFirst()
                    .orElse(AccessUi.MISSING);
        }

        private String authName(String id) {
            return controller.authProfile(id).map(AuthProfile::name).orElse(AccessUi.MISSING);
        }

        private String dataName(String id) {
            return id == null || id.isBlank() ? "" : controller.dataProfile(id).map(DataProfile::name).orElse(AccessUi.MISSING);
        }
    }

    private static final class MatrixRowFormPanel extends JPanel {
        private final List<FlowDefinition> flows;
        private final JTextField name = new JTextField(24);
        private final JComboBox<AccessTargetType> targetType = new JComboBox<>(AccessTargetType.values());
        private final JComboBox<AccessUi.Option> template;
        private final JComboBox<AccessUi.Option> flowTarget;
        private final JComboBox<AccessUi.Option> auth;
        private final JComboBox<AccessUi.Option> data;
        private final JTextField environment = new JTextField(12);
        private final JComboBox<ExpectedResult> expected = new JComboBox<>(ExpectedResult.values());
        private final JComboBox<AccessUi.Option> evaluationProfile;
        private final JCheckBox enabled = new JCheckBox("Enabled", true);
        private final JComboBox<SetupMode> setupMode = new JComboBox<>(SetupMode.values());
        private final JComboBox<AccessUi.Option> setupFlow;
        private final JComboBox<AccessUi.Option> untilBeforeStep = new JComboBox<>();
        private final JComboBox<SetupAuthBinding> setupAuthBinding = new JComboBox<>(SetupAuthBinding.values());
        private final JComboBox<AccessUi.Option> setupAuthProfile;
        private final JComboBox<ScenarioPolicy> scenarioPolicy = new JComboBox<>(ScenarioPolicy.values());
        private final JComboBox<AccessUi.Option> scenarioInstance;
        private final JComboBox<TeardownMode> teardownMode = new JComboBox<>(TeardownMode.values());
        private final JComboBox<AccessUi.Option> teardownFlow;
        private final JComboBox<TeardownAuthBinding> teardownAuthBinding = new JComboBox<>(TeardownAuthBinding.values());
        private final JComboBox<AccessUi.Option> teardownAuthProfile;
        private final JCheckBox teardownRunOnSuccess = new JCheckBox("Run on success", true);
        private final JCheckBox teardownRunOnFailure = new JCheckBox("Run on failure");
        private final JCheckBox teardownRunOnSkipped = new JCheckBox("Run on skipped");
        private final PostChecksTablePanel postChecks;

        MatrixRowFormPanel(AccessUiController controller, MatrixRowFormModel model) {
            super(new BorderLayout(8, 8));
            this.flows = AccessUi.safeFlows(controller);
            MatrixRowFormModel initial = model == null
                    ? new MatrixRowFormModel("New Access Test", firstTemplateId(controller), firstAuthId(controller),
                    "", "", ExpectedResult.REVIEW, true)
                    : model;
            List<AccessUi.Option> authOptions = AccessUi.authProfileOptions(controller);
            List<AccessUi.Option> flowOptions = AccessUi.flowOptions(controller);
            name.setText(initial.name());
            targetType.setSelectedItem(initial.targetType());
            environment.setText(initial.environmentId());
            expected.setSelectedItem(initial.expected());
            enabled.setSelected(initial.enabled());
            template = AccessUi.combo(AccessUi.templateOptions(controller), null, initial.templateId());
            flowTarget = AccessUi.combo(AccessUi.flowTargetOptions(controller), null, initial.flowTargetId());
            auth = AccessUi.combo(authOptions, null, initial.targetAuthProfileId());
            data = AccessUi.combo(AccessUi.dataProfileOptions(controller), "", initial.dataProfileId());
            evaluationProfile = AccessUi.combo(AccessUi.evaluationProfileOptions(controller), "",
                    initial.evaluationProfileId());
            setupMode.setSelectedItem(initial.setupMode());
            setupFlow = AccessUi.combo(flowOptions, "", initial.setupFlowId());
            refreshUntilBeforeSteps(initial.untilBeforeStepId());
            setupFlow.addActionListener(event -> refreshUntilBeforeSteps(AccessUi.id(untilBeforeStep)));
            setupAuthBinding.setSelectedItem(initial.setupAuthBinding());
            setupAuthProfile = AccessUi.combo(authOptions, "", initial.setupAuthProfileId());
            scenarioPolicy.setSelectedItem(initial.scenarioPolicy());
            scenarioInstance = AccessUi.combo(AccessUi.scenarioOptions(controller), "", initial.scenarioInstanceId());
            teardownMode.setSelectedItem(initial.teardownMode());
            teardownFlow = AccessUi.combo(flowOptions, "", initial.teardownFlowId());
            teardownAuthBinding.setSelectedItem(initial.teardownAuthBinding());
            teardownAuthProfile = AccessUi.combo(authOptions, "", initial.teardownAuthProfileId());
            teardownRunOnSuccess.setSelected(initial.teardownRunOnSuccess());
            teardownRunOnFailure.setSelected(initial.teardownRunOnFailure());
            teardownRunOnSkipped.setSelected(initial.teardownRunOnSkipped());
            postChecks = new PostChecksTablePanel(controller, initial.postChecks());
            environment.setToolTipText("Optional environment id used to resolve env.* variables.");
            untilBeforeStep.setToolTipText("Setup runs the setup flow up to (not including) this step."
                    + " Simple linear flows only.");

            targetType.addActionListener(event -> updateTargetControls());

            JPanel enabledBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            enabledBox.add(enabled);
            add(AccessUi.grid(3, "Name", name, "Target type", targetType, "", enabledBox), BorderLayout.NORTH);
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("Target", top(AccessUi.grid(2,
                    "Template", template, "Flow target", flowTarget,
                    "Target auth", auth, "Data profile", data,
                    "Expected", expected, "Evaluation", evaluationProfile,
                    "Environment", environment)));
            tabs.addTab("Setup", top(AccessUi.grid(2,
                    "Mode", setupMode, "Scenario policy", scenarioPolicy,
                    "Setup flow", setupFlow, "Until before step", untilBeforeStep,
                    "Auth binding", setupAuthBinding, "Auth profile", setupAuthProfile,
                    "Scenario", scenarioInstance)));
            tabs.addTab("Post-checks", postChecks);
            JPanel runOn = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            runOn.add(teardownRunOnSuccess);
            runOn.add(teardownRunOnFailure);
            runOn.add(teardownRunOnSkipped);
            tabs.addTab("Teardown", top(AccessUi.grid(2,
                    "Mode", teardownMode, "Auth binding", teardownAuthBinding,
                    "Teardown flow", teardownFlow, "Auth profile", teardownAuthProfile,
                    null, runOn)));
            add(tabs, BorderLayout.CENTER);
            updateTargetControls();
        }

        MatrixRowFormModel toModel() {
            return new MatrixRowFormModel(
                    (AccessTargetType) targetType.getSelectedItem(),
                    AccessUi.id(flowTarget),
                    name.getText(),
                    AccessUi.id(template),
                    AccessUi.id(auth),
                    AccessUi.id(data),
                    environment.getText(),
                    (SetupMode) setupMode.getSelectedItem(),
                    AccessUi.id(setupFlow),
                    AccessUi.id(untilBeforeStep),
                    (SetupAuthBinding) setupAuthBinding.getSelectedItem(),
                    AccessUi.id(setupAuthProfile),
                    (ScenarioPolicy) scenarioPolicy.getSelectedItem(),
                    AccessUi.id(scenarioInstance),
                    (ExpectedResult) expected.getSelectedItem(),
                    AccessUi.id(evaluationProfile),
                    postChecks.postChecks(),
                    new TeardownConfig(
                            (TeardownMode) teardownMode.getSelectedItem(),
                            AccessUi.id(teardownFlow),
                            (TeardownAuthBinding) teardownAuthBinding.getSelectedItem(),
                            AccessUi.id(teardownAuthProfile),
                            teardownRunOnSuccess.isSelected(),
                            teardownRunOnFailure.isSelected(),
                            teardownRunOnSkipped.isSelected()),
                    enabled.isSelected());
        }

        private void refreshUntilBeforeSteps(String preferredStepId) {
            String flowId = AccessUi.id(setupFlow);
            FlowDefinition flow = flows.stream().filter(item -> item.id().equals(flowId)).findFirst().orElse(null);
            List<AccessUi.Option> steps = AccessUi.stepOptions(flow);
            // keep a dangling step only while the flow is unchanged/missing, so a flow switch resets it
            boolean keep = flow == null || steps.stream().anyMatch(option -> option.id().equals(preferredStepId));
            AccessUi.fill(untilBeforeStep, steps, "", keep ? preferredStepId : "");
        }

        private void updateTargetControls() {
            boolean flowRow = targetType.getSelectedItem() == AccessTargetType.FLOW_TARGET;
            template.setEnabled(!flowRow);
            flowTarget.setEnabled(flowRow);
        }

        private static JPanel top(JComponent content) {
            JPanel panel = new JPanel(new BorderLayout());
            panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
            panel.add(content, BorderLayout.NORTH);
            return panel;
        }

        private static String firstTemplateId(AccessUiController controller) {
            List<AccessRequestTemplate> templates = controller.templates();
            return templates.isEmpty() ? "" : templates.getFirst().id();
        }

        private static String firstAuthId(AccessUiController controller) {
            List<AuthProfile> profiles = controller.authProfiles();
            return profiles.isEmpty() ? "" : profiles.getFirst().id();
        }
    }

    private static final class PostChecksTablePanel extends JPanel {
        private static final int TEMPLATE = 2;
        private static final int AUTH_PROFILE = 4;
        private static final int DATA_PROFILE = 5;
        private static final int SCENARIO = 6;

        private final DefaultTableModel model;
        private final JTable table;
        private final List<AccessUi.Option> templates;
        private final List<AccessUi.Option> authProfiles;
        private final List<AccessUi.Option> dataProfiles;
        private final List<AccessUi.Option> scenarios;

        PostChecksTablePanel(AccessUiController controller, List<PostCheckRequest> initial) {
            super(new BorderLayout(6, 6));
            setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
            templates = AccessUi.templateOptions(controller);
            authProfiles = withBlank(AccessUi.authProfileOptions(controller));
            dataProfiles = withBlank(AccessUi.dataProfileOptions(controller));
            scenarios = withBlank(AccessUi.scenarioOptions(controller));
            model = new DefaultTableModel(new Object[]{
                    "Name", "Enabled", "Template", "Auth Binding", "Auth Profile", "Data Profile", "Scenario", "Assertions"}, 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return column != AUTH_PROFILE || fixedProfile(row);
                }

                @Override
                public void setValueAt(Object value, int row, int column) {
                    super.setValueAt(value, row, column);
                    // Only FIXED_PROFILE reads the auth profile; a stale one would be saved but never used.
                    if (column == 3 && !fixedProfile(row)) super.setValueAt(authProfiles.getFirst(), row, AUTH_PROFILE);
                }

                @Override
                public Class<?> getColumnClass(int columnIndex) {
                    return columnIndex == 1 ? Boolean.class : Object.class;
                }
            };
            table = new JTable(model);
            table.getColumnModel().getColumn(3)
                    .setCellEditor(new DefaultCellEditor(new JComboBox<>(PostCheckAuthBinding.values())));
            table.getColumnModel().getColumn(TEMPLATE).setCellEditor(optionEditor(templates));
            table.getColumnModel().getColumn(AUTH_PROFILE).setCellEditor(optionEditor(authProfiles));
            table.getColumnModel().getColumn(DATA_PROFILE).setCellEditor(optionEditor(dataProfiles));
            table.getColumnModel().getColumn(SCENARIO).setCellEditor(optionEditor(scenarios));
            ConditionalCells.install(table, AUTH_PROFILE, this::fixedProfile, null,
                    row -> "Auth profile used by FIXED_PROFILE");
            table.getColumnModel().getColumn(7).setPreferredWidth(220);
            table.getColumnModel().getColumn(7).setHeaderValue("Assertions (TYPE|expr|expected|negate; …)");
            RowActions.on(table)
                    .add("Add post-check", () -> model.addRow(new Object[]{
                            "Post-check", true, templates.isEmpty() ? AccessUi.optionFor(templates, "") : templates.getFirst(),
                            PostCheckAuthBinding.TARGET_ACTOR, authProfiles.getFirst(), dataProfiles.getFirst(),
                            scenarios.getFirst(), ""}))
                    .remove(() -> {
                        FormDialogs.commitEdits(table);
                        int row = table.getSelectedRow();
                        if (row >= 0) {
                            model.removeRow(table.convertRowIndexToModel(row));
                        }
                    })
                    .clearAll("post-checks", () -> {
                        FormDialogs.commitEdits(table);
                        model.setRowCount(0);
                    })
                    .install();
            JComponent view = EmptyHint.wrap(table, "No post-checks. Right-click to add one.");
            view.setPreferredSize(new Dimension(640, 180));
            add(view, BorderLayout.CENTER);
            setPostChecks(initial);
        }

        List<PostCheckRequest> postChecks() {
            FormDialogs.commitEdits(table);
            ArrayList<PostCheckRequest> postChecks = new ArrayList<>();
            for (int row = 0; row < model.getRowCount(); row++) {
                String name = valueAt(row, 0);
                String templateId = AccessUi.cellId(model.getValueAt(row, TEMPLATE));
                if (name.isBlank() && templateId.isBlank()) {
                    continue;
                }
                postChecks.add(new PostCheckRequest(
                        "post-check-" + (postChecks.size() + 1),
                        name.isBlank() ? "Post-check " + (postChecks.size() + 1) : name,
                        booleanAt(row, 1, true),
                        templateId,
                        AccessUi.cellId(model.getValueAt(row, AUTH_PROFILE)),
                        authBindingAt(row, 3),
                        AccessUi.cellId(model.getValueAt(row, DATA_PROFILE)),
                        AccessUi.cellId(model.getValueAt(row, SCENARIO)),
                        parseAssertions(valueAt(row, 7), postChecks.size() + 1)));
            }
            return List.copyOf(postChecks);
        }

        private static List<AccessUi.Option> withBlank(List<AccessUi.Option> options) {
            ArrayList<AccessUi.Option> withBlank = new ArrayList<>();
            withBlank.add(new AccessUi.Option("", ""));
            withBlank.addAll(options);
            return List.copyOf(withBlank);
        }

        private static DefaultCellEditor optionEditor(List<AccessUi.Option> options) {
            return new DefaultCellEditor(new JComboBox<>(options.toArray(AccessUi.Option[]::new)));
        }

        private void setPostChecks(List<PostCheckRequest> postChecks) {
            model.setRowCount(0);
            if (postChecks == null) {
                return;
            }
            for (PostCheckRequest postCheck : postChecks) {
                model.addRow(new Object[]{
                        postCheck.name(),
                        postCheck.enabled(),
                        AccessUi.optionFor(templates, postCheck.templateId()),
                        postCheck.authBinding(),
                        AccessUi.optionFor(authProfiles, postCheck.authProfileId()),
                        AccessUi.optionFor(dataProfiles, postCheck.dataProfileId()),
                        AccessUi.optionFor(scenarios, postCheck.scenarioInstanceId()),
                        assertionsText(postCheck.assertions())});
            }
        }

        private static List<PostCheckAssertion> parseAssertions(String text, int postCheckIndex) {
            if (text == null || text.isBlank()) {
                return List.of();
            }
            ArrayList<PostCheckAssertion> assertions = new ArrayList<>();
            for (String raw : text.split(";")) {
                String line = raw.strip();
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split("\\|", -1);
                PostCheckAssertionType type = PostCheckAssertionType.valueOf(parts[0].strip());
                String expression = part(parts, 1);
                String expected = part(parts, 2);
                boolean negate = Boolean.parseBoolean(part(parts, 3));
                assertions.add(new PostCheckAssertion(
                        "post-check-" + postCheckIndex + "-assert-" + (assertions.size() + 1),
                        type.name(),
                        true,
                        type,
                        expression,
                        expected,
                        negate));
            }
            return List.copyOf(assertions);
        }

        private static String assertionsText(List<PostCheckAssertion> assertions) {
            if (assertions == null || assertions.isEmpty()) {
                return "";
            }
            ArrayList<String> parts = new ArrayList<>();
            for (PostCheckAssertion assertion : assertions) {
                if (assertion.enabled()) {
                    parts.add(assertion.type().name() + "|" + assertion.expression()
                            + "|" + assertion.expectedValue() + "|" + assertion.negate());
                }
            }
            return String.join("; ", parts);
        }

        private static String part(String[] parts, int index) {
            return index < parts.length ? parts[index].strip() : "";
        }

        private String valueAt(int row, int column) {
            Object value = model.getValueAt(row, column);
            return value == null ? "" : value.toString().strip();
        }

        private boolean booleanAt(int row, int column, boolean defaultValue) {
            Object value = model.getValueAt(row, column);
            if (value instanceof Boolean bool) {
                return bool;
            }
            return value == null || value.toString().isBlank()
                    ? defaultValue
                    : Boolean.parseBoolean(value.toString());
        }

        private boolean fixedProfile(int row) {
            return authBindingAt(row, 3) == PostCheckAuthBinding.FIXED_PROFILE;
        }

        private PostCheckAuthBinding authBindingAt(int row, int column) {
            Object value = model.getValueAt(row, column);
            if (value instanceof PostCheckAuthBinding binding) {
                return binding;
            }
            try {
                return PostCheckAuthBinding.valueOf(Objects.requireNonNullElse(value, "").toString().strip());
            } catch (RuntimeException ignored) {
                return PostCheckAuthBinding.TARGET_ACTOR;
            }
        }
    }
}
