package dev.nquangit.corestra.ui.flowise;


import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.util.Objects;

/**
 * The main Flowise editor panel registered as the first root tab.
 *
 * <p>Switches between an empty-state card (with a «+ New Flow» button) and a
 * {@link FlowTabsPanel} card once flows exist.  All per-flow actions (Rename, Duplicate,
 * Delete, Change Color) are accessible via the right-click context menu on each tab title.
 * New flows can also be added via the {@code +} pseudo-tab at the end of the tab strip.</p>
 */
public final class FlowisePanel extends JPanel {

    private static final String CARD_EMPTY = "empty";
    private static final String CARD_TABS  = "tabs";

    private final FlowWorkspaceController controller;
    private final FlowTabsPanel flowTabsPanel;
    private final CardLayout cardLayout;
    private final JPanel cardPanel;

    /**
     * Creates the Flowise editor panel wired to the supplied controller.
     *
     * @param controller the workspace controller that owns flow state
     * @param api        the Montoya API used to create Burp-native editors
     * @throws NullPointerException if either argument is {@code null}
     */
    public FlowisePanel(FlowWorkspaceController controller, MontoyaApi api) {
        this(controller, api, null, new FlowExecutionLog());
    }

    /**
     * Creates the Flowise editor panel wired to the supplied controllers.
     *
     * @param controller the workspace controller that owns flow state
     * @param api the Montoya API used to create Burp-native editors
     * @param accessController optional Access Testing controller for workflow actions
     * @throws NullPointerException if controller or api is {@code null}
     */
    public FlowisePanel(
            FlowWorkspaceController controller,
            MontoyaApi api,
            AccessUiController accessController) {
        this(controller, api, accessController, new FlowExecutionLog());
    }

    /** Creates Flowise with a shared execution timeline. */
    public FlowisePanel(
            FlowWorkspaceController controller,
            MontoyaApi api,
            AccessUiController accessController,
            FlowExecutionLog executionLog) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        Objects.requireNonNull(api, "api");

        flowTabsPanel = new FlowTabsPanel(controller, api, accessController,
                Objects.requireNonNull(executionLog, "executionLog"));
        cardLayout = new CardLayout();
        cardPanel  = new JPanel(cardLayout);
        cardPanel.add(buildEmptyState(), CARD_EMPTY);
        cardPanel.add(flowTabsPanel,     CARD_TABS);

        add(cardPanel, BorderLayout.CENTER);

        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    /** Puts Target, If/Then and Trigger of the selected step on the root rail (views of this tab). */
    public void setViewRail(dev.nquangit.corestra.ui.component.ViewRail rail) {
        flowTabsPanel.setViewRail(rail, this);
    }

    /** Adds copy-to-manual to each flow tab's context menu. */
    public void setManualTestingAction(java.util.function.Consumer<dev.nquangit.corestra.flow.FlowDefinition> copy) {
        flowTabsPanel.setManualTestingAction(copy);
    }

    /** Adds "Copy group to Manual Testing" to group label menus. */
    public void setManualGroupAction(java.util.function.BiConsumer<dev.nquangit.corestra.flow.FlowGroup,
            java.util.List<dev.nquangit.corestra.flow.FlowDefinition>> copy) {
        flowTabsPanel.setManualGroupAction(copy);
    }

    // -------------------------------------------------------------------------
    // Internal
    // -------------------------------------------------------------------------

    private JPanel buildEmptyState() {
        StyledButton createBtn = StyledButton.primary("+ New Flow");
        createBtn.setToolTipText("Create the first flow");
        createBtn.addActionListener(e -> addFlow());
        return dev.nquangit.corestra.ui.component.EmptyStateCard.create("Build your first HTTP flow",
                "Capture a request from Burp or create a flow, then add extraction, "
                        + "injection, conditions, and execution rules.", createBtn);
    }

    private void refresh() {
        cardLayout.show(cardPanel, controller.flows().isEmpty() ? CARD_EMPTY : CARD_TABS);
    }

    private void addFlow() {
        flowTabsPanel.addFlow();
    }
}
