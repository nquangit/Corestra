package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.ui.contextmenu.ContextMenuEvent;
import burp.api.montoya.ui.contextmenu.ContextMenuItemsProvider;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.flowise.FlowRuleAnalysisAction;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;

import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Provides Corestra items in Burp's right-click context menus throughout the suite.
 *
 * <p>When one or more requests are selected the provider inserts an <b>Add to Corestra Flow</b>
 * submenu (one entry per Flowise flow plus "New Flowise flow…") and, when Manual Testing is wired,
 * a <b>Send to Manual Testing</b> submenu (one entry per manual flow plus "New manual flow…").
 * Every selected request becomes a step via {@link CaptureRequestIntoFlowAction#capture}; when two
 * or more are sent at once their values are correlated and the matching rules applied
 * ({@link FlowRuleAnalysisAction#autoApply}).</p>
 *
 * <p>Register via {@code api.userInterface().registerContextMenuItemsProvider(provider)}
 * during extension bootstrap.</p>
 */
public final class CorestraContextMenuProvider implements ContextMenuItemsProvider {

    private final FlowWorkspaceController controller;
    private final AccessUiController accessController;
    private final FlowWorkspaceController manualController;
    private final Runnable manualGuard;
    private final Runnable showManualTesting;

    /**
     * Creates the context menu provider.
     *
     * @param controller the workspace controller that owns the list of flows
     * @throws NullPointerException if {@code controller} is {@code null}
     */
    public CorestraContextMenuProvider(FlowWorkspaceController controller) {
        this(controller, null);
    }

    /**
     * Creates the context menu provider with optional Access Testing actions.
     *
     * @param controller the workspace controller that owns the list of flows
     * @param accessController optional Access Testing controller
     * @throws NullPointerException if {@code controller} is {@code null}
     */
    public CorestraContextMenuProvider(FlowWorkspaceController controller, AccessUiController accessController) {
        this(controller, accessController, null, null, null);
    }

    /**
     * Creates the context menu provider with Access Testing and Manual Testing actions.
     *
     * @param controller the Flowise workspace controller
     * @param accessController optional Access Testing controller
     * @param manualController optional Manual Testing workspace; enables "Send to Manual Testing"
     * @param manualGuard optional check run before changing manual flows (throws when Manual Testing is busy)
     * @param showManualTesting optional callback that brings the Manual Testing tab to front
     */
    public CorestraContextMenuProvider(FlowWorkspaceController controller, AccessUiController accessController,
                                       FlowWorkspaceController manualController, Runnable manualGuard,
                                       Runnable showManualTesting) {
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        this.manualController = manualController;
        this.manualGuard = manualGuard == null ? () -> { } : manualGuard;
        this.showManualTesting = showManualTesting == null ? () -> { } : showManualTesting;
    }

    /**
     * Returns the Corestra submenu when at least one request is available in the event.
     *
     * <p>Returns an empty list when no request is available in the context menu event.</p>
     *
     * @param event the context menu event from Burp
     * @return a list containing the top-level Corestra menu, or an empty list
     */
    @Override
    public List<Component> provideMenuItems(ContextMenuEvent event) {
        List<HttpRequestResponse> pairs = collectRequestResponses(event);
        if (pairs.isEmpty()) {
            return List.of();
        }

        JMenu root = new JMenu("Corestra");

        if (accessController != null) {
            JMenuItem addToTemplates = new JMenuItem("Add to Access Templates");
            addToTemplates.addActionListener(e -> addToAccessTemplates(pairs));
            root.add(addToTemplates);
            root.addSeparator();
        }

        // Convenience: also offer "Add to active flow" at the top when one is selected.
        FlowDefinition active = controller.activeFlow();
        if (active != null) {
            JMenuItem quickItem = new JMenuItem("Add to Active Flow  [" + active.name() + "]");
            String activeId = active.id();
            quickItem.addActionListener(e -> send(controller, activeId, pairs, "Flowise flow", () -> { }));
            root.add(quickItem);
        }
        root.add(flowMenu("Add to Corestra Flow", "New Flowise flow…", "Flowise flow", controller, pairs,
                () -> { }));
        if (manualController != null) {
            root.add(flowMenu("Send to Manual Testing", "New manual flow…", "Manual flow", manualController, pairs,
                    showManualTesting));
        }
        return List.of(root);
    }

    private JMenu flowMenu(String title, String newLabel, String kind, FlowWorkspaceController target,
                           List<HttpRequestResponse> pairs, Runnable afterSend) {
        JMenu menu = new JMenu(title);
        for (FlowDefinition flow : target.flows()) {
            JMenuItem item = new JMenuItem(flow.name() + "  (" + flow.steps().size() + " steps)");
            String flowId = flow.id();
            item.addActionListener(e -> send(target, flowId, pairs, kind, afterSend));
            menu.add(item);
        }
        if (menu.getItemCount() > 0) {
            menu.addSeparator();
        }
        JMenuItem create = new JMenuItem(newLabel);
        create.addActionListener(e -> send(target, null, pairs, kind, afterSend));
        menu.add(create);
        return menu;
    }

    /** Appends the requests to a flow (a new one when {@code flowId} is null) and auto-correlates 2+ steps. */
    private void send(FlowWorkspaceController target, String flowId, List<HttpRequestResponse> pairs, String kind,
                      Runnable afterSend) {
        try {
            if (target == manualController) {
                manualGuard.run();
            }
            String id = flowId;
            if (id == null) {
                String name = (String) JOptionPane.showInputDialog(null, kind + " name", "New " + kind.toLowerCase(),
                        JOptionPane.PLAIN_MESSAGE, null, null, CaptureRequestIntoFlowAction.defaultName(pairs.getFirst().request()));
                if (name == null || name.isBlank()) {
                    return;
                }
                FlowDefinition flow = new FlowDefinition(UUID.randomUUID().toString(), name.strip(), "", true,
                        List.of(), null, null, null);
                target.addFlow(flow);
                id = flow.id();
            }
            List<String> stepIds = captureAll(target, id, pairs);
            afterSend.run();
            if (stepIds.size() >= 2) {
                // Manual Testing shows applied inject rules as {{placeholders}} in the editor, so edits stay visible.
                FlowRuleAnalysisAction.autoApply(null, target, id, stepIds, target == manualController
                        ? new dev.nquangit.corestra.manual.ManualFlowImporter()::inlineChangedInjectRules : (before, after) -> after);
            }
        } catch (RuntimeException exception) {
            JOptionPane.showMessageDialog(null, exception.getMessage(), "Corestra", JOptionPane.ERROR_MESSAGE);
        }
    }

    static List<String> captureAll(FlowWorkspaceController target, String flowId, List<HttpRequestResponse> pairs) {
        CaptureRequestIntoFlowAction capture = new CaptureRequestIntoFlowAction(target);
        List<String> stepIds = new ArrayList<>();
        for (HttpRequestResponse pair : pairs) {
            stepIds.add(capture.capture(flowId, pair));
        }
        return stepIds;
    }

    private void addToAccessTemplates(List<HttpRequestResponse> pairs) {
        int created = 0;
        for (HttpRequestResponse pair : pairs) {
            StoredRequestTemplate request = CaptureRequestIntoFlowAction.toTemplate(pair.request());
            AccessRequestTemplate template = accessController.saveCapturedRequestTemplate(
                    request.method() + " " + request.pathAndQuery(),
                    request,
                    OperationMetadata.unknown());
            if (template != null) {
                created++;
            }
        }
        JOptionPane.showMessageDialog(
                null,
                "Created " + created + " disabled Access Template" + (created == 1 ? "." : "s."),
                "Corestra Access Templates",
                JOptionPane.INFORMATION_MESSAGE);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    static List<HttpRequestResponse> collectRequestResponses(ContextMenuEvent event) {
        List<HttpRequestResponse> result = new ArrayList<>();

        // Single request/response from a message editor (Repeater, Proxy intercept, etc.)
        event.messageEditorRequestResponse().ifPresent(editor -> {
            HttpRequestResponse rr = editor.requestResponse();
            if (rr != null && rr.request() != null) {
                result.add(rr);
            }
        });

        // Multi-selection (Proxy history, Logger, etc.)
        if (result.isEmpty()) {
            for (HttpRequestResponse rr : event.selectedRequestResponses()) {
                if (rr.request() != null) {
                    result.add(rr);
                }
            }
        }

        return result;
    }
}
