package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.ui.contextmenu.ContextMenuEvent;
import burp.api.montoya.ui.contextmenu.ContextMenuItemsProvider;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionTargeting;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;

import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import java.awt.Component;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Provides Corestra items in Burp's right-click context menus throughout the suite.
 *
 * <p>When one or more requests are selected the provider inserts an <b>Add to Corestra Flow</b>
 * submenu (one entry per Flowise flow plus "New Flowise flow…") and, when Manual Testing is wired,
 * a <b>Send to Manual Testing</b> submenu (one entry per manual flow plus "New manual flow…").
 * Every selected request becomes a step via {@link CaptureRequestIntoFlowAction#capture}; when two
 * or more are sent at once their values are correlated and the matching rules applied
 * ({@link dev.nquangit.corestra.ui.flowise.FlowRuleAnalysisAction#autoApply}). The same sends are
 * bound to hotkeys by {@link CorestraHotkeyRegistrar}; both go through {@link FlowSender}.</p>
 *
 * <p>Register via {@code api.userInterface().registerContextMenuItemsProvider(provider)}
 * during extension bootstrap.</p>
 */
public final class CorestraContextMenuProvider implements ContextMenuItemsProvider {

    private final FlowWorkspaceController controller;
    private final AccessUiController accessController;
    private final FlowWorkspaceController manualController;
    private final FlowSender sender;
    private final Supplier<CorestraHotkeys> hotkeys;
    private final Supplier<List<SessionHeaderChoice>> sessionHeaders;
    private final Supplier<List<SessionProfile>> sessionProfiles;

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
        this(controller, accessController, new FlowSender(controller, null, null, null), null, null, null);
    }

    /**
     * Creates the context menu provider with Access Testing, Manual Testing and session-header actions.
     *
     * @param controller the Flowise workspace controller
     * @param accessController optional Access Testing controller
     * @param sender shared send logic; its Manual Testing workspace enables "Send to Manual Testing"
     * @param hotkeys optional current hotkeys, shown next to the matching items
     * @param sessionHeaders optional session-selection header choices for editable message editors
     */
    public CorestraContextMenuProvider(FlowWorkspaceController controller, AccessUiController accessController,
                                       FlowSender sender, Supplier<CorestraHotkeys> hotkeys,
                                       Supplier<List<SessionHeaderChoice>> sessionHeaders,
                                       Supplier<List<SessionProfile>> sessionProfiles) {
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        this.sender = Objects.requireNonNull(sender, "sender");
        this.manualController = sender.manual();
        this.hotkeys = hotkeys == null ? () -> new CorestraHotkeys("", "", "", "") : hotkeys;
        this.sessionHeaders = sessionHeaders;
        this.sessionProfiles = sessionProfiles;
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
        Component anchor = event.inputEvent() == null ? null : event.inputEvent().getComponent();
        CorestraHotkeys keys = hotkeys.get();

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
            quickItem.addActionListener(e -> sender.send(controller, activeId, pairs, anchor));
            root.add(quickItem);
        }
        root.add(flowMenu("Add to Corestra Flow", "New Flowise flow…", controller, pairs, anchor, keys.addToFlow()));
        if (manualController != null) {
            FlowDefinition activeManual = manualController.activeFlow();
            if (activeManual != null) {
                JMenuItem quickManual = new JMenuItem("Send to Active Manual Flow  [" + activeManual.name() + "]");
                String activeId = activeManual.id();
                quickManual.addActionListener(e -> sender.send(manualController, activeId, pairs, anchor));
                root.add(quickManual);
            }
            root.add(flowMenu("Send to Manual Testing", "New manual flow…", manualController, pairs, anchor,
                    keys.sendToManual()));
        }
        if (sessionHeaders != null && SessionHeaderAction.editable(event)) {
            event.messageEditorRequestResponse().ifPresent(editor -> root.add(sessionHeaderMenu(editor, anchor,
                    keys.sessionHeader())));
        }
        if (sessionProfiles != null && SessionHeaderAction.editable(event)) {
            event.messageEditorRequestResponse().ifPresent(editor -> root.add(selectSessionMenu(editor, anchor,
                    keys.selectSession())));
        }
        return List.of(root);
    }

    private JMenuItem selectSessionMenu(MessageEditorHttpRequestResponse editor, Component anchor, String hotkey) {
        List<SessionTargeting.Candidate> candidates = SessionSelectAction.candidates(sessionProfiles.get(),
                editor.requestResponse().request());
        String title = SessionSelectAction.TITLE + CorestraHotkeys.suffix(hotkey);
        if (candidates.isEmpty()) {
            JMenuItem none = new JMenuItem(title + "  (no Session Handler profiles)");
            none.setEnabled(false);
            return none;
        }
        JMenu menu = new JMenu(title);
        for (SessionTargeting.Candidate candidate : candidates) {
            String detail = SessionSelectAction.detail(candidate);
            JMenuItem item = new JMenuItem(SessionSelectAction.label(candidate) + "  \u2014  " + detail);
            item.setEnabled(candidate.selectable());
            item.setToolTipText(detail);
            item.addActionListener(e -> SessionSelectAction.apply(editor, candidate, anchor));
            menu.add(item);
        }
        return menu;
    }

    private JMenuItem sessionHeaderMenu(MessageEditorHttpRequestResponse editor, Component anchor, String hotkey) {
        List<SessionHeaderChoice> choices = sessionHeaders.get();
        String title = "Add session selection header" + CorestraHotkeys.suffix(hotkey);
        if (choices.isEmpty()) {
            JMenuItem none = new JMenuItem(title + "  (none configured)");
            none.setEnabled(false);
            none.setToolTipText(SessionHeaderAction.NO_CHOICES);
            return none;
        }
        if (choices.size() == 1) { // a single choice needs no submenu
            SessionHeaderChoice only = choices.getFirst();
            JMenuItem item = new JMenuItem("Add session selection header  (" + only.header() + ": " + only.value() + ")"
                    + CorestraHotkeys.suffix(hotkey));
            item.addActionListener(e -> SessionHeaderAction.insert(editor, only, anchor));
            return item;
        }
        JMenu menu = new JMenu(title);
        for (SessionHeaderChoice choice : choices) {
            JMenuItem item = new JMenuItem(choice.displayText());
            item.addActionListener(e -> SessionHeaderAction.insert(editor, choice, anchor));
            menu.add(item);
        }
        return menu;
    }

    private JMenu flowMenu(String title, String newLabel, FlowWorkspaceController target,
                           List<HttpRequestResponse> pairs, Component anchor, String hotkey) {
        JMenu menu = new JMenu(title + CorestraHotkeys.suffix(hotkey));
        for (FlowDefinition flow : target.flows()) {
            JMenuItem item = new JMenuItem(flow.name() + "  (" + flow.steps().size() + " steps)");
            String flowId = flow.id();
            item.addActionListener(e -> sender.send(target, flowId, pairs, anchor));
            menu.add(item);
        }
        if (menu.getItemCount() > 0) {
            menu.addSeparator();
        }
        JMenuItem create = new JMenuItem(newLabel);
        create.addActionListener(e -> sender.send(target, null, pairs, anchor));
        menu.add(create);
        return menu;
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
        return FlowSender.collect(event.messageEditorRequestResponse(), event.selectedRequestResponses());
    }
}
