package dev.nquangit.corestra.actions;

import burp.api.montoya.core.Registration;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.ui.UserInterface;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import burp.api.montoya.ui.hotkey.HotKey;
import burp.api.montoya.ui.hotkey.HotKeyContext;
import burp.api.montoya.ui.hotkey.HotKeyEvent;
import burp.api.montoya.ui.hotkey.HotKeyHandler;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Registers Corestra's Burp hotkeys and re-registers them when the configuration changes:
 * add selection to the active Flowise flow / Manual Testing flow (every hotkey context), and add a
 * session-selection header in an editable message editor.
 */
public final class CorestraHotkeyRegistrar implements AutoCloseable {
    private final UserInterface userInterface;
    private final FlowSender sender;
    private final Supplier<List<SessionHeaderChoice>> sessionHeaders;
    private final Supplier<List<SessionProfile>> sessionProfiles;
    private final Supplier<List<AuthProfile>> authProfiles;
    private final Function<SessionProfile, Map<String, String>> templateValues;
    private final Consumer<String> log;
    private final List<Registration> registrations = new ArrayList<>();
    private static final String NO_REQUEST = "Corestra: the request is empty or its first line cannot be read";
    private GlobalHotkey totpHotkey, sessionsHotkey;
    private Consumer<Component> sessionsView = anchor -> { };
    /** How long Burp has to report the request the quick list's key was pressed on; without one the list opens for none. */
    private static final int BURP_ANSWERS_MILLIS = 100;
    private GlobalHotkey quickHotkey;
    private javax.swing.Timer quickAlone;
    private volatile QuickListAction quickList;
    /** The quick list last shown, so that its key closes it again. */
    private javax.swing.JPopupMenu quickShown;
    private volatile CorestraHotkeys current = CorestraHotkeys.none();

    public CorestraHotkeyRegistrar(UserInterface userInterface, FlowSender sender,
                                   Supplier<List<SessionHeaderChoice>> sessionHeaders,
                                   Supplier<List<SessionProfile>> sessionProfiles,
                                   Supplier<List<AuthProfile>> authProfiles,
                                   Function<SessionProfile, Map<String, String>> templateValues, Consumer<String> log) {
        this.userInterface = Objects.requireNonNull(userInterface, "userInterface");
        this.sender = Objects.requireNonNull(sender, "sender");
        this.sessionHeaders = Objects.requireNonNull(sessionHeaders, "sessionHeaders");
        this.sessionProfiles = Objects.requireNonNull(sessionProfiles, "sessionProfiles");
        this.authProfiles = Objects.requireNonNull(authProfiles, "authProfiles");
        this.templateValues = Objects.requireNonNull(templateValues, "templateValues");
        this.log = Objects.requireNonNull(log, "log");
    }

    /** What {@link HotkeyAction#SESSIONS_BESIDE} runs with the focused component, in any Burp window; set before {@link #apply}. */
    public void setSessionsView(Consumer<Component> sessionsView) {
        this.sessionsView = Objects.requireNonNull(sessionsView, "sessionsView");
    }

    /** The hotkeys currently registered (blank = disabled). */
    public CorestraHotkeys current() {
        return current;
    }

    /** Deregisters the previous hotkeys and registers {@code hotkeys}. */
    public synchronized void apply(CorestraHotkeys hotkeys) {
        close();
        current = Objects.requireNonNull(hotkeys, "hotkeys");
        // No context: Burp fires these in every supported context (history, editor, organizer, site map, intruder).
        register(null, "Corestra: add to Flowise flow", hotkeys.addToFlow(),
                event -> chooseFlow(sender.flowise(), event));
        if (sender.manual() != null) {
            register(null, "Corestra: send to Manual Testing flow", hotkeys.sendToManual(),
                    event -> chooseFlow(sender.manual(), event));
        }
        register(HotKeyContext.HTTP_MESSAGE_EDITOR, "Corestra: add session selection header", hotkeys.sessionHeader(),
                this::addSessionHeader);
        register(HotKeyContext.HTTP_MESSAGE_EDITOR, "Corestra: select session", hotkeys.selectSession(),
                this::selectSession);
        register(HotKeyContext.HTTP_MESSAGE_EDITOR, "Corestra: insert session variable", hotkeys.insertVariable(),
                this::insertVariable);
        register(null, "Corestra: quick list", hotkeys.quickList(), event -> {
            if (event.inputEvent() instanceof java.awt.event.KeyEvent key
                    && !GlobalHotkey.isHotkeyPress(key.getModifiersEx(), key.getKeyChar())) return; // typed through AltGr
            if (quickAlone != null) quickAlone.stop();
            openQuickList(anchor(event), event);
        });
        try {
            quickHotkey = GlobalHotkey.observe(hotkeys.quickList(), this::quickPressed);
        } catch (RuntimeException exception) {
            log.accept("Corestra: could not register hotkey " + hotkeys.quickList() + " (Quick list): " + exception.getMessage());
        }
        // Burp's hotkey API only fires in message contexts; credentials/TOTP codes are wanted from any Burp window.
        try {
            totpHotkey = GlobalHotkey.register(hotkeys.totpCodes(), anchor -> CredentialCopyAction.choose(anchor,
                    authProfiles, CredentialCopyAction::toClipboard, System::currentTimeMillis));
        } catch (RuntimeException exception) {
            log.accept("Corestra: could not register hotkey " + hotkeys.totpCodes() + " (Copy credential): " + exception.getMessage());
        }
        String sessions = Hotkeys.combo(HotkeyAction.SESSIONS_BESIDE); // blank while the experiment is off
        try {
            sessionsHotkey = GlobalHotkey.register(sessions, anchor -> showSessions(sessions, anchor));
        } catch (RuntimeException exception) {
            log.accept("Corestra: could not register hotkey " + sessions + " (Sessions beside Burp's tabs): " + exception.getMessage());
        }
    }

    /** Works on Burp's own window, which a Burp update can change: a failure is told, never left as a dead key. */
    private void showSessions(String combo, Component anchor) {
        try {
            sessionsView.accept(anchor);
        } catch (RuntimeException exception) {
            CorestraLog.error(CorestraLog.Area.HOTKEYS, combo, "Sessions beside Burp's tabs failed", CorestraLog.describe(exception));
            Toast.error(anchor, "Corestra: " + combo + " failed (" + exception.getMessage() + "), see Log");
        }
    }

    private void register(HotKeyContext context, String name, String combo, HotKeyHandler handler) {
        if (combo.isEmpty()) {
            return;
        }
        HotKeyHandler onEdt = event -> SwingUtilities.invokeLater(() -> {
            try {
                handler.handle(event);
            } catch (RuntimeException exception) { // Burp shows nothing for it: the key would seem dead
                CorestraLog.error(CorestraLog.Area.HOTKEYS, combo, name + " failed", CorestraLog.describe(exception));
                Toast.error(anchor(event), "Corestra: " + combo + " failed (" + exception.getMessage() + "), see Log");
            }
        });
        try {
            HotKey hotKey = HotKey.hotKey(name, combo);
            Registration registration = context == null ? userInterface.registerHotKeyHandler(hotKey, onEdt)
                    : userInterface.registerHotKeyHandler(context, hotKey, onEdt);
            registrations.add(registration);
            if (registration == null || !registration.isRegistered()) {
                log.accept("Corestra: Burp did not register hotkey " + combo + " (" + name + "); it may clash with another shortcut");
            }
        } catch (RuntimeException exception) {
            log.accept("Corestra: could not register hotkey " + combo + " (" + name + "): " + exception.getMessage());
        }
    }

    /** What the quick list key opens (bootstrap). */
    public void setQuickList(QuickListAction action) {
        quickList = Objects.requireNonNull(action, "action");
    }

    /** The key again closes the list. Else Burp gets the press; where it has no request to report, the list opens without one. */
    private boolean quickPressed(Component anchor) {
        if (ChooserPopup.close(quickShown)) return true;
        ChooserPopup.holdKeys();
        if (quickAlone != null) quickAlone.stop();
        quickAlone = new javax.swing.Timer(BURP_ANSWERS_MILLIS, event -> openQuickList(anchor, null));
        quickAlone.setRepeats(false);
        quickAlone.start();
        return false;
    }

    private void openQuickList(Component anchor, HotKeyEvent event) {
        QuickListAction action = quickList;
        if (action == null) Toast.show(anchor, "Corestra: still loading, press the key again in a moment");
        else {
            action.open(anchor, event);
            quickShown = ChooserPopup.keyed();
        }
    }

    private void chooseFlow(FlowWorkspaceController target, HotKeyEvent event) {
        List<HttpRequestResponse> pairs = FlowSender.collect(event.messageEditorRequestResponse(),
                event.selectedRequestResponses());
        if (pairs.isEmpty()) {
            Toast.show(anchor(event), event.messageEditorRequestResponse().isPresent() ? NO_REQUEST : "Corestra: select a request first");
            return;
        }
        sender.choose(target, pairs, anchor(event));
    }

    private void addSessionHeader(HotKeyEvent event) {
        var editor = event.messageEditorRequestResponse();
        if (editor.isEmpty() || SessionHeaderAction.readOnly(event)) {
            Toast.show(anchor(event), "Corestra: focus an editable request editor (e.g. Repeater)");
            return;
        }
        if (empty(event, editor.get())) return;
        SessionHeaderAction.choose(anchor(event), sessionHeaders.get(), editor.get());
    }

    private void selectSession(HotKeyEvent event) {
        var editor = event.messageEditorRequestResponse();
        if (editor.isEmpty() || SessionHeaderAction.readOnly(event)) {
            Toast.show(anchor(event), "Corestra: focus an editable request editor (e.g. Repeater)");
            return;
        }
        if (empty(event, editor.get())) return;
        SessionSelectAction.choose(anchor(event), sessionProfiles.get(), profile -> authProfiles.get().stream()
                .anyMatch(actor -> actor.anonymous() && actor.id().equals(profile.linkedAuthProfileId())), SessionSelectAction.groups(authProfiles.get()), editor.get());
    }

    private void insertVariable(HotKeyEvent event) {
        var editor = event.messageEditorRequestResponse();
        if (editor.isEmpty() || SessionHeaderAction.readOnly(event)) {
            Toast.show(anchor(event), "Corestra: focus an editable request editor (e.g. Repeater)");
            return;
        }
        InsertVariableAction.choose(anchor(event), sessionProfiles.get(), templateValues, editor.get());
    }

    /** Tells that there is no request to put a header in, as in a new Repeater tab. */
    private static boolean empty(HotKeyEvent event, MessageEditorHttpRequestResponse editor) {
        if (FlowSender.readable(editor.requestResponse().request())) return false;
        Toast.show(anchor(event), NO_REQUEST);
        return true;
    }

    private static Component anchor(HotKeyEvent event) {
        if (event.inputEvent() != null && event.inputEvent().getComponent() != null) return event.inputEvent().getComponent();
        var focus = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager(); // a picker without an anchor would not open
        return focus.getFocusOwner() != null ? focus.getFocusOwner() : focus.getActiveWindow();
    }

    @Override
    public synchronized void close() {
        for (Registration registration : registrations) {
            try {
                registration.deregister();
            } catch (RuntimeException ignored) {
                // Burp may already have dropped it on unload.
            }
        }
        registrations.clear();
        if (totpHotkey != null) {
            totpHotkey.close();
            totpHotkey = null;
        }
        if (quickAlone != null) quickAlone.stop();
        if (quickHotkey != null) {
            quickHotkey.close();
            quickHotkey = null;
        }
        if (sessionsHotkey != null) {
            sessionsHotkey.close();
            sessionsHotkey = null;
        }
    }
}
