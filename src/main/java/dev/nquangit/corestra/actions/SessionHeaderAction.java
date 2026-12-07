package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.contextmenu.InvocationSource;
import burp.api.montoya.ui.contextmenu.InvocationType;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;

import java.awt.Component;
import java.util.List;

/** Adds (or replaces) a session-selection header in an editable Burp request editor. */
public final class SessionHeaderAction {
    static final String NO_CHOICES = "Corestra: no session headers configured. Enable Send with session, "
            + "or give a Session profile a HEADER scope condition with a literal value such as ^Alice$.";

    private SessionHeaderAction() {
    }

    /**
     * Whether the event is known to come from a read-only viewer. Hotkey events in Repeater do not
     * report MESSAGE_EDITOR_* (unlike the context menu), so the hotkey only rejects explicit viewers.
     */
    public static boolean readOnly(InvocationSource source) {
        return source.isFrom(InvocationType.MESSAGE_VIEWER_REQUEST, InvocationType.MESSAGE_VIEWER_RESPONSE);
    }

    /** Whether the event comes from an editable message editor (not a read-only viewer). */
    public static boolean editable(InvocationSource source) {
        return source.isFrom(InvocationType.MESSAGE_EDITOR_REQUEST, InvocationType.MESSAGE_EDITOR_RESPONSE);
    }

    /** Sets the header, replacing an existing one of the same name (any case) in place. */
    public static HttpRequest apply(HttpRequest request, SessionHeaderChoice choice) {
        String name = request.headers().stream().map(HttpHeader::name)
                .filter(existing -> existing.equalsIgnoreCase(choice.header())).findFirst().orElse(choice.header());
        return request.withHeader(name, choice.value());
    }

    /** Writes {@code choice} into the editor's request and confirms with a toast. */
    public static void insert(MessageEditorHttpRequestResponse editor, SessionHeaderChoice choice, Component anchor) {
        try {
            editor.setRequest(apply(editor.requestResponse().request(), choice));
        } catch (RuntimeException readOnly) {
            Toast.show(anchor, "Corestra: this editor is read-only");
            return;
        }
        Toast.show(anchor, "Corestra: " + choice.header() + ": " + choice.value());
    }

    /**
     * Inserts the only choice directly (the toast shows what was added); with several, shows a
     * keyboard-navigable popup at {@code anchor} (first item pre-selected, so Enter confirms).
     */
    public static void choose(Component anchor, List<SessionHeaderChoice> choices, MessageEditorHttpRequestResponse editor) {
        if (choices.isEmpty()) {
            Toast.show(anchor, NO_CHOICES);
            return;
        }
        if (choices.size() == 1) {
            insert(editor, choices.getFirst(), anchor);
            return;
        }
        ChooserPopup.show(anchor, "Add session selection header", "Inserted into this request",
                choices.stream().map(choice -> new ChooserPopup.Option(choice.label(),
                        choice.header() + ": " + choice.value(), false, false, () -> insert(editor, choice, anchor))).toList());
    }
}
