package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.ui.component.UniqueLabels;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.*;
import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.execution.*;
import dev.nquangit.corestra.manual.*;
import dev.nquangit.corestra.session.*;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.component.StableSidebarSplitPane;
import dev.nquangit.corestra.ui.flowise.*;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** One editable editor pair for all manual drafts, with explicit step/range execution and runtime variables. */
public final class ManualTestingPanel extends JPanel implements AutoCloseable {
    private final FlowWorkspaceController controller;
    private final FlowWorkspaceController source;
    private final ManualTestRunner runner;
    private final SessionManager sessions;
    private final AccessUiController access;
    private final FlowExecutionLog log;
    private final HttpRequestEditor request;
    private final HttpResponseEditor response;
    private final ManualFlowListPanel flowList;
    private final JComboBox<SessionItem> session = new JComboBox<>();
    /** Variables extracted by earlier steps that have no row yet; shown so their placeholders stay discoverable. */
    private final WrappedText earlierVariables = new WrappedText("");
    /** System clipboard; replaced in headless tests. */
    java.util.function.Consumer<String> clipboard = text -> Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new java.awt.datatransfer.StringSelection(text), null);
    private final JComboBox<String> tool = new JComboBox<>(new String[]{"REPEATER", "PROXY", "SCANNER", "INTRUDER"});
    private final JTextField origins = new JTextField(18), target = new JTextField(30);
    private final JComboBox<ProfileChoice> authProfile = new JComboBox<>(), dataProfile = new JComboBox<>();
    private final ManualProfileSelections profileSelections;
    /** Variable keys that the current Auth/Data selection put into each flow's runtime table. */
    private final Map<String, Set<String>> profileKeys = new HashMap<>();
    private final JPanel optionsRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final JTextField status = new JTextField("Copy a Flowise flow or create a manual flow. Requests are sent only by Run buttons.");
    private final DefaultTableModel variables = new DefaultTableModel(new String[]{"Variable", "Value"}, 0);
    private final JTable variableTable = new JTable(variables);
    private final Map<String, ManualTestRunner.State> states = new HashMap<>();
    private final Map<String, ManualRunProgress> progressByFlow = new HashMap<>();
    private final JLabel progressLabel = new JLabel("Run progress");
    private final Map<String, Long> resetAt = new HashMap<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "corestra-manual-test"); t.setDaemon(true); return t; });
    private final AtomicReference<Thread> activeThread = new AtomicReference<>();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final List<JButton> idleButtons = new ArrayList<>();
    private final JButton stop = iconButton(StyledButton.danger(""), RunIcon.STOP, "Stop the run (a request already sent cannot be recalled)");
    private volatile boolean running, closed;
    private boolean refreshing;
    private String displayedFlow, displayedStep;
    private StoredRequestTemplate displayedTemplate;
    private final StepListPanel steps;
    private final JLayer<JPanel> stepLayer;
    private final JCheckBox keepVariables = new JCheckBox("Keep variables when changing session");
    private final JCheckBox applyInjectRules = new JCheckBox("Apply inject rules for this request", true);
    private JTabbedPane details;
    private ManualWatchPanel watchPanel;

    /** Adds the Watch details tab (run toggle, Probe as, results) over the shared manual Watch hook. */
    public ManualWatchPanel installWatch(dev.nquangit.corestra.manual.ManualWatchHook hook) {
        if (watchPanel == null) { watchPanel = new ManualWatchPanel(hook); details.addTab("Watch", watchPanel); }
        return watchPanel;
    }

    /** Creates the dedicated manual workspace from shared runtime services. */
    public ManualTestingPanel(FlowWorkspaceController controller, FlowWorkspaceController source, ManualTestRunner runner,
                              SessionManager sessions, AccessUiController access, FlowExecutionLog log, MontoyaApi api) {
        super(new BorderLayout(4, 4));
        this.controller = Objects.requireNonNull(controller); this.source = Objects.requireNonNull(source);
        this.runner = Objects.requireNonNull(runner); this.sessions = Objects.requireNonNull(sessions); this.access = Objects.requireNonNull(access); this.log = Objects.requireNonNull(log);
        request = api.userInterface().createHttpRequestEditor(); response = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
        profileSelections = new ManualProfileSelections(api.persistence().extensionData());
        steps = new StepListPanel(controller);
        steps.setBeforeDuplicate(() -> commitDisplayed(true)); // the copy must include unsaved editor text
        flowList = new ManualFlowListPanel(new FlowActions(), id -> progressByFlow.containsKey(id) ? progressByFlow.get(id).overall() : null);
        flowList.filterField().setToolTipText("Filter manual flows by name. Ctrl+Alt+P switches flow from anywhere in this tab.");
        stepLayer = new JLayer<>(steps);
        JPanel shield = new JPanel(); shield.setOpaque(false);
        shield.addMouseListener(new java.awt.event.MouseAdapter() {});
        shield.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {});
        stepLayer.setGlassPane(shield); shield.setVisible(false);
        add(toolbar(), BorderLayout.NORTH);
        JPanel stepPane = new JPanel(new BorderLayout()); stepPane.add(stepLayer, BorderLayout.CENTER);
        progressLabel.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 4));
        progressLabel.setToolTipText("Latest run: green = done, yellow = running/preparing, red = failed, gray = not run/skipped/stopped. HTTP status is shown in row tooltips.");
        JPanel stepHeader = new JPanel(new BorderLayout());
        stepHeader.add(progressLabel, BorderLayout.CENTER);
        JPanel stepActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 1));
        JButton addStep = button("+", this::addRequest);
        addStep.setToolTipText("Add request. Right-click a request to rename, duplicate or delete it.");
        stepActions.add(addStep); stepHeader.add(stepActions, BorderLayout.EAST);
        stepPane.add(stepHeader, BorderLayout.NORTH);
        JSplitPane left = new JSplitPane(JSplitPane.VERTICAL_SPLIT, flowList, stepPane);
        left.setName("manualFlowStepSplit"); left.setResizeWeight(0); left.setDividerLocation(150); left.setBorder(null);
        flowList.setMinimumSize(new Dimension(0, 60)); stepPane.setMinimumSize(new Dimension(0, 80));
        installQuickSwitch();
        JPanel editors = new JPanel(new BorderLayout());
        JPanel address = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        address.add(new JLabel("Target origin")); address.add(target);
        address.add(new RequestSendModeControl(controller));
        var saveRequest = button("Save", () -> { if (commitDisplayed(true)) status("Request saved to the manual flow. No request was sent."); });
        saveRequest.setToolTipText("Save edits without sending. Switching requests or pressing Run also saves automatically."
                + " Inline templates: {{token}}, Bearer {{auth.accessToken}}, {{id|urlEncode}}; replace a placeholder with literal data to override it.");
        address.add(saveRequest);
        target.setToolTipText("Actual routing destination, independent of Host. Exact scheme://host:port; no placeholders.");
        editors.add(address, BorderLayout.NORTH);
        JPanel requestView = new JPanel(new BorderLayout()); requestView.add(request.uiComponent(), BorderLayout.CENTER);
        JPanel responseView = new JPanel(new BorderLayout()); responseView.add(response.uiComponent(), BorderLayout.CENTER);
        for (JPanel view : List.of(requestView, responseView)) { view.setMinimumSize(new Dimension(0, 0)); view.setPreferredSize(new Dimension(100, 100)); }
        JSplitPane messages = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, requestView, responseView); messages.setResizeWeight(.5);
        editors.add(messages, BorderLayout.CENTER);
        details = new JTabbedPane();
        details.addTab("Variables", variablePanel());
        JPanel rules = new JPanel(new BorderLayout());
        JPanel ruleControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        applyInjectRules.setName("manualApplyInjectRules");
        applyInjectRules.setToolTipText("Temporarily skip retained inject rules without changing their Enabled flags. Inline templates, extractors and session injection are separate.");
        applyInjectRules.addActionListener(e -> {
            try { toggleInjectRules(); }
            catch (RuntimeException invalid) { refreshInjectionGate(); error(invalid); }
        });
        ruleControls.add(applyInjectRules);
        rules.add(ruleControls, BorderLayout.NORTH);
        rules.add(new RuleSummaryPanel(controller, Optional::empty, access, () -> ResponseExtractionDialog.available(response.getResponse())), BorderLayout.CENTER);
        details.addTab("Extract / Inject Rules", rules);
        details.addTab("Conditions & Actions", new ConditionActionPanel(controller));
        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT, editors, details); right.setResizeWeight(.75); right.setOneTouchExpandable(true);
        JSplitPane split = new StableSidebarSplitPane(left,
                new FlowEditorLogPanel(right, new FlowLogPanel(controller, log, api)), 270);
        split.setName("manualRequestListSplit");
        add(split, BorderLayout.CENTER); status.setEditable(false); add(status, BorderLayout.SOUTH);
        session.addActionListener(e -> optionsChanged()); tool.addActionListener(e -> optionsChanged());
        origins.addActionListener(e -> optionsChanged());
        origins.setToolTipText("Additional exact origins allowed for a pinned session, comma-separated. Empty = first request origin only.");
        stop.setEnabled(false); stop.addActionListener(e -> cancel());
        authProfile.addActionListener(e -> profileChosen(true)); dataProfile.addActionListener(e -> profileChosen(false));
        for (var combo : List.of(authProfile, dataProfile)) combo.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            // AccessUiController has no change listener; profiles are re-read whenever a list opens.
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) { reloadProfileChoices(); }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        controller.addFlowChangeListener(this::refresh);
        reloadSessions(); reloadProfileChoices(); refresh();
    }

    private JButton iconButton(JButton button, RunIcon icon, String tooltip) {
        button.setIcon(icon); button.setDisabledIcon(icon); button.setToolTipText(tooltip);
        button.getAccessibleContext().setAccessibleName(tooltip); button.setMargin(new Insets(4, 7, 4, 7));
        return button;
    }
    private JButton runButton(RunIcon icon, String tooltip, Runnable action) {
        JButton b = iconButton(StyledButton.success(""), icon, tooltip); idleButtons.add(b);
        b.addActionListener(e -> guarded(action).run()); return b;
    }

    private JPanel toolbar() {
        JPanel all = new JPanel(); all.setLayout(new BoxLayout(all, BoxLayout.Y_AXIS));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        row.add(runButton(RunIcon.PLAY, "Run the selected request", () -> run(0)));
        row.add(runButton(RunIcon.PLAY_FROM, "Run from the selected request to the end", () -> run(1)));
        row.add(runButton(RunIcon.PLAY_ALL, "Run all requests", () -> run(2)));
        row.add(stop);
        JButton reset = iconButton(StyledButton.neutral(""), RunIcon.RESET, "Reset runtime: clear variables, session binding and progress (templates and rules are kept)");
        idleButtons.add(reset); reset.addActionListener(e -> guarded(this::resetRuntime).run()); row.add(reset);
        row.add(Box.createHorizontalStrut(6));
        session.setToolTipText("Session injection runs last. Choose ‘No session injection’ when testing auth fields manually.");
        session.setPreferredSize(new Dimension(220, 26));
        JButton reloadSessions = button("Reload", this::reloadSessions); reloadSessions.setToolTipText("Reload session profiles");
        row.add(new JLabel("Session")); row.add(session); row.add(reloadSessions);
        JButton optionsButton = button("Options ▾", () -> { });
        optionsButton.setToolTipText("Rule tool, extra origins and keep-variables options for this runtime");
        optionsButton.addActionListener(e -> {
            optionsRow.setVisible(!optionsRow.isVisible()); optionsButton.setText(optionsRow.isVisible() ? "Options ▴" : "Options ▾");
            all.revalidate(); all.repaint();
        });
        row.add(optionsButton); all.add(row);
        // Rarely changed run options stay collapsed instead of taking a permanent toolbar row.
        tool.setToolTipText("Tool type that Session Handler rule filters see for manual sends");
        optionsRow.add(new JLabel("Rule tool")); optionsRow.add(tool);
        optionsRow.add(new JLabel("Extra origins")); optionsRow.add(origins);
        optionsRow.add(keepVariables); optionsRow.setVisible(false); all.add(optionsRow);
        return all;
    }

    private JPanel variablePanel() {
        variableTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN); variableTable.getColumnModel().getColumn(0).setPreferredWidth(190);
        variableTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        variableTable.setToolTipText("Ctrl+C copies the selected row's {{placeholder}}, Ctrl+Shift+C its value");
        RowActions.on(variableTable)
                .add("Add variable", guarded(() -> variables.addRow(new String[]{"", ""})))
                .copy("Copy placeholder", row -> { String key = Objects.toString(variables.getValueAt(row, 0), "").strip(); return key.isEmpty() ? null : "{{" + key + "}}"; })
                .copyValue("Copy value", row -> Objects.toString(variables.getValueAt(row, 1), ""))
                .clipboard(text -> clipboard.accept(text))
                .separator()
                .remove(guarded(() -> { int row = variableTable.getSelectedRow(); if (row >= 0) variables.removeRow(variableTable.convertRowIndexToModel(row)); }))
                .clearAll("variables", guarded(() -> { FormDialogs.commitEdits(variableTable); variables.setRowCount(0); }))
                .install();
        JPanel panel = new JPanel(new BorderLayout());
        JPanel profiles = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        authProfile.setPreferredSize(new Dimension(200, 26)); dataProfile.setPreferredSize(new Dimension(200, 26));
        authProfile.setToolTipText("Auth Profile whose credentials.* / auth.* values are loaded into the variables. Remembered per manual flow.");
        dataProfile.setToolTipText("Data Profile whose data.* values are loaded. Only profiles without an owner or owned by the chosen Auth Profile are listed.");
        profiles.add(new JLabel("Auth profile")); profiles.add(authProfile); profiles.add(new JLabel("Data profile")); profiles.add(dataProfile);
        panel.add(profiles, BorderLayout.NORTH);
        panel.add(EmptyHint.wrap(variableTable, "No runtime variables. Choose an Auth / Data profile above, or right-click to add one."), BorderLayout.CENTER);
        variables.addTableModelListener(e -> updateSuggestions());
        earlierVariables.setVisible(false);
        panel.add(earlierVariables, BorderLayout.SOUTH); return panel;
    }

    private JButton button(String label, Runnable action) {
        JButton button = StyledButton.neutral(label); idleButtons.add(button);
        button.addActionListener(e -> guarded(action).run()); return button;
    }
    /** "＋ ▾" menu, built on open so "Copy from Flowise…" only shows when there is a Flowise flow. Per-flow actions live on the Flows rows. */
    JPopupMenu flowMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("New flow…", this::newDraft));
        if (!source.flows().isEmpty()) menu.add(menuItem("Copy from Flowise…", this::chooseSource));
        return menu;
    }

    /** Flows-pane callbacks; each re-reads the flow by id because the row may be stale. */
    private final class FlowActions implements ManualFlowListPanel.Actions {
        @Override public void select(FlowDefinition flow) { if (!running && !closed) current(flow).ifPresent(controller::setActiveFlow); }
        @Override public void rename(FlowDefinition flow, String name) { guarded(() -> renameDraft(flow, name)).run(); }
        @Override public void duplicate(FlowDefinition flow) { guarded(() -> duplicateDraft(flow)).run(); }
        @Override public void delete(FlowDefinition flow) { guarded(() -> deleteDraft(flow)).run(); }
        @Override public void analyze(FlowDefinition flow) {
            guarded(() -> { if (commitDisplayed(true)) current(flow).ifPresent(f -> dev.nquangit.corestra.ui.flowise.FlowRuleAnalysisAction.run(
                    ManualTestingPanel.this, controller, f, new ManualFlowImporter()::inlineChangedInjectRules)); }).run();
        }
        @Override public JPopupMenu createMenu() { return flowMenu(); }
    }
    private Optional<FlowDefinition> current(FlowDefinition flow) { return controller.flows().stream().filter(f -> f.id().equals(flow.id())).findFirst(); }

    /** Ctrl+Alt+P anywhere in this tab: keyboard-first flow picker. */
    private void installQuickSwitch() {
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ctrl alt P"), "manualQuickSwitch");
        getActionMap().put("manualQuickSwitch", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { guarded(() -> quickSwitch()).run(); }
        });
    }
    void quickSwitch() {
        ChooserPopup.show(this, "Switch manual flow", "Type to filter · Enter to open", quickSwitchOptions());
    }
    List<ChooserPopup.Option> quickSwitchOptions() {
        var flows = controller.flows(); var labels = flowItems(flows); var active = controller.activeFlow();
        List<ChooserPopup.Option> options = new ArrayList<>();
        for (int i = 0; i < flows.size(); i++) {
            var flow = flows.get(i);
            options.add(new ChooserPopup.Option(labels.get(i).label(), flow.steps().size() + " request(s)",
                    active != null && active.id().equals(flow.id()), false, () -> new FlowActions().select(flow)));
        }
        options.add(new ChooserPopup.Option("New flow…", "", false, true, guarded(this::newDraft)));
        return options;
    }
    private JMenuItem menuItem(String label, Runnable action) {
        JMenuItem item = new JMenuItem(label); item.addActionListener(e -> guarded(action).run()); return item;
    }
    /** Ignores actions while a run is active and reports failures in the status bar. */
    private Runnable guarded(Runnable action) {
        return () -> { if (running || closed) return; try { action.run(); } catch (RuntimeException ex) { error(ex); } };
    }

    /** Copies a Flowise flow without altering its original definitions, state or native editors. */
    public void copyFrom(FlowDefinition flow) {
        assertIdle(); if (!commitDisplayed(true)) return;
        var copy = new ManualFlowImporter().copy(flow, source.flows());
        List<FlowDefinition> combined = new ArrayList<>(controller.flows()); combined.addAll(copy.flows());
        controller.replaceAll(combined); controller.setActiveFlow(copy.flows().getFirst());
        status("Copied " + copy.flows().size() + " manual flow(s); " + copy.notices().size() + " injection rule(s) retained in Rules.");
        if (!copy.notices().isEmpty()) {
            JTextArea text = new JTextArea(String.join("\n", copy.notices()), 10, 70); text.setEditable(false); text.setCaretPosition(0);
            JOptionPane.showMessageDialog(this, new JScrollPane(text), "Manual copy: retained injection rules", JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private void chooseSource() {
        FlowItem[] items = flowItems(source.flows()).toArray(FlowItem[]::new);
        if (items.length == 0) throw new IllegalArgumentException("No Flowise flow to copy");
        var item = (FlowItem)JOptionPane.showInputDialog(this, "Choose a source flow", "Copy to Manual Testing", JOptionPane.PLAIN_MESSAGE, null, items, items[0]);
        if (item != null) source.flows().stream().filter(f -> f.id().equals(item.id())).findFirst().ifPresent(this::copyFrom);
    }
    private void newDraft() {
        if (!commitDisplayed(true)) return;
        String label = JOptionPane.showInputDialog(this, "Manual flow name", "Manual test"); if (label == null || label.isBlank()) return;
        var flow = new FlowDefinition(UUID.randomUUID().toString(), label, "", true, List.of(), null, null, null);
        controller.addFlow(flow); controller.setActiveFlow(flow); addRequest();
    }
    private void renameDraft(FlowDefinition flow, String name) {
        if (!commitDisplayed(true)) return;
        current(flow).ifPresent(f -> controller.updateFlow(new FlowDefinition(f.id(), name, f.description(), f.enabled(), f.steps(), f.rules(), f.aggregation(), f.triggerConfig())));
    }
    /** Copies the saved flow (unsaved editor text first) under a unique "(copy)" name, right after the original. */
    void duplicateDraft(FlowDefinition flow) {
        if (!commitDisplayed(true)) return;
        var f = current(flow).orElse(null); if (f == null) return;
        var copy = new FlowDefinition(UUID.randomUUID().toString(), dev.nquangit.corestra.util.Duplicates.copyName(f.name(), controller.flows().stream().map(FlowDefinition::name).toList()),
                f.description(), f.enabled(), f.steps(), f.rules(), f.aggregation(), f.triggerConfig());
        profileSelections.put(copy.id(), profileSelections.get(f.id()));
        controller.replaceAll(dev.nquangit.corestra.util.Duplicates.insertAfter(controller.flows(), controller.flows().indexOf(f), copy));
        controller.setActiveFlow(copy);
        status("Duplicated ‘" + f.name() + "’. Runtime variables and session binding are not copied.");
    }
    private void deleteDraft(FlowDefinition flow) {
        var f = current(flow).orElse(null); if (f == null) return;
        if (JOptionPane.showConfirmDialog(this, "Delete manual flow ‘" + f.name() + "’?", "Delete manual flow", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            if (f.id().equals(displayedFlow)) { displayedFlow = null; displayedStep = null; }
            controller.removeFlow(f);
        }
    }
    private void addRequest() {
        var f = controller.activeFlow(); if (f == null || !commitDisplayed(true)) return; f = controller.activeFlow();
        var t = new StoredRequestTemplate("GET", "https", "example.test", 443, "/", List.of(), "");
        var s = new FlowStep(UUID.randomUUID().toString(), "Request " + (f.steps().size() + 1), true, "", t, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        List<FlowStep> list = new ArrayList<>(f.steps()); list.add(s); updateSteps(f, list); controller.setSelectedStep(s);
    }
    private void updateSteps(FlowDefinition f, List<FlowStep> list) {
        controller.updateFlow(new FlowDefinition(f.id(), f.name(), f.description(), f.enabled(), list, f.rules(), f.aggregation(), f.triggerConfig()));
    }

    private boolean commitDisplayed(boolean show) {
        if (displayedFlow == null || displayedStep == null) return true;
        var flow = controller.flows().stream().filter(f -> f.id().equals(displayedFlow)).findFirst().orElse(null);
        if (flow == null) return true;
        var step = flow.steps().stream().filter(s -> s.id().equals(displayedStep)).findFirst().orElse(null); if (step == null) return true;
        try {
            if (!request.isModified() && Objects.equals(target.getText(), ManualRequestCodec.origin(step.requestTemplate()))) return true;
            var edited = request.getRequest(); if (edited == null) throw new IllegalArgumentException("No valid request in the editor");
            var template = ManualRequestCodec.parse(target.getText(), edited.toString());
            var updated = step.withRequestTemplate(template);
            if (!updated.equals(step)) updateSteps(flow, flow.steps().stream().map(s -> s.id().equals(updated.id()) ? updated : s).toList());
            displayedTemplate = template; return true;
        } catch (RuntimeException e) { status("Template not saved: " + e.getMessage()); if (show) error(e); return false; }
    }

    private Map<String, String> editedVariables() {
        if (variableTable.isEditing() && !variableTable.getCellEditor().stopCellEditing()) throw new IllegalArgumentException("Finish editing the variable cell");
        Map<String, String> values = new LinkedHashMap<>();
        for (int row = 0; row < variables.getRowCount(); row++) {
            String key = Objects.toString(variables.getValueAt(row, 0), "").strip(), value = Objects.toString(variables.getValueAt(row, 1), "");
            if (key.isBlank() && value.isEmpty()) continue;
            if (key.isBlank() || key.chars().anyMatch(c -> Character.isWhitespace(c) || c == '|' || c == '{' || c == '}')) throw new IllegalArgumentException("Invalid variable key at row " + (row + 1));
            if (values.putIfAbsent(key, value) != null) throw new IllegalArgumentException("Duplicate variable: " + key);
        }
        return Map.copyOf(values);
    }
    private ManualRunOptions options() {
        var item = (SessionItem)session.getSelectedItem(); if (item == null) throw new IllegalArgumentException("Choose a session mode");
        return new ManualRunOptions(item.mode(), item.id(), (String)tool.getSelectedItem(), Arrays.stream(origins.getText().split(",")).map(String::strip).filter(s -> !s.isBlank()).toList());
    }
    private void run(int mode) {
        if (!commitDisplayed(true)) return;
        var flow = controller.activeFlow(); if (flow == null || flow.steps().isEmpty()) throw new IllegalArgumentException("Add a request first");
        var selected = controller.selectedStep(); int index = selected == null ? -1 : flow.steps().indexOf(selected);
        if (mode != 2 && index < 0) throw new IllegalArgumentException("Select a request");
        int first = mode == 2 ? 0 : index, last = mode == 0 ? index : flow.steps().size() - 1;
        var input = editedVariables(); var config = options(); var previous = states.getOrDefault(flow.id(), ManualTestRunner.State.empty());
        if (states.containsKey(flow.id()) && !previous.options().equals(config) && !keepVariables.isSelected())
            throw new IllegalArgumentException("Session options changed. Reset runtime first, or explicitly enable Keep variables when changing session.");
        var progress = new ManualRunProgress(flow, first, last, mode == 0);
        progressByFlow.put(flow.id(), progress);
        cancelled.set(false); setRunning(true); showProgress(); status("Running ‘" + flow.name() + "’…");
        executor.submit(() -> {
            activeThread.set(Thread.currentThread());
            try {
                var outcome = runner.run(flow, first, last, mode == 0, input, previous, config, cancelled, event ->
                    SwingUtilities.invokeLater(() -> {
                        if (closed || !running || progressByFlow.get(flow.id()) != progress) return;
                        progress.accept(event, cancelled.get()); showProgress();
                        if (event.phase() == StepExecutionProgress.Phase.STARTED && !cancelled.get())
                            status("Running ‘" + event.flowName() + " / " + event.stepName() + "’"
                                    + (event.attempt() > 1 ? " — attempt " + event.attempt() : "") + "…");
                    }));
                SwingUtilities.invokeLater(() -> {
                    if (closed) return;
                    progress.finish(cancelled.get()); showProgress();
                    states.put(flow.id(), outcome.state());
                    if (controller.activeFlow() != null && controller.activeFlow().id().equals(flow.id())) {
                        showVariables(outcome.state().variables()); showResponse();

                    }
                    boolean failedSteps = outcome.result().stepRecords().stream().anyMatch(r -> !r.success());
                    status(cancelled.get() ? "Stopped. Review the log; a request already sent cannot be recalled."
                            : outcome.result().success() ? "Completed" + (failedSteps ? " with failed steps" : "") + " — " + outcome.result().stepRecords().size() + " request(s); inspect responses in Flow Log"
                            : "FAILED — " + outcome.result().failureMessage());
                });
            } catch (Exception e) { SwingUtilities.invokeLater(() -> { if (!closed) { progress.finish(cancelled.get()); showProgress(); status("Stopped: " + e.getMessage()); } }); }
            finally { activeThread.set(null); Thread.interrupted(); SwingUtilities.invokeLater(() -> { if (!closed) setRunning(false); }); }
        });
    }

    private void refresh() {
        if (refreshing || closed) return; refreshing = true;
        try {
            var active = controller.activeFlow(); var selected = controller.selectedStep();
            String nextFlow = active == null ? null : active.id(), nextStep = selected == null ? null : selected.id();
            boolean changed = !Objects.equals(displayedFlow, nextFlow) || !Objects.equals(displayedStep, nextStep);
            if (changed && displayedFlow != null) {
                if (!commitDisplayed(false)) {
                    var old = controller.flows().stream().filter(f -> f.id().equals(displayedFlow)).findFirst().orElse(null);
                    if (old != null) { controller.setActiveFlow(old); old.steps().stream().filter(s -> s.id().equals(displayedStep)).findFirst().ifPresent(controller::setSelectedStep); return; }
                }
                if (!Objects.equals(displayedFlow, nextFlow) && states.containsKey(displayedFlow)) {
                    var state = states.get(displayedFlow); states.put(displayedFlow, new ManualTestRunner.State(editedVariables(), state.history(), state.binding(), state.options()));
                } else if (!Objects.equals(displayedFlow, nextFlow)) states.put(displayedFlow, new ManualTestRunner.State(editedVariables(), Map.of(), Map.of(), options()));
            }
            active = controller.activeFlow(); selected = controller.selectedStep();
            if (!Objects.equals(displayedFlow, nextFlow)) {
                boolean fresh = !states.containsKey(nextFlow);
                var state = states.getOrDefault(nextFlow, ManualTestRunner.State.empty());
                showVariables(state.variables()); restoreOptions(state.options());
                displayedFlow = nextFlow; reloadProfileChoices();
                if (fresh) { profileKeys.remove(nextFlow); applyProfileVariables(); }
            }
            displayedFlow = nextFlow; displayedStep = nextStep;
            if (selected == null) { request.setRequest(HttpRequest.httpRequest("")); response.setResponse(HttpResponse.httpResponse("")); displayedTemplate = null; target.setText(""); }
            else if (changed || !Objects.equals(displayedTemplate, selected.requestTemplate())) {
                request.setRequest(HttpRequest.httpRequest(ManualRequestCodec.format(selected.requestTemplate())));
                displayedTemplate = selected.requestTemplate(); target.setText(ManualRequestCodec.origin(displayedTemplate));
            }
            refreshInjectionGate();
            flowList.setFlows(controller.flows(), nextFlow);
            var ids = controller.flows().stream().map(FlowDefinition::id).toList(); states.keySet().retainAll(ids); resetAt.keySet().retainAll(ids); progressByFlow.keySet().retainAll(ids);
            profileKeys.keySet().retainAll(ids); profileSelections.retainFlows(ids);
            showProgress();
            showResponse(); updateSuggestions();
        } catch (RuntimeException e) {
            status("Could not switch request: " + e.getMessage());
            var old = controller.flows().stream().filter(f -> f.id().equals(displayedFlow)).findFirst().orElse(null);
            if (old != null) { controller.setActiveFlow(old); old.steps().stream().filter(s -> s.id().equals(displayedStep)).findFirst().ifPresent(controller::setSelectedStep); }
        }
        finally { refreshing = false; }
    }
    private void updateSuggestions() {
        var rows = new HashSet<String>();
        for (int i = 0; i < variables.getRowCount(); i++) rows.add(Objects.toString(variables.getValueAt(i, 0), "").strip());
        var keys = new TreeSet<String>();
        var flow = controller.activeFlow(); var selected = controller.selectedStep();
        if (flow != null && selected != null) {
            for (var step : flow.steps()) {
                if (step.id().equals(selected.id())) break;
                if (step.enabled()) step.extractRules().stream().filter(r -> r.enabled()).forEach(r -> keys.add(r.targetVariableName()));
            }
        }
        keys.removeAll(rows);
        earlierVariables.setText("Earlier steps extract: " + String.join(", ", keys.stream().map(k -> "{{" + k + "}}").toList())
                + ". Select a row: Ctrl+C copies its placeholder, Ctrl+Shift+C its value.");
        earlierVariables.setVisible(!keys.isEmpty());
    }

    private void toggleInjectRules() {
        if (refreshing || closed) return;
        if (running) { refreshInjectionGate(); return; }
        boolean apply = applyInjectRules.isSelected();
        if (!commitDisplayed(true)) { refreshInjectionGate(); return; }
        var flow = controller.activeFlow(); var step = controller.selectedStep();
        if (flow == null || step == null || !Objects.equals(displayedFlow, flow.id())
                || !Objects.equals(displayedStep, step.id()) || !flow.hasStep(step.id())) {
            refreshInjectionGate(); return;
        }
        var updated = step.withManualInjectRulesEnabled(apply);
        updateSteps(flow, flow.steps().stream().map(s -> s.id().equals(step.id()) ? updated : s).toList());
        status(apply ? "Inject rules restored for this manual request; only individually enabled rules will run."
                : "Inject rules paused for this manual request; individual Enabled flags are preserved. Inline templates, extractors and session injection remain active.");
    }

    private void refreshInjectionGate() {
        var flow = controller.activeFlow(); var step = controller.selectedStep();
        boolean valid = flow != null && step != null && flow.hasStep(step.id());
        applyInjectRules.setSelected(!valid || step.manualInjectRulesEnabled());
        applyInjectRules.setEnabled(valid && !running && !closed);
    }

    private void showVariables(Map<String, String> values) { variables.setRowCount(0); values.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> variables.addRow(new String[]{e.getKey(), e.getValue()})); }
    private void showResponse() {
        var entry = log.snapshot().stream().filter(e -> Objects.equals(e.flowId(), displayedFlow) && Objects.equals(e.stepId(), displayedStep)
                && e.completedAtEpochMillis() >= resetAt.getOrDefault(displayedFlow, 0L)).findFirst();
        response.setResponse(HttpResponse.httpResponse(entry.map(FlowExecutionLog.Entry::response).orElse("")));
        if (response.uiComponent() instanceof JComponent component)
            component.setToolTipText(entry.map(e -> e.success() ? "Last response" : e.errorMessage()).orElse("No retained response for this step"));
    }
    private void reloadSessions() {
        var previous = (SessionItem)session.getSelectedItem(); boolean was = refreshing; refreshing = true;
        session.removeAllItems(); session.addItem(new SessionItem(ManualRunOptions.Mode.SCOPED, "", "Session Handler scope / selection"));
        session.addItem(new SessionItem(ManualRunOptions.Mode.ASK, "", "Ask once for this runtime")); session.addItem(new SessionItem(ManualRunOptions.Mode.NONE, "", "No session injection"));
        sessions.profiles().stream().filter(SessionProfile::enabled).forEach(p -> session.addItem(new SessionItem(ManualRunOptions.Mode.FIXED, p.id(), "Use: " + p.name())));
        if (previous != null) {
            boolean restored = false;
            for (int i = 0; i < session.getItemCount(); i++) if (session.getItemAt(i).id().equals(previous.id()) && session.getItemAt(i).mode() == previous.mode()) { session.setSelectedIndex(i); restored = true; break; }
            // Keep a disabled/deleted selection explicit; never silently fall back to scope.
            if (!restored) { session.addItem(new SessionItem(previous.mode(), previous.id(), previous.label() + " (unavailable)")); session.setSelectedIndex(session.getItemCount() - 1); }
        }
        refreshing = was;
    }
    private void restoreOptions(ManualRunOptions options) {
        int chosen = -1;
        for (int i = 0; i < session.getItemCount(); i++) if (session.getItemAt(i).mode() == options.mode() && session.getItemAt(i).id().equals(options.profileId())) { chosen = i; break; }
        if (chosen < 0) {
            String missing = sessions.profiles().stream().filter(p -> p.id().equals(options.profileId())).map(SessionProfile::name).findFirst().orElse("deleted session");
            session.addItem(new SessionItem(options.mode(), options.profileId(), "Unavailable: " + missing)); chosen = session.getItemCount() - 1;
        }
        session.setSelectedIndex(chosen); tool.setSelectedItem(options.tool()); origins.setText(String.join(", ", options.additionalOrigins()));
    }
    private void optionsChanged() {
        if (refreshing || running || displayedFlow == null) return;
        Map<String, String> retained = keepVariables.isSelected() ? editedVariables() : Map.of();
        resetRuntime(); if (!retained.isEmpty()) showVariables(retained);
        if (!retained.isEmpty()) status("Session binding cleared; variables deliberately retained. Review actor-specific values before sending.");
    }
    private void resetRuntime() {
        if (displayedFlow == null) return;
        progressByFlow.remove(displayedFlow); showProgress();
        states.remove(displayedFlow); resetAt.put(displayedFlow, System.currentTimeMillis()); showVariables(Map.of()); showResponse();
        profileKeys.remove(displayedFlow);
        status("Runtime cleared. Templates and rules are preserved; the next run obtains a fresh session binding.");
        applyProfileVariables();
    }

    /** Rebuilds both profile lists from the current Access Testing profiles and the displayed flow's stored selection. */
    private void reloadProfileChoices() {
        boolean was = refreshing; refreshing = true;
        try {
            var stored = displayedFlow == null ? ManualProfileSelections.Selection.NONE : profileSelections.get(displayedFlow);
            var auths = access.authProfiles(); var datas = access.dataProfiles();
            fillChoices(authProfile, stored.authProfileId(),
                    auths.stream().filter(AuthProfile::enabled).map(a -> Map.entry(a.id(), a.name())).toList(),
                    id -> auths.stream().filter(a -> a.id().equals(id)).findFirst().map(a -> a.name() + " (disabled)").orElse("(missing) deleted Auth Profile"));
            String authId = stored.authProfileId();
            fillChoices(dataProfile, stored.dataProfileId(),
                    datas.stream().filter(DataProfile::enabled).filter(d -> d.ownerAuthProfileId().isBlank() || d.ownerAuthProfileId().equals(authId))
                            .map(d -> Map.entry(d.id(), d.name())).toList(),
                    id -> datas.stream().filter(d -> d.id().equals(id)).findFirst()
                            .map(d -> d.name() + (d.enabled() ? " (other Auth Profile)" : " (disabled)")).orElse("(missing) deleted Data Profile"));
            boolean editable = displayedFlow != null && !running && !closed;
            authProfile.setEnabled(editable); dataProfile.setEnabled(editable);
        } finally { refreshing = was; }
    }
    private static void fillChoices(JComboBox<ProfileChoice> combo, String selectedId, List<Map.Entry<String, String>> available,
                                    java.util.function.Function<String, String> unavailableLabel) {
        combo.removeAllItems(); combo.addItem(new ProfileChoice("", "None"));
        List<String> labels = UniqueLabels.of(available.stream().map(Map.Entry::getValue).toList());
        for (int i = 0; i < available.size(); i++) combo.addItem(new ProfileChoice(available.get(i).getKey(), labels.get(i)));
        for (int i = 0; i < combo.getItemCount(); i++) if (combo.getItemAt(i).id().equals(selectedId)) { combo.setSelectedIndex(i); return; }
        // A stored choice that is gone stays visible and selected; it is never swapped for another profile.
        combo.addItem(new ProfileChoice(selectedId, unavailableLabel.apply(selectedId))); combo.setSelectedIndex(combo.getItemCount() - 1);
    }
    private void profileChosen(boolean authChanged) {
        if (refreshing || running || closed || displayedFlow == null) return;
        String auth = authProfile.getSelectedItem() instanceof ProfileChoice c ? c.id() : "";
        String data = dataProfile.getSelectedItem() instanceof ProfileChoice c ? c.id() : "";
        String dropped = null;
        if (authChanged && !data.isEmpty()) {
            String dataId = data;
            var owner = access.dataProfiles().stream().filter(d -> d.id().equals(dataId)).findFirst().map(DataProfile::ownerAuthProfileId).orElse("");
            if (!owner.isBlank() && !owner.equals(auth)) { dropped = Objects.toString(dataProfile.getSelectedItem()); data = ""; }
        }
        profileSelections.put(displayedFlow, new ManualProfileSelections.Selection(auth, data));
        reloadProfileChoices();
        applyProfileVariables();
        if (dropped != null) status("Data profile ‘" + dropped + "’ cleared: it belongs to a different Auth Profile.");
    }
    /** Replaces the variables the previous selection loaded with the current selection's values; user rows are kept. */
    private void applyProfileVariables() {
        if (displayedFlow == null) return;
        var selection = profileSelections.get(displayedFlow);
        try {
            AuthProfile auth = null; DataProfile data = null;
            if (!selection.authProfileId().isEmpty()) auth = access.authProfiles().stream().filter(p -> p.id().equals(selection.authProfileId()) && p.enabled()).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Selected Auth Profile is missing or disabled; its variables were not loaded"));
            if (!selection.dataProfileId().isEmpty()) data = access.dataProfiles().stream().filter(p -> p.id().equals(selection.dataProfileId()) && p.enabled()).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Selected Data Profile is missing or disabled; its variables were not loaded"));
            if (data != null && !data.ownerAuthProfileId().isBlank() && (auth == null || !data.ownerAuthProfileId().equals(auth.id())))
                throw new IllegalArgumentException("Data Profile belongs to a different Auth Profile; its variables were not loaded");
            var values = FlowRunContext.variables(auth, data, Map.of());
            showVariables(ManualProfileSelections.replaceProfileValues(editedVariables(), profileKeys.getOrDefault(displayedFlow, Set.of()), values));
            profileKeys.put(displayedFlow, Set.copyOf(values.keySet()));
            if (!values.isEmpty()) status("Loaded " + values.size() + " variable(s) from the selected profile(s). No request was sent.");
        } catch (RuntimeException e) { status(e.getMessage()); }
    }
    private void setRunning(boolean value) {
        running = value; idleButtons.forEach(b -> b.setEnabled(!value)); flowList.setEditable(!value); session.setEnabled(!value); tool.setEnabled(!value); origins.setEnabled(!value);
        authProfile.setEnabled(!value && displayedFlow != null); dataProfile.setEnabled(!value && displayedFlow != null);
        target.setEnabled(!value); variableTable.setEnabled(!value); stepLayer.getGlassPane().setVisible(value); keepVariables.setEnabled(!value); stop.setEnabled(value);
        refreshInjectionGate();
        showProgress();
        // Editing the native template is allowed while a run uses its immutable snapshot; it is saved before the next run.
    }
    private void cancel() { cancelled.set(true); Thread thread = activeThread.get(); if (thread != null) thread.interrupt(); status("Stopping… waiting for the current send to return; no further manual request will be sent."); }
    /** Rejects project cleanup/import while a request may still be in flight. */
    public void assertIdle() { if (running) throw new IllegalStateException("Stop the active Manual Testing run and wait for it to finish first"); if (closed) throw new IllegalStateException("Manual Testing is closed"); }
    /** Clears runtime and draft configuration during explicit project cleanup. */
    public void clearWorkspace() { assertIdle(); displayedFlow = null; displayedStep = null; states.clear(); profileKeys.clear(); resetAt.clear(); progressByFlow.clear(); log.clear(); controller.replaceAll(List.of()); controller.setActiveFlow(null); showVariables(Map.of()); showProgress(); }
    /** Drops all actor-specific continuation state after importing/replacing project configuration. */
    public void resetAllRuntime() {
        assertIdle(); states.clear(); resetAt.clear(); progressByFlow.clear(); log.clear(); showProgress();
        boolean was = refreshing; refreshing = true;
        try { reloadSessions(); restoreOptions(ManualRunOptions.defaults()); } finally { refreshing = was; }
        showVariables(Map.of()); showResponse();
        profileKeys.clear(); reloadProfileChoices(); applyProfileVariables();
    }
    private void status(String text) { status.setText(text); status.setCaretPosition(0); status.setToolTipText(text); }
    private void error(RuntimeException e) { status(e.getMessage()); JOptionPane.showMessageDialog(this, e.getMessage(), "Manual Testing", JOptionPane.ERROR_MESSAGE); }
    @Override public void close() {
        closed = true; cancelled.set(true); Thread active = activeThread.get(); if (active != null) active.interrupt(); executor.shutdownNow();
        Runnable cleanup = () -> { states.clear(); progressByFlow.clear(); log.clear(); refreshInjectionGate(); status("Manual Testing closed"); };
        if (SwingUtilities.isEventDispatchThread()) cleanup.run(); else SwingUtilities.invokeLater(cleanup);
    }
    private void showProgress() {
        var flow = controller.activeFlow(); var progress = flow == null ? null : progressByFlow.get(flow.id());
        steps.setExecutionStatuses(flow == null ? null : flow.id(), progress == null ? Map.of() : progress.snapshot());
        flowList.repaint(); // the Flows dot reads the latest progress at paint time
        progressLabel.setText(progress == null ? "Run progress · not run" : (running ? "Running · " : "Last run · ") + progress.summary());
    }
    private record FlowItem(String id, String label) { @Override public String toString() { return label; } }
    private static List<FlowItem> flowItems(List<FlowDefinition> flows) {
        List<String> labels = UniqueLabels.of(flows.stream().map(FlowDefinition::name).toList());
        List<FlowItem> items = new ArrayList<>();
        for (int i = 0; i < flows.size(); i++) items.add(new FlowItem(flows.get(i).id(), labels.get(i)));
        return items;
    }
    private record SessionItem(ManualRunOptions.Mode mode, String id, String label) { @Override public String toString() { return label; } }
    private record ProfileChoice(String id, String label) { @Override public String toString() { return label; } }
}
