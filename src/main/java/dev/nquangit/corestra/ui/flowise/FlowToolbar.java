package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.actions.RunFlowAction;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.execution.OrganizerLog;
import dev.nquangit.corestra.flow.execution.StepExecutionProgress;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;
import dev.nquangit.corestra.manual.ManualRunProgress;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Graphics;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Flow-level toolbar above the Flowise workspace: sidebar collapse, ▶ Run flow (the one primary action), Run step,
 * Run from here, Stop, the Run Context selector, then Send via and the Editor / Flow Log switch on the right.
 * Runs go through {@link RunFlowAction} off the EDT; each step's live state goes to {@code progressSink} (step rows) and
 * the result lands in the controller. The status after a run names its outcome; clicking it selects the failed step.
 */
final class FlowToolbar extends JPanel {
    private final FlowWorkspaceController controller;
    private final AccessUiController accessController;
    final JButton runFlow = StyledButton.primary("▶ Run flow");
    final JButton runStep = StyledButton.neutral("▶ Run step");
    final JButton runFromHere = StyledButton.neutral("Run from here");
    final JButton render = StyledButton.neutral("Render");
    final JButton stop = StyledButton.danger("■ Stop");
    final javax.swing.JCheckBox strict = new dev.nquangit.corestra.ui.component.SwitchBox("Strict");
    final JButton context = StyledButton.neutral("Context: none ▾");
    final StyledButton status = StyledButton.ghost("");
    private final java.util.function.BiConsumer<String, Map<String, ManualRunProgress.Status>> progressSink;
    private String failedStepId;
    /** What the status says per flow id (runtime only), so a flow never shows the result of another one. */
    private final Map<String, Outcome> outcomes = new java.util.HashMap<>();
    private String statusFlowId;
    private String runningFlowId;

    private record Outcome(String text, String tooltip, boolean bad, String stepId) { }
    private SwingWorker<ExecutionResult, Void> running;
    private volatile boolean stopRequested;
    private final Object workerLock = new Object();
    private Thread worker;
    private String authProfileId = "";
    private String dataProfileId = "";
    private String customVariablesText = "";
    /** Strict on/off per flow id (runtime only, like the Highlight switch); off for a flow not seen yet. */
    private final Map<String, Boolean> strictByFlow = new java.util.HashMap<>();
    private String strictFlowId;

    FlowToolbar(FlowWorkspaceController controller, AccessUiController accessController, JComponent collapse,
                JComponent sendVia, JComponent viewSwitch) {
        this(controller, accessController, collapse, sendVia, viewSwitch, (flowId, statuses) -> { });
    }

    FlowToolbar(FlowWorkspaceController controller, AccessUiController accessController, JComponent collapse,
                JComponent sendVia, JComponent viewSwitch,
                java.util.function.BiConsumer<String, Map<String, ManualRunProgress.Status>> progressSink) {
        super(new BorderLayout(8, 0));
        this.progressSink = Objects.requireNonNull(progressSink, "progressSink");
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        setName("flowToolbar");
        runFlow.setName(FlowWorkspaceController.RUN_FLOW_BUTTON);
        setBorder(BorderFactory.createEmptyBorder(3, 4, 4, 6));

        runStep.setToolTipText("Execute only the selected step (for debugging)");
        runFromHere.setToolTipText("Execute from the selected step to the end, reusing values extracted by the last run");
        render.setToolTipText("Show the request this step builds (target rule, inject rules, SigV4), without sending it."
                + " A Session Handler session that Run step adds when it sends is not shown");
        strict.setToolTipText("Strict inputs: refuse to start when a referenced variable has no value, and stop at the first "
                + "inject rule that cannot be applied, instead of sending the request without it");
        strict.setOpaque(false);
        strict.addItemListener(e -> { if (strictFlowId != null) strictByFlow.put(strictFlowId, strict.isSelected()); });
        stop.setToolTipText("Stop the running flow; no further step is sent after the request in flight");
        context.setToolTipText("Auth/Data Profile and custom variables for runs started here");
        context.setVisible(accessController != null);
        status.setName("flowRunStatus");
        status.setVisible(false);
        status.addActionListener(e -> selectFailedStep());
        runFlow.addActionListener(e -> runFlow());
        runStep.addActionListener(e -> runStep());
        runFromHere.addActionListener(e -> runFromHere());
        stop.addActionListener(e -> stopRun());
        render.addActionListener(e -> renderStep());
        context.addActionListener(e -> contextMenu().show(context, 0, context.getHeight()));

        // Wraps: Strict and the run context must stay in reach when Burp fills only half the screen.
        JPanel left = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(java.awt.FlowLayout.LEFT, 4, 2));
        left.setOpaque(false);
        if (collapse != null) left.add(collapse);
        for (JComponent c : new JComponent[]{runFlow, runStep, runFromHere, render, stop, strict, context, status}) left.add(c);
        JPanel right = row();
        if (sendVia != null) { right.add(sendVia); right.add(Box.createHorizontalStrut(10)); }
        if (viewSwitch != null) right.add(viewSwitch);
        add(left, BorderLayout.CENTER);
        add(right, BorderLayout.EAST);

        controller.addFlowChangeListener(this::updateButtons);
        updateButtons();
    }

    private static JPanel row() {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setOpaque(false);
        return row;
    }

    @Override protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        g.setColor(UiPalette.hairline());
        g.fillRect(0, getHeight() - 1, getWidth(), 1);
    }

    // -------------------------------------------------------------------------
    // Runs
    // -------------------------------------------------------------------------

    private void runFlow() {
        FlowEngine engine = controller.flowEngine();
        FlowDefinition active = controller.activeFlow();
        if (engine == null || active == null) return;
        Map<String, String> variables = initialVariables(active, null);
        if (variables == null) return;
        RunFlowAction action = action(engine);
        ManualRunProgress progress = new ManualRunProgress(active, 0, active.steps().size() - 1, false);
        execute(sink -> action.run(active, variables, sink), progress, "Running flow…");
    }

    private void runStep() {
        FlowEngine engine = controller.flowEngine();
        FlowDefinition active = controller.activeFlow();
        FlowStep step = selectedStepOf(active);
        if (engine == null || step == null) return;
        Map<String, String> variables = initialVariables(active, step);
        if (variables == null) return;
        // Like Run from here: the values the last run of this flow ended with (extracted tokens, CSRF, ids).
        Map<String, String> carried = carryOver(controller.lastExecutionResult(), active.id(), variables);
        RunFlowAction action = action(engine);
        int index = active.steps().indexOf(step);
        ManualRunProgress progress = new ManualRunProgress(active, index, index, true);
        execute(sink -> action.runSingleStep(active, step, carried, sink), progress, "Running step…");
    }

    private void runFromHere() {
        FlowEngine engine = controller.flowEngine();
        FlowDefinition active = controller.activeFlow();
        FlowStep step = selectedStepOf(active);
        if (engine == null || step == null) return;
        FlowDefinition tail = fromStep(active, step.id());
        Map<String, String> variables = initialVariables(tail, null);
        if (variables == null) return;
        Map<String, String> carried = carryOver(controller.lastExecutionResult(), active.id(), variables);
        RunFlowAction action = action(engine);
        ManualRunProgress progress = new ManualRunProgress(active, active.steps().indexOf(step), active.steps().size() - 1, false);
        execute(sink -> action.run(tail, carried, sink), progress, "Running from " + ChooserLabel.of(step.name()) + "…");
    }

    private RunFlowAction action(FlowEngine engine) {
        Map<String, String> metadata = new LinkedHashMap<>(Map.of(OrganizerLog.AREA, OrganizerLog.FLOWISE));
        if (strict.isSelected()) metadata.put(dev.nquangit.corestra.flow.execution.FlowInputValidator.REQUIRE_INPUTS, "true");
        return new RunFlowAction(engine, metadata);
    }

    /** Renders the selected step (target rule, inject rules, SigV4; no Session Handler session), off the EDT, and shows it. */
    private void renderStep() {
        FlowEngine engine = controller.flowEngine();
        FlowDefinition active = controller.activeFlow();
        FlowStep step = selectedStepOf(active);
        if (engine == null || step == null) return;
        Map<String, String> variables = initialVariables(active, step);
        if (variables == null) return;
        Map<String, String> carried = carryOver(controller.lastExecutionResult(), active.id(), variables);
        RunFlowAction action = new RunFlowAction(engine, Map.of(OrganizerLog.AREA, OrganizerLog.FLOWISE,
                dev.nquangit.corestra.flow.execution.StepExecutor.RENDER_ONLY_STEP, step.id()));
        render.setEnabled(false);
        new SwingWorker<ExecutionResult, Void>() {
            @Override protected ExecutionResult doInBackground() { return action.runSingleStep(active, step, carried); }
            @Override protected void done() {
                render.setEnabled(true);
                try {
                    StepExecutionRecord record = get().stepRecords().stream().reduce((a, b) -> b).orElse(null);
                    if (record == null || record.renderedRequest().isEmpty()) {
                        String reason = record == null ? get().failureMessage() : record.errorMessage();
                        MessageDialogs.showMessageDialog(FlowToolbar.this, "Could not render this step: " + reason,
                                "Render step", JOptionPane.WARNING_MESSAGE);
                        return;
                    }
                    JTextArea text = new JTextArea(record.renderedRequest(), 24, 90);
                    text.setEditable(false);
                    text.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, text.getFont().getSize()));
                    text.setCaretPosition(0);
                    MessageDialogs.showMessageDialog(FlowToolbar.this, new JScrollPane(text),
                            "Render · " + ChooserLabel.of(step.name()) + " (not sent, Session Handler session not shown)",
                            JOptionPane.PLAIN_MESSAGE);
                } catch (Exception failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    MessageDialogs.showMessageDialog(FlowToolbar.this, "Could not render this step: " + cause.getMessage(),
                            "Render step", JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }

    private FlowStep selectedStepOf(FlowDefinition flow) {
        FlowStep selected = controller.selectedStep();
        if (flow == null || selected == null) return null;
        return flow.steps().stream().filter(step -> step.id().equals(selected.id())).findFirst().orElse(null);
    }

    /** The flow from {@code stepId} to its end (same id, rules and trigger config; aggregation off). */
    static FlowDefinition fromStep(FlowDefinition flow, String stepId) {
        int index = 0;
        while (index < flow.steps().size() && !flow.steps().get(index).id().equals(stepId)) index++;
        List<FlowStep> tail = index >= flow.steps().size() ? List.of() : flow.steps().subList(index, flow.steps().size());
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), List.copyOf(tail),
                flow.rules(), AggregationPlan.disabled(), flow.triggerConfig());
    }

    /** Run Context values overlaid by the values the last run of the same flow ended with (extracted values win). */
    static Map<String, String> carryOver(ExecutionResult last, String flowId, Map<String, String> context) {
        Map<String, String> merged = new LinkedHashMap<>(context);
        if (last != null && Objects.equals(last.flowId(), flowId)) {
            last.finalContext().map(ExecutionContext::variables).ifPresent(merged::putAll);
        }
        return merged;
    }

    /** A run that reports step progress to the sink it is given. */
    interface Run {
        ExecutionResult call(java.util.function.Consumer<StepExecutionProgress> progress) throws Exception;
    }

    void execute(Run task, ManualRunProgress progress, String runningStatus) {
        String flowId = controller.activeFlow().id();
        progressSink.accept(flowId, progress.snapshot());
        stopRequested = false;
        running = new SwingWorker<>() {
            @Override protected ExecutionResult doInBackground() throws Exception {
                synchronized (workerLock) { worker = Thread.currentThread(); }
                try {
                    // Progress is UI state: apply every event on the EDT, in order.
                    return task.call(event -> SwingUtilities.invokeLater(() -> {
                        progress.accept(event, stopRequested);
                        progressSink.accept(flowId, progress.snapshot());
                    }));
                } finally {
                    synchronized (workerLock) { worker = null; }
                    Thread.interrupted(); // pooled thread: never leak a Stop into the next task
                }
            }

            @Override protected void done() {
                boolean stopped = stopRequested;
                try {
                    ExecutionResult result = get();
                    controller.setLastExecutionResult(result);
                    if (stopped) showStatus(flowId, "Stopped", result.failureMessage(), false, null);
                    else showResult(flowId, result);
                } catch (Exception failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    if (stopped) showStatus(flowId, "Stopped", cause.getMessage(), false, null);
                    else {
                        showStatus(flowId, "Execution failed", cause.getMessage(), true, null);
                        Toast.error(FlowToolbar.this, "Execution failed: " + cause.getMessage());
                    }
                } finally {
                    running = null;
                    paintStatus(); // the open flow may be another one, still saying "Running"
                    // After the queued progress events, so a late event cannot repaint a finished run.
                    SwingUtilities.invokeLater(() -> {
                        progress.finish(stopped);
                        progressSink.accept(flowId, progress.snapshot());
                    });
                    updateButtons();
                }
            }
        };
        runningFlowId = flowId;
        showStatus(flowId, runningStatus, null, false, null);
        updateButtons();
        running.execute();
    }

    /** "Last run: OK · 22:03 · 3 steps · reason" or "Failed at step: message" (clickable: selects the failed step). */
    void showResult(String flowId, ExecutionResult result) {
        if (result.success()) {
            String reason = completionText(result.completionReason());
            int steps = result.stepRecords().size();
            showStatus(flowId, "Last run: OK · " + java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                    + " · " + steps + (steps == 1 ? " step" : " steps") + (reason.isEmpty() ? "" : " · " + reason), result.flowName(), false, null);
            return;
        }
        StepExecutionRecord failed = result.stepRecords().stream().filter(record -> !record.success()).reduce((a, b) -> b)
                .orElse(result.stepRecords().isEmpty() ? null : result.stepRecords().getLast());
        String message = java.util.Objects.requireNonNullElse(result.failureMessage(), "failed");
        FlowDefinition ran = controller.flows().stream().filter(flow -> flow.id().equals(result.flowId())).findFirst().orElse(null);
        String where = failed == null || ran == null ? "" : " at " + FlowLabels.stepLabel(ran, failed.stepId());
        showStatus(flowId, ChooserPopup.clip("Failed" + where + ": " + message.replaceAll("\\R", " "), 90),
                message + (failed == null ? "" : " · click to select the step"), true,
                failed == null ? null : failed.stepId());
    }

    /** Completion reasons other than a plain "COMPLETED", in words (e.g. a Stop flow action). */
    static String completionText(String reason) {
        if (reason == null || reason.isBlank() || reason.equalsIgnoreCase("COMPLETED")) return "";
        return reason.strip().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }

    private void showStatus(String flowId, String text, String tooltip, boolean bad, String stepId) {
        outcomes.put(flowId, new Outcome(text, tooltip, bad, stepId));
        paintStatus();
    }

    /** The run in progress, whichever flow is open, else the last result of the open flow; nothing when it never ran. */
    private void paintStatus() {
        FlowDefinition active = controller.activeFlow();
        String activeId = active == null ? null : active.id();
        Outcome shown = outcomes.get(activeId);
        if (running != null && !Objects.equals(activeId, runningFlowId)) {
            String name = controller.flows().stream().filter(flow -> flow.id().equals(runningFlowId)).findFirst()
                    .map(FlowDefinition::name).orElse("another flow");
            shown = new Outcome("Running ‘" + ChooserPopup.clip(name, 40) + "’…", "Another flow is running; Stop ends it", false, null);
        }
        if (shown == null) shown = new Outcome("", null, false, null);
        String text = shown.text(), stepId = shown.stepId();
        status.setText(text);
        status.setToolTipText(Tooltips.text(shown.tooltip()));
        status.setDanger(shown.bad());
        failedStepId = stepId;
        status.setEnabled(true);
        status.setCursor(java.awt.Cursor.getPredefinedCursor(stepId == null ? java.awt.Cursor.DEFAULT_CURSOR : java.awt.Cursor.HAND_CURSOR));
        status.setVisible(!text.isEmpty());
    }

    private void selectFailedStep() {
        FlowDefinition active = controller.activeFlow();
        if (failedStepId == null || active == null) return;
        active.steps().stream().filter(step -> step.id().equals(failedStepId)).findFirst().ifPresent(controller::setSelectedStep);
    }

    /** Interrupts the run's thread; Run stays disabled until that thread has really returned (done()). */
    private void stopRun() {
        if (running == null || stopRequested) return;
        stopRequested = true;
        synchronized (workerLock) { if (worker != null) worker.interrupt(); }
        showStatus(runningFlowId, "Stopping…", "Waiting for the request in flight to end", false, null);
        updateButtons();
    }

    private void updateButtons() {
        FlowDefinition active = controller.activeFlow();
        String activeId = active == null ? null : active.id();
        if (!Objects.equals(activeId, strictFlowId)) {
            strictFlowId = null; // setSelected below must not be recorded for the previous flow
            strict.setSelected(activeId != null && strictByFlow.getOrDefault(activeId, false));
            strictFlowId = activeId;
        }
        if (!Objects.equals(activeId, statusFlowId) || running != null) paintStatus();
        statusFlowId = activeId;
        boolean busy = running != null;
        boolean canRun = !busy && controller.flowEngine() != null && controller.activeFlow() != null;
        boolean hasStep = selectedStepOf(controller.activeFlow()) != null;
        boolean hasEnabledStep = canRun && controller.activeFlow().steps().stream().anyMatch(FlowStep::enabled);
        runFlow.setEnabled(hasEnabledStep);
        runFlow.setToolTipText(canRun && !hasEnabledStep ? "This flow has no enabled step to run"
                : "Execute the active flow from the first to the last enabled step");
        runStep.setEnabled(canRun && hasStep);
        runFromHere.setEnabled(hasEnabledStep && hasStep);
        render.setEnabled(canRun && hasStep);
        stop.setEnabled(busy && !stopRequested);
    }

    // -------------------------------------------------------------------------
    // Run Context
    // -------------------------------------------------------------------------

    private Map<String, String> initialVariables(FlowDefinition flow, FlowStep onlyStep) {
        try {
            AuthProfile auth = authProfile();
            DataProfile data = dataProfile();
            validateOwnership(auth, data);
            Map<String, String> variables = FlowRunContext.variables(
                    auth, data, FlowRunContext.parseCustomVariables(customVariablesText));
            List<String> missing = FlowRunContext.missingVariables(flow, onlyStep, variables, strict.isSelected());
            if (!missing.isEmpty()) {
                MessageDialogs.showMessageDialog(this, "Run Context cannot resolve: " + String.join(", ", missing)
                                + "\nSelect the required profile or provide the key under Custom variables.",
                        "Incomplete Run Context", JOptionPane.ERROR_MESSAGE);
                return null;
            }
            return variables;
        } catch (IllegalArgumentException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Invalid Run Context", JOptionPane.ERROR_MESSAGE);
            return null;
        }
    }

    private AuthProfile authProfile() {
        if (accessController == null || authProfileId.isBlank()) return null;
        return accessController.authProfile(authProfileId).filter(AuthProfile::enabled)
                .filter(profile -> !accessController.archived(profile))
                .orElseThrow(() -> new IllegalArgumentException("Selected Auth Profile is missing, disabled or archived. Pick another in Context."));
    }

    private DataProfile dataProfile() {
        if (accessController == null || dataProfileId.isBlank()) return null;
        return accessController.dataProfile(dataProfileId).filter(DataProfile::enabled)
                .orElseThrow(() -> new IllegalArgumentException("Selected Data Profile is missing or disabled. Pick another in Context."));
    }

    private static void validateOwnership(AuthProfile auth, DataProfile data) {
        if (auth != null && data != null && !data.ownerAuthProfileId().isBlank()
                && !data.ownerAuthProfileId().equals(auth.id())) {
            throw new IllegalArgumentException("The selected Data Profile belongs to a different Auth Profile.");
        }
    }

    /** Auth radio items, a Data submenu, custom variables and Clear. */
    JPopupMenu contextMenu() {
        JPopupMenu menu = new JPopupMenu();
        if (accessController == null) return menu;
        JLabel authTitle = new JLabel("  Auth Profile");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(authTitle, () -> UiPalette.muted());
        menu.add(authTitle);
        ButtonGroup auths = new ButtonGroup();
        menu.add(radio(auths, "No Auth Profile", authProfileId.isBlank(), () -> pickAuth("")));
        List<AuthProfile> choices = AuthProfile.anonymousLast(accessController.activeAuthProfiles()).stream()
                .filter(AuthProfile::enabled).toList();
        JMenu anonymous = new JMenu("Anonymous");
        JMenu group = choices.stream().filter(AuthProfile::anonymous).count() > 1 ? anonymous : null;
        for (AuthProfile profile : choices) {
            String role = profile.role().isBlank() ? "" : " (" + profile.role() + ")";
            JMenuItem item = radio(auths, ChooserLabel.of(profile.name() + role), profile.id().equals(authProfileId), () -> pickAuth(profile.id()));
            if (group != null && profile.anonymous()) group.add(item); else menu.add(item);
        }
        if (group != null) menu.add(group);
        menu.addSeparator();
        JMenu data = new JMenu("Data Profile" + (dataProfileId.isBlank() ? "" : ": " + dataName()));
        ButtonGroup datas = new ButtonGroup();
        data.add(radio(datas, "No Data Profile", dataProfileId.isBlank(), () -> pickData("")));
        for (DataProfile profile : accessController.dataProfiles()) {
            if (!profile.enabled()) continue;
            boolean foreign = !authProfileId.isBlank() && !profile.ownerAuthProfileId().isBlank()
                    && !profile.ownerAuthProfileId().equals(authProfileId);
            JMenuItem item = radio(datas, ChooserLabel.of(profile.name()), profile.id().equals(dataProfileId), () -> pickData(profile.id()));
            item.setEnabled(!foreign);
            if (foreign) item.setToolTipText("Belongs to another Auth Profile");
            data.add(item);
        }
        menu.add(data);
        int custom = customCount();
        JMenuItem variables = new JMenuItem("Custom variables" + (custom == 0 ? "" : " (" + custom + ")") + "…");
        variables.addActionListener(e -> editCustomVariables());
        menu.add(variables);
        menu.addSeparator();
        JMenuItem clear = new JMenuItem("Clear context");
        clear.addActionListener(e -> { authProfileId = ""; dataProfileId = ""; customVariablesText = ""; updateContextLabel(); });
        menu.add(clear);
        return menu;
    }

    private static JRadioButtonMenuItem radio(ButtonGroup group, String label, boolean selected, Runnable pick) {
        JRadioButtonMenuItem item = new JRadioButtonMenuItem(label, selected);
        item.addActionListener(e -> pick.run());
        group.add(item);
        return item;
    }

    private void pickAuth(String id) {
        authProfileId = id;
        // A Data Profile owned by another actor cannot stay selected.
        accessController.dataProfile(dataProfileId).ifPresent(data -> {
            if (!id.isBlank() && !data.ownerAuthProfileId().isBlank() && !data.ownerAuthProfileId().equals(id)) dataProfileId = "";
        });
        updateContextLabel();
    }

    private void pickData(String id) {
        dataProfileId = id;
        updateContextLabel();
    }

    private void editCustomVariables() {
        JTextArea area = new JTextArea(customVariablesText, 8, 40);
        area.setToolTipText("One key=value per line. Custom values override the selected profiles.");
        JPanel form = new JPanel(new BorderLayout(0, 6));
        form.add(new WrappedText("One key=value per line; custom values override the selected profiles.", 420), BorderLayout.NORTH);
        form.add(new JScrollPane(area), BorderLayout.CENTER);
        while (FormDialogs.showForm(this, form, "Run Context · custom variables", "flowise.runContext")) {
            try {
                FlowRunContext.parseCustomVariables(area.getText());
                customVariablesText = area.getText();
                updateContextLabel();
                return;
            } catch (IllegalArgumentException invalid) {
                MessageDialogs.showMessageDialog(this, invalid.getMessage(), "Invalid custom variables", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private int customCount() {
        try {
            return FlowRunContext.parseCustomVariables(customVariablesText).size();
        } catch (IllegalArgumentException invalid) {
            return 0;
        }
    }

    private String dataName() {
        return accessController.dataProfile(dataProfileId).map(DataProfile::name).map(ChooserLabel::of).orElse("missing");
    }

    private void updateContextLabel() {
        List<String> parts = new ArrayList<>();
        if (!authProfileId.isBlank()) parts.add(accessController.authProfile(authProfileId).map(accessController::label).orElse("missing"));
        if (!dataProfileId.isBlank()) parts.add(dataName());
        int custom = customCount();
        if (custom > 0) parts.add(custom + " custom");
        String text = parts.isEmpty() ? "none" : String.join(" · ", parts);
        context.setText("Context: " + ChooserLabel.of(text) + " ▾");
        context.setToolTipText(Tooltips.text("Run Context: " + text));
    }

    /** Menu/button text clipped like other name-based labels. */
    private static final class ChooserLabel {
        static String of(String text) {
            return dev.nquangit.corestra.ui.component.ChooserPopup.clip(text, 32);
        }
    }
}
