package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.actions.People;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.util.UniqueLabels;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.*;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.execution.*;
import dev.nquangit.corestra.manual.*;
import dev.nquangit.corestra.session.*;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.component.StableSidebarSplitPane;
import dev.nquangit.corestra.ui.flowise.*;
import dev.nquangit.corestra.actions.HotkeyAction;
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
    /** Read-only copies of the latest prepared request (sent or render-only), one per side. */
    private final HttpRequestEditor renderedLeft, renderedRight;
    /** Which message each side shows: left Template/Rendered, right Response/Rendered (remembered in preferences). */
    private final JComboBox<String> leftView = new JComboBox<>(new String[]{"Template", "Rendered"});
    private final JComboBox<String> rightView = new JComboBox<>(new String[]{"Response", "Rendered"});
    private final JLabel rightTitle = new JLabel("Response");
    private final JLabel renderedInfoLeft = new JLabel(), renderedInfoRight = new JLabel();
    /** Time of the shown response when the last run did not send its step, so an earlier run got it; "" otherwise. */
    private String earlierResponse = "", renderedInfo = "";
    private final JPanel leftCards = new JPanel(new CardLayout()), rightCards = new JPanel(new CardLayout());
    private final JButton targetButton = StyledButton.neutral("Target…");
    /** Shown while a manual send waits for a fresh TOTP code; sends now with the current code instead. */
    private final JButton totpSendNow = StyledButton.neutral("Send now");
    private int totpWaits;
    private final Runnable removeTotpListener;
    private final burp.api.montoya.persistence.Preferences prefs;
    static final String LEFT_VIEW_PREF = "corestra.manual.view.left", RIGHT_VIEW_PREF = "corestra.manual.view.right";
    /** Breakpoint tab to open ({@link ManualSwapDialog.OpenTab} name) and the tab index last shown (for Last used). */
    static final String BREAKPOINT_TAB_PREF = "corestra.manual.breakpoint.tab", BREAKPOINT_LAST_TAB_PREF = "corestra.manual.breakpoint.lastTab";
    /** Flow selector (Flowise-style tabs with groups) above the single manual workspace. */
    private final FlowTabsPanel flowTabs;
    private final dev.nquangit.corestra.persistence.ProjectSettingsRepository settingsRepo;
    private final JPanel cards = new JPanel(new CardLayout());
    private final FlowLogPanel flowLog;
    /** Actor lanes: stored per flow; runtime (variables, binding, progress, exchanges) is kept per flow and lane. */
    private final ManualLaneStore laneStore;
    private final ManualLaneRunner laneRunner;
    /** Breakpoints and confirmed swaps are runtime-only; neither is written to the manual flow document. */
    private final Map<String, Set<String>> breakpointsByFlow = new ConcurrentHashMap<>();
    private final Map<String, List<ManualSwapModel.SwapEvent>> swapEventsByFlow = new ConcurrentHashMap<>();
    /** The tester's own marks and notes, persisted per project (flow + step). */
    private final ManualMarkStore markStore;
    /** Versions of the requests of each flow and the button over the request. */
    private final ManualVersionStore versionStore;
    final ManualVersionButton versions;
    final java.util.function.Consumer<List<byte[]>> comparer;
    java.util.function.BiFunction<FlowDefinition, java.util.function.Consumer<List<ManualSwapModel.SwapEvent>>, ManualLaneRunner.PauseHandler> pauseHandlers;
    private final Map<String, List<ManualLane>> laneCache = new HashMap<>();
    private final Map<String, String> selectedLanes = new HashMap<>();
    /** Run id of every lane run → its lane (registered before sending; read by Watch on send threads). */
    private final Map<String, LaneKey> runLanes = new ConcurrentHashMap<>();
    private final LaneBar laneBar = new LaneBar(new LaneActions());
    /** Which actors a run uses; shown only with two or more actors. Index 0 = all one by one, 1 = all in parallel, 2 = selected only. */
    private final JComboBox<String> runMode = new JComboBox<>(new String[]{"All actors · one by one", "All actors · in parallel", "Selected actor only"});
    private final JComboBox<LaneItem> responseLane = new JComboBox<>() { // a long company must not push the response bar away
        @Override public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize(); size.width = Math.min(size.width, 16 * getFontMetrics(getFont()).charWidth('m')); return size;
        }
        @Override public String getToolTipText() { return Tooltips.text((getSelectedItem() == null ? "" : getSelectedItem() + "\n") + "Whose response to show; follows the selected actor chip"); }
    };
    private final JPanel responseLaneRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 1));
    private final JLabel laneSummary = new JLabel(" ");
    private final JButton copyVariables;
    private String displayedLane;
    /** Variables extracted by earlier steps that have no row yet; shown so their placeholders stay discoverable. */
    private final WrappedText earlierVariables = new WrappedText("");
    /** System clipboard; replaced in headless tests. */
    java.util.function.Consumer<String> clipboard = text -> Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new java.awt.datatransfer.StringSelection(text), null);
    private final JComboBox<String> tool = new JComboBox<>(new String[]{"REPEATER", "PROXY", "SCANNER", "INTRUDER"});
    private final JTextField origins = new JTextField(18), target = new JTextField(30);
    /** Values that each lane's Auth/Data selection put into its runtime variables, as loaded. */
    private final Map<LaneKey, Map<String, String>> profileKeys = new HashMap<>();
    /** Shows the Options form and returns true on OK; replaced in headless tests. */
    java.util.function.Predicate<JComponent> optionsForm = form -> FormDialogs.showForm(this, form, "Manual run options");
    /** The last removed actor, and the last removed variables, that can be put back. */
    final UndoSlot laneUndo = new UndoSlot(), variableUndo = new UndoSlot();
    /** Asks "message" with {the action, "Keep"}; replaced in headless tests. */
    java.util.function.BiPredicate<String, String> confirm = (message, verb) -> MessageDialogs.confirm(this, message, verb, verb, "Keep");
    /** Saves the request when focus leaves the request editor or Target origin; removed on close. */
    private final java.beans.PropertyChangeListener focusSaver = e -> focusMoved((Component) e.getOldValue(), (Component) e.getNewValue());
    private static final String IDLE = "Requests are sent only by Run buttons.";
    private final JTextField status = new RunBar.Status(IDLE);
    /** The flow whose run result the status shows; null = it shows something else. */
    private String resultFlow;
    private final DefaultTableModel variables = new DefaultTableModel(new String[]{"Variable", "Value"}, 0);
    private final JTable variableTable = new JTable(variables) {
        /** A value too long for one line is edited whole, in Burp's editor. */
        @Override public boolean editCellAt(int row, int column, java.util.EventObject e) {
            if (variablesView == null || convertColumnIndexToModel(column) != 1 || !variablesView.tooLong(row)) return super.editCellAt(row, column, e);
            boolean asked = e == null || e instanceof java.awt.event.ActionEvent || e instanceof java.awt.event.MouseEvent mouse && mouse.getClickCount() >= 2;
            int at = convertRowIndexToModel(row);
            if (asked) SwingUtilities.invokeLater(() -> openFullValue(at));
            return false;
        }
    };
    private ManualVariablesView variablesView;
    private final Map<LaneKey, ManualTestRunner.State> states = new HashMap<>();
    private final Map<LaneKey, ManualRunProgress> progressByLane = new HashMap<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "corestra-manual-test"); t.setDaemon(true); return t; });
    private final AtomicReference<Thread> activeThread = new AtomicReference<>();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final List<JButton> idleButtons = new ArrayList<>();
    /** One Run ⇄ Stop button: its label, look and action always follow {@link #running} (see {@link #applyRunState}). */
    private final StyledButton runStop = StyledButton.primary("Run");
    private final StyledButton runMenuButton = StyledButton.primary("▾");
    private final StyledButton rangeButton = StyledButton.neutral("Run all");
    private final StyledButton rangeMenuButton = StyledButton.neutral("▾");
    private boolean stopping;
    private long lastRunStopClick, runEndedAt;
    static final String RANGE_PREF = "corestra.manual.rangeAction";

    /** The multi-request runs merged into one split button; the last one picked becomes the button's action. */
    enum Range {
        ALL(2, "Run all", RunIcon.PLAY_ALL, "Run all requests", HotkeyAction.MANUAL_RUN_ALL),
        FROM(1, "Run from", RunIcon.PLAY_FROM, "Run from the selected request to the end", HotkeyAction.MANUAL_RUN_FROM),
        TO(3, "Run to", RunIcon.PLAY_TO, "Run from the first request to the selected one", HotkeyAction.MANUAL_RUN_TO_HERE);
        final int mode; final String label; final RunIcon icon; final String tip; final HotkeyAction key;
        Range(int mode, String label, RunIcon icon, String tip, HotkeyAction key) { this.mode = mode; this.label = label; this.icon = icon; this.tip = tip; this.key = key; }
        static Range parse(String name) { for (Range r : values()) if (r.name().equals(name)) return r; return ALL; }
    }
    private Range range = Range.ALL;
    /** Run toolbar buttons and their short labels; the labels are hidden when the toolbar is too narrow. */
    /** Tooltips that name a hotkey; re-run when the user changes hotkeys. */
    private final List<Runnable> keyHints = new ArrayList<>();
    private final Runnable keyHintRefresh = () -> SwingUtilities.invokeLater(() -> keyHints.forEach(Runnable::run));
    private volatile boolean running, closed;
    private boolean refreshing, committing;
    private String displayedFlow, displayedStep;
    private StoredRequestTemplate displayedTemplate;
    private final StepListPanel steps;
    private final JLayer<JPanel> stepLayer;
    private final JCheckBox keepVariables = new dev.nquangit.corestra.ui.component.SwitchBox("Keep variables when changing session");
    private final JCheckBox applyInjectRules = new dev.nquangit.corestra.ui.component.SwitchBox("Apply inject rules for this request", true);
    private JTabbedPane details;
    /** Steps over the detail tabs (Variables · Rules); view kept per flow. */
    private final StepDetailColumn leftColumn;
    private final Map<String, StepDetailColumn.ViewState> viewStates = new HashMap<>();
    java.util.function.Supplier<dev.nquangit.corestra.ui.component.PopOutWindow> popOutFactory; // tests: a headless window
    static final int LEFT_COLUMN_WIDTH = 420;
    private RunBar bar;
    private JComponent editorSwitch, collapseList;
    static final String POP_OUT_BOUNDS_KEY = "corestra.manual.detailWindow.bounds";
    private final ManualCompareView compareView;
    static final String IF_THEN_VIEW = "Manual If/Then"; // rail names are unique; Flowise owns "If/Then"
    private dev.nquangit.corestra.ui.component.ViewRail rail;
    private JComponent railRegion;
    private ConditionActionPanel ifThenView;

    // "throttled: N waiting" before the status text while a run waits for the per-host request throttle.
    private final JLabel throttleLabel = new JLabel();
    private final javax.swing.Timer throttleTimer = new javax.swing.Timer(500, e -> showThrottle());
    private volatile java.util.function.Supplier<String> throttleStatus = () -> "";

    /** The actors that take their data from Data Profile {@code id}, named with their flow. */
    public List<String> actorsWithData(String id) {
        return controller.flows().stream().flatMap(flow -> laneStore.lanes(flow.id()).stream().filter(lane -> id.equals(lane.dataProfileId()))
                .map(lane -> "Manual actor " + shown(lane).name() + " of \"" + flow.name() + "\"")).toList();
    }

    /** Wires the request throttle status (bootstrap). */
    public void setThrottleStatus(java.util.function.Supplier<String> status) { throttleStatus = status == null ? () -> "" : status; }

    private void showThrottle() {
        String text = running ? throttleStatus.get() : "";
        throttleLabel.setForeground(dev.nquangit.corestra.ui.component.UiPalette.Tone.WARN.foreground());
        throttleLabel.setText(text);
        throttleLabel.setVisible(!text.isEmpty());
    }

    /** Puts this tab's Compare view on the root rail; it floats over the request | response area; news dot when actors differ. */
    public void setViewRail(dev.nquangit.corestra.ui.component.ViewRail rail) {
        this.rail = rail;
        rail.addView("Compare", dev.nquangit.corestra.ui.component.ViewRail.Icon.COMPARE, "Compare actors (steps × actors matrix, pair diff)", compareView, this, railRegion);
        compareView.setOnResult(differs -> rail.setNews("Compare", differs));
        rail.addView(IF_THEN_VIEW, dev.nquangit.corestra.ui.component.ViewRail.Icon.BRANCH, "If/Then: conditions and actions of the selected step", ifThenView, this, railRegion);
        rail.setLabel(IF_THEN_VIEW, "If/Then");
        leftColumn.setRailViews(rail, IF_THEN_VIEW);
        Runnable count = () -> rail.setCount(IF_THEN_VIEW, ConditionActionPanel.count(controller.activeFlow(),
                dev.nquangit.corestra.ui.flowise.FlowWorkspacePanel.currentStep(controller.activeFlow(), controller.selectedStep())));
        controller.addFlowChangeListener(count);
        count.run();
    }

    /** Resolves manual runs to their lane for the shared Watch hook; results are shown in the global Watch view. */
    public void installWatch(dev.nquangit.corestra.manual.ManualWatchHook hook) {
        hook.setLaneResolver(this::watchLaneKey);
        hook.setAccountResolver(runAccounts::get); // multi-account watches: the lane's Auth Profile sent it
    }
    /** Run id → Auth Profile id of its lane (only lanes with one); read on the send thread. */
    private final Map<String, String> runAccounts = new ConcurrentHashMap<>();
    private final Map<String, String> watchRunNames = new LinkedHashMap<>();
    /** Display name of a Watch lane key: its lane name, else "Run N" (stable per key). EDT. */
    public String watchLaneLabel(String key) {
        String name = laneName(key);
        if (name != null && !name.isBlank()) return name;
        return watchRunNames.computeIfAbsent(key, k -> "Run " + (watchRunNames.size() + 1));
    }
    /** Watch lane key of a manual run: its lane id; unknown runs keep their run id (shown as "Run N"). Any thread. */
    String watchLaneKey(String runId) { var key = runLanes.get(runId); return key == null ? runId : key.laneId(); }
    /** Lane name for a lane id (displayed flow first); null when unknown. EDT. */
    private String laneName(String laneId) {
        if (displayedFlow != null) { var lane = lane(displayedFlow, laneId); if (lane.isPresent()) return shown(lane.get()).name(); }
        for (var flow : controller.flows()) { var lane = lane(flow.id(), laneId); if (lane.isPresent()) return shown(lane.get()).name(); }
        return null;
    }

    /** Creates the dedicated manual workspace from shared runtime services. */
    public ManualTestingPanel(FlowWorkspaceController controller, FlowWorkspaceController source, ManualTestRunner runner,
                              SessionManager sessions, AccessUiController access, FlowExecutionLog log, MontoyaApi api,
                              java.util.function.Consumer<List<byte[]>> comparer) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller); this.source = Objects.requireNonNull(source);
        this.runner = Objects.requireNonNull(runner); this.sessions = Objects.requireNonNull(sessions); this.access = Objects.requireNonNull(access); this.log = Objects.requireNonNull(log);
        request = api.userInterface().createHttpRequestEditor(); response = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
        renderedLeft = api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        renderedRight = api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        prefs = api.persistence().preferences();
        this.comparer = comparer;
        versionStore = new ManualVersionStore(api.persistence().extensionData());
        versions = new ManualVersionButton(this, controller, versionStore); idleButtons.add(versions.button);
        fullValueEditor = (key, value) -> editFullValue(api, key, value);
        compareView = new ManualCompareView(comparer, stepId -> guarded(() -> promoteStep(stepId)).run(), api.persistence().extensionData());
        compareView.setEmptyActions(guarded(this::newDraft), guarded(this::addLane), guarded(() -> run(2)));
        compareView.setTestAsOthers((stepId, laneId) -> guarded(() -> testAsOtherActors(stepId, laneId)).run());
        laneStore = new ManualLaneStore(api.persistence().extensionData());
        markStore = new ManualMarkStore(api.persistence().extensionData());
        laneRunner = new ManualLaneRunner(runner);
        pauseHandlers = (flow, onSwaps) -> ManualSwapDialog.handler(this, this::laneName,
                laneId -> laneColor(flow.id(), laneId), onSwaps, (pause, draft, laneId) -> laneRunner.render(pause, draft, laneId, cancelled),
                () -> burpRequestEditor(api), () -> breakpointView(api));
        copyVariables = button("Copy variables to ▾", this::showCopyMenu);
        copyVariables.setToolTipText("Copy this actor's variables into another actor (credentials.* / auth.* stay with their actor)");
        steps = new StepListPanel(controller);
        steps.setBreakpointGutter(true, this::isBreakpoint, this::toggleBreakpoint);
        steps.setBeforeRemove(() -> commitDisplayed(false)); // Undo brings the step back as typed
        steps.setBeforeDuplicate(() -> commitDisplayed(true)); // the copy must include unsaved editor text
        steps.setAddAction("Add request", guarded(this::addRequest));
        steps.addRowAction("Promote to Access Testing…", dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST, step -> guarded(this::promote).run());
        steps.addRowAction("Test as the other actors", dev.nquangit.corestra.ui.component.MenuGroup.RUN,
                step -> guarded(() -> testAsOtherActors(step.id(), displayedLane)).run());
        settingsRepo = new dev.nquangit.corestra.persistence.ProjectSettingsRepository(api.persistence());
        flowTabs = new FlowTabsPanel(controller, api, new TabsHost());
        flowTabs.setName("manualFlowTabs");
        hinted(flowTabs, "Manual flows: drag to reorder or group, double-click to rename. Switch flow from anywhere in this tab", dev.nquangit.corestra.actions.HotkeyAction.MANUAL_QUICK_SWITCH);
        stepLayer = new JLayer<>(steps);
        JPanel stepPane = new JPanel(new BorderLayout()); stepPane.add(stepLayer, BorderLayout.CENTER);
        JPanel left = stepPane; stepPane.setMinimumSize(new Dimension(0, 80));
        flowTabs.bindFlowList(this);
        JPanel editors = new JPanel(new BorderLayout());
        target.setToolTipText("Actual routing destination, independent of Host. Exact scheme://host:port; no placeholders.");
        targetButton.setName("manualTarget");
        targetButton.setMargin(new Insets(1, 6, 1, 6));
        targetButton.addActionListener(e -> guarded(this::editTarget).run());
        leftView.setName("manualLeftView"); rightView.setName("manualRightView");
        hinted(leftView, "Left side: the editable template, or the latest prepared request (all {{variables}}, rules and session applied). Cycle layouts", dev.nquangit.corestra.actions.HotkeyAction.MANUAL_CYCLE_VIEW);
        hinted(rightView, "Right side: the latest response, or the latest prepared request. Cycle layouts", dev.nquangit.corestra.actions.HotkeyAction.MANUAL_CYCLE_VIEW);
        leftView.setSelectedItem(Objects.requireNonNullElse(prefs.getString(LEFT_VIEW_PREF), "Template"));
        rightView.setRenderer(new DefaultListCellRenderer() { // the title beside it already says Response
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list, !"Response".equals(value) ? value : earlierResponse.isEmpty() ? "Last run" : "Earlier run", index, selected, focus);
            }
        });
        rightView.setPrototypeDisplayValue("Earlier run"); // its widest text
        rightView.setSelectedItem(Objects.requireNonNullElse(prefs.getString(RIGHT_VIEW_PREF), "Response"));
        if ("Rendered".equals(leftView.getSelectedItem()) && "Rendered".equals(rightView.getSelectedItem())) rightView.setSelectedItem("Response");
        // Rendered is shown on one side only: picking it on one side puts the other side back on its own message.
        leftView.addActionListener(e -> { if ("Rendered".equals(leftView.getSelectedItem())) rightView.setSelectedItem("Response"); viewChanged(); });
        rightView.addActionListener(e -> { if ("Rendered".equals(rightView.getSelectedItem())) leftView.setSelectedItem("Template"); viewChanged(); });
        for (JLabel info : List.of(renderedInfoLeft, renderedInfoRight)) dev.nquangit.corestra.ui.component.ThemeChanges.foreground(info, dev.nquangit.corestra.ui.component.UiPalette::muted);
        leftCards.add(request.uiComponent(), "Template"); leftCards.add(renderedLeft.uiComponent(), "Rendered");
        rightCards.add(response.uiComponent(), "Response"); rightCards.add(renderedRight.uiComponent(), "Rendered");
        var leftHeader = new dev.nquangit.corestra.ui.component.EditorBar(new BorderLayout());
        JPanel leftViewRow = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(FlowLayout.LEFT, 8, 0)); leftViewRow.add(new JLabel("Request")); leftViewRow.add(leftView); leftViewRow.add(versions.button); leftViewRow.add(renderedInfoLeft);
        JPanel targetRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0)); targetRow.add(targetButton);
        leftHeader.add(leftViewRow, BorderLayout.CENTER); leftHeader.add(targetRow, BorderLayout.EAST);
        JPanel requestView = new JPanel(new BorderLayout()); requestView.add(leftCards, BorderLayout.CENTER); requestView.add(leftHeader, BorderLayout.NORTH);
        JPanel responseView = new JPanel(new BorderLayout()); responseView.add(rightCards, BorderLayout.CENTER);
        responseLane.setName("manualResponseLane");
        responseLane.setToolTipText("");
        responseLane.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof LaneItem item) setIcon(new LaneBar.Dot(LaneBar.color(item.index())));
                return this;
            }
        });
        responseLane.addActionListener(e -> {
            // Not guarded(): switching whose response is shown also works during a run.
            if (!refreshing && responseLane.getSelectedItem() instanceof LaneItem item) {
                try { selectLane(item.id()); } catch (RuntimeException ex) { error(ex); }
            }
        });
        responseLaneRow.add(new JLabel("Actor")); responseLaneRow.add(responseLane); responseLaneRow.setVisible(false);
        var rightHeader = new dev.nquangit.corestra.ui.component.EditorBar(new BorderLayout());
        JPanel rightViewRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0)); rightViewRow.add(rightTitle); rightViewRow.add(rightView); rightViewRow.add(renderedInfoRight);
        rightHeader.add(rightViewRow, BorderLayout.CENTER); rightHeader.add(responseLaneRow, BorderLayout.EAST);
        responseView.add(rightHeader, BorderLayout.NORTH);
        dev.nquangit.corestra.ui.component.EditorBar.pair(leftHeader, rightHeader);
        viewChanged();
        for (JPanel view : List.of(requestView, responseView)) { view.setMinimumSize(new Dimension(0, 0)); view.setPreferredSize(new Dimension(100, 100)); }
        // Keeps its ratio when a pinned drawer or a theme change resizes the area (a plain JSplitPane drifts to one side).
        JSplitPane messages = new dev.nquangit.corestra.ui.component.ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, requestView, responseView, .5);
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
        RuleSummaryPanel ruleTables = new RuleSummaryPanel(controller, Optional::empty, access, () -> ResponseExtractionDialog.available(response.getResponse()));
        ruleTables.setBeforeBulkEdit(() -> commitDisplayed(true)); // paste/copy-to-steps rewrite the flow; save editor text first
        ruleTables.useInlineEditor(); // rules are edited in place, as on Flowise steps
        rules.add(ruleTables, BorderLayout.CENTER);
        details.addTab("Rules", rules);
        // Leaving Rules while a rule page has unsaved changes asks first; "Keep editing" stays on Rules.
        details.addChangeListener(event -> {
            if (details.getSelectedComponent() != rules && !ruleTables.confirmLeaveEditor()) details.setSelectedComponent(rules);
        });
        ifThenView = new ConditionActionPanel(controller); // a rail view (setViewRail)
        // Left column = steps over the detail tabs (shared with Flowise); request | response keep the full height.
        leftColumn = new StepDetailColumn("manual", controller, left, details, "Manual",
                () -> popOutFactory != null ? popOutFactory.get() : StepDetailColumn.window(api, POP_OUT_BOUNDS_KEY));
        leftColumn.bindToggleKey(this);
        FlowEditorLogPanel editorLog = new FlowEditorLogPanel(editors, flowLog = new FlowLogPanel(controller, log, api), null, false);
        editorSwitch = editorLog.viewSwitch();
        JComponent editorArea = dev.nquangit.corestra.ui.flowise.FlowSettingsPanel.withStepDetail(controller,
                editorLog,
                new dev.nquangit.corestra.ui.flowise.FlowSettingsPanel(controller, access));
        railRegion = editorArea; // rail views (root rail, right edge) float over the request | response area
        var split = new StableSidebarSplitPane(leftColumn, editorArea, LEFT_COLUMN_WIDTH);
        split.setMinSidebarWidth(340); split.setMaxSidebarRatio(0.45); // the editors keep at least 55% of the width
        split.setName("manualRequestListSplit");
        collapseList = split.collapseButton();
        JPanel body = new JPanel(new BorderLayout()); body.setName("manualBody"); JPanel top = new JPanel(new BorderLayout()); top.add(bar = toolbar(), BorderLayout.NORTH); top.add(answerQuestion, BorderLayout.CENTER); body.add(top, BorderLayout.NORTH); body.add(split, BorderLayout.CENTER);
        JPanel work = new JPanel(new BorderLayout()); work.add(flowTabs, BorderLayout.NORTH); work.add(body, BorderLayout.CENTER);
        cards.add(work, "work"); cards.add(emptyState(), "empty");
        add(cards, BorderLayout.CENTER);
        totpSendNow.setName("manualTotpSendNow"); totpSendNow.setVisible(false);
        totpSendNow.setToolTipText("Stop waiting and send with the TOTP code that is valid now (the server may reject a reused code)");
        totpSendNow.addActionListener(e -> dev.nquangit.corestra.http.transform.TotpReplayGuard.sendNow());
        removeTotpListener = dev.nquangit.corestra.http.transform.TotpReplayGuard.addWaitListener(new dev.nquangit.corestra.http.transform.TotpReplayGuard.WaitListener() {
            @Override public void started(dev.nquangit.corestra.http.transform.TotpReplayGuard.Wait wait) {
                if (!running) return; // waits of other tools (Repeater, Session Handler) are not this tab's business
                long seconds = Math.max(1, Math.floorDiv(wait.untilEpochMillis() - System.currentTimeMillis() + 999, 1000));
                SwingUtilities.invokeLater(() -> {
                    if (closed) return;
                    totpWaits++; totpSendNow.setVisible(true); revalidate();
                    status("Waiting " + seconds + " s for a fresh TOTP code: this secret's code was already used in this " + wait.periodSeconds()
                            + " s window. Send now uses the current code. Change it per Auth Profile (TOTP tab → Code reuse) or in Project > Extension.");
                });
            }
            @Override public void ended(dev.nquangit.corestra.http.transform.TotpReplayGuard.Wait wait) {
                SwingUtilities.invokeLater(() -> { if (totpWaits > 0 && --totpWaits == 0) { totpSendNow.setVisible(false); revalidate(); } });
            }
        });
        runStop.setName("manualRunStop");
        runStop.addActionListener(e -> runStopClicked());
        keyHints.add(this::applyRunState); keyHints.add(this::applyRange); // tooltips carry the current hotkeys
        dev.nquangit.corestra.ui.component.ThemeChanges.onChange(this, () -> { applyRunState(); applyRange(); }); // as wide as their texts
        applyRunState();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("permanentFocusOwner", focusSaver);
        getActionMap().put("manualSave", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { guarded(() -> saveNow()).run(); }
        });
        dev.nquangit.corestra.ui.component.HotkeyBinder.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, dev.nquangit.corestra.actions.HotkeyAction.MANUAL_SAVE, "manualSave");
        installHotkeys();
        dev.nquangit.corestra.actions.Hotkeys.addListener(keyHintRefresh);
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    private JButton iconButton(JButton button, RunIcon icon, String tooltip) {
        button.setIcon(icon); button.setDisabledIcon(icon); button.setToolTipText(Tooltips.text(tooltip));
        button.getAccessibleContext().setAccessibleName(tooltip); button.setMargin(new Insets(4, 7, 4, 7));
        return button;
    }
    /** Sets {@code text} plus the current key of {@code key} as tooltip, now and whenever hotkeys change. */
    private void hinted(JComponent component, String text, dev.nquangit.corestra.actions.HotkeyAction key) {
        Runnable apply = () -> {
            String tip = text + dev.nquangit.corestra.actions.Hotkeys.hint(key);
            component.setToolTipText(Tooltips.text(tip));
            if (component instanceof JButton && ((JButton) component).getText().isEmpty()) component.getAccessibleContext().setAccessibleName(tip);
        };
        apply.run(); keyHints.add(apply);
    }

    /** Two buttons drawn as one split button (main action + small ▾). */
    private static JPanel split(JButton main, JButton caret) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 1, 0));
        p.setOpaque(false);
        caret.setMargin(new Insets(2, 4, 2, 4));
        p.add(main); p.add(caret);
        return p;
    }

    private void runStopClicked() {
        long now = System.currentTimeMillis();
        if (now - lastRunStopClick < 400) return; // a double-click must not start a run and stop it at once
        lastRunStopClick = now;
        if (running) { if (!stopping) cancel(); }
        // A Stop aimed at a run that ended a moment ago must not start a new one.
        else if (now - runEndedAt >= 700) guarded(() -> run(0)).run();
    }

    /** Label, look, tooltip and enabled state of Run ⇄ Stop, derived only from {@link #running} and {@link #stopping}. */
    private void applyRunState() {
        String label = !running ? "Run" : stopping ? "Stopping…" : "Stop";
        runStop.setPreferredSize(null);
        int width = 0;
        for (String text : List.of("Run", "Stop", "Stopping…")) { runStop.setText(text); width = Math.max(width, runStop.getPreferredSize().width); }
        runStop.setText(label);
        runStop.setIcon(running ? (stopping ? null : RunIcon.STOP) : RunIcon.PLAY);
        Dimension pref = runStop.getPreferredSize();
        runStop.setPreferredSize(new Dimension(Math.max(width, pref.width), pref.height)); // the bar never jumps
        runStop.setRunning(running);
        runStop.setEnabled(!stopping);
        String tip = running ? "Stop the run (a request already sent cannot be recalled)" + dev.nquangit.corestra.actions.Hotkeys.hint(HotkeyAction.MANUAL_CANCEL)
                : "Run the selected request" + dev.nquangit.corestra.actions.Hotkeys.hint(HotkeyAction.MANUAL_RUN_SELECTED);
        runStop.setToolTipText(Tooltips.text(tip));
        runStop.getAccessibleContext().setAccessibleName(label);
    }

    private void applyRange() {
        rangeButton.setPreferredSize(null);
        int width = 0;
        for (Range r : Range.values()) { rangeButton.setText(r.label); rangeButton.setIcon(r.icon); width = Math.max(width, rangeButton.getPreferredSize().width); }
        rangeButton.setText(range.label);
        rangeButton.setIcon(range.icon); rangeButton.setDisabledIcon(range.icon);
        rangeButton.setPreferredSize(new Dimension(width, rangeButton.getPreferredSize().height)); // other buttons never shift
        if (!running) hintedOnce(rangeButton, range.tip + (runMode.isVisible() ? " · " + runMode.getSelectedItem() : ""), range.key);
    }

    private void hintedOnce(JComponent c, String text, HotkeyAction key) { c.setToolTipText(Tooltips.text(text + dev.nquangit.corestra.actions.Hotkeys.hint(key))); }

    private void showRunMenu() {
        if (running) return;
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("Run selected request" + dev.nquangit.corestra.actions.Hotkeys.hint(HotkeyAction.MANUAL_RUN_SELECTED), () -> run(0)));
        menu.add(renderItem());
        menu.show(runMenuButton, 0, runMenuButton.getHeight());
    }
    private JMenuItem renderItem() {
        JMenuItem render = menuItem("Render (prepare, don't send)" + dev.nquangit.corestra.actions.Hotkeys.hint(HotkeyAction.MANUAL_RENDER), () -> run(4));
        render.setToolTipText("Prepares the selected request as it would be sent; earlier requests of the flow are sent first");
        return render;
    }

    /** "⋯": everything the bar has no button for. */
    JPopupMenu moreMenu() {
        JPopupMenu menu = new JPopupMenu();
        if (laneUndo.available()) { menu.add(menuItem(laneUndo.label(), laneUndo::run)); menu.addSeparator(); }
        menu.add(renderItem());
        JMenuItem reset = menuItem("Reset runtime…", this::confirmResetRuntime);
        reset.setToolTipText("Clear variables, session binding and progress of every actor (templates and rules are kept)");
        menu.add(reset);
        menu.addSeparator();
        if (controller.selectedStep() != null) {
            JMenu via = RequestSendModeControl.menu(controller, controller.selectedStep());
            via.setText("Send this request via");
            menu.add(via);
        }
        JMenuItem options = menuItem("Options…", this::showOptions);
        options.setName("manualOptions");
        options.setToolTipText("Rule tool, extra origins, keep variables and the breakpoint tab");
        menu.add(options);
        return menu;
    }

    private void confirmResetRuntime() {
        if (confirm.test("Reset the runtime of every actor? Variables, session binding and progress are cleared; templates and rules are kept.",
                "Reset runtime")) resetRuntime();
    }

    private void showRangeMenu(Component at) {
        if (running) return;
        JPopupMenu menu = new JPopupMenu();
        for (Range r : Range.values()) {
            JMenuItem item = menuItem((r == range ? "✓ " : "    ") + r.label + dev.nquangit.corestra.actions.Hotkeys.hint(r.key), () -> {
                range = r; prefs.setString(RANGE_PREF, r.name()); applyRange(); // only picks; the button sends
            });
            item.setToolTipText(Tooltips.text(r.tip));
            menu.add(item);
        }
        if (runMode.isVisible()) { // two or more actors: how they run
            menu.addSeparator();
            for (int i = 0; i < runMode.getItemCount(); i++) {
                int index = i;
                JRadioButtonMenuItem mode = new JRadioButtonMenuItem(runMode.getItemAt(i), runMode.getSelectedIndex() == i);
                mode.addActionListener(e -> runMode.setSelectedIndex(index));
                menu.add(mode);
            }
        }
        menu.show(at, 0, at.getHeight());
    }

    /** The page bar: « · Run · Run all · actors · settings not at their default · status · Editor/Flow Log · ⋯. */
    private RunBar toolbar() {
        JPanel run = row();
        runMenuButton.setName("manualRunMenu");
        runMenuButton.setToolTipText("More: run the selected request, or render it without sending");
        runMenuButton.addActionListener(e -> showRunMenu());
        range = Range.parse(prefs.getString(RANGE_PREF));
        rangeButton.setName("manualRange");
        rangeButton.addActionListener(e -> guarded(() -> run(range.mode)).run());
        rangeMenuButton.setName("manualRangeMenu");
        rangeMenuButton.setToolTipText("Choose what the button runs (nothing is sent until you click it)");
        rangeMenuButton.addActionListener(e -> showRangeMenu(rangeMenuButton));
        runMode.addActionListener(e -> { applyRange(); refreshSettings(); });
        applyRange();
        run.add(collapseList); run.add(Box.createHorizontalStrut(4));
        run.add(split(runStop, runMenuButton)); run.add(Box.createHorizontalStrut(6)); run.add(split(rangeButton, rangeMenuButton));
        StyledButton more = StyledButton.icon("⋯", "More: Render, Reset runtime, Send via, Options");
        more.setName("manualMore");
        more.addActionListener(e -> { if (!running) moreMenu().show(more, 0, more.getHeight()); });
        for (JButton button : List.of(rangeButton, rangeMenuButton, runMenuButton, more)) idleButtons.add(button);
        JPanel end = row(); end.add(editorSwitch); end.add(Box.createHorizontalStrut(8)); end.add(more);
        throttleLabel.setVisible(false);
        JPanel statusArea = new JPanel(new BorderLayout(8, 0)); statusArea.setOpaque(false);
        statusArea.add(throttleLabel, BorderLayout.WEST); statusArea.add(status, BorderLayout.CENTER); statusArea.add(totpSendNow, BorderLayout.EAST);
        laneBar.getActionMap().put("laneUndo", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { if (laneUndo.available()) laneUndo.run(); }
        });
        dev.nquangit.corestra.ui.component.HotkeyBinder.bind(laneBar, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.UNDO_REMOVE, "laneUndo");
        return new RunBar(run, laneBar, statusArea, end);
    }
    private static JPanel row() {
        JPanel row = new JPanel(); row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS)); row.setOpaque(false);
        return row;
    }

    /** One chip per setting that changes what a run sends and is not at its default. */
    private void refreshSettings() {
        if (bar == null) return;
        var flow = controller.activeFlow();
        List<FlowStep> list = flow == null ? List.of() : flow.steps();
        List<RunBar.Setting> out = new ArrayList<>();
        if (flow != null && lanes(flow.id()).size() > 1 && runMode.getSelectedIndex() > 0)
            out.add(new RunBar.Setting(runMode.getSelectedIndex() == 1 ? "In parallel" : "Selected actor only",
                    runMode.getSelectedIndex() == 1 ? "All actors run at the same time. Click to change." : "A run sends the selected actor's requests only. Click to change.", this::showRangeMenu));
        var paused = positions(list, step -> isBreakpoint(step.id()));
        if (!paused.isEmpty()) out.add(new RunBar.Setting(paused.size() == 1 ? "1 breakpoint" : paused.size() + " breakpoints",
                "A run pauses before " + stepsText(paused) + ". Click to remove.", at -> showBreakpointMenu(at, list)));
        var off = positions(list, step -> !step.manualInjectRulesEnabled());
        if (!off.isEmpty()) out.add(new RunBar.Setting("No inject rules: " + stepsText(off),
                "Inject rules are paused for " + stepsText(off) + "; each rule keeps its own switch. Click to apply them again.", at -> showInjectMenu(at, list)));
        var routed = positions(list, step -> step.sendModeOverride() != null);
        if (!routed.isEmpty()) {
            var modes = list.stream().map(FlowStep::sendModeOverride).filter(Objects::nonNull).distinct().toList();
            String way = modes.size() > 1 ? "own route" : modes.getFirst() == dev.nquangit.corestra.persistence.HttpSendMode.PROXY_PIPELINE ? "via Proxy" : "via Standard";
            out.add(new RunBar.Setting((routed.size() == list.size() ? "" : stepsText(routed) + " ") + way,
                    "Set on the step itself; other steps follow Project settings. Click to change.", at -> showRouteMenu(at, list)));
        }
        String options = "Set in Options, for every actor of this flow. Click to change.";
        if (!"REPEATER".equals(tool.getSelectedItem())) out.add(new RunBar.Setting("Rules as " + tool.getSelectedItem(),
                "Session Handler rules see these sends as " + tool.getSelectedItem() + " traffic. " + options, at -> guarded(this::showOptions).run()));
        var extra = originList(origins.getText());
        if (!extra.isEmpty()) out.add(new RunBar.Setting(extra.size() == 1 ? "1 extra origin" : extra.size() + " extra origins",
                "A session may also be sent to " + String.join(", ", extra) + ". " + options, at -> guarded(this::showOptions).run()));
        if (keepVariables.isSelected()) out.add(new RunBar.Setting("Keeps variables",
                "Variables stay when an actor's session changes. " + options, at -> guarded(this::showOptions).run()));
        bar.setSettings(out);
    }
    private static List<Integer> positions(List<FlowStep> steps, java.util.function.Predicate<FlowStep> which) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) if (which.test(steps.get(i))) out.add(i + 1);
        return out;
    }
    /** "step 4", "steps 2, 4" or "5 steps". */
    static String stepsText(List<Integer> positions) {
        return positions.size() == 1 ? "step " + positions.getFirst() : positions.size() > 3 ? positions.size() + " steps"
                : "steps " + String.join(", ", positions.stream().map(String::valueOf).toList());
    }
    private void showBreakpointMenu(Component at, List<FlowStep> list) {
        JPopupMenu menu = new JPopupMenu();
        var marked = list.stream().filter(step -> isBreakpoint(step.id())).toList();
        for (var step : marked) menu.add(menuItem("Remove breakpoint: " + stepLabel(list, step), () -> { toggleBreakpoint(step.id()); steps.repaint(); }));
        if (marked.size() > 1) menu.add(menuItem("Remove all breakpoints", () -> { marked.forEach(step -> toggleBreakpoint(step.id())); steps.repaint(); }));
        menu.show(at, 0, at.getHeight());
    }
    private void showInjectMenu(Component at, List<FlowStep> list) {
        JPopupMenu menu = new JPopupMenu();
        for (var step : list) if (!step.manualInjectRulesEnabled()) menu.add(menuItem("Apply inject rules again: " + stepLabel(list, step), () -> {
            if (!commitDisplayed(true)) return;
            var flow = controller.activeFlow();
            updateSteps(flow, flow.steps().stream().map(s -> s.id().equals(step.id()) ? s.withManualInjectRulesEnabled(true) : s).toList());
        }));
        menu.show(at, 0, at.getHeight());
    }
    private void showRouteMenu(Component at, List<FlowStep> list) {
        JPopupMenu menu = new JPopupMenu();
        for (var step : list) if (step.sendModeOverride() != null) {
            JMenu via = RequestSendModeControl.menu(controller, step);
            via.setText(ChooserPopup.clip(stepLabel(list, step), 60));
            menu.add(via);
        }
        menu.show(at, 0, at.getHeight());
    }
    private static String stepLabel(List<FlowStep> list, FlowStep step) { return ChooserPopup.clip("step " + (list.indexOf(step) + 1) + " · " + step.name(), 60); }

    /** ⚙ Options…: edits copies; on OK applies once, and resets the flow's session bindings only if tool or origins changed. */
    void showOptions() {
        JComboBox<String> toolChoice = new JComboBox<>(new String[]{"REPEATER", "PROXY", "SCANNER", "INTRUDER"});
        toolChoice.setName("manualOptionTool"); toolChoice.setSelectedItem(tool.getSelectedItem());
        dev.nquangit.corestra.ui.component.ChipField originChoice = dev.nquangit.corestra.ui.component.ChipField
                .free("Type an origin (scheme://host:port), then Enter").splitOnWhitespace(true).validator(ManualTestingPanel::originError);
        originChoice.setName("manualOptionOrigins");
        originChoice.setValues(originList(origins.getText()));
        JCheckBox keepChoice = new dev.nquangit.corestra.ui.component.SwitchBox("Keep variables when an actor's session changes", keepVariables.isSelected());
        keepChoice.setName("manualOptionKeep");
        JComboBox<ManualSwapDialog.OpenTab> tabChoice = new JComboBox<>(ManualSwapDialog.OpenTab.values());
        tabChoice.setName("manualOptionBreakpointTab"); tabChoice.setSelectedItem(breakpointTab());
        JPanel form = new JPanel(new GridBagLayout());
        var c = new GridBagConstraints(); c.anchor = GridBagConstraints.WEST; c.insets = new Insets(2, 0, 2, 8); c.fill = GridBagConstraints.HORIZONTAL;
        Object[][] rows = {
                {"Rule tool", toolChoice, "Tool type that Session Handler rule filters see for manual sends."},
                {"Extra origins", originChoice, "Other exact origins (scheme://host:port) a pinned session may be sent to. Empty = only the first request's origin."},
                {"", keepChoice, "Off: changing an actor's session clears its variables. On: they are kept; review actor-specific values before sending."},
                {"Breakpoint opens on", tabChoice, "Tab shown when a breakpoint pauses a run. Last used = the tab you had open at the previous pause. Applies to every project."}};
        for (int i = 0; i < rows.length; i++) {
            c.gridy = i * 2; c.gridx = 0; c.weightx = 0; form.add(new JLabel((String) rows[i][0]), c);
            c.gridx = 1; c.weightx = 1; form.add((Component) rows[i][1], c);
            c.gridy = i * 2 + 1; form.add(new WrappedText((String) rows[i][2], 420), c);
        }
        c.gridy = rows.length * 2; c.gridx = 0; c.gridwidth = 2; c.insets = new Insets(8, 0, 0, 0);
        form.add(new WrappedText("Changing Rule tool or Extra origins clears the session binding of every actor in this flow when you press OK.", 520), c);
        if (!optionsForm.test(form)) return;
        prefs.setString(BREAKPOINT_TAB_PREF, ((ManualSwapDialog.OpenTab) tabChoice.getSelectedItem()).name());
        String originText = String.join(", ", originChoice.getValues());
        boolean changed = !Objects.equals(toolChoice.getSelectedItem(), tool.getSelectedItem()) || !originList(originText).equals(originList(origins.getText()));
        keepVariables.setSelected(keepChoice.isSelected()); refreshSettings();
        if (!changed) { status("Options saved. No request was sent."); return; }
        tool.setSelectedItem(toolChoice.getSelectedItem()); origins.setText(originText);
        optionsChanged();
    }

    private static List<String> originList(String text) {
        return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isBlank()).toList();
    }

    /** Null for an exact http(s) origin (scheme://host[:port]), otherwise why it is not one. */
    static String originError(String value) {
        try {
            java.net.URI uri = new java.net.URI(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) return "Origin must start with http:// or https://";
            if (uri.getHost() == null) return "Origin needs a host";
            if ((uri.getRawPath() != null && !uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/")) || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || uri.getRawUserInfo() != null) return "Only scheme://host:port, no path or query";
            return null;
        } catch (java.net.URISyntaxException invalid) {
            return "Not a valid origin";
        }
    }

    /** Manual Testing keys; active while focus is anywhere in this tab (Burp editors may keep keys they use themselves). */
    private void installHotkeys() {
        Map<dev.nquangit.corestra.actions.HotkeyAction, Runnable> keys = new java.util.EnumMap<>(dev.nquangit.corestra.actions.HotkeyAction.class);
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_RUN_SELECTED, () -> run(0));
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_RUN_FROM, () -> run(1));
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_RUN_ALL, () -> run(2));
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_CANCEL, () -> { if (running) cancel(); });
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_RUN_TO_HERE, () -> run(3));
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_RENDER, () -> run(4));
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_CYCLE_VIEW, this::cycleView);
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_BREAKPOINT, () -> { var step = controller.selectedStep(); if (step != null) { toggleBreakpoint(step.id()); steps.repaint(); } });
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_PREVIOUS_LANE, () -> stepLane(-1));
        keys.put(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_NEXT_LANE, () -> stepLane(1));
        keys.forEach((key, action) -> {
            String name = "manualHotkey " + key.id();
            getActionMap().put(name, new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) { guarded(action).run(); }
            });
            dev.nquangit.corestra.ui.component.HotkeyBinder.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, key, name);
        });
    }
    /** Previous/next actor of the displayed flow. */
    private void stepLane(int delta) {
        if (running || displayedFlow == null) return;
        var lanes = lanes(displayedFlow); if (lanes.size() < 2) return;
        int at = 0;
        for (int i = 0; i < lanes.size(); i++) if (lanes.get(i).id().equals(displayedLane)) at = i;
        selectLane(lanes.get(Math.floorMod(at + delta, lanes.size())).id());
    }

    /** Explicit save (Ctrl+S): errors are shown. */
    private void saveNow() { if (commitDisplayed(true)) status("Request saved to the manual flow. No request was sent."); }

    /** Focus left the request editor or Target origin for somewhere else: save quietly; errors only in the status bar. */
    void focusMoved(Component from, Component to) {
        if (from == null || running || refreshing || closed || !inEditor(from) || (to != null && inEditor(to))) return;
        commitDisplayed(false);
    }
    private boolean inEditor(Component c) { return c == target || SwingUtilities.isDescendingFrom(c, request.uiComponent()); }

    private JPanel variablePanel() {
        variableTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        variableTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        JPanel panel = new JPanel(new BorderLayout());
        variablesView = new ManualVariablesView(variableTable, variables, panel, this::openFullValue);
        RowActions.on(variableTable)
                .add("Add variable", guarded(() -> { variablesView.clearFilter(); variables.addRow(new String[]{"", ""}); }))
                .copy("Copy placeholder", row -> { String key = Objects.toString(variables.getValueAt(row, 0), "").strip(); return key.isEmpty() ? null : "{{" + key + "}}"; })
                .copyValue("Copy value", row -> Objects.toString(variables.getValueAt(row, 1), ""))
                .clipboard(text -> clipboard.accept(text))
                .item("Open full value…", () -> openFullValue(variableTable.convertRowIndexToModel(variableTable.getSelectedRow())))
                .remove(guarded(() -> removeVariables(Arrays.stream(variableTable.getSelectedRows()).map(variableTable::convertRowIndexToModel).sorted().boxed().toList())))
                .item("Remove all", guarded(this::removeShownVariables))
                .shownAs(() -> variablesView.filtering() ? "Remove all shown" : "Remove all")
                .group(dev.nquangit.corestra.ui.component.MenuGroup.DELETE)
                .undo(variableUndo)
                .install();
        JPanel lane = new JPanel(new BorderLayout(6, 0));
        lane.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 4));
        laneSummary.setName("manualLaneSummary");
        laneSummary.setMinimumSize(new java.awt.Dimension(0, 0)); // clipped with an ellipsis; the full text is in the tooltip
        JPanel laneEast = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        laneEast.add(variablesView.filterField()); laneEast.add(copyVariables);
        lane.add(laneSummary, BorderLayout.CENTER); lane.add(laneEast, BorderLayout.EAST);
        panel.add(lane, BorderLayout.NORTH);
        panel.add(variablesView.withDetail(EmptyHint.wrap(variableTable, () -> variablesView.filtering() ? "No variable matches the filter."
                : "No variables. Double-click the actor chip to pick a profile, or right-click to add.")), BorderLayout.CENTER);
        variables.addTableModelListener(e -> updateSuggestions());
        earlierVariables.setVisible(false);
        panel.add(earlierVariables, BorderLayout.SOUTH); return panel;
    }

    /** Never the ones a filter hides. */
    void removeShownVariables() {
        removeVariables(java.util.stream.IntStream.range(0, variableTable.getRowCount()).map(variableTable::convertRowIndexToModel).sorted().boxed().toList());
    }

    /** Removes variable rows (model rows, ascending) of the displayed actor; Undo puts them back where they were. */
    private void removeVariables(List<Integer> rows) {
        var key = displayedKey();
        if (rows.isEmpty() || key == null) return;
        if (variableTable.isEditing()) variableTable.getCellEditor().cancelCellEditing(); // the row goes with its half-typed text
        SortedMap<Integer, String[]> removed = new TreeMap<>();
        for (int row : rows) removed.put(row, new String[]{Objects.toString(variables.getValueAt(row, 0), ""), Objects.toString(variables.getValueAt(row, 1), "")});
        for (int row : rows.reversed()) variables.removeRow(row);
        String what = removed.size() == 1 ? removed.get(removed.firstKey())[0].isBlank() ? "an unnamed variable" : "variable " + removed.get(removed.firstKey())[0] : removed.size() + " variables";
        offerUndo(variableUndo, "Removed " + what + " of " + lane(key.flowId(), key.laneId()).map(lane -> shown(lane).name()).orElse("this actor"), () -> {
            showActor(key);
            var present = tableValues().keySet();
            List<String> kept = new ArrayList<>();
            removed.forEach((row, cells) -> {
                if (!cells[0].isBlank() && present.contains(cells[0].strip())) kept.add(cells[0]);
                else variables.insertRow(Math.min(row, variables.getRowCount()), cells);
            });
            status("Put back " + (removed.size() - kept.size()) + (removed.size() - kept.size() == 1 ? " variable." : " variables.")
                    + (kept.isEmpty() ? "" : " Set again meanwhile, so left as they are now: " + String.join(", ", kept) + "."));
        });
    }
    /** Opens the flow and actor of {@code key}; throws when either is gone. */
    private void showActor(LaneKey key) {
        if (controller.flows().stream().noneMatch(f -> f.id().equals(key.flowId()))) throw new IllegalStateException("Its manual flow was deleted.");
        if (!key.flowId().equals(displayedFlow)) selectFlow(key.flowId());
        if (!key.flowId().equals(displayedFlow) || lane(key.flowId(), key.laneId()).isEmpty()) throw new IllegalStateException("Its actor is no longer there.");
        selectLane(key.laneId());
    }
    /** A refused undo says why and stays on offer. */
    private void offerUndo(UndoSlot slot, String done, Runnable restore) {
        status(done + ".");
        slot.offer(this, done, () -> {
            try { assertIdle(); restore.run(); }
            catch (RuntimeException refused) { offerUndo(slot, done, restore); error(refused); }
        });
    }

    /** Shows and edits a value of any length; replaced in headless tests. Empty = closed without a change. */
    java.util.function.BiFunction<String, String, Optional<String>> fullValueEditor;
    /** Burp's raw editor over the UTF-8 bytes of {@code value}; read-only while a run uses the variables. */
    private Optional<String> editFullValue(MontoyaApi api, String key, String value) {
        var bytes = burp.api.montoya.core.ByteArray.byteArray(WireText.bytes(WireText.of(value)));
        var editor = running ? api.userInterface().createRawEditor(EditorOptions.READ_ONLY) : api.userInterface().createRawEditor();
        editor.setContents(bytes);
        JPanel form = new JPanel(new BorderLayout(0, 6));
        form.add(editor.uiComponent(), BorderLayout.CENTER);
        form.add(new WrappedText(running ? "Read-only while a run is active." : "OK saves your change to this actor's variable."), BorderLayout.SOUTH);
        form.setPreferredSize(new Dimension(820, 480));
        boolean saved = FormDialogs.showForm(this, form, key.isBlank() ? "Full value" : "Full value of " + key, "manual.fullValue");
        if (!saved || !editor.isModified()) return Optional.empty();
        String edited = new String(editor.getContents().getBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
        return Optional.of(value.equals(WireText.readable(value)) ? WireText.readable(edited) : edited); // a value from a response keeps its form
    }
    private void openFullValue(int row) {
        if (row < 0 || row >= variables.getRowCount()) return;
        String key = Objects.toString(variables.getValueAt(row, 0), ""), value = Objects.toString(variables.getValueAt(row, 1), "");
        var actor = displayedKey();
        fullValueEditor.apply(key, value).ifPresent(edited -> {
            try {
                assertIdle();
                if (actor != null) showActor(actor);
                // A login may have rebuilt the rows meanwhile: the variable is found again by its name.
                int at = row < variables.getRowCount() && key.equals(variables.getValueAt(row, 0)) ? row : -1;
                for (int i = 0; at < 0 && i < variables.getRowCount(); i++) if (key.equals(variables.getValueAt(i, 0))) at = i;
                if (at >= 0) variables.setValueAt(edited, at, 1); else variables.addRow(new String[]{key, edited});
            } catch (RuntimeException refused) { error(refused); }
        });
    }

    /** Shown instead of the workspace while there is no manual flow (like Flowise's first-flow screen). */
    private JComponent emptyState() {
        StyledButton create = StyledButton.primary("+ New flow");
        create.setName("manualEmptyNew");
        create.addActionListener(e -> guarded(this::newDraft).run());
        JButton copy = StyledButton.neutral("Copy from Flowise…"); copy.addActionListener(e -> guarded(this::chooseSource).run());
        JButton copyGroup = StyledButton.neutral("Copy Flowise group…"); copyGroup.addActionListener(e -> guarded(this::chooseSourceGroup).run());
        return dev.nquangit.corestra.ui.component.EmptyStateCard.create("Start a manual test",
                "Copy a Flowise flow or group, send requests from Burp (Corestra → Send to Manual Testing), "
                        + "or create an empty flow. Requests are sent only by Run buttons.", create, copy, copyGroup);
    }

    private JButton button(String label, Runnable action) {
        JButton button = StyledButton.neutral(label); idleButtons.add(button);
        button.addActionListener(e -> guarded(action).run()); return button;
    }
    /** Flow tab strip callbacks; each re-reads the flow by id because a tab may be stale. Groups: ProjectSettings.manualFlowGroups. */
    private final class TabsHost implements FlowTabsPanel.Host {
        @Override public List<FlowGroup> groups() { return manualGroups(); }
        @Override public void saveGroups(List<FlowGroup> groups) { settingsRepo.save(settingsRepo.load().withManualFlowGroups(groups)); }
        @Override public void add(Component anchor) {
            if (running || closed) { canSelect(); return; }
            JPopupMenu menu = addMenu();
            if (anchor != null && anchor.isShowing()) menu.show(anchor, 0, anchor.getHeight());
        }
        @Override public void create(Component anchor) { guarded(ManualTestingPanel.this::newDraft).run(); }
        @Override public FlowDefinition duplicate(FlowDefinition flow) {
            AtomicReference<FlowDefinition> copy = new AtomicReference<>();
            guarded(() -> copy.set(duplicateDraft(flow))).run();
            return copy.get();
        }
        @Override public FlowDefinition copyOf(FlowDefinition f, String name) {
            var copy = new FlowDefinition(UUID.randomUUID().toString(), name, f.description(), f.enabled(), f.steps(), f.rules(), f.aggregation(), f.triggerConfig());
            copyLanes(f.id(), copy.id());
            return copy;
        }
        @Override public void delete(FlowDefinition flow) { guarded(() -> deleteDraft(flow)).run(); }
        @Override public void rename(FlowDefinition flow, String name) { guarded(() -> renameDraft(flow, name)).run(); }
        @Override public boolean canSelect() {
            if (closed) return false;
            if (running) { status("Stop the run before switching or changing flows."); return false; }
            return true;
        }
        @Override public boolean canEdit() { return canSelect() && commitDisplayed(true); }
        @Override public List<dev.nquangit.corestra.ui.component.MenuGroup.Entry> flowMenu(FlowDefinition flow) {
            JMenuItem analyze = menuItem("Analyze & apply rules…", () -> {
                if (commitDisplayed(true)) current(flow).ifPresent(f -> dev.nquangit.corestra.ui.flowise.FlowRuleAnalysisAction.run(
                        ManualTestingPanel.this, controller, f, new ManualFlowImporter()::inlineChangedInjectRules));
            });
            return List.of(new dev.nquangit.corestra.ui.component.MenuGroup.Entry(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST, analyze));
        }
        @Override public Icon statusIcon(FlowDefinition flow) { return new FlowStatusDot(() -> lastRunStates(flow.id())); }
        @Override public String tooltip(FlowDefinition flow) {
            int requests = current(flow).map(f -> f.steps().size()).orElse(flow.steps().size());
            return FlowStatusDot.tooltip(lastRunStates(flow.id())) + " · " + requests + (requests == 1 ? " request" : " requests");
        }
    }
    /** Last-run state per actor lane, in lane order (null = not run). */
    private List<ManualRunProgress.State> lastRunStates(String flowId) {
        return lanes(flowId).stream().map(l -> progressByLane.get(new LaneKey(flowId, l.id()))).map(p -> p == null ? null : p.overall()).toList();
    }
    List<FlowGroup> manualGroups() { return settingsRepo.load().manualFlowGroups(); }
    /** The "+" tab menu. */
    JPopupMenu addMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("New flow…", this::newDraft));
        menu.add(menuItem("Copy from Flowise…", this::chooseSource));
        JMenuItem group = menuItem("Copy Flowise group…", this::chooseSourceGroup);
        group.setToolTipText("Copies every flow of a Flowise group (and the flows they trigger, once) into a new Manual Testing group");
        menu.add(group);
        return menu;
    }
    /** Opens manual flow {@code flowId} (command palette); refused with a status line while a run is active. */
    public void selectFlow(String flowId) {
        if (closed) return;
        if (running) { status("Stop the run before switching flow."); return; }
        controller.flows().stream().filter(f -> f.id().equals(flowId)).findFirst().ifPresent(controller::setActiveFlow);
    }

    private Optional<FlowDefinition> current(FlowDefinition flow) { return controller.flows().stream().filter(f -> f.id().equals(flow.id())).findFirst(); }

    JMenuItem menuItem(String label, Runnable action) {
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
        status("Copied " + copy.flows().size() + " manual flow(s); " + copy.notices().size() + " injection rule(s) retained in Rules, "
                + copy.inlined().size() + " static one(s) inlined.");
        showRetained(copy);
    }

    /**
     * Adds a flow made elsewhere (a case of a scenario) with one actor per person, opens it and says what is different in it.
     *
     * @param people Session profile ids; blank = as captured
     */
    public void openCase(ManualFlowImporter.Result made, List<String> people, List<String> notes) {
        assertIdle(); if (!commitDisplayed(true)) return;
        List<String> said = new ArrayList<>(notes);
        List<ManualLane> actors = actorsOf(people, said);
        controller.addFlows(made.flows());
        FlowDefinition flow = made.flows().getFirst();
        if (!actors.isEmpty()) saveLanes(flow.id(), actors);
        controller.setActiveFlow(flow);
        status("Made “" + flow.name() + "”. Nothing was sent. Its values are in Variables.");
        said.addAll(made.notices());
        if (!said.isEmpty()) MessageDialogs.showMessageDialog(this, String.join("\n\n", said), "What is different in this flow", JOptionPane.INFORMATION_MESSAGE);
    }

    /** One actor per person; {@code said} gets a sentence for each one that cannot be here. */
    List<ManualLane> actorsOf(List<String> people, List<String> said) {
        List<ManualLane> actors = new ArrayList<>();
        for (String id : people) {
            var profile = sessions.profiles().stream().filter(each -> each.id().equals(id)).findFirst().orElse(null);
            if (profile != null) actors.add(new ManualLane(UUID.randomUUID().toString(), profile.displayName(), profile.linkedAuthProfileId(), "", ManualRunOptions.Mode.FIXED, id, true));
            else if (id.isBlank()) actors.add(new ManualLane(UUID.randomUUID().toString(), "As captured", "", "", ManualRunOptions.Mode.NONE, ""));
            else said.add("The Session profile of one person was deleted, so that actor is missing here. Add another one with ＋");
        }
        try { ManualLane.validate(actors, sessions.bindings()); }
        catch (IllegalArgumentException conflict) { actors.subList(1, actors.size()).clear(); said.add("Only the first person is an actor here: " + conflict.getMessage()); }
        return actors;
    }

    /**
     * Copies a Flowise group into a new Manual Testing group with the same name (or "(copy)" when taken) and colour.
     * Flows triggered by several members are copied once and join the group after the members. One-time snapshot.
     */
    public void copyGroupFrom(FlowGroup group, List<FlowDefinition> members) {
        assertIdle();
        if (members.isEmpty()) throw new IllegalArgumentException("Group ‘" + group.name() + "’ has no flows to copy");
        if (!commitDisplayed(true)) return;
        var copy = new ManualFlowImporter().copyAll(members, source.flows());
        var groups = manualGroups();
        var names = groups.stream().map(FlowGroup::name).toList();
        String name = names.contains(group.name()) ? dev.nquangit.corestra.util.Duplicates.copyName(group.name(), names) : group.name();
        // Groups first: the tab strip lays out the new flows in their group as soon as they are added.
        settingsRepo.save(settingsRepo.load().withManualFlowGroups(FlowGroups.add(groups, new FlowGroup(UUID.randomUUID().toString(), name,
                group.color(), false, copy.flows().stream().map(FlowDefinition::id).toList()))));
        List<FlowDefinition> combined = new ArrayList<>(controller.flows()); combined.addAll(copy.flows());
        try { controller.replaceAll(combined); }
        catch (RuntimeException refused) { settingsRepo.save(settingsRepo.load().withManualFlowGroups(groups)); throw refused; } // no group without its flows
        controller.setActiveFlow(copy.flows().getFirst());
        status("Copied group ‘" + name + "’: " + copy.flows().size() + " manual flow(s); " + copy.notices().size() + " injection rule(s) retained in Rules, "
                + copy.inlined().size() + " static one(s) inlined. Nothing was sent.");
        showRetained(copy);
    }
    private void showRetained(ManualFlowImporter.Result copy) {
        if (copy.notices().isEmpty() && copy.inlined().isEmpty()) return;
        List<String> lines = new ArrayList<>();
        if (!copy.inlined().isEmpty()) { lines.add("Inlined into the request:"); lines.addAll(copy.inlined()); }
        if (!copy.notices().isEmpty()) { if (!lines.isEmpty()) lines.add(""); lines.add("Retained in Rules:"); lines.addAll(copy.notices()); }
        JTextArea text = new JTextArea(String.join("\n", lines), 10, 70); text.setEditable(false); text.setCaretPosition(0);
        MessageDialogs.showMessageDialog(this, new JScrollPane(text), "Manual copy: injection rules", JOptionPane.INFORMATION_MESSAGE);
    }

    private void chooseSource() {
        FlowItem[] items = flowItems(source.flows(), FlowGroups::displayName).toArray(FlowItem[]::new);
        if (items.length == 0) throw new IllegalArgumentException("No Flowise flow to copy");
        var item = (FlowItem)MessageDialogs.showInputDialog(this, "Choose a source flow", "Copy to Manual Testing", JOptionPane.PLAIN_MESSAGE, null, items, items[0]);
        if (item != null) source.flows().stream().filter(f -> f.id().equals(item.id())).findFirst().ifPresent(this::copyFrom);
    }
    /** Flowise groups with at least one flow, each with its members in Flowise order. */
    Map<FlowGroup, List<FlowDefinition>> sourceGroups() {
        Map<FlowGroup, List<FlowDefinition>> out = new LinkedHashMap<>();
        for (var group : settingsRepo.load().flowGroups()) {
            var members = source.flows().stream().filter(f -> FlowGroups.groupOf(settingsRepo.load().flowGroups(), f.id())
                    .map(g -> g.id().equals(group.id())).orElse(false)).toList();
            if (!members.isEmpty()) out.put(group, members);
        }
        return out;
    }
    private void chooseSourceGroup() {
        var groups = sourceGroups();
        if (groups.isEmpty()) throw new IllegalArgumentException("No Flowise group to copy. Group flows in Flowise first (tab menu → Add to group).");
        List<FlowGroup> keys = new ArrayList<>(groups.keySet());
        var labels = UniqueLabels.of(keys.stream().map(g -> g.name() + " (" + groups.get(g).size() + " flows)").toList());
        Object picked = MessageDialogs.showInputDialog(this, "Choose a Flowise group", "Copy group to Manual Testing", JOptionPane.PLAIN_MESSAGE,
                null, labels.toArray(), labels.getFirst());
        int index = labels.indexOf(picked);
        if (index >= 0) copyGroupFrom(keys.get(index), groups.get(keys.get(index)));
    }
    private void newDraft() {
        if (!commitDisplayed(true)) return;
        String label = MessageDialogs.showInputDialog(this, "Manual flow name", "Manual test"); if (label == null || label.isBlank()) return;
        var flow = new FlowDefinition(UUID.randomUUID().toString(), label, "", true, List.of(), null, null, null);
        controller.addFlow(flow); controller.setActiveFlow(flow); addRequest();
    }
    private void renameDraft(FlowDefinition flow, String name) {
        if (!commitDisplayed(true)) return;
        current(flow).ifPresent(f -> controller.updateFlow(new FlowDefinition(f.id(), name, f.description(), f.enabled(), f.steps(), f.rules(), f.aggregation(), f.triggerConfig())));
    }
    /** Copies the saved flow (unsaved editor text first) under a unique "(copy)" name, right after the original; returns the copy. */
    FlowDefinition duplicateDraft(FlowDefinition flow) {
        if (!commitDisplayed(true)) return null;
        var f = current(flow).orElse(null); if (f == null) return null;
        var copy = new FlowDefinition(UUID.randomUUID().toString(), dev.nquangit.corestra.util.Duplicates.copyName(f.name(), controller.flows().stream().map(FlowDefinition::name).toList()),
                f.description(), f.enabled(), f.steps(), f.rules(), f.aggregation(), f.triggerConfig());
        copyLanes(f.id(), copy.id());
        controller.replaceAll(dev.nquangit.corestra.util.Duplicates.insertAfter(controller.flows(), controller.flows().indexOf(f), copy));
        controller.setActiveFlow(copy);
        status("Duplicated ‘" + f.name() + "’. Runtime variables and session binding are not copied.");
        return copy;
    }
    /** Gives {@code toFlowId} the actors of {@code fromFlowId} under new lane ids (Watch and the log map runs to lane ids). */
    private void copyLanes(String fromFlowId, String toFlowId) {
        saveLanes(toFlowId, lanes(fromFlowId).stream().map(l -> new ManualLane(UUID.randomUUID().toString(), l.name(), l.authProfileId(),
                l.dataProfileId(), l.sessionMode(), l.sessionProfileId(), l.stripIdentity())).toList());
    }
    private void deleteDraft(FlowDefinition flow) {
        var f = current(flow).orElse(null); if (f == null) return;
        List<String> users = flowTabs.usersOf(f.id());
        if (confirm.test("Delete manual flow ‘" + f.name() + "’ with its actors, variables, marks and versions? This cannot be undone." + (users.isEmpty() ? "" : "\n\nStops working without it:\n• " + String.join("\n• ", users)), "Delete flow")) { controller.removeFlow(f); versions.forget(f.id()); }
    }
    private void addRequest() {
        var f = controller.activeFlow(); if (f == null || !commitDisplayed(true)) return; f = controller.activeFlow();
        var t = new StoredRequestTemplate("GET", "https", "example.test", 443, "/", List.of(), "");
        var s = new FlowStep(UUID.randomUUID().toString(), "Request " + (f.steps().size() + 1), true, "", t, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        List<FlowStep> list = new ArrayList<>(f.steps()); list.add(s); updateSteps(f, list); controller.setSelectedStep(s);
    }
    /** The people a request can be sent as ("Send as" in the step menu); what is typed is saved first, and v1 kept, as for an edit by hand. */
    public void setPeople(java.util.function.Supplier<java.util.List<dev.nquangit.corestra.session.SessionHeaderChoice>> people) {
        steps.setPeople(people, step -> {
            if (running || closed || !commitDisplayed(true)) return false;
            controller.flows().stream().filter(flow -> flow.steps().stream().anyMatch(each -> each.id().equals(step.id()))).findFirst().ifPresent(flow -> versionStore.keepFirst(flow, step.id()));
            return true;
        });
    }

    private void updateSteps(FlowDefinition f, List<FlowStep> list) {
        controller.updateFlow(new FlowDefinition(f.id(), f.name(), f.description(), f.enabled(), list, f.rules(), f.aggregation(), f.triggerConfig()));
    }

    /** The request as typed in the editor, not saved; the stored one when nothing was typed. Throws when it is no request. */
    private StoredRequestTemplate typed(FlowStep step) {
        if (!request.isModified() && Objects.equals(target.getText(), ManualRequestCodec.origin(step.requestTemplate()))) return step.requestTemplate();
        var edited = request.getRequest(); if (edited == null) throw new IllegalArgumentException("No valid request in the editor");
        return ManualRequestCodec.parse(target.getText(), edited.toString(), step.requestTemplate());
    }
    /** The request of a step as the user sees it now, typed text included; null when the typed text cannot be saved. */
    StoredRequestTemplate shown(FlowStep step) {
        if (!step.id().equals(displayedStep)) return step.requestTemplate();
        try { return typed(step); } catch (RuntimeException unreadable) { return null; }
    }
    /** Puts the stored request into the editor, over anything typed there. */
    void dropTyped() { displayedTemplate = null; refresh(); }

    boolean commitDisplayed(boolean show) {
        if (displayedFlow == null || displayedStep == null) return true;
        var flow = controller.flows().stream().filter(f -> f.id().equals(displayedFlow)).findFirst().orElse(null);
        if (flow == null) return true;
        var step = flow.steps().stream().filter(s -> s.id().equals(displayedStep)).findFirst().orElse(null); if (step == null) return true;
        var previous = displayedTemplate;
        try {
            var template = typed(step);
            if (template == step.requestTemplate()) return true;
            var updated = step.withRequestTemplate(template);
            // Set first: the refresh that updateSteps triggers must not rewrite the editor (caret, undo history).
            displayedTemplate = template;
            committing = true;
            if (!ManualRequestCodec.same(template, step.requestTemplate())) versionStore.keepFirst(flow, step.id());
            if (!updated.equals(step)) updateSteps(flow, flow.steps().stream().map(s -> s.id().equals(updated.id()) ? updated : s).toList());
            return true;
        } catch (RuntimeException e) { displayedTemplate = previous; status("Template not saved: " + e.getMessage()); if (show) error(e); return false; }
        finally { committing = false; }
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
    /** Tool and extra origins shared by every lane; each lane adds its own session mode. */
    private ManualRunOptions base() {
        return new ManualRunOptions(ManualRunOptions.Mode.SCOPED, "", (String)tool.getSelectedItem(), Arrays.stream(origins.getText().split(",")).map(String::strip).filter(s -> !s.isBlank()).toList());
    }
    /** Modes: 0 selected, 1 from selected, 2 all, 3 first to selected (sent), 4 run earlier requests then render selected (not sent). */
    private void run(int mode) {
        if (running) return;
        if (!commitDisplayed(true)) return;
        var flow = controller.activeFlow(); if (flow == null || flow.steps().isEmpty()) throw new IllegalArgumentException("Add a request first");
        var selected = controller.selectedStep(); int index = selected == null ? -1 : flow.steps().indexOf(selected);
        if (mode != 2 && index < 0) throw new IllegalArgumentException("Select a request");
        int first = mode == 0 || mode == 1 ? index : 0, last = mode == 0 || mode >= 3 ? index : flow.steps().size() - 1;
        boolean singleStep = mode == 0;
        String renderStep = mode == 4 ? selected.id() : null;
        var all = lanes(flow.id());
        var chosen = all.size() > 1 && runMode.getSelectedIndex() != 2 ? all : List.of(selectedLane(flow.id()));
        boolean multi = chosen.size() > 1;
        if (multi) ManualLane.validate(chosen.stream().map(this::shown).toList(), sessions.bindings()); // binds may have changed since the lanes were saved
        followLogins();
        List<ManualLaneRunner.Lane> inputs = new ArrayList<>();
        Map<String, String> names = new HashMap<>();
        for (var stored : chosen) {
            var lane = shown(stored);
            var key = new LaneKey(flow.id(), lane.id()); var config = lane.options(base());
            var previous = states.getOrDefault(key, ManualTestRunner.State.empty());
            if (states.containsKey(key) && !previous.options().equals(config) && !keepVariables.isSelected())
                throw new IllegalArgumentException((multi ? "Actor ‘" + lane.name() + "’: " : "") + "Session options changed. Reset runtime first, or explicitly enable Keep variables when changing session.");
            inputs.add(new ManualLaneRunner.Lane(lane.id(), laneVariables(key, lane), previous, config, null, lane.name()));
            names.put(lane.id(), lane.name());
        }
        Map<String, ManualRunProgress> progress = new LinkedHashMap<>();
        for (var input : inputs) {
            var key = new LaneKey(flow.id(), input.laneId());
            var p = new ManualRunProgress(flow, first, last, singleStep, input.runId(), renderStep, progressByLane.get(key));
            progress.put(input.laneId(), p); progressByLane.put(key, p);
        }
        // Forget runs the (bounded) Flow Log no longer holds; only one manual run is active at a time.
        var logged = log.snapshot().stream().map(FlowExecutionLog.Entry::runId).collect(java.util.stream.Collectors.toSet());
        runLanes.keySet().retainAll(logged); runAccounts.keySet().retainAll(logged);
        for (var input : inputs) runLanes.put(input.runId(), new LaneKey(flow.id(), input.laneId()));
        for (int i = 0; i < chosen.size(); i++)
            if (!chosen.get(i).authProfileId().isEmpty()) runAccounts.put(inputs.get(i).runId(), chosen.get(i).authProfileId());
        var order = runMode.getSelectedIndex() == 1 ?ManualLaneRunner.Order.PARALLEL : ManualLaneRunner.Order.ONE_AFTER_ANOTHER;
        cancelled.set(false); setRunning(true); showProgress();
        status(renderStep == null ? "Running ‘" + flow.name() + "’…" : "Running earlier requests, then rendering the selected one (not sent)…");
        executor.submit(() -> {
            activeThread.set(Thread.currentThread());
            try {
                var outcomes = execute(flow, first, last, singleStep, renderStep, inputs, order, event ->
                    SwingUtilities.invokeLater(() -> {
                        var p = progress.get(event.laneId()); var e = event.progress();
                        if (closed || !running || p == null || progressByLane.get(new LaneKey(flow.id(), event.laneId())) != p) return;
                        p.accept(e, cancelled.get()); showProgress();
                        if (e.phase() == StepExecutionProgress.Phase.STARTED && !cancelled.get())
                            status("Running ‘" + (multi ? names.get(event.laneId()) + ": " : "") + e.flowName() + " / " + e.stepName() + "’"
                                    + (e.attempt() > 1 ? " — attempt " + e.attempt() : "") + "…");
                    }), progress);
                var answers = readAnswers(flow, outcomes);
                SwingUtilities.invokeLater(() -> {
                    if (closed) return;
                    finishRun(flow, outcomes, progress, names, multi, answers);
                    Runnable after = afterRun; afterRun = null;
                    if (after != null) after.run();
                    if (renderStep != null && rendered(outcomes) && !"Rendered".equals(leftView.getSelectedItem()) && !"Rendered".equals(rightView.getSelectedItem()))
                        setView("Rendered", "Response");
                });
            } catch (Exception e) { SwingUtilities.invokeLater(() -> { afterRun = null; if (!closed) { progress.values().forEach(p -> p.finish(cancelled.get())); showProgress(); status("Stopped: " + e.getMessage(), true); } }); }
            finally { activeThread.set(null); Thread.interrupted(); SwingUtilities.invokeLater(() -> { if (!closed) { returnVariables(); setRunning(false); if (!variableTable.isEditing()) followLogins(); } }); }
        });
    }

    /** True when some lane reached the render step (an earlier failure or Stop leaves the view alone). */
    static boolean rendered(List<ManualLaneRunner.LaneOutcome> outcomes) {
        return outcomes.stream().filter(o -> o.outcome() != null).flatMap(o -> o.outcome().result().stepRecords().stream())
                .anyMatch(r -> r.failureType() == dev.nquangit.corestra.flow.execution.ExecutionFailureType.RENDERED);
    }

    /** The only runner call site, so a segmented (pause/swap) run can replace it. Runs off the EDT. */
    private List<ManualLaneRunner.LaneOutcome> execute(FlowDefinition flow, int first, int last, boolean singleStep, String renderStep, List<ManualLaneRunner.Lane> lanes,
                                                       ManualLaneRunner.Order order, java.util.function.Consumer<ManualLaneRunner.Event> progress,
                                                       Map<String, ManualRunProgress> runProgress) {
        Set<String> breakpoints = Set.copyOf(breakpointsByFlow.getOrDefault(flow.id(), Set.of()));
        var laneRunner = renderStep == null ? this.laneRunner : this.laneRunner.rendering(renderStep);
        if (breakpoints.isEmpty()) return laneRunner.run(flow, first, last, singleStep, lanes, order, cancelled, progress);
        var handler = pauseHandlers.apply(flow, events -> recordSwapEvents(flow.id(), events));
        return laneRunner.runWithBreakpoints(flow, first, last, singleStep, breakpoints, lanes, order, cancelled, progress, pause -> {
            var decision = handler.onPause(pause);
            if (!cancelled.get()) markPaused(runProgress, pause, decision);
            return decision;
        });
    }

    /** Shows what a breakpoint answer did to the paused step: stopped actors (all of them for Stop), and the step skipped for the others. */
    private void markPaused(Map<String, ManualRunProgress> progress, ManualLaneRunner.Pause pause, ManualLaneRunner.Decision decision) throws InterruptedException {
        var step = pause.nextStep();
        boolean stop = decision == null || decision.action() == ManualLaneRunner.Action.STOP;
        boolean skip = !stop && decision.action() == ManualLaneRunner.Action.SKIP_STEP;
        if (!stop && !skip && decision.stopped().isEmpty()) return;
        Runnable update = () -> {
            for (var paused : pause.lanes()) { // an actor that ended before keeps what it has
                String lane = paused.lane().laneId(); var p = progress.get(lane);
                if (p == null) continue;
                if (stop || decision.stopped().contains(lane)) p.markStopped(step.id(), step.name());
                else if (skip) p.markSkipped(step.id());
            }
            showProgress();
        };
        if (SwingUtilities.isEventDispatchThread()) { update.run(); return; }
        try { SwingUtilities.invokeAndWait(update); }
        catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(failure.getCause());
        }
    }

    private void recordSwapEvents(String flowId, List<ManualSwapModel.SwapEvent> events) {
        if (events.isEmpty()) return;
        swapEventsByFlow.compute(flowId, (id, previous) -> {
            List<ManualSwapModel.SwapEvent> all = new ArrayList<>(previous == null ? List.of() : previous);
            all.addAll(events);
            return List.copyOf(all);
        });
    }

    /** Confirmed breakpoint swaps retained for the next Manual Testing phase. */
    List<ManualSwapModel.SwapEvent> swapEvents(String flowId) {
        return swapEventsByFlow.getOrDefault(flowId, List.of());
    }

    private boolean isBreakpoint(String stepId) {
        FlowDefinition flow = controller.activeFlow();
        return flow != null && breakpointsByFlow.getOrDefault(flow.id(), Set.of()).contains(stepId);
    }

    void toggleBreakpoint(String stepId) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null || flow.steps().stream().noneMatch(step -> step.id().equals(stepId))) return;
        Set<String> breakpoints = breakpointsByFlow.computeIfAbsent(flow.id(), ignored -> ConcurrentHashMap.newKeySet());
        if (!breakpoints.add(stepId)) breakpoints.remove(stepId);
        if (breakpoints.isEmpty()) breakpointsByFlow.remove(flow.id());
        refreshSettings();
    }

    private Color laneColor(String flowId, String laneId) {
        List<ManualLane> lanes = lanes(flowId);
        for (int i = 0; i < lanes.size(); i++) if (lanes.get(i).id().equals(laneId)) return LaneBar.color(i);
        return null;
    }

    private final dev.nquangit.corestra.ui.retry.AnswerQuestion answerQuestion = new dev.nquangit.corestra.ui.retry.AnswerQuestion();
    private volatile dev.nquangit.corestra.http.answer.AnswerRules.Store answerRules;

    /** Fields ignored in every comparison, for Compare. */
    public void setIgnoredEverywhere(dev.nquangit.corestra.http.diff.IgnoredEverywhere list) { compareView.setIgnoredEverywhere(list); }


    /** Adds "Test this flow" to each flow tab's context menu. */
    public void setTestAction(java.util.function.Consumer<FlowDefinition> action, java.util.function.Function<String, List<String>> tests) { flowTabs.setTestAction(action, tests); }

    /** Adds "Make a function of this flow…" to each flow tab's context menu. */
    public void setFunctionAction(java.util.function.Consumer<FlowDefinition> action) { flowTabs.setFunctionAction(action); }

    /** What the answers of a server mean, for the run status and the question about it. */
    public void setAnswerRules(dev.nquangit.corestra.http.answer.AnswerRules.Store rules) {
        answerRules = rules;
        answerQuestion.setStore(rules, () -> readAgain.run());
    }

    /** What the answers of a run mean, by run id: the first refusal in a 200, the first lost session, and why each step needs a look. */
    private record Answers(Map<String, String> refused, Map<String, String> lost, Map<String, Map<String, String>> check) { }

    /** Read on the run's thread. */
    private Answers readAnswers(FlowDefinition flow, List<ManualLaneRunner.LaneOutcome> outcomes) {
        Map<String, String> refused = new HashMap<>(), lost = new HashMap<>();
        Map<String, Map<String, String>> check = new HashMap<>();
        var rules = answerRules == null ? dev.nquangit.corestra.http.answer.AnswerRules.NONE : answerRules.rules();
        for (var o : outcomes) if (o.outcome() != null) {
            var records = o.outcome().result().stepRecords();
            var steps = dev.nquangit.corestra.http.answer.AnswerGuess.sessionLost(rules, records);
            dev.nquangit.corestra.http.answer.AnswerGuess.firstLost(flow, steps).ifPresent(first -> lost.put(o.runId(), first.text()));
            for (var record : records) record.skippedRules().stream().filter(dev.nquangit.corestra.integration.TransportOptions::aboutPerson)
                    .forEach(note -> steps.merge(record.stepId(), note, (one, two) -> one.contains(two) ? one : one + " · " + two));
            check.put(o.runId(), steps);
        }
        if (answerRules != null) for (var o : outcomes) if (o.outcome() != null)
            dev.nquangit.corestra.http.answer.AnswerGuess.refused(answerRules.rules(), flow, o.outcome().result().stepRecords()).ifPresent(no -> refused.put(o.runId(), no.text()));
        return new Answers(refused, lost, check);
    }

    private static void markCheck(List<ManualLaneRunner.LaneOutcome> outcomes, Map<String, ManualRunProgress> progress, Answers answers) {
        for (var o : outcomes) if (progress.get(o.laneId()) != null) progress.get(o.laneId()).markCheck(answers.check().getOrDefault(o.runId(), Map.of()));
    }

    private void finishRun(FlowDefinition flow, List<ManualLaneRunner.LaneOutcome> outcomes, Map<String, ManualRunProgress> progress,
                           Map<String, String> names, boolean multi, Answers answers) {
        answerQuestion.offer(() -> outcomes.stream().filter(o -> o.outcome() != null).flatMap(o -> dev.nquangit.corestra.http.answer.AnswerGuess.samples(o.outcome().result().stepRecords()).stream()).toList());
        boolean stopped = cancelled.get();
        for (var o : outcomes) {
            var key = new LaneKey(flow.id(), o.laneId()); runLanes.put(o.runId(), key);
            String ended = howEnded(flow, o, progress.get(o.laneId()), stopped);
            if (ended != null) progress.get(o.laneId()).markEnded(ended, failed(o));
            if (o.outcome() == null) continue;
            states.put(key, o.outcome().state());
            if (key.equals(displayedKey())) {
                Map<String, String> before = tableValues(), after = o.outcome().state().variables();
                showVariables(after); variablesView.markChanges(before, after);
            }
        }
        progress.values().forEach(p -> p.finish(stopped));
        markCheck(outcomes, progress, answers);
        showProgress(); showResponse(); refreshLanes();
        showOutcome(flow, outcomes, progress, names, multi, answers, stopped);
        readAgain = () -> {
            if (running || !flow.id().equals(resultFlow)) return;
            new SwingWorker<Answers, Void>() {
                @Override protected Answers doInBackground() { return readAnswers(flow, outcomes); }
                @Override protected void done() {
                    try { Answers now = get(); if (!running && flow.id().equals(resultFlow)) { markCheck(outcomes, progress, now); showProgress(); showOutcome(flow, outcomes, progress, names, multi, now, stopped); } }
                    catch (Exception failed) { dev.nquangit.corestra.diagnostics.CorestraLog.report(dev.nquangit.corestra.diagnostics.CorestraLog.Area.MANUAL_TESTING, "Answer rules", "Answers could not be read: " + failed.getMessage()); }
                }
            }.execute();
        };
    }
    /** Says what the last run means by the rule the user has just chosen; sends nothing. */
    private Runnable readAgain = () -> { };

    private void showOutcome(FlowDefinition flow, List<ManualLaneRunner.LaneOutcome> outcomes, Map<String, ManualRunProgress> progress,
                             Map<String, String> names, boolean multi, Answers answers, boolean stopped) {
        Map<String, String> refused = answers.refused();
        Map<String, List<String>> texts = new LinkedHashMap<>(); // what happened → the actors it happened to
        for (var o : outcomes) {
            var p = progress.get(o.laneId());
            String text, ended = howEnded(flow, o, p, stopped), lost = answers.lost().get(o.runId()),
                    no = (lost == null ? "" : " · " + lost) + (refused.containsKey(o.runId()) ? " · " + refused.get(o.runId()) : "");
            if (o.outcome() == null) text = ended == null ? null : "FAILED" + ended.substring("ended".length());
            else {
                var records = o.outcome().result().stepRecords();
                boolean failedSteps = records.stream().anyMatch(r -> !r.success());
                boolean rendered = !records.isEmpty() && records.getLast().failureType() == ExecutionFailureType.RENDERED;
                String stoppedBefore = p.stoppedBefore();
                boolean bad = failed(o);
                text = ended != null ? (bad ? "FAILED" : "Ended") + ended.substring("ended".length()) + no + (bad ? "" : ", after " + requests(records.size())) : stoppedBefore != null ? "Stopped at breakpoint before ‘" + stoppedBefore + "’ after " + requests(records.size())
                        : rendered ? "Rendered, not sent" + (records.size() > 1 ? " (after " + requests(records.size() - 1) + ")" : "") + "; see Rendered view"
                                + records.getLast().skippedRules().stream().filter(dev.nquangit.corestra.integration.TransportOptions::aboutPerson).map(note -> " · " + note).collect(java.util.stream.Collectors.joining())
                        : o.outcome().result().success() ? (lost == null ? DONE : "Finished · " + lost) + (failedSteps ? " with failed steps" : "") + (refused.containsKey(o.runId()) ? ". " + refused.get(o.runId()) : "") + ", " + requests(records.size())
                        : "FAILED: " + o.outcome().result().failureMessage() + no;
            }
            // After Stop only what ended by itself before is worth a word.
            if (text != null && (!stopped || ended != null)) texts.computeIfAbsent(text, t -> new ArrayList<>()).add(names.get(o.laneId()));
        }
        // An actor stopped before its first request has no outcome.
        progress.forEach((lane, p) -> {
            if (!stopped && p.stoppedBefore() != null && outcomes.stream().noneMatch(o -> o.laneId().equals(lane)))
                texts.computeIfAbsent("Stopped at breakpoint before ‘" + p.stoppedBefore() + "’, nothing sent", t -> new ArrayList<>()).add(names.get(lane));
        });
        List<String> parts = new ArrayList<>();
        texts.forEach((text, who) -> parts.add(multi ? String.join(", ", who) + ": " + text : text));
        parts.sort(Comparator.comparing(part -> part.contains("FAILED") ? 0 : part.contains(DONE + ", ") ? 2 : 1)); // what needs a look comes first
        if (stopped) parts.addFirst("Stopped. Review the log; a request already sent cannot be recalled.");
        status(String.join(" · ", parts), outcomes.stream().anyMatch(o -> progress.get(o.laneId()).overall() == ManualRunProgress.State.FAILED) || !refused.isEmpty() || !answers.lost().isEmpty());
        resultFlow = flow.id();
    }
    private static boolean failed(ManualLaneRunner.LaneOutcome o) { return o.failure() != null || !o.outcome().result().success(); }

    /** How an actor ended by itself before the end of its range; null when it did not, or when the user stopped or rendered it. */
    private static String howEnded(FlowDefinition flow, ManualLaneRunner.LaneOutcome o, ManualRunProgress p, boolean stopped) {
        if (p.stoppedBefore() != null) return null;
        if (o.outcome() != null) {
            var last = o.outcome().result().stepRecords().isEmpty() ? null : o.outcome().result().stepRecords().getLast().failureType();
            if (last == ExecutionFailureType.RENDERED || stopped && last == ExecutionFailureType.CANCELLED) return null;
            if (!failed(o) && !p.unreached()) return null; // a Stop flow action on the last request left nothing out
        }
        String why = o.failure() != null ? o.failure().getMessage() : o.outcome().result().failureMessage();
        if (stopped && why != null && (why.contains("Run stopped") || why.contains("Manual run cancelled"))) return null;
        return ManualLaneRunner.howEnded(flow, o);
    }
    private static final String DONE = "Completed";
    private static String requests(int count) { return count == 1 ? "1 request" : count + " requests"; }

    /**
     * Hands the displayed flow's retained exchanges to the Compare tab. Cheap: no parsing or diffing here; the view
     * rebuilds its matrix on a worker only when the exchanges, variables or reference changed.
     */
    void refreshCompare() {
        var flow = displayedFlow == null ? null : controller.flows().stream()
                .filter(candidate -> candidate.id().equals(displayedFlow)).findFirst().orElse(null);
        if (flow == null) {
            compareView.setData("", List.of(), List.of(), new HashMap<>(), () -> { });
            return;
        }
        var results = laneResults(flow.id());
        List<ManualLaneMatrix.Lane> data = new ArrayList<>();
        for (var lane : lanes(flow.id())) {
            Map<String, ManualLaneMatrix.Exchange> exchanges = new LinkedHashMap<>();
            results.getOrDefault(lane.id(), Map.of()).forEach((stepId, result) -> exchanges.put(stepId,
                    new ManualLaneMatrix.Exchange(result.request(), result.response(), result.durationMillis(), result.completedAt(), result.problem(), result.earlier())));
            data.add(new ManualLaneMatrix.Lane(lane.id(), shown(lane).name(), exchanges,
                    ManualSeenValues.beforeSwaps(laneState(flow.id(), lane.id()).variables(), lane.id(), swapEvents(flow.id()))));
        }
        compareView.setData(flow.name(), flow.steps(), data, markStore.marks(flow.id()), markStore::save);
    }

    /** Compare › Promote: selects the step (when given) and opens the promote dialog. */
    private void promoteStep(String stepId) {
        var flow = controller.activeFlow();
        if (stepId != null && flow != null) flow.steps().stream().filter(s -> s.id().equals(stepId)).findFirst().ifPresent(controller::setSelectedStep);
        promote();
    }

    /** Builds the dialog input from the committed manual snapshot; this method never sends traffic. */
    ManualPromotionPlanner.Request promotionRequest() {
        if (!commitDisplayed(false)) throw new IllegalArgumentException("Save a valid request before promoting it");
        var flow = controller.activeFlow(); var step = controller.selectedStep();
        if (flow == null || step == null || !flow.hasStep(step.id())) throw new IllegalArgumentException("Select a request to promote");
        List<ManualPromotionPlanner.Lane> promotionLanes = lanes(flow.id()).stream().map(lane ->
                new ManualPromotionPlanner.Lane(lane.id(), shown(lane).name(), lane.authProfileId(), lane.dataProfileId(),
                        profileValues(lane).keySet(), null)).toList();
        List<ManualPromotionPlanner.Swap> swaps = swapEvents(flow.id()).stream().map(event ->
                new ManualPromotionPlanner.Swap(event.stepId(), event.key(), event.fromLaneId(), event.toLaneId(), event.value())).toList();
        return new ManualPromotionPlanner.Request(flow, step.id(), promotionLanes, swaps,
                markStore.marks(flow.id()), Map.of());
    }

    private void promote() {
        ManualPromoteDialog.show(this, promotionRequest(), access).ifPresentOrElse(
                result -> status("Promoted to Access Testing: 1 flow target and " + result.rows().size() + " matrix row(s) created. Nothing was sent."),
                () -> status("Promotion cancelled. Nothing was sent."));
    }

    /** Variables a lane runs with: the table for the displayed lane, its stored state, or (first use) its profile values. */
    private Map<String, String> laneVariables(LaneKey key, ManualLane lane) {
        if (key.equals(displayedKey())) return editedVariables();
        var state = states.get(key); if (state != null) return state.variables();
        var values = profileValues(lane); profileKeys.put(key, Map.copyOf(values)); return values;
    }
    /** A login changed somewhere: Variables show (and the next run sends) the new token, not the one loaded earlier. */
    public void authStateChanged() {
        if (followQueued.compareAndSet(false, true)) SwingUtilities.invokeLater(() -> {
            followQueued.set(false);
            if (!closed && !running && !variableTable.isEditing()) followLogins();
        });
    }
    @Override public void addNotify() {
        super.addNotify();
        addHierarchyListener(shownAgain);
    }
    @Override public void removeNotify() {
        removeHierarchyListener(shownAgain);
        super.removeNotify();
    }
    private List<String> namesOnScreen = List.of();
    /** Groups are edited on another tab: the actors take the new company names when this one comes back. */
    private final java.awt.event.HierarchyListener shownAgain = e -> {
        if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing() && !closed && !running && displayedFlow != null
                && !lanes(displayedFlow).stream().map(lane -> shown(lane).name()).toList().equals(namesOnScreen)) {
            try { refreshLanes(); } catch (IllegalArgumentException unfinished) { } // a variable row still being typed: the names are on, Compare waits
            showProgress();
        }
    };
    private final java.util.concurrent.atomic.AtomicBoolean followQueued = new java.util.concurrent.atomic.AtomicBoolean();
    /** Profile values still as loaded follow the profile; edited, swapped or removed ones stay as they are. */
    private void followLogins() {
        if (running || displayedFlow == null) return; // a run writes its own values back; called again when it ends
        for (var lane : lanes(displayedFlow)) {
            var key = new LaneKey(displayedFlow, lane.id()); var state = states.get(key); var loaded = profileKeys.get(key);
            boolean displayed = key.equals(displayedKey());
            if (loaded == null || !displayed && state == null) continue;
            Map<String, String> now;
            try { now = profileValues(lane); } catch (IllegalArgumentException gone) { continue; } // the next load says so
            if (now.equals(loaded)) continue;
            Map<String, String> current = displayed ? tableValues() : state.variables(), next = new LinkedHashMap<>(current);
            for (String name : loaded.keySet()) if (!now.containsKey(name) && Objects.equals(current.get(name), loaded.get(name))) next.remove(name);
            now.forEach((name, value) -> { if (Objects.equals(current.get(name), loaded.get(name))) next.put(name, value); });
            profileKeys.put(key, Map.copyOf(now));
            if (next.equals(current)) continue;
            if (state != null) states.put(key, new ManualTestRunner.State(next, state.history(), state.binding(), state.options()));
            if (displayed) showVariables(next);
        }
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
                String shown = displayedFlow;
                if (!shown.equals(nextFlow) && controller.flows().stream().anyMatch(f -> f.id().equals(shown))) stashDisplayedLane();
            }
            active = controller.activeFlow(); selected = controller.selectedStep();
            if (!Objects.equals(displayedFlow, nextFlow)) {
                if (displayedFlow != null) viewStates.put(displayedFlow, leftColumn.viewState());
                leftColumn.restoreViewState(nextFlow == null ? null : viewStates.get(nextFlow));
                displayedFlow = nextFlow; showLane();
                if (resultFlow != null && !resultFlow.equals(nextFlow)) status(IDLE); // another flow's result; its chips keep it
            }
            displayedFlow = nextFlow; displayedStep = nextStep;
            if (selected == null) { request.setRequest(HttpRequest.httpRequest("")); response.setResponse(HttpResponse.httpResponse("")); displayedTemplate = null; target.setText(""); }
            else if (changed || !committing && !Objects.equals(displayedTemplate, selected.requestTemplate())) { // a failed save keeps the typed text
                request.setRequest(HttpRequest.httpRequest(WireText.keepBytes(
                        ManualRequestCodec.format(selected.requestTemplate()))));
                displayedTemplate = selected.requestTemplate(); target.setText(ManualRequestCodec.origin(displayedTemplate));
            }
            refreshTargetButton();
            versions.refresh();
            refreshInjectionGate();
            ((CardLayout) cards.getLayout()).show(cards, controller.flows().isEmpty() ? "empty" : "work");
            var ids = new HashSet<>(controller.flows().stream().map(FlowDefinition::id).toList());
            for (var map : List.<Map<LaneKey, ?>>of(states, progressByLane, profileKeys)) map.keySet().removeIf(k -> !ids.contains(k.flowId()));
            runLanes.values().removeIf(k -> !ids.contains(k.flowId()));
            laneCache.keySet().retainAll(ids); selectedLanes.keySet().retainAll(ids); laneStore.retainFlows(ids);
            markStore.retainFlows(ids);
            breakpointsByFlow.keySet().retainAll(ids); swapEventsByFlow.keySet().retainAll(ids); viewStates.keySet().retainAll(ids);
            refreshLanes(); showProgress();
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

    /** Rows ordered by source (credentials, auth, data, session, then other variables), then key; clears the changed marks. */
    private void showVariables(Map<String, String> values) {
        if (variablesView != null) variablesView.clearChanges();
        variables.setRowCount(0); values.entrySet().stream().sorted(ManualVariablesView.ORDER).forEach(e -> variables.addRow(new String[]{e.getKey(), e.getValue()}));
    }

    /** What the table shows now, without validating (for the changed-by-run marks). */
    private Map<String, String> tableValues() {
        Map<String, String> out = new HashMap<>();
        for (int row = 0; row < variables.getRowCount(); row++) out.put(Objects.toString(variables.getValueAt(row, 0), "").strip(), Objects.toString(variables.getValueAt(row, 1), ""));
        return out;
    }
    private void showResponse() {
        var key = displayedKey();
        var entries = log.snapshot().stream().filter(e -> Objects.equals(e.flowId(), displayedFlow) && Objects.equals(e.stepId(), displayedStep)
                && key != null && key.equals(runLanes.get(e.runId()))).toList();
        // Newest first: the rendered view takes the latest prepared request, the response view skips render-only entries.
        var entry = entries.stream().filter(e -> !isRenderOnly(e)).findFirst();
        response.setResponse(HttpResponse.httpResponse(entry.map(FlowExecutionLog.Entry::response).orElse("")));
        if (response.uiComponent() instanceof JComponent component)
            component.setToolTipText(Tooltips.text(entry.map(e -> e.success() ? "Last response" : e.errorMessage()).orElse("No retained response for this step")));
        var progress = progressByLane.get(key);
        earlierResponse = entry.filter(e -> progress != null && progress.earlier(e.stepId(), e.runId())).map(e -> clock(e.completedAtEpochMillis())).orElse("");
        var latest = entries.stream().findFirst();
        String raw = latest.map(FlowExecutionLog.Entry::request).orElse("");
        for (var editor : List.of(renderedLeft, renderedRight)) editor.setRequest(HttpRequest.httpRequest(raw));
        renderedInfo = latest.map(ManualTestingPanel::renderedLabel).orElse("No prepared request yet: Run or Render this step");
        renderedInfoLeft.setText(renderedInfo);
        showRightInfo();
    }
    /** Beside the right combo: where the prepared request came from, or that the last run did not bring this response. */
    private void showRightInfo() {
        boolean rendered = "Rendered".equals(rightView.getSelectedItem());
        renderedInfoRight.setText(rendered ? renderedInfo : earlierResponse);
        renderedInfoRight.setToolTipText(rendered || earlierResponse.isEmpty() ? null : "The last run did not send this step. This answer is from an earlier run.");
        renderedInfoRight.setVisible(rendered || !earlierResponse.isEmpty());
        rightView.revalidate(); rightView.repaint(); // "Last run" or "Earlier run"
    }
    private static String clock(long epochMillis) {
        return java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").format(java.time.LocalTime.ofInstant(
                java.time.Instant.ofEpochMilli(epochMillis), java.time.ZoneId.systemDefault()));
    }
    static boolean isRenderOnly(FlowExecutionLog.Entry entry) {
        return !entry.success() && entry.errorMessage().startsWith(StepExecutor.RENDERED_MESSAGE);
    }
    /** Where the shown prepared request came from: sent (with status) or render-only, and when. */
    static String renderedLabel(FlowExecutionLog.Entry entry) {
        String time = clock(entry.startedAtEpochMillis());
        if (isRenderOnly(entry)) return "Rendered, not sent · " + time;
        if (entry.request().isEmpty()) return "Not retained (over the Flow Log size limit) · " + time;
        return "Sent " + time + (entry.statusCode() > 0 ? " · " + entry.statusCode() : " · no response");
    }
    private void viewChanged() {
        String left = (String) leftView.getSelectedItem(), right = (String) rightView.getSelectedItem();
        ((CardLayout) leftCards.getLayout()).show(leftCards, left); ((CardLayout) rightCards.getLayout()).show(rightCards, right);
        rightTitle.setText("Rendered".equals(right) ? "Request" : "Response");
        renderedInfoLeft.setVisible("Rendered".equals(left)); versions.refresh(); showRightInfo();
        prefs.setString(LEFT_VIEW_PREF, left); prefs.setString(RIGHT_VIEW_PREF, right);
    }
    /** Ctrl+Alt+L: Template│Response → Template│Rendered → Rendered│Response → … */
    void cycleView() {
        String[][] layouts = {{"Template", "Response"}, {"Template", "Rendered"}, {"Rendered", "Response"}};
        int current = -1;
        for (int i = 0; i < layouts.length; i++) if (layouts[i][0].equals(leftView.getSelectedItem()) && layouts[i][1].equals(rightView.getSelectedItem())) current = i;
        setView(layouts[(current + 1) % layouts.length][0], layouts[(current + 1) % layouts.length][1]);
    }
    private void setView(String left, String right) {
        // Set the non-Rendered side first so the exclusivity listeners never undo the requested layout.
        if ("Rendered".equals(left)) { rightView.setSelectedItem(right); leftView.setSelectedItem(left); }
        else { leftView.setSelectedItem(left); rightView.setSelectedItem(right); }
        viewChanged();
    }
    /** Target origin lives behind a button: it is only where the request connects, rarely edited. */
    private void editTarget() {
        if (running || controller.selectedStep() == null) return;
        Object value = MessageDialogs.showInputDialog(this, "Target origin (scheme://host:port) Corestra connects to; independent of the Host header. No placeholders.",
                "Target origin", JOptionPane.PLAIN_MESSAGE, null, null, target.getText());
        if (value == null) return;
        String previous = target.getText();
        target.setText(value.toString().strip());
        if (!commitDisplayed(true)) target.setText(previous);
        else status("Target origin saved: " + target.getText());
        refreshTargetButton();
    }
    private void refreshTargetButton() {
        targetButton.setToolTipText(Tooltips.text("Target origin: " + (target.getText().isBlank() ? "(none)" : target.getText()) + ". Where the request actually connects; click to edit."));
    }
    private void restoreOptions(ManualRunOptions options) { tool.setSelectedItem(options.tool()); origins.setText(String.join(", ", options.additionalOrigins())); }
    private void optionsChanged() {
        if (refreshing || running || displayedFlow == null) return;
        Map<String, String> retained = keepVariables.isSelected() ? editedVariables() : Map.of();
        // Keep variables applies to every actor of the flow, not only the displayed one; bindings are still dropped.
        Map<LaneKey, Map<String, String>> others = new HashMap<>();
        if (keepVariables.isSelected()) states.forEach((k, s) -> { if (k.flowId().equals(displayedFlow) && !k.equals(displayedKey())) others.put(k, s.variables()); });
        resetRuntime(); if (!retained.isEmpty()) showVariables(retained);
        others.forEach((k, vars) -> lane(k.flowId(), k.laneId()).ifPresent(l -> states.put(k, new ManualTestRunner.State(vars, Map.of(), Map.of(), l.options(base())))));
        if (!retained.isEmpty()) status("Session binding cleared; variables deliberately retained. Review actor-specific values before sending.");
    }
    /** Clears the runtime of every actor of the displayed flow. */
    private void resetRuntime() {
        if (displayedFlow == null) return;
        lanes(displayedFlow).forEach(l -> dropRuntime(new LaneKey(displayedFlow, l.id())));
        swapEventsByFlow.remove(displayedFlow);
        showProgress(); showVariables(Map.of()); showResponse(); refreshLanes();
        status("Runtime cleared. Templates and rules are preserved; the next run obtains a fresh session binding.");
        applyProfileVariables();
    }
    private void dropRuntime(LaneKey key) {
        progressByLane.remove(key); states.remove(key); profileKeys.remove(key); runLanes.values().removeIf(key::equals);
    }

    // ── Actor lanes ─────────────────────────────────────────────────────────────

    /** A lane of a flow; the key of all per-lane runtime state. */
    record LaneKey(String flowId, String laneId) { }
    /** Latest retained exchange and status of one step for one lane (raw values). */
    record LaneStepResult(String request, String response, ManualRunProgress.Status status, long durationMillis, long completedAt, String problem, boolean earlier) { }

    List<ManualLane> lanes(String flowId) { return laneCache.computeIfAbsent(flowId, laneStore::lanes); }
    private Optional<ManualLane> lane(String flowId, String laneId) { return lanes(flowId).stream().filter(l -> l.id().equals(laneId)).findFirst(); }
    private ManualLane selectedLane(String flowId) { return lane(flowId, selectedLanes.get(flowId)).orElse(lanes(flowId).getFirst()); }
    private LaneKey displayedKey() { return displayedFlow == null || displayedLane == null ? null : new LaneKey(displayedFlow, displayedLane); }
    /** Validates and persists; an invalid set throws and nothing is stored. */
    private void saveLanes(String flowId, List<ManualLane> next) { laneStore.put(flowId, next); laneCache.put(flowId, List.copyOf(next)); }

    /** Per-lane runtime of a flow for the pause/swap, compare and promote phases: latest exchange and status per step. */
    Map<String, Map<String, LaneStepResult>> laneResults(String flowId) {
        Map<String, Map<String, LaneStepResult>> out = new LinkedHashMap<>();
        var entries = log.snapshot(); // newest first
        for (var lane : lanes(flowId)) {
            var key = new LaneKey(flowId, lane.id()); var progress = progressByLane.get(key);
            var statuses = progress == null ? Map.<String, ManualRunProgress.Status>of() : progress.snapshot();
            Map<String, LaneStepResult> steps = new LinkedHashMap<>();
            for (var e : entries) if (flowId.equals(e.flowId()) && !e.stepId().isEmpty()
                    && !dev.nquangit.corestra.flow.execution.StepExecutor.RENDERED_MESSAGE.equals(e.errorMessage()) // a render hides no real answer
                    && key.equals(runLanes.get(e.runId())))
                steps.putIfAbsent(e.stepId(), new LaneStepResult(e.request(), e.response(), statuses.get(e.stepId()), e.durationMillis(), e.completedAtEpochMillis(), e.errorMessage(),
                        progress != null && progress.earlier(e.stepId(), e.runId())));
            out.put(lane.id(), steps);
        }
        return out;
    }
    /** Continuation state (variables, binding) of one lane; the displayed lane's variables come from the table. */
    ManualTestRunner.State laneState(String flowId, String laneId) {
        var key = new LaneKey(flowId, laneId); var state = states.getOrDefault(key, ManualTestRunner.State.empty());
        return key.equals(displayedKey()) ? new ManualTestRunner.State(editedVariables(), state.history(), state.binding(), state.options()) : state;
    }

    /** Saves the displayed lane's table into its runtime state before another lane or flow is shown. */
    private void stashDisplayedLane() {
        var key = displayedKey(); if (key == null) return;
        var lane = lane(key.flowId(), key.laneId()).orElse(null); if (lane == null) return;
        var state = states.get(key);
        states.put(key, state != null ? new ManualTestRunner.State(editedVariables(), state.history(), state.binding(), state.options())
                : new ManualTestRunner.State(editedVariables(), Map.of(), Map.of(), lane.options(base())));
    }
    /** Shows the displayed flow's selected lane: its variables (profile values on first use) and run options. */
    private void showLane() {
        boolean was = refreshing; refreshing = true;
        try {
            var lane = displayedFlow == null ? null : selectedLane(displayedFlow);
            displayedLane = lane == null ? null : lane.id();
            var key = displayedKey();
            var state = key == null ? null : states.get(key);
            // A fresh lane keeps the flow's tool/origins so its options match its sibling lanes.
            var options = state != null ? state.options() : displayedFlow == null ? null : lanes(displayedFlow).stream()
                    .map(l -> states.get(new LaneKey(displayedFlow, l.id()))).filter(Objects::nonNull).map(ManualTestRunner.State::options).findFirst().orElse(null);
            showVariables(state == null ? Map.of() : state.variables()); restoreOptions(options == null ? ManualRunOptions.defaults() : options);
            if (key != null && state == null) { profileKeys.remove(key); applyProfileVariables(); } else followLogins();
            refreshLanes();
        } finally { refreshing = was; }
    }
    /** Click on a chip or the response switch. */
    void selectLane(String laneId) {
        if (closed || displayedFlow == null || Objects.equals(laneId, displayedLane) || lane(displayedFlow, laneId).isEmpty()) return;
        stashDisplayedLane();
        selectedLanes.put(displayedFlow, laneId);
        showLane(); showProgress(); showResponse(); updateSuggestions();
    }
    /** Rebuilds chips, multi-lane controls, the lane summary and the Flow Log lane filter. */
    private void refreshLanes() {
        boolean was = refreshing; refreshing = true;
        try {
            var lanes = displayedFlow == null ? List.<ManualLane>of() : lanes(displayedFlow).stream().map(this::shown).toList();
            namesOnScreen = lanes.stream().map(ManualLane::name).toList();
            laneBar.setLanes(lanes, displayedLane, this::chipSession, this::laneDescription);
            boolean multi = lanes.size() > 1;
            runMode.setVisible(multi); applyRange(); responseLaneRow.setVisible(multi); copyVariables.setVisible(multi);
            responseLane.removeAllItems();
            var labels = UniqueLabels.of(lanes.stream().map(ManualLane::name).toList());
            List<FlowLogPanel.LaneChoice> choices = new ArrayList<>();
            for (int i = 0; i < lanes.size(); i++) {
                var item = new LaneItem(lanes.get(i).id(), i, labels.get(i)); responseLane.addItem(item);
                if (item.id().equals(displayedLane)) responseLane.setSelectedItem(item);
                choices.add(new FlowLogPanel.LaneChoice(item.id(), "Log: " + item.label()));
            }
            var lane = displayedKey() == null ? null : lane(displayedFlow, displayedLane).map(this::shown).orElse(null);
            laneSummary.setText(lane == null ? "Select a manual flow." : laneSummaryText(lane));
            laneSummary.setToolTipText(lane == null ? null
                    : Tooltips.text(lane.name() + " — " + laneDescription(lane) + "\nDouble-click the actor chip to change it."));
            flowLog.setLaneFilter(choices, runId -> { var k = runLanes.get(runId); return k == null ? null : k.laneId(); });
            refreshCompare();
            refreshSettings();
        } finally { refreshing = was; }
    }
    /** Short session text shown on chips. */
    String sessionLabel(ManualLane lane) {
        return switch (lane.sessionMode()) {
            case SCOPED -> sessions.boundTarget(SessionProfile.GENERAL_ID).map(t -> "default (General → " + t.name() + ")").orElse("default");
            case ASK -> "ask once";
            case NONE -> "no session";
            case FIXED -> sessions.profiles().stream().filter(p -> p.id().equals(lane.sessionProfileId())).map(SessionProfile::displayName).findFirst().orElse("missing session");
        };
    }
    /** Empty when the actor sends with its own user's session: the name on the chip already says it. */
    private String chipSession(ManualLane lane) {
        boolean own = lane.sessionMode() == ManualRunOptions.Mode.FIXED && !lane.authProfileId().isEmpty() && sessions.profiles().stream()
                .anyMatch(p -> p.id().equals(lane.sessionProfileId()) && p.linkedAuthProfileId().equals(lane.authProfileId()) && p.displayName().equals(p.name()));
        return own ? "" : sessionLabel(lane);
    }
    /** One compact line for the Variables tab: "A1 · Auth none · Data none · Session —". */
    private String laneSummaryText(ManualLane lane) {
        var auths = access.authProfiles(); var datas = access.dataProfiles();
        String auth = lane.authProfileId().isEmpty() ? "none" : auths.stream().filter(a -> a.id().equals(lane.authProfileId()))
                .findFirst().map(access::label).orElse("(missing)");
        String data = lane.dataProfileId().isEmpty() ? "none" : datas.stream().filter(d -> d.id().equals(lane.dataProfileId()))
                .findFirst().map(access::label).orElse("(missing)");
        String session = lane.sessionMode() == ManualRunOptions.Mode.NONE ? "—" : sessionLabel(lane);
        return lane.name() + (auth.equals(lane.name()) ? "" : " · Auth " + auth) + " · Data " + data + " · Session " + session + (lane.stripIdentity() ? " · captured identity stripped" : "");
    }
    private String laneDescription(ManualLane lane) {
        var auths = access.authProfiles(); var datas = access.dataProfiles();
        String auth = lane.authProfileId().isEmpty() ? "none" : auths.stream().filter(a -> a.id().equals(lane.authProfileId())).findFirst()
                .map(a -> access.label(a) + (a.enabled() ? "" : " (disabled)")).orElse("(missing)");
        String data = lane.dataProfileId().isEmpty() ? "none" : datas.stream().filter(d -> d.id().equals(lane.dataProfileId())).findFirst()
                .map(d -> access.label(d) + (d.enabled() ? "" : " (disabled)")).orElse("(missing)");
        String owner = crossOwner(lane);
        if (owner != null) data += " (data of " + owner + ")";
        return "Auth: " + auth + " · Data: " + data + " · Session: " + sessionLabel(lane)
                + (lane.sessionMode() == ManualRunOptions.Mode.SCOPED ? " (Session Handler scope)" : "")
                + (lane.stripIdentity() ? " · strips captured identity" : "");
    }

    /**
     * ＋ : an actor for an Auth Profile no actor uses yet (a menu when there is a choice, Anonymous profiles last). On a
     * flow that still has only its default actor, the first ＋ replaces that placeholder.
     */
    void addLane() {
        if (displayedFlow == null) return;
        var lanes = lanes(displayedFlow);
        boolean placeholder = placeholder(displayedFlow);
        if (!placeholder && lanes.size() >= ManualLane.MAX_LANES) throw new IllegalArgumentException("At most " + ManualLane.MAX_LANES + " actors per flow");
        var free = addChoices();
        if (free.size() <= 1) { addActor(free.isEmpty() ? null : free.getFirst(), placeholder); return; }
        ChooserPopup.show(laneBar.addButton(), "Add actor", "Runs the same requests as another user", addOptions(free, placeholder));
    }
    /** The rows of ＋: people under their group, then the Anonymous profiles, then an actor without a user. */
    List<ChooserPopup.Option> addOptions(List<AuthProfile> free, boolean placeholder) {
        List<ChooserPopup.Option> people = new ArrayList<>(), anonymous = new ArrayList<>();
        People.of(free.stream().filter(a -> !a.anonymous()).toList()).forEach(person -> people.add(new ChooserPopup.Option(person.shown(),
                person.profile().role(), false, false, adding(person.profile(), placeholder)).known(person.label()).inGroup(person.heading())));
        String below = people.stream().anyMatch(row -> row.group() != null) ? dev.nquangit.corestra.util.Groups.NONE : null;
        free.stream().filter(AuthProfile::anonymous).forEach(a -> anonymous.add(new ChooserPopup.Option(a.name(), "", false, false, adding(a, placeholder))));
        List<ChooserPopup.Option> rows = new ArrayList<>(people);
        ChooserPopup.withAnonymous(List.of(), anonymous).forEach(row -> rows.add(row.inGroup(below)));
        rows.add(new ChooserPopup.Option("Actor without Auth Profile", "", false, true, adding(null, placeholder)));
        return rows;
    }
    private Runnable adding(AuthProfile auth, boolean placeholder) { return guarded(() -> addActor(auth, placeholder)); }
    /** The actor as the screen names it, with the company of its user as it is now: "maker · GLOBEX Ltd". Never stored with the actor; only a promoted
     *  Matrix row keeps it in its name, which is text written once. */
    private ManualLane shown(ManualLane lane) {
        return lane.authProfileId().isEmpty() ? lane : access.authProfile(lane.authProfileId())
                .map(auth -> lane.withName(AuthProfile.label(lane.name(), auth.group()))).orElse(lane);
    }
    /** Enabled Auth Profiles no actor uses yet (all of them over the placeholder): people first, then Anonymous profiles. */
    List<AuthProfile> addChoices() {
        var lanes = lanes(displayedFlow);
        var used = placeholder(displayedFlow) ? Set.<String>of() : lanes.stream().map(ManualLane::authProfileId).collect(java.util.stream.Collectors.toSet());
        return AuthProfile.anonymousLast(access.activeAuthProfiles()).stream().filter(AuthProfile::enabled).filter(a -> !used.contains(a.id())).toList();
    }
    /** The flow still has only its default actor, never configured or run. */
    private boolean placeholder(String flowId) {
        var lanes = lanes(flowId);
        return lanes.size() == 1 && laneStore.untouched(flowId) && !states.containsKey(new LaneKey(flowId, lanes.getFirst().id()));
    }
    /** Adds (or, over the placeholder, replaces it with) an actor for {@code auth}; null = no Auth Profile. */
    void addActor(AuthProfile auth, boolean replacePlaceholder) {
        replacePlaceholder &= auth != null; // another blank actor would not replace anything
        var names = replacePlaceholder ? List.<String>of() : lanes(displayedFlow).stream().map(lane -> shown(lane).name()).toList();
        // The Auth Profile's name, else the lowest unused "A<n>", so removals never produce duplicates.
        String name;
        if (auth != null) name = names.contains(auth.label()) ? dev.nquangit.corestra.util.Duplicates.copyName(auth.name(), lanes(displayedFlow).stream().map(ManualLane::name).toList()) : auth.name();
        else { var stored = lanes(displayedFlow).stream().map(ManualLane::name).toList(); int n = 1; while (stored.contains("A" + n)) n++; name = "A" + n; }
        Boolean session = auth == null ? Boolean.TRUE : linkedSessionReady(auth);
        if (session == null) return;
        var lane = ManualLane.forAuthProfile(name, auth == null ? "" : auth.id(), "", sessions.profiles());
        if (!session) lane = lane.withStripIdentity(true);
        if (replacePlaceholder) {
            var old = lanes(displayedFlow).getFirst();
            dropRuntime(new LaneKey(displayedFlow, old.id()));
            insertLane(lane, 0, "Replaced the default actor with", true);
        } else insertLane(lane, lanes(displayedFlow).size(), "Added", false);
    }
    /**
     * True when the Auth Profile's linked Session profile is enabled (or the user enabled it now); false = add without
     * it, stripping the captured identity; null = cancelled. A disabled profile used to fall back to no session, so the
     * request silently kept the capturer's cookies.
     */
    private Boolean linkedSessionReady(AuthProfile auth) {
        var linked = sessions.linkedProfile(auth.id()).orElse(null);
        if (linked == null || linked.enabled()) return Boolean.TRUE;
        int choice = disabledSessionChoice.applyAsInt("‘" + linked.name() + "’, the Session profile of ‘" + auth.name() + "’, is disabled. "
                + "Without it this actor has no session of its own, and its requests would keep the captured cookies and headers "
                + "(the identity of whoever captured them).");
        if (choice == 0) {
            sessions.saveProfile(linked.withEnabled(true));
            dev.nquangit.corestra.diagnostics.CorestraLog.info(dev.nquangit.corestra.diagnostics.CorestraLog.Area.MANUAL_TESTING, "Manual Testing",
                    "Session profile enabled for a new actor: " + linked.name(), "");
            return Boolean.TRUE;
        }
        return choice == 1 ? Boolean.FALSE : null;
    }

    /**
     * "Test as the other actors": lends {@code referenceLaneId}'s non-identity variables to every other actor, runs
     * {@code stepId} for all actors and opens Compare. Nothing is sent before Run starts.
     */
    void testAsOtherActors(String stepId, String referenceLaneId) {
        if (running || displayedFlow == null) return;
        var lanes = lanes(displayedFlow);
        if (lanes.size() < 2) throw new IllegalArgumentException("Add another actor first (+ on the actor bar)");
        var flow = controller.activeFlow();
        var step = flow == null ? null : flow.steps().stream().filter(s -> s.id().equals(stepId)).findFirst().orElse(null);
        if (step == null) return;
        controller.setSelectedStep(step);
        if (referenceLaneId != null && !referenceLaneId.equals(displayedLane)) selectLane(referenceLaneId);
        if (runMode.getSelectedIndex() == 2) runMode.setSelectedIndex(0); // every actor
        afterRun = () -> { if (rail != null && !rail.shown("Compare")) rail.toggle("Compare"); };
        try { lendVariables(lanes); run(0); } catch (RuntimeException notStarted) { afterRun = null; returnVariables(); throw notStarted; }
        if (!running) { afterRun = null; returnVariables(); } // run(0) refused without an exception
    }
    /** Copies the displayed actor's variables to the others for one send; {@link #returnVariables} takes them back. */
    private void lendVariables(List<ManualLane> lanes) {
        var flowId = displayedFlow; var from = shown(selectedLane(flowId)).name();
        Map<LaneKey, Map<String, String>> own = new LinkedHashMap<>();
        for (var lane : lanes) if (!lane.id().equals(displayedLane)) {
            var key = new LaneKey(flowId, lane.id());
            own.put(key, laneVariables(key, lane)); // may refuse (profile gone): before anything is lent
        }
        Map<String, String> lent = new LinkedHashMap<>(editedVariables());
        lent.keySet().removeIf(ManualTestingPanel::identityVariable);
        returnVariables = () -> {
            own.forEach((key, before) -> {
                var state = states.get(key);
                if (state == null) return; // actor removed or reset meanwhile
                Map<String, String> values = new LinkedHashMap<>(state.variables());
                lent.forEach((name, value) -> { // a value this run extracted for the actor itself stays
                    if (!value.equals(values.get(name))) return;
                    if (before.containsKey(name)) values.put(name, before.get(name)); else values.remove(name);
                });
                states.put(key, new ManualTestRunner.State(values, state.history(), state.binding(), state.options()));
                if (key.equals(displayedKey())) showVariables(values);
            });
            if (!lent.isEmpty()) status(status.getText() + " | " + String.join(", ", new java.util.TreeSet<>(lent.keySet()))
                    + " of ‘" + from + "’ used for this send only; every actor has its own variables again.");
            refreshCompare(); // built while the values were lent, it took them for the actors' own
        };
        for (var key : own.keySet()) copyVariablesTo(key.laneId());
    }
    private Runnable returnVariables;
    private void returnVariables() {
        Runnable back = returnVariables; returnVariables = null;
        if (back != null) back.run();
    }
    private static boolean identityVariable(String key) { return key.startsWith("credentials.") || key.startsWith("auth."); }
    /** Asks what to do about a disabled linked Session profile: 0 Enable & use, 1 add stripping identity, else cancel. */
    java.util.function.ToIntFunction<String> disabledSessionChoice = message -> {
        Object[] options = {"Enable & use", "Add, strip captured identity", "Cancel"};
        return MessageDialogs.showOptionDialog(this, message, "Session profile disabled", JOptionPane.DEFAULT_OPTION,
                JOptionPane.WARNING_MESSAGE, null, options, options[0]);
    };
    /** Runs once on the EDT after the next run finished (e.g. open Compare); cleared when that run cannot start. */
    private Runnable afterRun;
    void duplicateLane(String laneId) {
        var lanes = lanes(displayedFlow); var lane = lane(displayedFlow, laneId).orElseThrow();
        if (lanes.size() >= ManualLane.MAX_LANES) throw new IllegalArgumentException("At most " + ManualLane.MAX_LANES + " actors per flow");
        var copy = new ManualLane(UUID.randomUUID().toString(), dev.nquangit.corestra.util.Duplicates.copyName(lane.name(), lanes.stream().map(ManualLane::name).toList()),
                lane.authProfileId(), lane.dataProfileId(), lane.sessionMode(), lane.sessionProfileId(), lane.stripIdentity());
        insertLane(copy, lanes.indexOf(lane) + 1, "Duplicated", false);
    }
    /** Two lanes must never share a session: a conflicting new lane starts without session injection, and says so. */
    private void insertLane(ManualLane lane, int index, String verb, boolean replaceFirst) {
        List<ManualLane> next = new ArrayList<>(lanes(displayedFlow));
        if (replaceFirst) next.removeFirst();
        next.add(index, lane);
        String note = lane.stripIdentity() ? " It strips the captured identity (no session of its own)." : "";
        try { ManualLane.validate(next.stream().map(this::shown).toList()); }
        catch (IllegalArgumentException conflict) {
            // No session of its own: strip the captured cookies/headers, or it would silently send as the capturer.
            lane = new ManualLane(lane.id(), lane.name(), lane.authProfileId(), lane.dataProfileId(), ManualRunOptions.Mode.NONE, "", true);
            next.set(index, lane);
            note = " It starts with no session injection and strips the captured identity (" + conflict.getMessage()
                    + "); double-click its chip to choose a Session Profile.";
        }
        saveLanes(displayedFlow, next);
        selectLane(lane.id()); refreshLanes(); showProgress();
        status(verb + " actor ‘" + shown(lane).name() + "’. Runtime variables and session binding are not copied." + note);
    }
    /** Undo puts the actor back in its place with everything it had: variables, session binding, progress and responses. */
    void removeLane(String laneId) {
        var lanes = lanes(displayedFlow);
        if (lanes.size() <= 1) throw new IllegalArgumentException("A manual flow needs at least one actor");
        var lane = lane(displayedFlow, laneId).orElseThrow();
        if (laneId.equals(displayedLane)) stashDisplayedLane(); // the table's edits belong to what is kept
        var key = new LaneKey(displayedFlow, laneId); int index = lanes.indexOf(lane);
        var state = states.get(key); var progress = progressByLane.get(key); var loaded = profileKeys.get(key);
        var runs = runLanes.entrySet().stream().filter(e -> e.getValue().equals(key)).map(Map.Entry::getKey).toList();
        saveLanes(displayedFlow, lanes.stream().filter(l -> !l.id().equals(laneId)).toList());
        dropRuntime(key);
        if (laneId.equals(displayedLane)) { selectedLanes.remove(displayedFlow); displayedLane = null; showLane(); }
        refreshLanes(); showProgress(); showResponse();
        offerUndo(laneUndo, "Removed actor " + shown(lane).name(), () -> {
            var current = controller.flows().stream().anyMatch(f -> f.id().equals(key.flowId())) ? new ArrayList<>(lanes(key.flowId())) : null;
            if (current == null) throw new IllegalStateException("Its manual flow was deleted.");
            if (current.size() >= ManualLane.MAX_LANES) throw new IllegalStateException("At most " + ManualLane.MAX_LANES + " actors per flow: remove one first.");
            current.add(Math.min(index, current.size()), lane);
            saveLanes(key.flowId(), current); // refuses a session another actor took meanwhile
            if (state != null) states.put(key, state);
            if (progress != null) progressByLane.put(key, progress);
            if (loaded != null) profileKeys.put(key, loaded);
            runs.forEach(run -> runLanes.put(run, key));
            showActor(key); refreshLanes(); showProgress(); showResponse();
            status("Actor ‘" + shown(lane).name() + "’ is back with its variables, session and results.");
        });
    }
    /** Clears only this lane's variables, session binding, progress and responses. */
    void resetLane(String laneId) {
        var lane = lane(displayedFlow, laneId).orElseThrow(); var key = new LaneKey(displayedFlow, laneId);
        dropRuntime(key);
        status("Actor ‘" + shown(lane).name() + "’ reset. Its next run obtains a fresh session binding.");
        if (key.equals(displayedKey())) { showVariables(Map.of()); applyProfileVariables(); }
        refreshLanes(); showProgress(); showResponse();
    }
    /**
     * Saves an edited lane (the chip editor's result). Invalid sets throw and are not stored. A changed session
     * clears the lane's runtime (variables kept only with Keep variables); changed profiles reload profile values.
     */
    void updateLane(ManualLane edited) {
        if (displayedFlow == null) return;
        if (!edited.id().equals(displayedLane)) selectLane(edited.id());
        var old = lane(displayedFlow, edited.id()).orElseThrow(() -> new IllegalArgumentException("Actor no longer exists"));
        var next = edited;
        // Stripping changes the identity the actor sends with, so it counts as a session change (fresh binding).
        boolean sessionChanged = old.sessionMode() != next.sessionMode() || !old.sessionProfileId().equals(next.sessionProfileId())
                || old.stripIdentity() != next.stripIdentity();
        Map<String, String> retained = sessionChanged && keepVariables.isSelected() ? editedVariables() : Map.of();
        var target = next;
        saveLanes(displayedFlow, lanes(displayedFlow).stream().map(l -> l.id().equals(target.id()) ? target : l).toList());
        var key = displayedKey();
        if (sessionChanged) {
            var loaded = profileKeys.get(key);
            dropRuntime(key); showVariables(retained); showProgress(); showResponse();
            // Retained rows still hold the old profile's values; remember their keys so applyProfileVariables replaces them.
            if (loaded != null && !retained.isEmpty()) profileKeys.put(key, loaded);
            status(retained.isEmpty() ? "Session of ‘" + shown(next).name() + "’ changed: its runtime was cleared."
                    : "Session binding cleared; variables deliberately retained. Review actor-specific values before sending.");
            applyProfileVariables();
        } else if (!old.authProfileId().equals(next.authProfileId()) || !old.dataProfileId().equals(next.dataProfileId())) applyProfileVariables();
        refreshLanes();
        String owner = crossOwner(next);
        if (owner != null) status("‘" + shown(next).name() + "’ uses data owned by " + owner + " (cross-actor test, e.g. IDOR).");
    }
    /** Copies the displayed lane's variables into another lane; identity values (credentials.*, auth.*) are not copied. */
    void copyVariablesTo(String laneId) {
        var source = editedVariables(); var lane = lane(displayedFlow, laneId).orElseThrow(); var key = new LaneKey(displayedFlow, laneId);
        if (key.equals(displayedKey())) return;
        Map<String, String> merged = new LinkedHashMap<>(laneVariables(key, lane));
        int copied = 0;
        for (var e : source.entrySet()) if (!identityVariable(e.getKey())) { merged.put(e.getKey(), e.getValue()); copied++; }
        var state = states.get(key);
        states.put(key, state == null ? new ManualTestRunner.State(merged, Map.of(), Map.of(), lane.options(base()))
                : new ManualTestRunner.State(merged, state.history(), state.binding(), state.options()));
        status("Copied " + copied + " variable(s) to ‘" + shown(lane).name() + "’ (credentials.* / auth.* skipped). No request was sent.");
    }
    private void showCopyMenu() {
        if (displayedFlow == null) return;
        JPopupMenu menu = new JPopupMenu();
        for (var lane : lanes(displayedFlow)) if (!lane.id().equals(displayedLane)) menu.add(menuItem(shown(lane).name(), () -> copyVariablesTo(lane.id())));
        menu.show(copyVariables, 0, copyVariables.getHeight());
    }

    /** Double-click / Enter / "Edit actor…" on a chip: edit name, profiles and session. Lists are re-read from Access Testing / Session Handler on open. */
    private void editLane(String laneId) {
        selectLane(laneId);
        var lane = lane(displayedFlow, laneId).orElse(null); if (lane == null) return;
        JTextField name = new JTextField(lane.name(), 20);
        JComboBox<ProfileChoice> auth = new JComboBox<>(), data = new JComboBox<>();
        JComboBox<SessionItem> session = new JComboBox<>(sessionChoices(lane).toArray(SessionItem[]::new));
        fill(auth, authChoices(lane.authProfileId()), lane.authProfileId());
        fill(data, dataChoices(lane.authProfileId(), lane.dataProfileId()), lane.dataProfileId());
        auth.addActionListener(e -> { String d = data.getSelectedItem() instanceof ProfileChoice c ? c.id() : ""; fill(data, dataChoices(choiceId(auth), d), d); });
        for (int i = 0; i < session.getItemCount(); i++)
            if (session.getItemAt(i).mode() == lane.sessionMode() && session.getItemAt(i).id().equals(lane.sessionProfileId())) { session.setSelectedIndex(i); break; }
        auth.setToolTipText("Auth Profile whose credentials.* / auth.* values are loaded into this actor's variables");
        data.setToolTipText("Data Profile whose data.* values are loaded. Profiles owned by another Auth Profile are listed last: pick one to test cross-actor access (IDOR).");
        session.setToolTipText("Session injection runs last. Choose ‘No session injection’ when testing auth fields manually.");
        JPanel identity = new JPanel(new GridLayout(0, 2, 6, 4));
        identity.add(new JLabel("Name")); identity.add(name);
        JPanel profiles = new JPanel(new GridLayout(0, 2, 6, 4));
        profiles.add(new JLabel("Auth profile")); profiles.add(auth); profiles.add(new JLabel("Data profile")); profiles.add(data);
        JPanel sessionRow = new JPanel(new GridLayout(0, 2, 6, 4));
        sessionRow.add(new JLabel("Session")); sessionRow.add(session);
        JCheckBox strip = new dev.nquangit.corestra.ui.component.SwitchBox("Strip captured identity", lane.stripIdentity());
        strip.setToolTipText("Before this actor's session is applied, remove the Authorization header, token query parameters and"
                + " session-like cookies of the captured request (as an Anonymous profile does); CSRF and other cookies stay");
        sessionRow.add(new JLabel("")); sessionRow.add(strip);
        JComponent form = dev.nquangit.corestra.ui.component.Section.stack(
                dev.nquangit.corestra.ui.component.Section.of("Actor", null, identity),
                dev.nquangit.corestra.ui.component.Section.of("Profiles", "Values loaded into this actor's variables: credentials.* / auth.* from the Auth profile, data.* from the Data profile.", profiles),
                dev.nquangit.corestra.ui.component.Section.of("Session", "Default = the session Session Handler picks for this request by its scope rules (same as live Burp traffic). "
                        + "Ask once = you choose a Session Profile at the first send; kept until Reset. "
                        + "With two or more actors only one may use Default or Ask once; the others need their own Session Profile or No session injection.", sessionRow));
        while (FormDialogs.showForm(this, form, "Edit actor")) {
            try {
                var s = (SessionItem) session.getSelectedItem();
                updateLane(new ManualLane(lane.id(), name.getText(), choiceId(auth), choiceId(data), s.mode(), s.id(), strip.isSelected()));
                return;
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                MessageDialogs.showMessageDialog(this, invalid.getMessage(), "Invalid actor", JOptionPane.ERROR_MESSAGE);
            }
        }
    }
    List<ProfileChoice> authChoices(String selectedId) {
        var auths = dev.nquangit.corestra.util.Groups.ordered(access.authProfiles(), AuthProfile::group);
        return choices(selectedId, auths.stream().filter(a -> a.enabled() && !access.archived(a)).map(a -> Map.entry(a.id(), a.label())).toList(),
                id -> auths.stream().filter(a -> a.id().equals(id)).findFirst().map(a -> access.archived(a) ? access.label(a) : a.label() + " (disabled)").orElse("(missing) deleted Auth Profile"));
    }
    List<ProfileChoice> dataChoices(String authId, String selectedId) {
        var datas = access.dataProfiles();
        // Own and shared profiles first; another actor's data stays pickable (cross-actor / IDOR tests).
        var enabled = datas.stream().filter(DataProfile::enabled).toList();
        List<Map.Entry<String, String>> available = new ArrayList<>();
        enabled.stream().filter(d -> !isForeign(d, authId)).forEach(d -> available.add(Map.entry(d.id(), access.label(d))));
        enabled.stream().filter(d -> isForeign(d, authId)).forEach(d -> available.add(Map.entry(d.id(), d.name() + " — data of " + authName(d.ownerAuthProfileId()))));
        return choices(selectedId, available,
                id -> datas.stream().filter(d -> d.id().equals(id)).findFirst().map(d -> access.label(d) + " (disabled)").orElse("(missing) deleted Data Profile"));
    }
    private static boolean isForeign(DataProfile data, String authId) {
        return !data.ownerAuthProfileId().isBlank() && !data.ownerAuthProfileId().equals(authId);
    }
    private String authName(String authId) {
        return access.authProfiles().stream().filter(a -> a.id().equals(authId)).findFirst().map(AuthProfile::label).orElse("(missing Auth Profile)");
    }
    /** The owner's name when the lane's Data Profile belongs to another Auth Profile, else null. */
    private String crossOwner(ManualLane lane) {
        if (lane.dataProfileId().isEmpty()) return null;
        return access.dataProfiles().stream().filter(d -> d.id().equals(lane.dataProfileId()) && isForeign(d, lane.authProfileId()))
                .findFirst().map(d -> authName(d.ownerAuthProfileId())).orElse(null);
    }
    private List<SessionItem> sessionChoices(ManualLane lane) {
        List<SessionItem> items = new ArrayList<>(List.of(new SessionItem(ManualRunOptions.Mode.SCOPED, "", "Default — Session Handler scope / selection"),
                new SessionItem(ManualRunOptions.Mode.ASK, "", "Ask once — choose a session at first send"), new SessionItem(ManualRunOptions.Mode.NONE, "", "No session injection")));
        sessions.profilesAnonymousLast().stream().filter(SessionProfile::enabled).forEach(p -> items.add(new SessionItem(ManualRunOptions.Mode.FIXED, p.id(), "Use: " + p.displayName())));
        // Keep a disabled/deleted selection explicit; never silently fall back to scope.
        if (items.stream().noneMatch(i -> i.mode() == lane.sessionMode() && i.id().equals(lane.sessionProfileId())))
            items.add(new SessionItem(lane.sessionMode(), lane.sessionProfileId(), "Unavailable: " + sessionLabel(lane)));
        return items;
    }
    private static List<ProfileChoice> choices(String selectedId, List<Map.Entry<String, String>> available, java.util.function.Function<String, String> unavailableLabel) {
        List<ProfileChoice> out = new ArrayList<>(); out.add(new ProfileChoice("", "None"));
        List<String> labels = UniqueLabels.of(available.stream().map(Map.Entry::getValue).toList());
        for (int i = 0; i < available.size(); i++) out.add(new ProfileChoice(available.get(i).getKey(), labels.get(i)));
        // A stored choice that is gone stays visible and selected; it is never swapped for another profile.
        if (out.stream().noneMatch(c -> c.id().equals(selectedId))) out.add(new ProfileChoice(selectedId, unavailableLabel.apply(selectedId)));
        return out;
    }
    private static void fill(JComboBox<ProfileChoice> combo, List<ProfileChoice> items, String selectedId) {
        combo.removeAllItems(); items.forEach(combo::addItem);
        for (int i = 0; i < combo.getItemCount(); i++) if (combo.getItemAt(i).id().equals(selectedId)) { combo.setSelectedIndex(i); return; }
        combo.setSelectedIndex(0);
    }
    private static String choiceId(JComboBox<ProfileChoice> combo) { return combo.getSelectedItem() instanceof ProfileChoice c ? c.id() : ""; }

    /** The selected profiles' values of a lane; missing or disabled profiles fail loudly instead of loading nothing. */
    private Map<String, String> profileValues(ManualLane lane) {
        AuthProfile auth = null; DataProfile data = null;
        if (!lane.authProfileId().isEmpty()) auth = access.authProfiles().stream().filter(p -> p.id().equals(lane.authProfileId()) && p.enabled() && !access.archived(p)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Selected Auth Profile is missing, disabled or archived; its variables were not loaded"));
        if (!lane.dataProfileId().isEmpty()) data = access.dataProfiles().stream().filter(p -> p.id().equals(lane.dataProfileId()) && p.enabled()).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Selected Data Profile is missing or disabled; its variables were not loaded"));
        return FlowRunContext.variables(auth, data, Map.of());
    }
    /** Replaces the variables the displayed lane's previous selection loaded with its current selection's values; user rows are kept. */
    private void applyProfileVariables() {
        var key = displayedKey(); if (key == null) return;
        var lane = lane(key.flowId(), key.laneId()).orElse(null); if (lane == null) return;
        try {
            var values = profileValues(lane);
            showVariables(ManualProfileSelections.replaceProfileValues(editedVariables(), profileKeys.getOrDefault(key, Map.of()).keySet(), values));
            profileKeys.put(key, Map.copyOf(values));
            if (!values.isEmpty()) status("Loaded " + values.size() + " variable(s) from the selected profile(s). No request was sent.");
        } catch (RuntimeException e) { status(e.getMessage()); }
    }
    private void setRunning(boolean value) {
        running = value; if (value) throttleTimer.start(); else throttleTimer.stop(); showThrottle(); idleButtons.forEach(b -> lock(b, value)); flowTabs.repaint();
        laneBar.setEditable(!value); bar.setEditable(!value); compareView.setRunning(value); runMode.setEnabled(!value);
        // Requests stay selectable and the response actor switchable during a run (view only); the list itself is locked.
        target.setEnabled(!value); lock(targetButton, value); variableTable.setEnabled(!value); steps.setLocked(value);
        if (!value) { stopping = false; runEndedAt = System.currentTimeMillis(); }
        applyRunState();
        refreshInjectionGate();
        showProgress();
        // Editing the native template is allowed while a run uses its immutable snapshot; it is saved before the next run.
    }
    /** Disabled buttons say why. */
    private static void lock(JButton button, boolean locked) {
        if (locked == !button.isEnabled()) return;
        button.setEnabled(!locked);
        if (locked) { button.putClientProperty("manualTip", button.getToolTipText()); button.setToolTipText("Locked while a run is active: stop it first"); }
        else button.setToolTipText((String) button.getClientProperty("manualTip"));
    }
    private void cancel() { stopping = true; applyRunState(); cancelled.set(true); Thread thread = activeThread.get(); if (thread != null) thread.interrupt(); status("Stopping… waiting for the current send to return; no further manual request will be sent."); }
    /** Rejects project cleanup/import while a request may still be in flight. */
    public void assertIdle() { if (running) throw new IllegalStateException("Stop the active Manual Testing run and wait for it to finish first"); if (closed) throw new IllegalStateException("Manual Testing is closed"); }
    /** Clears runtime and draft configuration during explicit project cleanup. */
    public void clearWorkspace() {
        assertIdle(); displayedFlow = null; displayedStep = null; displayedLane = null;
        states.clear(); profileKeys.clear(); progressByLane.clear(); runLanes.clear(); selectedLanes.clear();
        breakpointsByFlow.clear(); swapEventsByFlow.clear(); markStore.clear(); versions.clear(); log.clear();
        controller.replaceAll(List.of()); controller.setActiveFlow(null); showVariables(Map.of()); showProgress();
    }
    /** After an import or its undo: drops results, variables and breakpoints of every flow but those left as they were. */
    public void resetRuntimeExcept(Set<String> unchangedFlows) {
        assertIdle();
        String unread = "";
        try { stashDisplayedLane(); } catch (IllegalArgumentException unfinished) { unread = unfinished.getMessage(); } // never keeps the reset from happening
        for (var map : List.<Map<LaneKey, ?>>of(states, progressByLane, profileKeys)) map.keySet().removeIf(k -> !unchangedFlows.contains(k.flowId()));
        runLanes.values().removeIf(k -> !unchangedFlows.contains(k.flowId()));
        breakpointsByFlow.keySet().retainAll(unchangedFlows); swapEventsByFlow.keySet().retainAll(unchangedFlows);
        log.retainFlows(unchangedFlows);
        steps.setBreakpointGutter(true, this::isBreakpoint, this::toggleBreakpoint);
        showLane(); showProgress(); showResponse();
        if (!unread.isEmpty()) status("Unfinished edits in Variables were dropped: " + unread);
    }
    /** The background writer of the versions, for bootstrap (flush, problem banner). */
    public dev.nquangit.corestra.persistence.BackgroundSave<?> versionSaves() { return versionStore.saves(); }
    boolean templateShown() { return "Template".equals(leftView.getSelectedItem()); }
    void setEditedSteps(Set<String> ids) { steps.setEditedSteps(ids); }
    String statusText() { return status.getText(); }
    void status(String text) { status(text, false); }
    private void status(String text, boolean bad) { resultFlow = null; ((RunBar.Status) status).show(text, bad); }
    void error(RuntimeException e) {
        String message = Objects.requireNonNullElse(e.getMessage(), e.toString());
        status(message, true); MessageDialogs.showMessageDialog(this, message, "Manual Testing", JOptionPane.ERROR_MESSAGE);
    }
    @Override public void close() {
        closed = true; dev.nquangit.corestra.actions.Hotkeys.removeListener(keyHintRefresh); removeTotpListener.run(); cancelled.set(true); Thread active = activeThread.get(); if (active != null) active.interrupt(); executor.shutdownNow(); compareView.close();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener("permanentFocusOwner", focusSaver);
        Runnable cleanup = () -> { leftColumn.dispose(); states.clear(); progressByLane.clear(); runLanes.clear(); breakpointsByFlow.clear(); swapEventsByFlow.clear();
            log.clear(); refreshInjectionGate(); status("Manual Testing closed"); };
        versionStore.close();
        if (SwingUtilities.isEventDispatchThread()) cleanup.run(); else SwingUtilities.invokeLater(cleanup);
    }
    private void showProgress() {
        var flow = controller.activeFlow();
        var lanes = flow == null ? List.<ManualLane>of() : lanes(flow.id());
        if (lanes.size() <= 1) {
            var progress = lanes.isEmpty() ? null : progressByLane.get(new LaneKey(flow.id(), lanes.getFirst().id()));
            steps.setExecutionStatuses(flow == null ? null : flow.id(), progress == null ? Map.of() : progress.snapshot());
            laneBar.setSummaries(progress == null ? Map.of() : Map.of(lanes.getFirst().id(), progress));
        } else {
            List<ManualRunProgress> perLane = lanes.stream().map(l -> progressByLane.get(new LaneKey(flow.id(), l.id()))).toList();
            Map<String, List<ManualRunProgress.Status>> statuses = new HashMap<>();
            for (var step : flow.steps()) {
                List<ManualRunProgress.Status> list = new ArrayList<>();
                for (var p : perLane) list.add(p == null ? ManualRunProgress.Status.initial(step.enabled()) : p.snapshot().getOrDefault(step.id(), ManualRunProgress.Status.initial(step.enabled())));
                statuses.put(step.id(), list);
            }
            List<Color> colors = new ArrayList<>(); for (int i = 0; i < lanes.size(); i++) colors.add(LaneBar.color(i));
            int focus = Math.max(0, lanes.stream().map(ManualLane::id).toList().indexOf(displayedLane));
            steps.setLaneExecutionStatuses(flow.id(), statuses, colors, lanes.stream().map(lane -> shown(lane).name()).toList(), focus);
            Map<String, ManualRunProgress> byLane = new HashMap<>();
            for (int i = 0; i < lanes.size(); i++) if (perLane.get(i) != null) byLane.put(lanes.get(i).id(), perLane.get(i));
            laneBar.setSummaries(byLane);
        }
        flowTabs.repaint(); // the tab dots read the latest progress at paint time
    }
    /** Burp's editable HTTP request editor for the breakpoint Request tab. */
    private static ManualSwapDialog.RequestEditor burpRequestEditor(MontoyaApi api) {
        var editor = api.userInterface().createHttpRequestEditor();
        JPanel holder = new JPanel(new BorderLayout()); holder.add(editor.uiComponent(), BorderLayout.CENTER);
        return new ManualSwapDialog.RequestEditor() {
            @Override public JComponent component() { return holder; }
            @Override public void setText(String raw) { editor.setRequest(HttpRequest.httpRequest(raw)); }
            @Override public String text() { var request = editor.getRequest(); return request == null ? "" : request.toString(); }
        };
    }
    /** Burp's raw editor for the breakpoint Body tab (text goes through Burp's own byte mapping, like the request editor). */
    private static ManualSwapDialog.RequestEditor burpBodyEditor(MontoyaApi api) {
        var editor = api.userInterface().createRawEditor();
        JPanel holder = new JPanel(new BorderLayout()); holder.add(editor.uiComponent(), BorderLayout.CENTER);
        return new ManualSwapDialog.RequestEditor() {
            @Override public JComponent component() { return holder; }
            @Override public void setText(String raw) { editor.setContents(burp.api.montoya.core.ByteArray.byteArray(raw)); editor.setCaretPosition(0); }
            @Override public String text() { var bytes = editor.getContents(); return bytes == null ? "" : bytes.toString(); }
        };
    }
    /** The breakpoint tab preference, read at each pause; the tab the user moves to is remembered for Last used. */
    private ManualSwapDialog.View breakpointView(MontoyaApi api) {
        Integer last = null;
        try { last = Integer.valueOf(Objects.requireNonNullElse(prefs.getString(BREAKPOINT_LAST_TAB_PREF), "")); } catch (NumberFormatException none) { }
        return new ManualSwapDialog.View(() -> burpBodyEditor(api), breakpointTab().index(last),
                index -> prefs.setString(BREAKPOINT_LAST_TAB_PREF, String.valueOf(index)));
    }
    ManualSwapDialog.OpenTab breakpointTab() { return ManualSwapDialog.OpenTab.parse(prefs.getString(BREAKPOINT_TAB_PREF)); }
    private record FlowItem(String id, String label) { @Override public String toString() { return label; } }
    private static List<FlowItem> flowItems(List<FlowDefinition> flows) { return flowItems(flows, FlowDefinition::name); }
    private static List<FlowItem> flowItems(List<FlowDefinition> flows, java.util.function.Function<FlowDefinition, String> label) {
        List<String> labels = UniqueLabels.of(flows.stream().map(label).toList());
        List<FlowItem> items = new ArrayList<>();
        for (int i = 0; i < flows.size(); i++) items.add(new FlowItem(flows.get(i).id(), labels.get(i)));
        return items;
    }
    private record SessionItem(ManualRunOptions.Mode mode, String id, String label) { @Override public String toString() { return label; } }
    record ProfileChoice(String id, String label) { @Override public String toString() { return label; } }
    private record LaneItem(String id, int index, String label) { @Override public String toString() { return label; } }

    /** Chip callbacks; each ignores clicks while a run is active and reports failures. */
    private final class LaneActions implements LaneBar.Actions {
        @Override public void select(String laneId) { guarded(() -> selectLane(laneId)).run(); }
        @Override public void edit(String laneId) { guarded(() -> editLane(laneId)).run(); }
        @Override public void duplicate(String laneId) { guarded(() -> duplicateLane(laneId)).run(); }
        @Override public void reset(String laneId) { guarded(() -> resetLane(laneId)).run(); }
        @Override public void remove(String laneId) {
            guarded(() -> {
                if (lane(displayedFlow, laneId).isEmpty()) return;
                removeLane(laneId);
            }).run();
        }
        @Override public void add() { guarded(ManualTestingPanel.this::addLane).run(); }
    }
}
