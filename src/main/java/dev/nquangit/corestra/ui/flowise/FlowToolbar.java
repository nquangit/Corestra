package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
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
import dev.nquangit.corestra.ui.component.HotkeyBinder;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.AbstractAction;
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
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The one 36 px bar above the Flowise workspace: sidebar collapse, Run flow (Stop takes its place during a run), Run step,
 * Run from here, a chip per setting that changes what a run sends (user, route, Strict), the run status, then the
 * Editor / Flow Log switch and "⋯" (Render, Strict, Context, Send via).
 * Runs go through {@link RunFlowAction} off the EDT; each step's live state goes to {@code progressSink} (step rows) and
 * the result lands in the controller. The status after a run names its outcome; clicking it selects the failed step.
 */
final class FlowToolbar extends JPanel {
    private final FlowWorkspaceController controller;
    private final AccessUiController accessController;
    final JButton runFlow = StyledButton.primary("Run flow");
    final JButton runStep = StyledButton.neutral("Run step");
    final JButton runFromHere = StyledButton.neutral("Run from here");
    final JButton stop = StyledButton.neutral("Stop");
    final JButton context = StyledButton.chip("");
    final JButton via = StyledButton.chip("");
    final JButton strictChip = StyledButton.chip("Strict");
    final StyledButton status = StyledButton.ghost("");
    private final java.util.function.BiConsumer<String, Map<String, ManualRunProgress.Status>> progressSink;
    private String failedStepId;
    /** What the status says per flow id (runtime only), so a flow never shows the result of another one. */
    private final Map<String, Outcome> outcomes = new java.util.HashMap<>();
    private String statusFlowId;
    private String runningFlowId;

    private record Outcome(String text, String detail, boolean bad, String stepId) { }
    private SwingWorker<ExecutionResult, Void> running;
    private volatile boolean stopRequested;
    private final Object workerLock = new Object();
    private Thread worker;
    private String authProfileId = "";
    private String dataProfileId = "";
    private String customVariablesText = "";
    /** Flows with Strict on (runtime only, like the Highlight switch). */
    private final java.util.Set<String> strictFlows = new java.util.HashSet<>();
    private boolean rendering;
    long lastRunStopClick, runEndedAt;

    FlowToolbar(FlowWorkspaceController controller, AccessUiController accessController, JComponent collapse, JComponent viewSwitch) {
        this(controller, accessController, collapse, viewSwitch, (flowId, statuses) -> { });
    }

    FlowToolbar(FlowWorkspaceController controller, AccessUiController accessController, JComponent collapse, JComponent viewSwitch,
                java.util.function.BiConsumer<String, Map<String, ManualRunProgress.Status>> progressSink) {
        super(new BorderLayout(8, 0));
        this.progressSink = Objects.requireNonNull(progressSink, "progressSink");
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        setName("flowToolbar");
        runFlow.setName(FlowWorkspaceController.RUN_FLOW_BUTTON);
        setBorder(BorderFactory.createEmptyBorder(4, 6, 6, 12));

        runFromHere.setToolTipText("Execute from the selected step to the end, reusing values extracted by the last run");
        strictChip.setToolTipText(STRICT_TIP);
        context.setName("flowRunContext");
        via.setName("flowRunVia");
        strictChip.setName("flowRunStrict");
        status.setName("flowRunStatus");
        status.setVisible(false);
        status.addActionListener(e -> selectFailedStep());
        runFlow.addActionListener(e -> { if (!tooSoon() && System.currentTimeMillis() - runEndedAt >= 700) runFlow(); });
        runStep.addActionListener(e -> runStep());
        runFromHere.addActionListener(e -> runFromHere());
        stop.addActionListener(e -> { if (!tooSoon()) stopRun(); });
        StyledButton more = StyledButton.icon("⋯", "More: Render, Strict, Context, Send via");
        more.setName("flowRunMore");
        more.addActionListener(e -> moreMenu().show(more, 0, more.getHeight()));
        context.addActionListener(e -> contextMenu().show(context, 0, context.getHeight()));
        via.addActionListener(e -> viaMenu().show(via, 0, via.getHeight()));
        strictChip.addActionListener(e -> moreMenu().show(strictChip, 0, strictChip.getHeight()));

        // Stop stands where Run flow was, as wide as its longest text, so nothing beside it moves.
        java.awt.Dimension place = fitRunFlow();
        dev.nquangit.corestra.ui.component.ThemeChanges.onChange(this, this::fitRunFlow);

        // The status asks for little and takes all the room that is left; in a narrow window it and the chips give way first.
        JPanel room = row();
        status.setMinimumSize(new java.awt.Dimension(0, place.height));
        room.add(status);
        room.setAlignmentY(CENTER_ALIGNMENT);
        room.setMinimumSize(new java.awt.Dimension(80, place.height));
        room.setPreferredSize(new java.awt.Dimension(160, place.height));
        room.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, place.height));
        JPanel left = row();
        if (collapse != null) { left.add(collapse); left.add(Box.createHorizontalStrut(6)); }
        left.add(runFlow);
        left.add(stop);
        for (JButton b : new JButton[]{runStep, runFromHere, context, via, strictChip}) left.add(gap(b));
        left.add(Box.createHorizontalStrut(4));
        left.add(room);
        JPanel right = row();
        if (viewSwitch != null) { right.add(viewSwitch); right.add(Box.createHorizontalStrut(8)); }
        right.add(more);
        add(left, BorderLayout.CENTER);
        add(right, BorderLayout.EAST);

        controller.addFlowChangeListener(this::updateButtons);
        updateButtons();
    }

    private java.awt.Dimension fitRunFlow() {
        for (JButton b : new JButton[]{runFlow, stop}) b.setPreferredSize(null);
        java.awt.Dimension place = runFlow.getPreferredSize();
        String shown = stop.getText();
        for (String text : new String[]{"Stopping…", "Stop"}) {
            stop.setText(text);
            place.width = Math.max(place.width, stop.getPreferredSize().width);
        }
        stop.setText(shown);
        for (JButton b : new JButton[]{runFlow, stop}) { b.setPreferredSize(place); b.setMinimumSize(place); b.setMaximumSize(place); }
        return place;
    }

    /** Run step and Stop by key while focus is inside {@code scope}; a step that cannot run now says why on the status. */
    void bindKeys(JComponent scope) {
        bind(scope, HotkeyAction.FLOWISE_RUN_STEP, () -> {
            FlowDefinition active = controller.activeFlow();
            if (runStep.isEnabled()) runStep();
            else if (running == null && active != null && controller.flowEngine() != null)
                showStatus(active.id(), "Select a step to run", null, false, null);
        });
        bind(scope, HotkeyAction.FLOWISE_STOP, this::stopRun);
    }

    private static void bind(JComponent scope, HotkeyAction key, Runnable action) {
        String name = "corestra." + key.id();
        scope.getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { action.run(); }
        });
        HotkeyBinder.bind(scope, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, key, name);
    }

    /** {@code button} with the bar's 8 px before it; both go when it is hidden. A chip may be cut in a narrow window. */
    private static JComponent gap(JButton button) {
        JPanel cell = new JPanel(new BorderLayout()) {
            @Override public boolean isVisible() { return button.isVisible(); }
            @Override public java.awt.Dimension getMaximumSize() { return getPreferredSize(); }
        };
        cell.setOpaque(false);
        cell.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
        cell.add(button);
        return cell;
    }

    /** Run flow and Stop share one place: a double-click must not start a run and stop it at once. */
    private boolean tooSoon() {
        long now = System.currentTimeMillis();
        if (now - lastRunStopClick < 400) return true;
        lastRunStopClick = now;
        return false;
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
        if (strict()) metadata.put(dev.nquangit.corestra.flow.execution.FlowInputValidator.REQUIRE_INPUTS, "true");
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
        rendering = true;
        new SwingWorker<ExecutionResult, Void>() {
            @Override protected ExecutionResult doInBackground() { return action.runSingleStep(active, step, carried); }
            @Override protected void done() {
                rendering = false;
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
        lastProgress = progress;
        lost.set(Map.of()); // of the run before
        progressSink.accept(flowId, progress.snapshot());
        stopRequested = false;
        running = new SwingWorker<>() {
            @Override protected ExecutionResult doInBackground() throws Exception {
                synchronized (workerLock) { worker = Thread.currentThread(); }
                try {
                    // Progress is UI state: apply every event on the EDT, in order.
                    return readAnswers(task.call(event -> SwingUtilities.invokeLater(() -> {
                        progress.accept(event, stopRequested);
                        progressSink.accept(flowId, progress.snapshot());
                        if (running != null && !stopRequested) showStatus(flowId, runningStatus + progress.position(), null, false, null);
                    })));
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
                    if (stopped) showStatus(flowId, "Stopped" + progress.position(), result.failureMessage(), false, null);
                    else showResult(flowId, result);
                    afterRun.accept(result);
                } catch (Exception failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    if (stopped) showStatus(flowId, "Stopped" + progress.position(), cause.getMessage(), false, null);
                    else {
                        showStatus(flowId, "Execution failed", cause.getMessage(), true, null);
                        Toast.error(FlowToolbar.this, "Execution failed: " + cause.getMessage());
                    }
                } finally {
                    running = null;
                    runEndedAt = System.currentTimeMillis();
                    paintStatus(); // the open flow may be another one, still saying "Running"
                    // After the queued progress events, so a late event cannot repaint a finished run.
                    SwingUtilities.invokeLater(() -> {
                        progress.finish(stopped);
                        progress.markCheck(lost.get());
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

    private dev.nquangit.corestra.http.answer.AnswerRules.Store answerRules;
    private final java.util.concurrent.atomic.AtomicReference<dev.nquangit.corestra.http.answer.AnswerGuess.Refused> refused = new java.util.concurrent.atomic.AtomicReference<>();
    /** Why a step of the last run was not signed in, by step id. */
    private final java.util.concurrent.atomic.AtomicReference<Map<String, String>> lost = new java.util.concurrent.atomic.AtomicReference<>(Map.of());
    private ManualRunProgress lastProgress;
    private java.util.function.Consumer<ExecutionResult> afterRun = result -> { };

    /** @param afterRun gets every finished run on the EDT */
    void setAnswerRules(dev.nquangit.corestra.http.answer.AnswerRules.Store rules, java.util.function.Consumer<ExecutionResult> afterRun) {
        answerRules = rules;
        this.afterRun = afterRun;
    }

    /** What the server refused in a 200 answer, by the user's own answer rules, and which answers lost the session; read on the run's thread. */
    private ExecutionResult readAnswers(ExecutionResult result) {
        FlowDefinition ran = controller.flows().stream().filter(flow -> flow.id().equals(result.flowId())).findFirst().orElse(null);
        refused.set(answerRules == null || ran == null ? null : dev.nquangit.corestra.http.answer.AnswerGuess.refused(answerRules.rules(), ran, result.stepRecords()).orElse(null));
        lost.set(dev.nquangit.corestra.http.answer.AnswerGuess.sessionLost(answerRules == null ? dev.nquangit.corestra.http.answer.AnswerRules.NONE : answerRules.rules(), result.stepRecords()));
        return result;
    }

    private record Last(String flowId, ExecutionResult result, java.time.LocalTime at) { }
    private Last last;

    /** Says what the last run means by the rule the user has just chosen; sends nothing. */
    void readAgain() {
        Last mine = last;
        if (mine == null || running != null) return;
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() { readAnswers(mine.result()); return null; }
            @Override protected void done() { 
                if (last != mine || running != null) return;
                if (lastProgress != null) { lastProgress.markCheck(lost.get()); progressSink.accept(mine.flowId(), lastProgress.snapshot()); }
                showResult(mine.flowId(), mine.result(), mine.at());
            }
        }.execute();
    }

    /** "Last run: OK · 22:03 · 3 steps · reason" or "Failed at step: message" (clickable: selects the failed step). */
    void showResult(String flowId, ExecutionResult result) { showResult(flowId, result, java.time.LocalTime.now()); }

    private void showResult(String flowId, ExecutionResult result, java.time.LocalTime at) {
        last = new Last(flowId, result, at); // also when it failed: the cause may be a refusal some steps earlier
        FlowDefinition ran = controller.flows().stream().filter(flow -> flow.id().equals(result.flowId())).findFirst().orElse(null);
        var gone = ran == null ? null : dev.nquangit.corestra.http.answer.AnswerGuess.firstLost(ran, lost.get()).orElse(null);
        if (result.success()) {
            String reason = completionText(result.completionReason());
            int steps = result.stepRecords().size();
            var no = refused.get(); // the flow itself went on: only what it says about the run changes
            if (gone != null) {
                showStatus(flowId, ChooserPopup.clip("Finished · " + gone.text(), 200) + " · " + at.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) + " · " + steps + (steps == 1 ? " step" : " steps")
                        + (no == null ? "" : " · " + ChooserPopup.clip(no.text(), 200)), "click to select the step", true, gone.stepId());
                return;
            }
            showStatus(flowId, "Last run: " + (no == null ? "OK" : ChooserPopup.clip(no.text(), 200)) + " · " + at.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                    + " · " + steps + (steps == 1 ? " step" : " steps") + (reason.isEmpty() ? "" : " · " + reason), no == null ? null : "read by your answer rule; click to select the step", no != null, no == null ? null : no.stepId());
            return;
        }
        StepExecutionRecord failed = result.stepRecords().stream().filter(record -> !record.success()).reduce((a, b) -> b)
                .orElse(result.stepRecords().isEmpty() ? null : result.stepRecords().getLast());
        String message = java.util.Objects.requireNonNullElse(result.failureMessage(), "failed");
        String where = failed == null || ran == null ? "" : " at " + FlowLabels.stepLabel(ran, failed.stepId());
        showStatus(flowId, ChooserPopup.clip("Failed" + where + ": " + message.replaceAll("\\R", " "), 300) + (gone == null ? "" : " · " + ChooserPopup.clip(gone.text(), 200)) + (refused.get() == null ? "" : " · " + ChooserPopup.clip(refused.get().text(), 200)),
                failed == null ? "" : "click to select the step", true,
                failed == null ? null : failed.stepId());
    }

    /** Completion reasons other than a plain "COMPLETED", in words (e.g. a Stop flow action). */
    static String completionText(String reason) {
        if (reason == null || reason.isBlank() || reason.equalsIgnoreCase("COMPLETED")) return "";
        return reason.strip().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }

    private void showStatus(String flowId, String text, String detail, boolean bad, String stepId) {
        outcomes.put(flowId, new Outcome(text, detail, bad, stepId));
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
        status.setToolTipText(Tooltips.text(shown.detail() == null || shown.detail().isBlank() ? text : text + " · " + shown.detail())); // the bar may cut the text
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
        runStep.setToolTipText("Execute only the selected step (for debugging), reusing values extracted by the last run"
                + Hotkeys.hint(HotkeyAction.FLOWISE_RUN_STEP));
        runFromHere.setEnabled(hasEnabledStep && hasStep);
        stop.setEnabled(busy && !stopRequested);
        stop.setToolTipText("Stop the running flow; no further step is sent after the request in flight"
                + Hotkeys.hint(HotkeyAction.FLOWISE_STOP));
        stop.setText(busy && stopRequested ? "Stopping…" : "Stop");
        JButton shown = busy ? stop : runFlow, hidden = busy ? runFlow : stop;
        boolean focused = hidden.isFocusOwner();
        shown.setVisible(true);
        hidden.setVisible(false);
        if (focused) shown.requestFocusInWindow();
        updateChips();
    }

    // -------------------------------------------------------------------------
    // Settings of a run: chips while they are not at their default, all of them in "⋯"
    // -------------------------------------------------------------------------

    private static final String STRICT_TIP = "Strict inputs: refuse to start when a referenced variable has no value, and stop at the first "
            + "inject rule that cannot be applied, instead of sending the request without it";
    static final String RENDER_TIP = "Show the request this step builds (target rule, inject rules, SigV4), without sending it."
            + " A Session Handler session that Run step adds when it sends is not shown";

    boolean strict() {
        FlowDefinition active = controller.activeFlow();
        return active != null && strictFlows.contains(active.id());
    }

    void setStrict(boolean on) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;
        if (on) strictFlows.add(active.id()); else strictFlows.remove(active.id());
        updateChips();
    }

    private void updateChips() {
        strictChip.setVisible(strict());
        String route = routeText(controller.activeFlow());
        via.setText(route);
        via.setToolTipText(Tooltips.text(route + ": set on the step itself; other steps follow Project settings. Click to change."));
        via.setVisible(!route.isEmpty());
        updateContextLabel();
    }

    /** Which steps leave the project's route and how: "step 4 via Proxy"; empty when all follow Project settings. */
    static String routeText(FlowDefinition flow) {
        List<Integer> own = new ArrayList<>();
        java.util.Set<String> modes = new java.util.LinkedHashSet<>();
        List<FlowStep> steps = flow == null ? List.of() : flow.steps();
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).sendModeOverride() == null) continue;
            own.add(i + 1);
            modes.add(RequestSendModeControl.shortLabel(steps.get(i).sendModeOverride()));
        }
        if (own.isEmpty()) return "";
        if (modes.size() > 1) return own.size() + " steps with own route";
        String to = "via " + modes.iterator().next();
        if (own.size() == steps.size()) return to;
        return (own.size() == 1 ? "step " + own.getFirst() : own.size() <= 3
                ? "steps " + own.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(", ")) : own.size() + " steps") + " " + to;
    }

    /** Send via of every step with a route of its own; just the choices when it is one step. */
    JPopupMenu viaMenu() {
        JPopupMenu menu = new JPopupMenu();
        List<FlowStep> steps = controller.activeFlow() == null ? List.of() : controller.activeFlow().steps();
        List<FlowStep> own = steps.stream().filter(step -> step.sendModeOverride() != null).toList();
        for (FlowStep step : own) {
            JMenu route = RequestSendModeControl.menu(controller, step);
            String name = "Step " + (steps.indexOf(step) + 1) + ": " + ChooserLabel.of(step.name());
            if (own.size() == 1) {
                menu.add(title(name + " · send via"));
                for (java.awt.Component choice : route.getMenuComponents()) menu.add(choice);
            } else {
                route.setText(name);
                menu.add(route);
            }
        }
        return menu;
    }

    /** What a run seldom changes. Anything here that is not at its default is also said by a chip. */
    JPopupMenu moreMenu() {
        JPopupMenu menu = new JPopupMenu();
        FlowDefinition active = controller.activeFlow();
        FlowStep step = selectedStepOf(active);
        String noStep = active == null ? "Open a flow first" : "Select a step first";
        JMenuItem render = new JMenuItem("Render");
        render.setEnabled(step != null && running == null && !rendering && controller.flowEngine() != null);
        render.setToolTipText(Tooltips.text(step == null ? noStep : running != null ? "Wait until the run has ended" : RENDER_TIP));
        render.addActionListener(e -> renderStep());
        menu.add(render);
        JMenuItem strict = new javax.swing.JCheckBoxMenuItem("Strict", strict());
        strict.setToolTipText(Tooltips.text(STRICT_TIP));
        strict.setEnabled(active != null);
        strict.addActionListener(e -> setStrict(!strict()));
        menu.add(strict);
        menu.addSeparator();
        if (accessController != null) {
            JMenu context = new JMenu("Context: " + ChooserLabel.of(contextText()));
            context.setToolTipText("Auth/Data Profile and custom variables for runs started here");
            fillContext(context.getPopupMenu());
            menu.add(context);
        }
        JMenu route = step == null ? new JMenu("Send via") : RequestSendModeControl.menu(controller, step);
        if (step == null) {
            route.setEnabled(false);
            route.setToolTipText(noStep);
        } else route.setText("Send via (step " + (active.steps().indexOf(step) + 1) + ")");
        menu.add(route);
        return menu;
    }

    private static JLabel title(String text) {
        JLabel title = new JLabel("  " + text);
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(title, UiPalette::muted);
        return title;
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
            List<String> missing = FlowRunContext.missingVariables(flow, onlyStep, variables, strict());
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
        if (accessController != null) fillContext(menu);
        return menu;
    }

    private void fillContext(JPopupMenu menu) {
        menu.add(title("Auth Profile"));
        ButtonGroup auths = new ButtonGroup();
        menu.add(radio(auths, "No Auth Profile", authProfileId.isBlank(), () -> pickAuth("")));
        List<AuthProfile> choices = AuthProfile.anonymousLast(accessController.activeAuthProfiles()).stream()
                .filter(AuthProfile::enabled).toList();
        JMenu anonymous = new JMenu("Anonymous");
        JMenu group = choices.stream().filter(AuthProfile::anonymous).count() > 1 ? anonymous : null;
        for (AuthProfile profile : choices) {
            String role = profile.role().isBlank() ? "" : " (" + profile.role() + ")";
            JMenuItem item = radio(auths, ChooserLabel.of(profile.label() + role), profile.id().equals(authProfileId), () -> pickAuth(profile.id()));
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
            JMenuItem item = radio(datas, ChooserLabel.of(accessController.label(profile)), profile.id().equals(dataProfileId), () -> pickData(profile.id()));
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
        return accessController.dataProfile(dataProfileId).map(accessController::label).map(ChooserLabel::of).orElse("missing");
    }

    private String contextText() {
        List<String> parts = new ArrayList<>();
        if (!authProfileId.isBlank()) parts.add(accessController.authProfile(authProfileId).map(accessController::label).orElse("missing"));
        if (!dataProfileId.isBlank()) parts.add(dataName());
        int custom = customCount();
        if (custom > 0) parts.add(custom + " custom");
        return parts.isEmpty() ? "none" : String.join(" · ", parts);
    }

    /** "as Bob · order 88214 · 2 custom": who and what every run started here uses; no chip while there is nothing. */
    private void updateContextLabel() {
        String text = contextText();
        context.setText((authProfileId.isBlank() ? "with " : "as ") + ChooserLabel.of(text));
        context.setToolTipText(Tooltips.text("Run Context of every run started here: " + text + ". Click to change."));
        context.setVisible(!text.equals("none"));
    }

    /** Menu/button text clipped like other name-based labels. */
    private static final class ChooserLabel {
        static String of(String text) {
            return dev.nquangit.corestra.ui.component.ChooserPopup.clip(text, 32);
        }
    }
}
