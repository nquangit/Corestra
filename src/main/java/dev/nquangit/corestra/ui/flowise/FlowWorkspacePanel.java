package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import dev.nquangit.corestra.ui.component.CollapsibleTabs;
import dev.nquangit.corestra.ui.component.EmptyStateCard;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.PopOutWindow;
import dev.nquangit.corestra.ui.component.StableSidebarSplitPane;
import dev.nquangit.corestra.ui.component.ViewRail;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import java.awt.BorderLayout;
import java.util.Objects;

/**
 * The content panel for a single flow tab inside the Flowise editor.
 *
 * <p>Layout:
 * <ul>
 *   <li><b>Top:</b> {@link FlowToolbar}: run buttons, run status, Run Context, Send via and the Editor / Flow Log switch.</li>
 *   <li><b>Left column</b> (resizable, ~450 px): a {@link StepDetailColumn} (shared with Manual Testing): the one-line
 *       {@link StepListPanel} over the Rules tab, collapse / maximize with a "Step n/N · name ▾" selector, and the ⧉
 *       pop-out to one {@link PopOutWindow} per workspace.</li>
 *   <li><b>Right:</b> {@link RequestResponsePanel} (request | response) at full height.</li>
 *   <li><b>Rail</b> ({@link #setViewRail}): Target, If/Then and Trigger of the selected step, floating over the
 *       request | response area, with a count badge each.</li>
 * </ul>
 */
public final class FlowWorkspacePanel extends JPanel {

    /** Default width of the left column (steps + detail tabs). */
    static final int LEFT_COLUMN_WIDTH = 420;
    /** The request/response editors keep at least 55% of the width. */
    static final double MAX_LEFT_RATIO = 0.45;
    static final int MIN_LEFT_WIDTH = 340;
    static final int RULES_TAB = 0;
    static final String TARGET_VIEW = "Target", IF_THEN_VIEW = "If/Then", TRIGGER_VIEW = "Trigger";
    static final String POP_OUT_BOUNDS_KEY = "corestra.detailWindow.bounds";
    private final StepListPanel stepList;
    private final StepDetailColumn leftColumn;
    java.util.function.Supplier<PopOutWindow> popOutFactory; // tests: a headless window
    private final JTabbedPane detailTabs;
    private final CollapsibleTabs leftSplit;
    private final FlowToolbar toolbar;
    private final StableSidebarSplitPane mainSplit;
    private final FlowEditorLogPanel editorLog;
    private final FlowWorkspaceController controller;
    final StepTargetPanel targetView;
    final ConditionActionPanel ifThenView;
    final TriggerTab triggerView;
    private final java.awt.Component viewRegion;
    private ViewRail rail;

    /**
     * Creates a workspace panel for one flow, wired to the supplied controller.
     *
     * @param controller the workspace controller that owns flow and step selection state
     * @param api        the Montoya API used to create Burp-native editors
     * @throws NullPointerException if either argument is {@code null}
     */
    public FlowWorkspacePanel(FlowWorkspaceController controller, MontoyaApi api) {
        this(controller, api, null, new FlowExecutionLog());
    }

    /**
     * Creates a workspace panel for one flow, wired to the supplied controllers.
     *
     * @param controller the workspace controller that owns flow and step selection state
     * @param api the Montoya API used to create Burp-native editors
     * @param accessController optional Access Testing controller for workflow actions
     * @throws NullPointerException if controller or api is {@code null}
     */
    public FlowWorkspacePanel(
            FlowWorkspaceController controller,
            MontoyaApi api,
            AccessUiController accessController) {
        this(controller, api, accessController, new FlowExecutionLog());
    }

    /** Creates a workspace panel with a shared execution timeline. */
    public FlowWorkspacePanel(
            FlowWorkspaceController controller,
            MontoyaApi api,
            AccessUiController accessController,
            FlowExecutionLog executionLog) {
        super(new BorderLayout());
        Objects.requireNonNull(controller, "controller");
        Objects.requireNonNull(api, "api");
        this.controller = controller;
        targetView = new StepTargetPanel(controller);
        ifThenView = new ConditionActionPanel(controller);
        triggerView = new TriggerTab(controller, accessController);

        stepList = new StepListPanel(controller, accessController, StepListPanel.Presentation.FLOWISE);
        RequestResponsePanel reqResp = new RequestResponsePanel(controller, api, executionLog);
        detailTabs = buildDetailTabs(controller, reqResp, accessController);
        leftColumn = new StepDetailColumn("flow", controller, stepList, detailTabs, null,
                () -> popOutFactory != null ? popOutFactory.get() : StepDetailColumn.window(api, POP_OUT_BOUNDS_KEY));
        leftSplit = leftColumn.split();

        // The flow toolbar hosts the Editor / Flow Log switch, so the editors keep their full height.
        editorLog = new FlowEditorLogPanel(reqResp, new FlowLogPanel(controller, executionLog, api), null, false);
        FlowSettingsPanel settings = new FlowSettingsPanel(controller, accessController);
        settings.showFlowSwitches();
        viewRegion = FlowSettingsPanel.withStepDetail(controller, editorLog, settings);
        AddStepActions addStep = new AddStepActions(controller, api);
        // An empty flow shows how to capture requests instead of empty editors.
        java.awt.CardLayout rightCards = new java.awt.CardLayout();
        JPanel right = new JPanel(rightCards);
        right.add(viewRegion, "flow");
        right.add(emptyFlowCard(addStep), "empty");
        Runnable showCard = () -> {
            FlowDefinition active = controller.activeFlow();
            rightCards.show(right, active != null && active.steps().isEmpty() && !controller.flowSettingsShown()
                    ? "empty" : "flow"); // Flow settings opens over the flow view, also on an empty flow
        };
        controller.addFlowChangeListener(showCard);
        showCard.run();
        mainSplit = new StableSidebarSplitPane(leftColumn, right, LEFT_COLUMN_WIDTH);
        mainSplit.setMinSidebarWidth(MIN_LEFT_WIDTH);
        mainSplit.setMaxSidebarRatio(MAX_LEFT_RATIO);
        mainSplit.setName("flowRequestListSplit");
        leftColumn.bindToggleKey(this);
        reqResp.highlight().bindToggleKey(this);

        stepList.setAddAction("Paste raw request…", () -> addStep.pasteRaw(this));
        stepList.addAddAction("From Proxy history…", () -> addStep.fromProxyHistory(this));
        stepList.setConditionHintAction(step -> { if (rail != null) rail.show(IF_THEN_VIEW); });

        add(mainSplit, BorderLayout.CENTER); // first child: tests and callers read the split at index 0
        toolbar = new FlowToolbar(controller, accessController, mainSplit.collapseButton(),
                editorLog.viewSwitch(), stepList::setExecutionStatuses);
        toolbar.bindKeys(this);
        add(toolbar, BorderLayout.NORTH);
    }

    /** Run step and Stop also work while focus is in {@code scope} outside this panel (the flow tabs). */
    void bindRunKeys(JComponent scope) {
        toolbar.bindKeys(scope);
    }

    private JPanel emptyFlowCard(AddStepActions addStep) {
        StyledButton paste = StyledButton.primary("Paste raw request…");
        paste.addActionListener(e -> addStep.pasteRaw(this));
        StyledButton history = StyledButton.neutral("From Proxy history…");
        history.addActionListener(e -> addStep.fromProxyHistory(this));
        String keys = Hotkeys.hint(HotkeyAction.ADD_TO_FLOW).replace(" · ", "");
        JPanel card = EmptyStateCard.create("This flow has no steps yet",
                "Capture the requests of the flow in Burp: select them in Proxy history, Logger or Repeater, right-click › "
                        + "Extensions › Corestra › Add to Corestra Flow" + (keys.isEmpty() ? "" : " (" + keys + ")")
                        + ". Steps keep the order the requests were sent; Corestra then suggests the extract and inject rules "
                        + "that pass values from one step to the next.", paste, history);
        card.setName("flowiseEmptyFlow");
        return card;
    }

    /**
     * Puts Target, If/Then and Trigger of the selected step on the root rail as views of root tab {@code tab}; they float
     * over the request | response area. Count badges follow the selected step.
     */
    void setViewRail(ViewRail rail, java.awt.Component tab) {
        this.rail = Objects.requireNonNull(rail, "rail");
        rail.addView(TARGET_VIEW, ViewRail.Icon.TARGET, "Target: origin, Host and SNI of the selected step", targetView, tab, viewRegion);
        rail.addView(IF_THEN_VIEW, ViewRail.Icon.BRANCH, "If/Then: conditions and actions of the selected step", ifThenView, tab, viewRegion);
        rail.addView(TRIGGER_VIEW, ViewRail.Icon.TRIGGER, "Trigger: auto trigger of the selected step", triggerView, tab, viewRegion);
        leftColumn.setRailViews(rail, IF_THEN_VIEW, TRIGGER_VIEW, TARGET_VIEW);
        controller.addFlowChangeListener(this::updateCounts);
        updateCounts();
    }

    private void updateCounts() {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = currentStep(flow, controller.selectedStep());
        rail.setCount(TARGET_VIEW, StepTargetPanel.count(flow, step));
        rail.setCount(IF_THEN_VIEW, ConditionActionPanel.count(flow, step));
        rail.setCount(TRIGGER_VIEW, TriggerTab.count(step));
    }

    /** The active flow's copy of {@code selected} (null when it is not in the flow). */
    public static FlowStep currentStep(FlowDefinition flow, FlowStep selected) {
        if (flow == null || selected == null) return null;
        return flow.steps().stream().filter(s -> s.id().equals(selected.id())).findFirst().orElse(null);
    }

    boolean isPoppedOut() {
        return leftColumn.isPoppedOut();
    }

    /** Moves the detail tabs (not a copy) into the detail window; already out = brings that window to front. */
    void popOut() {
        leftColumn.popOut();
    }

    /** "Corestra · flow › Step n: step" for the detail window. */
    static String popOutTitle(FlowDefinition flow, FlowStep step) {
        return StepDetailColumn.popOutTitle(null, flow, step);
    }

    // Preserve per-flow view preferences without retaining another native editor workspace.
    record ViewState(int detailTab, int detailDivider, boolean logVisible, CollapsibleTabs.Mode detailMode) {
        ViewState {
            if (detailMode == null) detailMode = CollapsibleTabs.Mode.NORMAL;
        }

        ViewState(int detailTab, int detailDivider, boolean logVisible) {
            this(detailTab, detailDivider, logVisible, CollapsibleTabs.Mode.NORMAL);
        }
    }

    ViewState viewState() {
        StepDetailColumn.ViewState column = leftColumn.viewState();
        return new ViewState(column.detailTab(), column.detailDivider(), editorLog.isLogVisible(), column.detailMode());
    }

    void restoreViewState(ViewState state) {
        editorLog.showLog(state != null && state.logVisible());
        leftColumn.restoreViewState(state == null ? null
                : new StepDetailColumn.ViewState(state.detailTab(), state.detailDivider(), state.detailMode()));
    }

    /** Divider of the left column: the steps get ~45% of the height, the detail tabs the rest. */
    static int defaultDetailDividerLocation(int availableHeight) {
        return StepDetailColumn.defaultDetailDividerLocation(availableHeight);
    }

    /** Selects detail tab {@code index}, un-collapsing the detail section when needed. */
    void showDetailTab(int index) {
        leftColumn.showDetailTab(index);
    }

    private static JTabbedPane buildDetailTabs(
            FlowWorkspaceController controller,
            RequestResponsePanel requestResponsePanel,
            AccessUiController accessController) {
        JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP);
        RuleSummaryPanel rules = new RuleSummaryPanel(
                controller, requestResponsePanel::regexSelection, accessController, requestResponsePanel::displayedResponse);
        rules.showRunHints(true);
        rules.useInlineEditor();
        tabs.addTab("Rules", rules);
        // Leaving Rules while a rule page has unsaved changes asks first; "Keep editing" stays on Rules.
        tabs.addChangeListener(event -> {
            if (tabs.getSelectedComponent() != rules && !rules.confirmLeaveEditor()) tabs.setSelectedComponent(rules);
        });
        requestResponsePanel.highlight().linkRules(rules, () -> tabs.setSelectedComponent(rules));
        return tabs;
    }
}
