package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.contextmenu.InvocationSource;
import burp.api.montoya.ui.contextmenu.InvocationType;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.ui.component.Toast;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import java.awt.Component;
import java.util.List;

/** Adds (or replaces) a session-selection header in an editable Burp request editor. */
public final class SessionHeaderAction {
    static final String NO_CHOICES = "Corestra: no session headers configured. Enable Send with session, "
            + "or give a Session profile a HEADER scope condition with a literal value such as ^Alice$.";

    private SessionHeaderAction() {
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
        editor.setRequest(apply(editor.requestResponse().request(), choice));
        Toast.show(anchor, "Corestra: " + choice.header() + ": " + choice.value());
    }

    /**
     * Shows a keyboard-navigable popup of {@code choices} at {@code anchor} (first item pre-selected,
     * so Enter confirms). A single choice is still shown, so the hotkey never edits silently.
     */
    public static void choose(Component anchor, List<SessionHeaderChoice> choices, MessageEditorHttpRequestResponse editor) {
        if (choices.isEmpty()) {
            Toast.show(anchor, NO_CHOICES);
            return;
        }
        if (anchor == null || !anchor.isShowing()) {
            return;
        }
        JPopupMenu popup = new JPopupMenu("Add session selection header");
        for (SessionHeaderChoice choice : choices) {
            JMenuItem item = new JMenuItem(choice.displayText());
            item.addActionListener(e -> insert(editor, choice, anchor));
            popup.add(item);
        }
        // Scrolled editors are larger than their viewport: open inside the visible part.
        java.awt.Rectangle visible = anchor instanceof javax.swing.JComponent component
                ? component.getVisibleRect() : new java.awt.Rectangle();
        popup.show(anchor, visible.x + 24, visible.y + 24);
        MenuSelectionManager.defaultManager().setSelectedPath(new MenuElement[]{popup, (MenuElement) popup.getComponent(0)});
    }
}
