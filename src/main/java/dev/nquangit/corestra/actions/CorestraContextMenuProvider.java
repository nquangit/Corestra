package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.ui.contextmenu.ContextMenuEvent;
import burp.api.montoya.ui.contextmenu.ContextMenuItemsProvider;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionTargeting;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;

import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import java.awt.Component;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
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
    private volatile dev.nquangit.corestra.ui.access.ActorTestShortcut actorTests;

    /** Wires "Test this request as other actors…" (bootstrap). */
    public void setActorTests(dev.nquangit.corestra.ui.access.ActorTestShortcut shortcut) {
        actorTests = shortcut;
    }
    private volatile java.util.function.BiConsumer<burp.api.montoya.http.message.requests.HttpRequest, Component> webSocketActors;

    /** Wires "Open this WebSocket as actors…" (bootstrap): upgrade request + anchor. */
    public void setWebSocketActors(java.util.function.BiConsumer<burp.api.montoya.http.message.requests.HttpRequest, Component> opener) {
        webSocketActors = opener;
    }

    private volatile dev.nquangit.corestra.ui.scenario.CallDialog functionCalls;

    /** Enables "Call a function before sending…" and "…after the response…" in request editors. */
    public void setFunctionCalls(dev.nquangit.corestra.ui.scenario.CallDialog dialog) {
        functionCalls = dialog;
    }

    private volatile java.util.function.BiConsumer<Component, burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse> manyValues;

    /** Enables "Run with many values…" beside the function calls. */
    public void setManyValues(java.util.function.BiConsumer<Component, burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse> open) {
        manyValues = open;
    }

    private volatile dev.nquangit.corestra.ui.session.TakeSessionDialog takeSession;

    /** Enables "Take session for ▸ user" on one HTTP request. */
    public void setTakeSession(dev.nquangit.corestra.ui.session.TakeSessionDialog dialog) {
        takeSession = dialog;
    }

    /** WebSocket history / WebSocket editors: "Open this WebSocket as actors…" on the socket's upgrade request. */
    @Override
    public List<Component> provideMenuItems(burp.api.montoya.ui.contextmenu.WebSocketContextMenuEvent event) {
        var opener = webSocketActors;
        if (opener == null) return List.of();
        burp.api.montoya.http.message.requests.HttpRequest upgrade = event.messageEditorWebSocket()
                .map(editor -> editor.webSocketMessage().upgradeRequest())
                .orElseGet(() -> event.selectedWebSocketMessages().isEmpty() ? null
                        : event.selectedWebSocketMessages().getFirst().upgradeRequest());
        if (upgrade == null || upgrade.httpService() == null) return List.of();
        Component anchor = event.inputEvent() == null ? null : event.inputEvent().getComponent();
        JMenu root = new JMenu("Corestra");
        JMenuItem item = new JMenuItem(dev.nquangit.corestra.ui.websocket.WebSocketActorsView.TITLE);
        item.addActionListener(e -> opener.accept(upgrade, anchor));
        root.add(item);
        return List.of(root);
    }

    private final FlowWorkspaceController manualController;
    private final FlowSender sender;
    private final Supplier<CorestraHotkeys> hotkeys;
    private final Supplier<List<SessionHeaderChoice>> sessionHeaders;
    private final Supplier<List<SessionProfile>> sessionProfiles;
    private final Supplier<List<AuthProfile>> authProfiles;
    private final Function<SessionProfile, Map<String, String>> templateValues;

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
        this(controller, accessController, sender, hotkeys, sessionHeaders, sessionProfiles, null, null);
    }

    /**
     * Full constructor: also offers "Copy credential" (from {@code authProfiles}) and, in editable editors,
     * "Insert session variable" (values from {@code templateValues}).
     */
    public CorestraContextMenuProvider(FlowWorkspaceController controller, AccessUiController accessController,
                                       FlowSender sender, Supplier<CorestraHotkeys> hotkeys,
                                       Supplier<List<SessionHeaderChoice>> sessionHeaders,
                                       Supplier<List<SessionProfile>> sessionProfiles,
                                       Supplier<List<AuthProfile>> authProfiles,
                                       Function<SessionProfile, Map<String, String>> templateValues) {
        this.authProfiles = authProfiles;
        this.templateValues = templateValues;
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        this.sender = Objects.requireNonNull(sender, "sender");
        this.manualController = sender.manual();
        this.hotkeys = hotkeys == null ? () -> CorestraHotkeys.none() : hotkeys;
        this.sessionHeaders = sessionHeaders;
        this.sessionProfiles = sessionProfiles;
    }

    /**
     * Returns the Corestra submenu when at least one request is available in the event.
     *
     * <p>Without a request: in an editor only what needs none, elsewhere an empty list.</p>
     *
     * @param event the context menu event from Burp
     * @return a list containing the top-level Corestra menu, or an empty list
     */
    @Override
    public List<Component> provideMenuItems(ContextMenuEvent event) {
        List<HttpRequestResponse> pairs = collectRequestResponses(event);
        if (pairs.isEmpty() && (event.messageEditorRequestResponse().isEmpty() || !SessionHeaderAction.editable(event))) {
            return List.of();
        }

        JMenu root = new JMenu("Corestra");
        Component anchor = event.inputEvent() == null ? null : event.inputEvent().getComponent();
        CorestraHotkeys keys = hotkeys.get();
        if (pairs.isEmpty()) { // a new Repeater tab: what needs no request stays
            JMenuItem none = new JMenuItem("The request is empty or its first line cannot be read");
            none.setEnabled(false);
            root.add(none);
            if (sessionProfiles != null && templateValues != null) {
                root.add(insertVariableMenu(event.messageEditorRequestResponse().get(), anchor, keys.insertVariable()));
            }
            if (authProfiles != null) root.add(totpMenu(anchor, keys.totpCodes()));
            return List.of(root);
        }

        if (accessController != null) {
            JMenuItem addToTemplates = new JMenuItem("Add to Access Templates");
            addToTemplates.addActionListener(e -> sender.inSentOrder(pairs, this::addToAccessTemplates));
            root.add(addToTemplates);
            if (actorTests != null) {
                JMenuItem testAs = new JMenuItem(dev.nquangit.corestra.ui.access.ActorTestShortcut.TITLE);
                testAs.setToolTipText(Tooltips.text("Owner vs others: Matrix rows for the actors you pick, run now,"
                        + " results in a drawer in Access Testing"));
                testAs.addActionListener(e -> sender.inSentOrder(pairs, order -> {
                    if (!order.note().isEmpty()) {
                        Toast.warn(anchor, order.note());
                    }
                    actorTests.testCaptured(order.pairs().stream()
                            .map(pair -> CaptureRequestIntoFlowAction.toTemplate(pair.request())).toList(), anchor);
                }));
                root.add(testAs);
            }
            var webSockets = webSocketActors;
            if (webSockets != null && pairs.size() == 1 && dev.nquangit.corestra.websocket.ActorSockets.isUpgrade(
                    pairs.getFirst().request().headers().stream().map(h -> h.name() + ": " + h.value()).toList())) {
                JMenuItem sockets = new JMenuItem(dev.nquangit.corestra.ui.websocket.WebSocketActorsView.TITLE);
                sockets.setToolTipText(Tooltips.text("One socket per actor you pick, the same messages to each, replies side by side"));
                sockets.addActionListener(e -> webSockets.accept(pairs.getFirst().request(), anchor));
                root.add(sockets);
            }
            root.addSeparator();
        }

        // Convenience: also offer "Add to active flow" at the top when one is selected.
        FlowDefinition active = controller.activeFlow();
        if (active != null) {
            JMenuItem quickItem = new JMenuItem("Add to Active Flow  [" + dev.nquangit.corestra.ui.component.ChooserPopup.clip(active.name(), 60) + "]");
            String activeId = active.id();
            quickItem.addActionListener(e -> sender.send(controller, activeId, pairs, anchor));
            root.add(quickItem);
        }
        root.add(flowMenu("Add to Corestra Flow", "New Flowise flow…", controller, pairs, anchor, keys.addToFlow()));
        if (manualController != null) {
            FlowDefinition activeManual = manualController.activeFlow();
            if (activeManual != null) {
                JMenuItem quickManual = new JMenuItem("Send to Active Manual Flow  [" + dev.nquangit.corestra.ui.component.ChooserPopup.clip(activeManual.name(), 60) + "]");
                String activeId = activeManual.id();
                quickManual.addActionListener(e -> sender.send(manualController, activeId, pairs, anchor));
                root.add(quickManual);
            }
            JMenu manualMenu = flowMenu("Send to Manual Testing", "New manual flow…", manualController, pairs, anchor,
                    keys.sendToManual());
            if (pairs.size() > 1) {
                JMenuItem asGroup = new JMenuItem(FlowSender.GROUP_LABEL);
                asGroup.setToolTipText(Tooltips.text("Each of the " + pairs.size() + " requests becomes its own manual flow; the flows share one new group"));
                asGroup.addActionListener(e -> sender.sendAsGroup(pairs, anchor));
                manualMenu.add(asGroup);
            }
            root.add(manualMenu);
        }
        if (sessionHeaders != null && SessionHeaderAction.editable(event)) {
            event.messageEditorRequestResponse().ifPresent(editor -> root.add(sessionHeaderMenu(editor, anchor,
                    keys.sessionHeader())));
        }
        if (sessionProfiles != null && SessionHeaderAction.editable(event)) {
            event.messageEditorRequestResponse().ifPresent(editor -> root.add(selectSessionMenu(editor, anchor,
                    keys.selectSession())));
        }
        if (sessionProfiles != null && templateValues != null && SessionHeaderAction.editable(event)) {
            event.messageEditorRequestResponse().ifPresent(editor -> root.add(insertVariableMenu(editor, anchor,
                    keys.insertVariable())));
        }
        var calls = functionCalls;
        // Written in Repeater, where one Send shows whether they work; Intruder takes the headers over with the request.
        if (calls != null && event.isFromTool(burp.api.montoya.core.ToolType.REPEATER)
                && event.isFrom(burp.api.montoya.ui.contextmenu.InvocationType.MESSAGE_EDITOR_REQUEST)) {
            event.messageEditorRequestResponse().ifPresent(editor -> {
                for (boolean before : new boolean[]{true, false}) {
                    JMenuItem item = new JMenuItem(before ? dev.nquangit.corestra.ui.scenario.CallDialog.BEFORE : dev.nquangit.corestra.ui.scenario.CallDialog.AFTER);
                    item.addActionListener(e -> calls.open(anchor, editor, before));
                    root.add(item);
                }
                if (manyValues != null) {
                    JMenuItem item = new JMenuItem(dev.nquangit.corestra.ui.scenario.ManyValuesDialog.MENU);
                    item.addActionListener(e -> manyValues.accept(anchor, editor));
                    root.add(item);
                }
            });
        }
        if (takeSession != null) {
            root.add(takeSessionMenu(takeSession, pairs, anchor));
        }
        if (authProfiles != null) {
            root.add(totpMenu(anchor, keys.totpCodes()));
        }
        return List.of(root);
    }

    private JMenuItem insertVariableMenu(MessageEditorHttpRequestResponse editor, Component anchor, String hotkey) {
        InsertVariableAction.Offer offer = InsertVariableAction.offer(sessionProfiles.get(),
                editor.requestResponse().request(), templateValues, System.currentTimeMillis());
        String title = InsertVariableAction.TITLE + CorestraHotkeys.suffix(hotkey);
        var profiles = InsertVariableAction.profileVariables(System.currentTimeMillis());
        if (offer.variables().isEmpty() && profiles.isEmpty()) {
            JMenuItem none = new JMenuItem(title + "  (none yet)");
            none.setEnabled(false);
            none.setToolTipText(Tooltips.text(InsertVariableAction.NONE));
            return none;
        }
        InsertVariableAction.Target target = InsertVariableAction.target(editor, anchor); // before the menu takes focus
        JMenu menu = new JMenu(title);
        JMenuItem info = new JMenuItem(offer.subtitle());
        info.setEnabled(false);
        menu.add(info);
        menu.addSeparator();
        JMenu runtime = new JMenu(InsertVariableAction.RUNTIME_GROUP);
        for (InsertVariableAction.Variable variable : offer.variables()) {
            (InsertVariableAction.RUNTIME.contains(variable) ? runtime : menu).add(variableItem(variable.placeholder(), variable, target, anchor));
        }
        JMenu anyProfile = new JMenu(InsertVariableAction.PROFILES_GROUP);
        profiles.forEach((name, variables) -> {
            JMenu profile = new JMenu(dev.nquangit.corestra.ui.component.ChooserPopup.clip(name, 60));
            variables.forEach(variable -> profile.add(variableItem(InsertVariableAction.shortName(variable), variable, target, anchor)));
            anyProfile.add(profile);
        });
        if (runtime.getItemCount() > 0 || anyProfile.getItemCount() > 0) menu.addSeparator();
        if (runtime.getItemCount() > 0) menu.add(runtime);
        if (anyProfile.getItemCount() > 0) menu.add(anyProfile);
        return menu;
    }

    private static JMenuItem variableItem(String label, InsertVariableAction.Variable variable,
                                          InsertVariableAction.Target target, Component anchor) {
        JMenuItem item = new JMenuItem(label + "  —  "
                + dev.nquangit.corestra.ui.component.ChooserPopup.clip(variable.detail(), 60));
        item.addActionListener(e -> InsertVariableAction.insert(target, variable.placeholder(), anchor));
        return item;
    }

    /** "Take session for ▸ user"; disabled with the reason when there is no single request or nobody to take it for. */
    static JMenuItem takeSessionMenu(dev.nquangit.corestra.ui.session.TakeSessionDialog dialog, List<HttpRequestResponse> pairs,
                                     Component anchor) {
        String title = dev.nquangit.corestra.ui.session.TakeSessionDialog.TITLE;
        var choices = dialog.choices();
        String problem = pairs.size() != 1 ? "Select one request: a session is read from a single request"
                : choices.isEmpty() ? "No Auth Profile to store it in: add one under Authentication > Auth Profiles, with an enabled Auth Provider"
                : "";
        if (!problem.isEmpty()) {
            JMenuItem none = new JMenuItem(title + (pairs.size() != 1 ? "  (select one request)" : "  (no Auth Profiles)"));
            none.setEnabled(false);
            none.setToolTipText(Tooltips.text(problem));
            return none;
        }
        JMenu menu = new JMenu(title);
        for (var choice : choices) {
            JMenuItem item = new JMenuItem(dev.nquangit.corestra.ui.component.ChooserPopup.clip(choice.label(), 80));
            item.addActionListener(e -> dialog.open(choice.authProfileId(), pairs.getFirst().request(), anchor));
            menu.add(item);
        }
        return menu;
    }

    private JMenuItem totpMenu(Component anchor, String hotkey) {
        List<CredentialCopyAction.Entry> entries = CredentialCopyAction.entries(authProfiles.get());
        String title = CredentialCopyAction.TITLE + CorestraHotkeys.suffix(hotkey);
        if (entries.isEmpty()) {
            JMenuItem none = new JMenuItem(title + "  (no credentials)");
            none.setEnabled(false);
            none.setToolTipText(Tooltips.text(CredentialCopyAction.NONE));
            return none;
        }
        JMenu menu = new JMenu(title);
        long now = System.currentTimeMillis();
        java.util.Map<String, JMenu> users = new java.util.LinkedHashMap<>();
        for (CredentialCopyAction.Entry entry : entries) {
            String detail = CredentialCopyAction.detail(entry, now);
            JMenuItem item = new JMenuItem(entry.key() + "  —  "
                    + dev.nquangit.corestra.ui.component.ChooserPopup.clip(detail, 60));
            item.setEnabled(!entry.totp() || !detail.startsWith("invalid:"));
            // A TOTP code is recomputed on click: the one shown may have rolled over while the menu was open.
            item.addActionListener(e -> Toast.show(anchor,
                    CredentialCopyAction.copy(entry, System.currentTimeMillis(), CredentialCopyAction::toClipboard)));
            users.computeIfAbsent(entry.user(), user -> (JMenu) menu.add(new JMenu(user))).add(item);
        }
        menu.addSeparator();
        JMenuItem live = new JMenuItem("Live picker…");
        live.addActionListener(e -> CredentialCopyAction.choose(anchor, authProfiles, CredentialCopyAction::toClipboard,
                System::currentTimeMillis));
        menu.add(live);
        return menu;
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
        var groupOf = SessionSelectAction.groups(authProfiles.get());
        for (SessionTargeting.Candidate candidate : candidates) {
            String detail = SessionSelectAction.detail(candidate);
            JMenuItem item = new JMenuItem(dev.nquangit.corestra.auth.AuthProfile.label(SessionSelectAction.label(candidate),
                    groupOf.apply(candidate.profile())) + "  \u2014  "
                    + dev.nquangit.corestra.ui.component.ChooserPopup.clip(detail, 60)); // full text in the tooltip
            item.setEnabled(candidate.selectable());
            item.setToolTipText(Tooltips.text(detail));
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
            none.setToolTipText(Tooltips.text(SessionHeaderAction.NO_CHOICES));
            return none;
        }
        if (choices.size() == 1) { // a single choice needs no submenu
            SessionHeaderChoice only = choices.getFirst();
            JMenuItem item = new JMenuItem("Add session selection header  (" + dev.nquangit.corestra.ui.component.ChooserPopup.clip(only.header() + ": " + only.value(), 60) + ")"
                    + CorestraHotkeys.suffix(hotkey));
            item.addActionListener(e -> SessionHeaderAction.insert(editor, only, anchor));
            return item;
        }
        JMenu menu = new JMenu(title);
        for (SessionHeaderChoice choice : choices) {
            JMenuItem item = new JMenuItem(dev.nquangit.corestra.ui.component.ChooserPopup.clip(choice.displayText(), 80));
            item.setToolTipText(Tooltips.text(choice.displayText()));
            item.addActionListener(e -> SessionHeaderAction.insert(editor, choice, anchor));
            menu.add(item);
        }
        return menu;
    }

    private JMenu flowMenu(String title, String newLabel, FlowWorkspaceController target,
                           List<HttpRequestResponse> pairs, Component anchor, String hotkey) {
        JMenu menu = new JMenu(title + CorestraHotkeys.suffix(hotkey));
        for (FlowDefinition flow : target.flows()) {
            JMenuItem item = new JMenuItem(dev.nquangit.corestra.ui.component.ChooserPopup.clip(sender.label(target, flow), 60) + "  (" + flow.steps().size() + " steps)");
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

    private void addToAccessTemplates(SentOrder order) {
        int created = 0;
        for (HttpRequestResponse pair : order.pairs()) {
            StoredRequestTemplate request = CaptureRequestIntoFlowAction.toTemplate(pair.request());
            AccessRequestTemplate template = accessController.saveCapturedRequestTemplate(
                    request.method() + " " + request.pathAndQuery(),
                    request,
                    OperationMetadata.unknown());
            if (template != null) {
                created++;
            }
        }
        MessageDialogs.showMessageDialog(
                null,
                "Created " + created + " disabled Access Template" + (created == 1 ? "." : "s.")
                        + (order.note().isEmpty() ? "" : "\n\n" + order.note()),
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
