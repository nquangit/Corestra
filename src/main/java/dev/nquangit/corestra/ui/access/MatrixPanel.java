package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.util.Groups;
import dev.nquangit.corestra.ui.component.CheckList;
import dev.nquangit.corestra.ui.component.RowMore;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.auth.AuthProfile;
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
import dev.nquangit.corestra.access.race.RaceSendMode;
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
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.ui.component.ConditionalCells;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.InlineMessage;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.access.matrix.RunStatus;

import javax.swing.JButton;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.DefaultCellEditor;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class MatrixPanel extends JPanel implements AccessTabPanel {
    static final PipeRows.Format ASSERTIONS = PipeRows.Format.semicolons(
            PipeRows.Column.choice("Type", PostCheckAssertionType.class, "what the assertion checks"),
            PipeRows.Column.text("Expression", "JSON path, header name, or blank for status/body checks"),
            PipeRows.Column.text("Expected", "expected value"),
            PipeRows.Column.bool("Negate", "pass when the check does NOT hold"));

    private final AccessUiController controller;
    private final Runnable openResults;
    private final DefaultTableModel tableModel;
    private final JTable table;
    private final RowActions rowActions;
    private final JButton generateButton = StyledButton.neutral("Generate Matrix…");
    private final JButton runSelectedButton = StyledButton.neutral("Run selected");
    private final JButton startPlanButton = StyledButton.primary("▶ Start plan");
    private final JButton stopButton = StyledButton.neutral("Stop");
    private final JButton copySummaryButton = StyledButton.neutral("Copy summary");
    private final SegmentedControl<Boolean> mode = new SegmentedControl<Boolean>()
            .addSegment(Boolean.TRUE, "Dry run", "Render target, setup and post-check requests without sending HTTP")
            .addSegment(Boolean.FALSE, "Live", "Send the requests");
    /** What Start plan does now: how many rows it sends (or only renders) and a throttle that is not the default. */
    private final JLabel settingsLabel = new JLabel();
    private final JLabel progressLabel = new JLabel();
    private final UndoSlot removed = new UndoSlot();
    /** "throttled: N waiting" while a run waits for the per-host request throttle. */
    private final JLabel throttleLabel = new JLabel();
    private final javax.swing.Timer throttleTimer = new javax.swing.Timer(500, event -> showThrottle());
    private String lastSummaryText = "";
    // Set while that run goes on, null otherwise; only one at a time (see busy()).
    private SwingWorker<AccessPlanSummary, Void> planWorker;
    private SwingWorker<AccessTestResult, Void> selectedRunWorker;
    private SwingWorker<RaceRunResult, Void> raceWorker;
    /** What holds the run slot for another step, see {@link #claim}. */
    private String otherRun = "";
    private boolean stopping;

    MatrixPanel(AccessUiController controller) {
        this(controller, () -> { });
    }

    /** @param openResults shows the Results step (used by the "Open Results" action of run toasts) */
    MatrixPanel(AccessUiController controller, Runnable openResults) {
        super(new BorderLayout(8, 4));
        this.controller = controller;
        this.openResults = Objects.requireNonNull(openResults, "openResults");
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        mode.setSelected(Boolean.FALSE);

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
        table = EnumLabels.install(new JTable(tableModel));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(6).setCellRenderer(StatusPill.renderer(MatrixPanel::statusTone, EnumLabels::label));
        table.getColumnModel().getColumn(5).setMaxWidth(70);
        for (int column : new int[]{0, 1}) {
            table.getColumnModel().getColumn(column).setCellRenderer(AccessTables.cutText(true));
            table.getColumnModel().getColumn(column).setPreferredWidth(220);
        }
        for (int column : new int[]{2, 3}) table.getColumnModel().getColumn(column).setCellRenderer(AccessTables.cutText(false));
        table.getColumnModel().getColumn(4).setMaxWidth(100);
        int status = 0;
        for (RunStatus value : RunStatus.values()) {
            status = Math.max(status, new StatusPill(EnumLabels.label(value), Tone.MUTED).getPreferredSize().width);
        }
        table.getColumnModel().getColumn(6).setMinWidth(status + RowMore.ROOM + 14); // never cut, also beside the row's ⋯
        table.getColumnModel().getColumn(6).setMaxWidth(status + RowMore.ROOM + 50);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(7));
        rowActions = RowActions.on(table)
                .add("Add row…", whenIdle(() -> showEditor(null)))
                .edit("Edit…", whenIdle(() -> selectedTestCase().ifPresent(this::showEditor)))
                .item("Duplicate", whenIdle(() -> selectedTestCase().ifPresent(testCase -> AccessTables.duplicate(
                        table, 7, "Matrix row", () -> controller.duplicateTestCase(testCase.id()).id(), this::refresh))))
                .item("Suggest setup from flow…", whenIdle(() -> selectedTestCase().ifPresent(this::showSuggestSetupDialog))).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                .item("Run", whenIdle(() -> selectedTestCase().ifPresent(this::runSelected))).group(dev.nquangit.corestra.ui.component.MenuGroup.RUN)
                .item("Run race…", whenIdle(() -> selectedTestCase().ifPresent(this::showRaceDialog))).group(dev.nquangit.corestra.ui.component.MenuGroup.RUN)
                .remove("Delete", whenIdle(() -> selectedTestCase().ifPresent(this::deleteTestCase)))
                .undo(removed)
                .clearAll("Matrix rows", whenIdle(this::deleteAllTestCases))
                .install();

        JPanel center = new JPanel(new BorderLayout(0, 2));
        center.add(rowActions.headerBar("Matrix rows"), BorderLayout.NORTH);
        center.add(EmptyHint.wrap(table, "No Matrix rows. Each row runs one target as one actor.",
                EmptyHint.action("Generate Matrix…", whenIdle(this::showGenerateDialog)),
                EmptyHint.action("+ Add row", whenIdle(() -> showEditor(null)))), BorderLayout.CENTER);
        add(toolbar(), BorderLayout.NORTH);
        add(center, BorderLayout.CENTER);
        controller.latestPlanSummary().ifPresent(summary -> {
            lastSummaryText = summaryText(summary);
            copySummaryButton.setEnabled(true);
            progressLabel.setText(summary.stopped()
                    ? "Last plan stopped " + summary.attempted() + " / " + summary.total()
                    : "Last plan finished " + summary.attempted() + " / " + summary.total());
        });
        refresh();
    }

    static Tone statusTone(Object value) {
        if (!(value instanceof RunStatus status)) return Tone.MUTED;
        return switch (status) {
            case COMPLETED -> Tone.OK;
            case RUNNING -> Tone.INFO;
            case FAILED, INVALID -> Tone.BAD;
            case SKIPPED -> Tone.WARN;
            case PENDING -> Tone.MUTED;
        };
    }

    private JPanel toolbar() {
        copySummaryButton.setToolTipText("Copy the most recent plan summary.");
        updateRunState();
        generateButton.addActionListener(event -> showGenerateDialog());
        runSelectedButton.addActionListener(event -> selectedTestCase().ifPresentOrElse(this::runSelected,
                () -> Toast.info(this, "Select a Matrix row first.")));
        startPlanButton.addActionListener(event -> startPlan());
        copySummaryButton.addActionListener(event -> copySummary());
        stopButton.addActionListener(event -> {
            controller.requestStopPlan();
            progressLabel.setText("Stopping after current row...");
            stopping = true;
            updateRunState();
        });
        mode.addChangeListener(value -> showSettings());
        addHierarchyListener(event -> { // the throttle is set in the Project tab
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) showSettings();
        });
        for (JLabel label : List.of(progressLabel, settingsLabel)) label.setForeground(dev.nquangit.corestra.ui.component.UiPalette.muted());
        // Wraps: Stop must stay on screen beside a pinned drawer.
        JPanel panel = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(FlowLayout.LEFT, 6, 2));
        panel.add(startPlanButton);
        panel.add(stopButton);
        panel.add(mode);
        panel.add(runSelectedButton);
        panel.add(generateButton);
        panel.add(copySummaryButton);
        panel.add(settingsLabel);
        panel.add(progressLabel);
        panel.add(throttleLabel);
        return panel;
    }

    private void showSettings() {
        long enabled = controller.testCases().stream().filter(AccessTestCase::enabled).count();
        String rows = enabled + (enabled == 1 ? " enabled row" : " enabled rows");
        var throttle = controller.projectThrottle();
        settingsLabel.setText(enabled == 0 ? "No enabled rows" : dryRun() ? "Renders " + rows + ", sends nothing"
                : "Sends " + rows + (throttle.off() ? "" : " · " + throttle.describe()));
    }

    private boolean dryRun() {
        return Boolean.TRUE.equals(mode.getSelected());
    }

    private void runSelected(AccessTestCase testCase) {
        if (refuseWhileBusy()) return;
        String testCaseId = testCase.id();
        boolean dryRun = dryRun();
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
                    Toast.show(MatrixPanel.this, ResultsPanel.tone(result.verdict()),
                            testCase.name() + ": " + EnumLabels.label(result.verdict())
                                    + (result.reason().isBlank() ? "" : " · " + clip(result.reason())),
                            "Open Results", openResults);
                } catch (Exception exception) {
                    progressLabel.setText(dryRun ? "Selected dry run failed" : "Selected row failed");
                    Toast.error(MatrixPanel.this, "Run failed: " + rootMessage(exception));
                } finally {
                    selectedRunWorker = null;
                    updateRunState();
                    refresh();
                }
            }
        };
        updateRunState();
        selectedRunWorker.execute();
    }

    private static String clip(String text) {
        String line = text.replace('\n', ' ').strip();
        return line.length() > 80 ? line.substring(0, 79) + "…" : line;
    }

    private static String rootMessage(Exception exception) {
        Throwable current = exception;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.toString() : current.getMessage();
    }

    private void startPlan() {
        if (refuseWhileBusy()) return;
        AccessPlanRunConfig config = new AccessPlanRunConfig(
                RenderMode.STRICT,
                Map.of(),
                Map.of(),
                Map.of(),
                false,
                false,
                dryRun());
        AccessPlanPreview preview;
        try {
            preview = controller.previewPlan(config);
        } catch (RuntimeException exception) {
            Toast.error(this, "Plan preview failed: " + exception.getMessage());
            return;
        }
        PlanConfirmationPanel confirmed = confirmPlanStart(config, preview);
        if (confirmed == null) {
            return;
        }
        AccessPlanRunConfig runConfig = confirmed.throttle() == null ? config : new AccessPlanRunConfig(config.renderMode(),
                config.env(), config.scenario(), config.legacy(), config.stopOnFirstError(), config.includeDisabledRows(),
                config.dryRun(), confirmed.throttle());
        stopping = false;
        controller.clearPlanStop();
        progressLabel.setText("Starting...");
        planWorker = new SwingWorker<>() {
            @Override
            protected AccessPlanSummary doInBackground() {
                return controller.runPlan(runConfig, listener());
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
                    Toast.show(MatrixPanel.this, summary.suspicious() > 0 ? Tone.BAD
                                    : summary.error() + summary.failed() > 0 ? Tone.WARN : Tone.OK,
                            (summary.stopped() ? "Plan stopped: " : "Plan finished: ") + shortSummary(summary),
                            "Open Results", openResults);
                } catch (Exception exception) {
                    progressLabel.setText("Plan failed");
                    Toast.error(MatrixPanel.this, "Plan failed: " + rootMessage(exception));
                } finally {
                    planWorker = null;
                    updateRunState();
                    refresh();
                }
            }
        };
        updateRunState();
        planWorker.execute();
    }

    static String shortSummary(AccessPlanSummary summary) {
        StringBuilder text = new StringBuilder().append(summary.attempted()).append(" / ").append(summary.total())
                .append(" rows");
        if (summary.suspicious() > 0) text.append(" · ").append(summary.suspicious()).append(" suspicious");
        if (summary.review() > 0) text.append(" · ").append(summary.review()).append(" review");
        if (summary.error() + summary.failed() > 0) text.append(" · ").append(summary.error() + summary.failed()).append(" error");
        if (summary.ok() > 0) text.append(" · ").append(summary.ok()).append(" OK");
        return text.toString();
    }

    private PlanConfirmationPanel confirmPlanStart(AccessPlanRunConfig config, AccessPlanPreview preview) {
        int rows = preview.summary().enabledRows();
        String[] options = {(config.dryRun() ? "Render " : "Run ") + rows + (rows == 1 ? " row" : " rows"), "Cancel"};
        PlanConfirmationPanel panel = new PlanConfirmationPanel(preview, config.dryRun(),
                AccessUi.namesById(controller), controller.projectThrottle());
        while (MessageDialogs.showOptionDialog(this, panel, config.dryRun() ? "Confirm Dry Run" : "Confirm Access Plan",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]) == 0) {
            try {
                panel.throttle();
                return panel;
            } catch (IllegalArgumentException noNumber) { // never runs at another speed than the one typed
                MessageDialogs.showMessageDialog(this, noNumber.getMessage(), "Not started", JOptionPane.ERROR_MESSAGE);
            }
        }
        return null;
    }

    private void copySummary() {
        if (lastSummaryText.isBlank()) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(lastSummaryText), null);
        Toast.success(this, "Plan summary copied");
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
                SwingUtilities.invokeLater(() -> progressLabel.setText("Checking accounts, then " + totalRows + " row(s)…"));
            }

            @Override
            public void onActorsChecked(Map<String, String> unusableActors) {
                if (unusableActors.isEmpty()) {
                    return;
                }
                StringBuilder text = new StringBuilder(unusableActors.size()
                        + " actor(s) failed the pre-run check; their rows will not run:");
                unusableActors.forEach((name, problem) -> text.append("\n").append(name).append(": ").append(problem));
                SwingUtilities.invokeLater(() -> Toast.warn(MatrixPanel.this, text.toString()));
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

    /** Wraps a row action so it only says why it is refused while a plan, race or selected row runs. */
    private Runnable whenIdle(Runnable action) {
        return () -> {
            if (!refuseWhileBusy()) action.run();
        };
    }

    /**
     * Takes the one run slot for rows run outside this step (Retest, "Test as other actors"); returns why it is taken, or
     * "" when it is the caller's until {@link #release}. {@code running} says what runs, e.g. "A retest is running."
     */
    String claim(String running) {
        String busy = busy();
        if (busy.isEmpty()) {
            otherRun = running;
            updateRunState();
        }
        return busy;
    }

    void release() {
        otherRun = "";
        updateRunState();
    }

    /** What runs now and what to do about it, or "" when nothing does: the one source of every run button's state. */
    String busy() {
        return !otherRun.isEmpty() ? otherRun + " Wait until it finishes."
                : planWorker != null ? stopping ? "A plan is stopping after its current row." : "A plan is running. Press Stop or wait until it finishes."
                : raceWorker != null ? "A race is running. Wait until it finishes."
                : selectedRunWorker != null ? "A Matrix row is running. Wait until it finishes." : "";
    }

    private boolean refuseWhileBusy() {
        String busy = busy();
        if (!busy.isEmpty()) Toast.info(this, busy);
        return !busy.isEmpty();
    }

    private void showThrottle() {
        String status = !busy().isEmpty() ? controller.throttleStatus() : "";
        throttleLabel.setForeground(Tone.WARN.foreground()); // per update: follows theme changes
        throttleLabel.setText(status);
        throttleLabel.setVisible(!status.isEmpty());
    }

    /** Sets the whole toolbar from what really runs; call after a worker field or {@link #stopping} changed. */
    private void updateRunState() {
        String busy = busy();
        boolean idle = busy.isEmpty();
        if (idle) throttleTimer.stop(); else throttleTimer.start();
        showThrottle();
        generateButton.setEnabled(idle);
        generateButton.setToolTipText(idle ? "Generate disabled rows from templates, data profiles and actors; previewed first." : busy);
        runSelectedButton.setEnabled(idle);
        runSelectedButton.setToolTipText(idle ? "Run the selected row (right-click a row for race runs and more)." : busy);
        startPlanButton.setEnabled(idle);
        startPlanButton.setToolTipText(idle ? "Run all enabled rows sequentially; a summary is confirmed first." : busy);
        mode.setEnabled(idle);
        copySummaryButton.setEnabled(idle && !lastSummaryText.isBlank());
        startPlanButton.setVisible(planWorker == null); // Stop takes its place
        stopButton.setVisible(planWorker != null);
        stopButton.setEnabled(planWorker != null && !stopping);
        stopButton.setToolTipText(stopping ? "Stopping after the current row." : "Stop before the next row starts.");
    }

    private void showEditor(AccessTestCase existing) {
        MatrixRowFormPanel form = new MatrixRowFormPanel(controller, existing == null
                ? null
                : MatrixRowFormModel.from(existing));
        AccessDrawers.editor(this, existing == null ? "Add Matrix Row" : "Edit " + existing.name(), null,
                form.sections(), () -> existing == null ? java.util.Optional.empty() : controller.testCases().stream()
                        .filter(row -> row.id().equals(existing.id())).findFirst()
                        .map(row -> MatrixRowFormModel.from(row).toTestCase(row.id(), row.flowId(), row.targetStepId(),
                                RunStatus.PENDING, 0L)), // a run is no edit
                () -> controller.saveTestCase(existing == null ? "" : existing.id(), form.toModel()),
                this::refresh);
    }

    /** Generate Matrix as one drawer: Options → Preview → Done. Nothing is stored before "Add selected rows". */
    private void showGenerateDialog() {
        boolean[] changed = {false};
        MatrixGenerationOptionsPanel options = new MatrixGenerationOptionsPanel(controller, () -> changed[0] = true);
        CardLayout cards = new CardLayout();
        JPanel body = new JPanel(cards);
        WrappedText info = new WrappedText(" ", 520);
        JPanel optionsPage = new JPanel(new BorderLayout(0, 8));
        optionsPage.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        optionsPage.add(options, BorderLayout.CENTER);
        optionsPage.add(info, BorderLayout.SOUTH);
        WrappedText done = new WrappedText(" ", 520);
        JPanel donePage = new JPanel(new BorderLayout());
        donePage.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        donePage.add(done, BorderLayout.NORTH);
        body.add(optionsPage, "options");
        body.add(donePage, "done");
        JLabel step = new JLabel("Step 1 of 3 · Options");
        step.setForeground(dev.nquangit.corestra.ui.component.UiPalette.muted());
        JLabel error = AccessDrawers.errorLabel();
        JButton back = StyledButton.neutral("‹ Back");
        JButton next = StyledButton.primary("Preview ›");
        back.setVisible(false);
        MatrixGenerationPreviewPanel[] preview = new MatrixGenerationPreviewPanel[1];
        int[] page = {0};
        Drawer.Handle[] handle = new Drawer.Handle[1];
        back.addActionListener(event -> {
            page[0] = 0;
            cards.show(body, "options");
            step.setText("Step 1 of 3 · Options");
            next.setText("Preview ›");
            back.setVisible(false);
            error.setText("");
        });
        next.addActionListener(event -> {
            error.setText("");
            try {
                if (page[0] == 0) {
                    MatrixGenerationResult generated = controller.generateMatrix(options.toRequest());
                    if (generated.empty()) {
                        info.setText("Nothing to generate.\n" + generationSummary(generated));
                        info.revalidate();
                        return;
                    }
                    if (preview[0] != null) body.remove(preview[0]);
                    preview[0] = new MatrixGenerationPreviewPanel(controller, generated);
                    preview[0].setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
                    body.add(preview[0], "preview");
                    cards.show(body, "preview");
                    page[0] = 1;
                    step.setText("Step 2 of 3 · Preview " + generated.generatedRows().size() + " row(s)");
                    next.setText("Add selected rows");
                    back.setVisible(true);
                } else if (page[0] == 1) {
                    MatrixGenerationResult saved = controller.saveGeneratedMatrixRows(preview[0].selectedRows());
                    refresh();
                    done.setText(generationSummary(saved));
                    cards.show(body, "done");
                    page[0] = 2;
                    step.setText("Step 3 of 3 · Done");
                    next.setText("Done");
                    back.setVisible(false);
                    Toast.success(this, "Added " + saved.rows().size() + " disabled Matrix row(s)");
                } else if (handle[0] != null) {
                    handle[0].dispose();
                }
            } catch (RuntimeException exception) {
                error.setText(clip(AccessDrawers.rootMessage(exception)));
                error.setToolTipText(Tooltips.text(AccessDrawers.rootMessage(exception)));
            }
        });
        AccessDrawers.watchChanges(options, () -> changed[0] = true);
        handle[0] = Drawer.open(this, new Drawer.Spec("Generate Matrix")
                .header(step)
                .body(body)
                .draft("access.generate", () -> page[0] == 1 || page[0] == 0 && changed[0], "Discard these options and the preview? No row was added.")
                .footerText("Rows are created disabled; no HTTP is sent")
                .footerButtons(error, back, next));
    }

    /** Race run in a drawer: options → (live) confirmation → result. Results also appear in the Results step. */
    private void showRaceDialog(AccessTestCase testCase) {
        if (testCase.targetType() == AccessTargetType.FLOW_TARGET) {
            Toast.info(this, "Race runs currently support request-template targets only.");
            return;
        }
        RaceOptionsPanel options = new RaceOptionsPanel(testCase, templateFor(testCase)
                .map(template -> template.operationMetadata().consumable()
                        || template.operationMetadata().operationType()
                        == dev.nquangit.corestra.access.template.OperationType.CONSUMABLE)
                .orElse(false));
        CardLayout cards = new CardLayout();
        JPanel body = new JPanel(cards);
        JPanel optionsPage = new JPanel(new BorderLayout());
        optionsPage.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        optionsPage.add(Section.of("Race options", "Race runs are never automatic. Live runs are confirmed"
                + " first and use conservative caps.", options), BorderLayout.NORTH);
        JTextArea warning = new JTextArea(10, 60);
        warning.setEditable(false);
        warning.setLineWrap(true);
        warning.setWrapStyleWord(true);
        JPanel confirmPage = new JPanel(new BorderLayout());
        confirmPage.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        confirmPage.add(Section.of("Confirm live race", "Use only in authorized testing environments.",
                new JScrollPane(warning)), BorderLayout.CENTER);
        body.add(optionsPage, "options");
        body.add(confirmPage, "confirm");
        JLabel error = AccessDrawers.errorLabel();
        JButton back = StyledButton.neutral("‹ Back");
        JButton run = StyledButton.primary("Run race");
        back.setVisible(false);
        RaceRunConfig[] confirmed = new RaceRunConfig[1];
        Drawer.Handle[] handle = new Drawer.Handle[1];
        boolean[] finished = {false};
        back.addActionListener(event -> {
            confirmed[0] = null;
            cards.show(body, "options");
            run.setText("Run race");
            back.setVisible(false);
        });
        run.addActionListener(event -> {
            error.setText("");
            if (finished[0]) {
                if (handle[0] != null) handle[0].dispose();
                return;
            }
            String busy = busy();
            if (!busy.isEmpty()) { // this drawer may have been open or set aside since before that run started
                error.setText(busy);
                error.setToolTipText(busy);
                return;
            }
            RaceRunConfig config = confirmed[0];
            if (config == null) {
                try {
                    config = options.toConfig(testCase.id());
                } catch (RuntimeException exception) {
                    error.setText(clip(AccessDrawers.rootMessage(exception)));
                    return;
                }
                if (!config.dryRun()) {
                    confirmed[0] = config;
                    warning.setText(raceConfirmationText(testCase, config));
                    warning.setCaretPosition(0);
                    cards.show(body, "confirm");
                    run.setText("Send " + config.totalTargetRequests() + " requests");
                    back.setVisible(true);
                    return;
                }
            }
            RaceRunConfig toRun = config;
            run.setEnabled(false);
            back.setVisible(false);
            run.setText(toRun.dryRun() ? "Rendering…" : "Running…");
            progressLabel.setText(toRun.dryRun() ? "Rendering race..." : "Running race...");
            raceWorker = new SwingWorker<>() {
                @Override
                protected RaceRunResult doInBackground() {
                    return controller.runRace(toRun);
                }

                @Override
                protected void done() {
                    raceWorker = null;
                    updateRunState();
                    run.setEnabled(true);
                    try {
                        RaceRunResult result = get();
                        progressLabel.setText("Race finished");
                        refresh();
                        RaceResultPanel resultPanel = new RaceResultPanel(result);
                        resultPanel.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
                        body.add(resultPanel, "result");
                        cards.show(body, "result");
                        finished[0] = true;
                        run.setText("Done");
                        Toast.show(MatrixPanel.this, Tone.INFO, "Race finished: " + EnumLabels.label(result.status()),
                                "Open Results", openResults);
                    } catch (Exception exception) {
                        progressLabel.setText("Race failed");
                        refresh();
                        run.setText("Run race");
                        confirmed[0] = null;
                        cards.show(body, "options");
                        error.setText(clip(rootMessage(exception)));
                        error.setToolTipText(Tooltips.text(rootMessage(exception)));
                    }
                }
            };
            updateRunState();
            raceWorker.execute();
        });
        boolean[] changed = {false};
        AccessDrawers.watchChanges(options, () -> changed[0] = true);
        handle[0] = Drawer.open(this, new Drawer.Spec("Run race · " + testCase.name())
                .body(body)
                .draft("access.race", () -> !finished[0] && (changed[0] || !run.isEnabled()),
                        "Close this race? Its options are lost; a race already running goes on and its result lands in Results.")
                .width(0.6, 420, 1000)
                .footerText("Dry runs send no HTTP")
                .footerButtons(error, back, run));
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
            Toast.info(this, "No flows are available.");
            return;
        }
        SetupSuggestionOptionsPanel options = new SetupSuggestionOptionsPanel(controller, testCase);
        JPanel page = new JPanel(new BorderLayout());
        page.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        page.add(options, BorderLayout.NORTH);
        AccessDrawers.action(this, "Suggest Setup · " + testCase.name(), page, List.of(), "Suggest…", () -> {
            SetupSuggestionResult suggestion = controller.suggestSetupFromFlow(
                    options.flowId(),
                    options.stepId(),
                    RenderMode.STRICT);
            SetupSuggestionDetailsPanel details = new SetupSuggestionDetailsPanel(suggestion,
                    AccessUi.namesById(controller));
            String[] choices = suggestion.success() ? new String[]{"Apply setup", "Cancel"} : new String[]{"Close"};
            int picked = MessageDialogs.showOptionDialog(this, details,
                    suggestion.success() ? "Apply Setup Suggestion" : "Setup Suggestion",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
            if (suggestion.success() && picked == 0) {
                controller.applySetupSuggestion(testCase.id(), suggestion);
                return "Setup applied to \"" + testCase.name() + "\"";
            }
            return null;
        }, this::refresh);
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
        private final JCheckBox throttleOverride = new JCheckBox("Throttle this run differently");
        private final javax.swing.JSpinner concurrent;
        private final javax.swing.JSpinner delay;

        /** The run's throttle when overridden, else null (project setting). */
        dev.nquangit.corestra.http.ThrottleLimits throttle() {
            return !throttleOverride.isSelected() ? null : new dev.nquangit.corestra.http.ThrottleLimits(
                    AccessUi.number(concurrent, "Max concurrent per host").intValue(), AccessUi.number(delay, "Delay (ms)").longValue());
        }

        PlanConfirmationPanel(AccessPlanPreview preview, boolean dryRun, Map<String, String> names,
                              dev.nquangit.corestra.http.ThrottleLimits project) {
            super(new BorderLayout(8, 8));
            concurrent = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(project.maxConcurrent(), 0,
                    dev.nquangit.corestra.http.ThrottleLimits.MAX_CONCURRENT, 1));
            delay = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel((int) project.minDelayMillis(), 0,
                    (int) dev.nquangit.corestra.http.ThrottleLimits.MAX_DELAY_MILLIS, 50));
            dev.nquangit.corestra.ui.component.NumberField.keepsTyped(concurrent);
            dev.nquangit.corestra.ui.component.NumberField.keepsTyped(delay);
            concurrent.setEnabled(false);
            delay.setEnabled(false);
            throttleOverride.setToolTipText("Project throttle: " + project.describe() + " (Project > Sending & evidence)");
            throttleOverride.addActionListener(e -> {
                concurrent.setEnabled(throttleOverride.isSelected());
                delay.setEnabled(throttleOverride.isSelected());
            });
            if (!dryRun) {
                JPanel throttleRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
                throttleRow.add(throttleOverride);
                throttleRow.add(new JLabel("Max concurrent per host"));
                throttleRow.add(concurrent);
                throttleRow.add(new JLabel("Delay (ms)"));
                throttleRow.add(delay);
                add(throttleRow, BorderLayout.SOUTH);
            }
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
            JTable diagnostics = AccessTables.table(model, null);
            diagnostics.getColumnModel().getColumn(0).setPreferredWidth(190);
            diagnostics.getColumnModel().getColumn(1).setMaxWidth(90);
            diagnostics.getColumnModel().getColumn(2).setMaxWidth(110);
            diagnostics.getColumnModel().getColumn(3).setPreferredWidth(260);
            diagnostics.getColumnModel().getColumn(0).setCellRenderer(AccessTables.cutText(true));
            diagnostics.getColumnModel().getColumn(3).setCellRenderer(AccessTables.cutText(false));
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
        Deletions.delete(table, 7, removed, controller, List.of(testCase), this::refresh);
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
        Map<String, String> names = AccessUi.namesById(controller);
        List<Object[]> rows = new ArrayList<>();
        for (AccessTestCase testCase : controller.testCases()) {
            rows.add(new Object[]{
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
        }
        AccessTables.sync(tableModel, 7, rows);
        showSettings();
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
        private final JComboBox<RaceScenarioMode> scenarioMode = EnumLabels.combo(RaceScenarioMode.values());
        private final JComboBox<RaceAuthMode> authMode = EnumLabels.combo(RaceAuthMode.values());
        private final JComboBox<RaceSendMode> sendMode = EnumLabels.combo(RaceSendMode.values());
        private final JLabel total = new JLabel();
        private final JCheckBox limitSuccesses = new JCheckBox("At most");
        private final JSpinner maxSuccesses = new JSpinner(new SpinnerNumberModel(1, 0,
                RaceRunConfig.MAX_CONCURRENCY * RaceRunConfig.MAX_ITERATIONS, 1));

        RaceOptionsPanel(AccessTestCase testCase) {
            this(testCase, false);
        }

        /** @param oneTimeUse target is consumable: start with "at most 1 success" ticked */
        RaceOptionsPanel(AccessTestCase testCase, boolean oneTimeUse) {
            super(new BorderLayout(8, 8));
            List.of(concurrency, iterations, maxSuccesses).forEach(dev.nquangit.corestra.ui.component.NumberField::keepsTyped);
            limitSuccesses.setSelected(oneTimeUse);
            maxSuccesses.setEnabled(oneTimeUse);
            limitSuccesses.addActionListener(event -> maxSuccesses.setEnabled(limitSuccesses.isSelected()));
            limitSuccesses.setToolTipText("The race is Suspicious when more requests go through than this: a 2xx response, or what your answer rule for the host calls accepted "
                    + "(e.g. 1 for a one-time coupon), whatever each response's own verdict says");
            JPanel limit = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            limit.add(limitSuccesses);
            limit.add(maxSuccesses);
            limit.add(new JLabel("successful request(s)"));
            scenarioMode.setSelectedItem(RaceScenarioMode.REUSE_SINGLE_SCENARIO);
            authMode.setSelectedItem(RaceAuthMode.ENSURE_AUTH_BEFORE_GATE);
            sendMode.setSelectedItem(RaceSendMode.SINGLE_PACKET);
            sendMode.setToolTipText("Single packet: each iteration goes out as one parallel batch through Burp "
                    + "(single-packet attack on HTTP/2); used when all requests go to one host and the start is "
                    + "synchronized, otherwise threads. Threads: one thread per worker released by a start gate");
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
                    "Scenario mode", scenarioMode, "Auth mode", authMode,
                    "Send", sendMode, "", new JLabel()), BorderLayout.NORTH);
            add(checks, BorderLayout.CENTER);
            add(limit, BorderLayout.SOUTH);
            setToolTipText("Race runs are never automatic. Live runs need a second confirmation and use conservative caps.");
            refreshTotal();
        }

        RaceRunConfig toConfig(String testCaseId) {
            return new RaceRunConfig(
                    testCaseId,
                    AccessUi.number(concurrency, "Concurrency").intValue(),
                    AccessUi.number(iterations, "Iterations").intValue(),
                    synchronize.isSelected(),
                    0L,
                    0L,
                    RaceRunConfig.DEFAULT_PREPARATION_TIMEOUT_MILLIS,
                    (RaceScenarioMode) scenarioMode.getSelectedItem(),
                    (RaceAuthMode) authMode.getSelectedItem(),
                    dryRun.isSelected(),
                    postChecks.isSelected(),
                    teardown.isSelected(),
                    false).withMaxSuccesses(limitSuccesses.isSelected()
                    ? AccessUi.number(maxSuccesses, "At most").intValue() : RaceRunConfig.NO_SUCCESS_LIMIT)
                    .withSendMode((RaceSendMode) sendMode.getSelectedItem());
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
                        worker.workerIndex() + 1,
                        worker.iteration(),
                        worker.statusCode(),
                        worker.verdict(),
                        Math.max(0L, worker.finishedAtEpochMillis() - worker.releasedAtEpochMillis()),
                        worker.reason()});
            }
            JTable table = EnumLabels.install(new JTable(model));
            table.getColumn("Reason").setCellRenderer(AccessTables.cutText(false));
            table.setFillsViewportHeight(true);
            add(summary, BorderLayout.NORTH);
            add(new JScrollPane(table), BorderLayout.CENTER);
        }

        private static String summary(RaceRunResult result) {
            StringBuilder text = new StringBuilder();
            text.append("Status: ").append(EnumLabels.label(result.status())).append('\n');
            if (!result.resultId().isBlank()) {
                text.append("Verdict: ").append(EnumLabels.label(result.verdict()))
                        .append(" (saved as one result with every worker's request and response)").append('\n');
            }
            text.append("Concurrency: ").append(result.concurrency()).append('\n');
            text.append("Iterations: ").append(result.iterations()).append('\n');
            text.append("2xx: ").append(result.twoXxCount())
                    .append("   4xx: ").append(result.fourXxCount())
                    .append("   5xx: ").append(result.fiveXxCount()).append('\n');
            if (result.workerResults().stream().anyMatch(worker -> worker.answer().isPresent())) {
                text.append("Accepted by the answer rule: ")
                        .append(result.workerResults().stream().filter(dev.nquangit.corestra.access.race.RaceWorkerResult::accepted).count()).append('\n');
            }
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
                EnumLabels.combo(MatrixGenerationStrategy.values());
        private final JComboBox<ExpectedResult> adminExpected =
                EnumLabels.combo(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.ALLOW});
        private final JComboBox<ExpectedResult> roleEscalationExpected =
                EnumLabels.combo(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.DENY});
        private final JComboBox<ExpectedResult> crossTenantExpected =
                EnumLabels.combo(new ExpectedResult[]{ExpectedResult.DENY, ExpectedResult.REVIEW});
        private final JComboBox<ExpectedResult> crossBranchExpected =
                EnumLabels.combo(new ExpectedResult[]{ExpectedResult.DENY, ExpectedResult.REVIEW});
        private final JComboBox<ExpectedResult> makerSelfExpected =
                EnumLabels.combo(new ExpectedResult[]{ExpectedResult.DENY, ExpectedResult.REVIEW});
        private final JComboBox<ExpectedResult> checkerApprovalExpected =
                EnumLabels.combo(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.ALLOW, ExpectedResult.DENY});
        private final JComboBox<ExpectedResult> defaultReviewExpected =
                EnumLabels.combo(new ExpectedResult[]{ExpectedResult.REVIEW, ExpectedResult.DENY, ExpectedResult.ALLOW});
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
        private final CheckList<AccessUi.Option> templates;
        private final CheckList<AccessUi.Option> dataProfiles;
        private final CheckList<AccessUi.Option> authProfiles;

        MatrixGenerationOptionsPanel(AccessUiController controller, Runnable picked) {
            super(new BorderLayout(8, 8));
            List<AccessUi.Option> all = AccessUi.templateOptions(controller);
            templates = new CheckList<>(all, all, AccessUi.Option::label, ticked -> picked.run());
            all = AccessUi.dataProfileOptions(controller);
            dataProfiles = new CheckList<>(all, all, option -> controller.dataProfile(option.id())
                    .map(data -> Groups.below(data.name(), controller.group(data), option.label())).orElse(option.label()),
                    option -> controller.dataProfile(option.id()).map(controller::group).orElse(""), ticked -> picked.run());
            Set<String> anonymous = controller.authProfiles().stream().filter(AuthProfile::anonymous)
                    .map(AuthProfile::id).collect(java.util.stream.Collectors.toSet());
            all = AccessUi.authProfileOptions(controller);
            authProfiles = new CheckList<>(all, all.stream().filter(option -> !anonymous.contains(option.id())).toList(), // Anonymous ones only when picked
                    option -> controller.authProfile(option.id())
                    .map(profile -> Groups.below(profile.name(), profile.group(), option.label())).orElse(option.label()),
                    option -> controller.authProfile(option.id()).map(AuthProfile::group).orElse(""), ticked -> picked.run());

            JPanel expected = AccessUi.grid(4,
                    "Admin", adminExpected, "Role escalation", roleEscalationExpected,
                    "Cross tenant", crossTenantExpected, "Cross branch", crossBranchExpected,
                    "Maker self", makerSelfExpected, "Checker approval", checkerApprovalExpected,
                    "Default review", defaultReviewExpected);
            JPanel keys = AccessUi.grid(4,
                    "Tenant key", tenantKey, "Branch key", branchKey,
                    "Maker role", makerRole, "Checker role", checkerRole,
                    "Admin role", adminRole);
            JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            filters.add(sameRoleOnly);
            filters.add(sameTenantOnly);
            filters.add(sameBranchOnly);
            filters.add(includeCrossTenant);
            filters.add(includeCrossBranch);

            JPanel lists = new JPanel(new GridLayout(1, 3, 6, 6));
            lists.add(labeled("Templates", templates));
            lists.add(labeled("Data Profiles", dataProfiles));
            lists.add(labeled("Auth Profiles", authProfiles));

            strategy.addActionListener(event -> updateStrategyDefaults());
            updateStrategyDefaults();

            add(Section.stack(
                    Section.of("Strategy", null, AccessUi.grid(1, "Strategy", strategy)),
                    Section.of("Inputs", "Rows are generated for the selected templates, data profiles and actors.", lists),
                    Section.of("Expected result", null, expected),
                    Section.of("Keys and roles", null, keys),
                    Section.of("Pairs", null, filters)), BorderLayout.CENTER);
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

        private static JPanel labeled(String label, CheckList<AccessUi.Option> list) {
            JPanel panel = new JPanel(new BorderLayout(4, 4));
            panel.add(new JLabel(label), BorderLayout.NORTH);
            panel.add(list, BorderLayout.CENTER);
            return panel;
        }

        private static Set<String> selectedIds(CheckList<AccessUi.Option> list) {
            return list.ticked().stream().map(AccessUi.Option::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
    }

    private static final class MatrixGenerationPreviewPanel extends JPanel {
        private final AccessUiController controller;
        private final List<GeneratedMatrixRow> rows;
        private final DefaultTableModel model;

        MatrixGenerationPreviewPanel(AccessUiController controller, MatrixGenerationResult generated) {
            super(new BorderLayout(8, 8));
            this.controller = controller;
            this.rows = generated.generatedRows();
            if (!generated.warnings().isEmpty()) {
                Map<String, String> names = AccessUi.namesById(controller);
                InlineMessage warning = new InlineMessage(UiPalette.Tone.WARN, generated.warnings().stream()
                        .map(text -> AccessUi.humanize(text, names)).collect(java.util.stream.Collectors.joining("\n")));
                warning.setName("matrixPreviewWarning");
                add(warning, BorderLayout.NORTH);
            }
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
            JTable previewTable = EnumLabels.install(new JTable(model));
            previewTable.setFillsViewportHeight(true);
            previewTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            previewTable.getColumnModel().getColumn(5)
                    .setCellEditor(new DefaultCellEditor(EnumLabels.combo(ExpectedResult.values())));
            AccessTables.widths(previewTable, 40, 190, 110, 150, 110, 70, 90, 150, 80, 60);
            for (int column : new int[]{1, 2, 3, 4, 7}) {
                previewTable.getColumnModel().getColumn(column).setCellRenderer(AccessTables.cutText(false));
            }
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
            return controller.authProfile(id).map(AuthProfile::label).orElse(AccessUi.MISSING);
        }

        private String dataName(String id) {
            return id == null || id.isBlank() ? "" : controller.dataProfile(id).map(controller::label).orElse(AccessUi.MISSING);
        }
    }

    private static final class MatrixRowFormPanel extends JPanel {
        private final List<FlowDefinition> flows;
        private final JTextField name = new JTextField(24);
        private final JComboBox<AccessTargetType> targetType = EnumLabels.combo(AccessTargetType.values());
        private final JComboBox<AccessUi.Option> template;
        private final JComboBox<AccessUi.Option> flowTarget;
        private final JComboBox<AccessUi.Option> auth;
        private final JComboBox<AccessUi.Option> data;
        private final JTextField environment = new JTextField(12);
        private final JComboBox<ExpectedResult> expected = EnumLabels.combo(ExpectedResult.values());
        private final JComboBox<AccessUi.Option> evaluationProfile;
        private final JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", true);
        private final JComboBox<SetupMode> setupMode = EnumLabels.combo(SetupMode.values());
        private final JComboBox<AccessUi.Option> setupFlow;
        private final JComboBox<AccessUi.Option> untilBeforeStep = new JComboBox<>();
        private final JComboBox<SetupAuthBinding> setupAuthBinding = EnumLabels.combo(SetupAuthBinding.values());
        private final JComboBox<AccessUi.Option> setupAuthProfile;
        private final JComboBox<ScenarioPolicy> scenarioPolicy = EnumLabels.combo(ScenarioPolicy.values());
        private final JComboBox<AccessUi.Option> scenarioInstance;
        private final JComboBox<TeardownMode> teardownMode = EnumLabels.combo(TeardownMode.values());
        private final JComboBox<AccessUi.Option> teardownFlow;
        private final JComboBox<TeardownAuthBinding> teardownAuthBinding = EnumLabels.combo(TeardownAuthBinding.values());
        private final JComboBox<AccessUi.Option> teardownAuthProfile;
        private final JCheckBox teardownRunOnSuccess = new dev.nquangit.corestra.ui.component.SwitchBox("Run on success", true);
        private final JCheckBox teardownRunOnFailure = new dev.nquangit.corestra.ui.component.SwitchBox("Run on failure");
        private final JCheckBox teardownRunOnSkipped = new dev.nquangit.corestra.ui.component.SwitchBox("Run on skipped");
        private final PostChecksTablePanel postChecks;
        private final JComponent setupPage;
        private final JComponent teardownPage;

        MatrixRowFormPanel(AccessUiController controller, MatrixRowFormModel model) {
            super(new BorderLayout(8, 8));
            this.flows = AccessUi.safeFlows(controller);
            MatrixRowFormModel initial = model == null
                    ? new MatrixRowFormModel("New Access Test", firstTemplateId(controller), firstAuthId(controller),
                    "", "", ExpectedResult.REVIEW, true)
                    : model;
            List<AccessUi.Option> authOptions = AccessUi.authProfileOptions(controller, initial.targetAuthProfileId(),
                    initial.setupAuthProfileId(), initial.teardownAuthProfileId());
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
            untilBeforeStep.setToolTipText(Tooltips.text("Setup runs the setup flow up to (not including) this step."
                    + " Simple linear flows only."));

            targetType.addActionListener(event -> updateTargetControls());

            JPanel enabledBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            enabledBox.add(enabled);
            add(top(Section.stack(
                    Section.of("Row", null, AccessUi.grid(3, "Name", name, "Target type", targetType, "", enabledBox)),
                    Section.of("Target", "Which request runs, as which actor, and what the response should show.",
                            AccessUi.grid(2,
                                    "Template", template, "Flow target", flowTarget,
                                    "Target auth", auth, "Data profile", data,
                                    "Expected", expected, "Evaluation", evaluationProfile,
                                    "Environment", environment)))), BorderLayout.CENTER);
            setupPage = top(Section.of("Setup", "Runs a flow before the target, for example to create the object"
                    + " under test.", AccessUi.grid(2,
                    "Mode", setupMode, "Scenario policy", scenarioPolicy,
                    "Setup flow", setupFlow, "Until before step", untilBeforeStep,
                    "Auth binding", setupAuthBinding, "Auth profile", setupAuthProfile,
                    "Scenario", scenarioInstance)));
            JPanel runOn = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            runOn.add(teardownRunOnSuccess);
            runOn.add(teardownRunOnFailure);
            runOn.add(teardownRunOnSkipped);
            teardownPage = top(Section.of("Teardown", "Runs a flow after the target to clean up.", AccessUi.grid(2,
                    "Mode", teardownMode, "Auth binding", teardownAuthBinding,
                    "Teardown flow", teardownFlow, "Auth profile", teardownAuthProfile,
                    null, runOn)));
            updateTargetControls();
        }

        /** Drawer pages: this panel is the Target page. */
        List<Drawer.Section> sections() {
            return List.of(
                    new Drawer.Section("Target", null, this),
                    new Drawer.Section("Setup", () -> setupMode.getSelectedItem() == SetupMode.NONE ? null : "on", setupPage),
                    new Drawer.Section("Post-checks", () -> postChecks.count() == 0 ? null
                            : String.valueOf(postChecks.count()), postChecks),
                    new Drawer.Section("Teardown", () -> teardownMode.getSelectedItem() == TeardownMode.NONE ? null : "on",
                            teardownPage));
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
            panel.setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 12));
            panel.add(content, BorderLayout.NORTH);
            return panel;
        }

        private static String firstTemplateId(AccessUiController controller) {
            List<AccessRequestTemplate> templates = controller.templates();
            return templates.isEmpty() ? "" : templates.getFirst().id();
        }

        private static String firstAuthId(AccessUiController controller) {
            List<AuthProfile> profiles = controller.activeAuthProfiles();
            return profiles.isEmpty() ? "" : profiles.getFirst().id();
        }
    }

    static List<PostCheckAssertion> parseAssertions(String text, int postCheckIndex) {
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

    static String assertionsText(List<PostCheckAssertion> assertions) {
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

    /** Post-check requests; the selected one's assertions are edited in a structured table below. */
    private static final class PostChecksTablePanel extends JPanel {
        private static final int TEMPLATE = 2;
        private static final int AUTH_PROFILE = 4;
        private static final int DATA_PROFILE = 5;
        private static final int SCENARIO = 6;
        private static final int ASSERTIONS_COLUMN = 7;

        private final DefaultTableModel model;
        private final JTable table;
        private final List<AccessUi.Option> templates;
        private final List<AccessUi.Option> authProfiles;
        private final List<AccessUi.Option> dataProfiles;
        private final List<AccessUi.Option> scenarios;
        private final PipeRowsEditor assertions = new PipeRowsEditor(ASSERTIONS, "No assertions: the post-check only"
                + " records the response.");
        private final JComponent assertionsSection;
        private int boundRow = -1;
        private boolean binding;

        PostChecksTablePanel(AccessUiController controller, List<PostCheckRequest> initial) {
            super(new BorderLayout(6, 6));
            setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 12));
            templates = AccessUi.templateOptions(controller);
            authProfiles = withBlank(AccessUi.authProfileOptions(controller, initial == null ? new String[0]
                    : initial.stream().map(PostCheckRequest::authProfileId).toArray(String[]::new)));
            dataProfiles = withBlank(AccessUi.dataProfileOptions(controller));
            scenarios = withBlank(AccessUi.scenarioOptions(controller));
            model = new DefaultTableModel(new Object[]{
                    "Name", "Enabled", "Template", "Auth Binding", "Auth Profile", "Data Profile", "Scenario", "Assertions"}, 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return column != ASSERTIONS_COLUMN && (column != AUTH_PROFILE || fixedProfile(row));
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
            table = EnumLabels.install(new JTable(model));
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            table.getColumnModel().getColumn(3)
                    .setCellEditor(new DefaultCellEditor(EnumLabels.combo(PostCheckAuthBinding.values())));
            table.getColumnModel().getColumn(TEMPLATE).setCellEditor(optionEditor(templates));
            table.getColumnModel().getColumn(AUTH_PROFILE).setCellEditor(optionEditor(authProfiles));
            table.getColumnModel().getColumn(DATA_PROFILE).setCellEditor(optionEditor(dataProfiles));
            table.getColumnModel().getColumn(SCENARIO).setCellEditor(optionEditor(scenarios));
            table.getColumnModel().getColumn(1).setMaxWidth(70);
            ConditionalCells.install(table, AUTH_PROFILE, this::fixedProfile, null,
                    row -> "Auth profile used by FIXED_PROFILE");
            table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ASSERTIONS_COLUMN));
            table.getSelectionModel().addListSelectionListener(event -> {
                if (!event.getValueIsAdjusting()) bindAssertions();
            });
            RowActions actions = RowActions.on(table)
                    .add("Add post-check", this::addPostCheck)
                    .remove(() -> {
                        FormDialogs.commitEdits(table);
                        int row = table.getSelectedRow();
                        if (row >= 0) {
                            boundRow = -1;
                            model.removeRow(table.convertRowIndexToModel(row));
                            bindAssertions();
                        }
                    })
                    .clearAll("post-checks", () -> {
                        FormDialogs.commitEdits(table);
                        boundRow = -1;
                        model.setRowCount(0);
                        bindAssertions();
                    })
                    .install();
            assertions.addChangeListener(this::storeAssertions);
            assertions.putClientProperty(AccessDrawers.NO_WATCH, Boolean.TRUE); // edits are written to the row above
            JComponent view = EmptyHint.wrap(table, "No post-checks. A post-check sends another request after the"
                    + " target, e.g. to confirm a change really happened.",
                    EmptyHint.action("+ Add post-check", this::addPostCheck));
            view.setPreferredSize(new Dimension(640, 150));
            JPanel top = new JPanel(new BorderLayout());
            top.add(actions.headerBar("Post-check requests"), BorderLayout.NORTH);
            top.add(view, BorderLayout.CENTER);
            assertionsSection = Section.of("Assertions of the selected post-check",
                    "All assertions must pass; Negate inverts one.", assertions);
            JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, assertionsSection);
            split.setResizeWeight(0.5);
            split.setBorder(BorderFactory.createEmptyBorder());
            add(split, BorderLayout.CENTER);
            setPostChecks(initial);
            if (model.getRowCount() > 0) table.setRowSelectionInterval(0, 0);
            bindAssertions();
        }

        int count() {
            return model.getRowCount();
        }

        private void addPostCheck() {
            FormDialogs.commitEdits(table);
            model.addRow(new Object[]{
                    "Post-check", true, templates.isEmpty() ? AccessUi.optionFor(templates, "") : templates.getFirst(),
                    PostCheckAuthBinding.TARGET_ACTOR, authProfiles.getFirst(), dataProfiles.getFirst(),
                    scenarios.getFirst(), ""});
            int row = model.getRowCount() - 1;
            table.setRowSelectionInterval(row, row);
        }

        List<PostCheckRequest> postChecks() {
            FormDialogs.commitEdits(table);
            if (boundRow >= 0 && assertions.error() != null) {
                throw new IllegalArgumentException("Post-check \"" + valueAt(boundRow, 0) + "\" assertions: "
                        + assertions.error());
            }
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
                        parseAssertions(valueAt(row, ASSERTIONS_COLUMN), postChecks.size() + 1)));
            }
            return List.copyOf(postChecks);
        }

        /** Shows the selected post-check's assertions (or disables the editor without a selection). */
        private void bindAssertions() {
            int view = table.getSelectedRow();
            boundRow = view < 0 ? -1 : table.convertRowIndexToModel(view);
            binding = true;
            try {
                assertions.setText(boundRow < 0 ? "" : valueAt(boundRow, ASSERTIONS_COLUMN));
            } finally {
                binding = false;
            }
            setEnabledDeep(assertionsSection, boundRow >= 0);
        }

        /** Writes valid assertion edits back to the post-check row (invalid ones stay listed under the editor). */
        private void storeAssertions() {
            if (binding || boundRow < 0 || boundRow >= model.getRowCount() || assertions.error() != null) return;
            String text = assertions.text();
            if (!text.equals(valueAt(boundRow, ASSERTIONS_COLUMN))) model.setValueAt(text, boundRow, ASSERTIONS_COLUMN);
        }

        private static void setEnabledDeep(java.awt.Container container, boolean enabled) {
            for (java.awt.Component child : container.getComponents()) {
                child.setEnabled(enabled);
                if (child instanceof java.awt.Container nested) setEnabledDeep(nested, enabled);
            }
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
