package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.integration.SessionTrafficContexts;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionTargeting;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;

import java.awt.Component;
import java.util.List;
import java.util.stream.Collectors;

/**
 * "Select session": lists every Session Handler profile (disabled ones marked off) and sets the headers
 * the chosen profile's scope needs. Never touches Host; profiles whose host or other non-header
 * conditions the request does not meet are shown but cannot be picked.
 */
public final class SessionSelectAction {
    static final String TITLE = "Select session";

    private SessionSelectAction() {
    }

    /** Candidates for the editor's current request. */
    public static List<SessionTargeting.Candidate> candidates(List<SessionProfile> profiles, HttpRequest request) {
        return SessionTargeting.plan(profiles, SessionTrafficContexts.fromRequest(request, "REPEATER"));
    }

    /** Row label: the profile name, marked when the profile is off. */
    public static String label(SessionTargeting.Candidate candidate) {
        return candidate.profile().displayName() + (candidate.profile().enabled() ? "" : "  (off)");
    }

    /** Row detail: why it can't be picked, or the headers it sets, plus any warning. */
    public static String detail(SessionTargeting.Candidate candidate) {
        String text = !candidate.selectable() ? candidate.reason()
                : candidate.headers().isEmpty() ? "already matches"
                : candidate.headers().stream().map(h -> h.header() + ": " + h.value()).collect(Collectors.joining(", "));
        return candidate.warning().isEmpty() ? text : text + " · " + candidate.warning();
    }

    /** Shows the chooser at {@code anchor}. */
    public static void choose(Component anchor, List<SessionProfile> profiles, java.util.function.Predicate<SessionProfile> anonymous,
                              MessageEditorHttpRequestResponse editor) {
        List<SessionTargeting.Candidate> candidates = candidates(profiles, editor.requestResponse().request());
        if (candidates.isEmpty()) {
            Toast.show(anchor, "Corestra: no Session Handler profiles yet");
            return;
        }
        ChooserPopup.show(anchor, TITLE, "Sets the headers the profile's scope needs (never Host)",
                ChooserPopup.withAnonymous(options(candidates, c -> !anonymous.test(c.profile()), editor, anchor),
                        options(candidates, c -> anonymous.test(c.profile()), editor, anchor)));
    }

    private static List<ChooserPopup.Option> options(List<SessionTargeting.Candidate> candidates,
            java.util.function.Predicate<SessionTargeting.Candidate> wanted, MessageEditorHttpRequestResponse editor, Component anchor) {
        return candidates.stream().filter(wanted).map(c -> new ChooserPopup.Option(label(c), detail(c), false, false,
                c.selectable() ? () -> apply(editor, c, anchor) : null)).toList();
    }

    /** Writes the candidate's headers into the editor's request and confirms with a toast. */
    public static void apply(MessageEditorHttpRequestResponse editor, SessionTargeting.Candidate candidate, Component anchor) {
        String off = candidate.profile().enabled() ? "" : " (profile is off)";
        if (candidate.headers().isEmpty()) {
            Toast.show(anchor, "Corestra: request already matches " + candidate.profile().displayName() + off);
            return;
        }
        HttpRequest request = editor.requestResponse().request();
        for (SessionHeaderChoice header : candidate.headers()) {
            request = SessionHeaderAction.apply(request, header);
        }
        try {
            editor.setRequest(request);
        } catch (RuntimeException readOnly) {
            Toast.show(anchor, "Corestra: this editor is read-only");
            return;
        }
        Toast.show(anchor, "Corestra: " + candidate.profile().displayName() + off + " — " + detail(candidate));
    }
}
