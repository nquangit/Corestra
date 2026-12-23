package dev.nquangit.corestra.actions;

import burp.api.montoya.core.Registration;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.ui.UserInterface;
import burp.api.montoya.ui.hotkey.HotKey;
import burp.api.montoya.ui.hotkey.HotKeyContext;
import burp.api.montoya.ui.hotkey.HotKeyEvent;
import burp.api.montoya.ui.hotkey.HotKeyHandler;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.session.SessionProfile;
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
    private GlobalHotkey totpHotkey;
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
        // Burp's hotkey API only fires in message contexts; credentials/TOTP codes are wanted from any Burp window.
        try {
            totpHotkey = GlobalHotkey.register(hotkeys.totpCodes(), anchor -> CredentialCopyAction.choose(anchor,
                    authProfiles, CredentialCopyAction::toClipboard, System::currentTimeMillis));
        } catch (RuntimeException exception) {
            log.accept("Corestra: could not register hotkey " + hotkeys.totpCodes() + " (Copy credential): " + exception.getMessage());
        }
    }

    private void register(HotKeyContext context, String name, String combo, HotKeyHandler handler) {
        if (combo.isEmpty()) {
            return;
        }
        HotKeyHandler onEdt = event -> SwingUtilities.invokeLater(() -> handler.handle(event));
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

    private void chooseFlow(FlowWorkspaceController target, HotKeyEvent event) {
        List<HttpRequestResponse> pairs = FlowSender.collect(event.messageEditorRequestResponse(),
                event.selectedRequestResponses());
        if (pairs.isEmpty()) {
            Toast.show(anchor(event), "Corestra: select a request first");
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
        SessionHeaderAction.choose(anchor(event), sessionHeaders.get(), editor.get());
    }

    private void selectSession(HotKeyEvent event) {
        var editor = event.messageEditorRequestResponse();
        if (editor.isEmpty() || SessionHeaderAction.readOnly(event)) {
            Toast.show(anchor(event), "Corestra: focus an editable request editor (e.g. Repeater)");
            return;
        }
        SessionSelectAction.choose(anchor(event), sessionProfiles.get(), profile -> authProfiles.get().stream()
                .anyMatch(actor -> actor.anonymous() && actor.id().equals(profile.linkedAuthProfileId())), editor.get());
    }

    private void insertVariable(HotKeyEvent event) {
        var editor = event.messageEditorRequestResponse();
        if (editor.isEmpty() || SessionHeaderAction.readOnly(event)) {
            Toast.show(anchor(event), "Corestra: focus an editable request editor (e.g. Repeater)");
            return;
        }
        InsertVariableAction.choose(anchor(event), sessionProfiles.get(), templateValues, editor.get());
    }

    private static Component anchor(HotKeyEvent event) {
        return event.inputEvent() == null ? null : event.inputEvent().getComponent();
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
    }
}
