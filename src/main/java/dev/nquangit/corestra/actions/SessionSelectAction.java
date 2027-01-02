package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.integration.SessionTrafficContexts;
import dev.nquangit.corestra.session.SessionHeaderChoice;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionTargeting;
import dev.nquangit.corestra.util.Groups;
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
        return candidates(profiles, request, "REPEATER");
    }

    static List<SessionTargeting.Candidate> candidates(List<SessionProfile> profiles, HttpRequest request, String toolTypeName) {
        return SessionTargeting.plan(profiles, SessionTrafficContexts.fromRequest(request, toolTypeName));
    }

    /** Row label: the profile name, marked when the profile is off. */
    public static String label(SessionTargeting.Candidate candidate) {
        return candidate.profile().displayName() + (candidate.profile().enabled() ? "" : "  (off)");
    }

    /** The group of the user a Session profile is linked to, "" without one. */
    static java.util.function.Function<SessionProfile, String> groups(List<dev.nquangit.corestra.auth.AuthProfile> profiles) {
        java.util.Map<String, String> byId = new java.util.HashMap<>();
        profiles.forEach(profile -> byId.put(profile.id(), profile.group()));
        return session -> byId.getOrDefault(session.linkedAuthProfileId(), "");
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
                              java.util.function.Function<SessionProfile, String> groupOf, MessageEditorHttpRequestResponse editor) {
        List<SessionTargeting.Candidate> candidates = candidates(profiles, editor.requestResponse().request());
        if (candidates.isEmpty()) {
            Toast.show(anchor, "Corestra: no Session Handler profiles yet");
            return;
        }
        ChooserPopup.show(anchor, TITLE, "Sets the headers the profile's scope needs (never Host)",
                options(candidates, anonymous, groupOf, editor, anchor));
    }

    /** One row per candidate under its group's heading, the Anonymous ones last. */
    static List<ChooserPopup.Option> options(List<SessionTargeting.Candidate> candidates, java.util.function.Predicate<SessionProfile> anonymous,
                                             java.util.function.Function<SessionProfile, String> groupOf,
                                             MessageEditorHttpRequestResponse editor, Component anchor) {
        List<SessionTargeting.Candidate> people = candidates.stream().filter(c -> !anonymous.test(c.profile())).toList();
        List<SessionTargeting.Candidate> nobody = candidates.stream().filter(c -> anonymous.test(c.profile())).toList();
        java.util.function.Function<SessionTargeting.Candidate, String> group = c -> groupOf.apply(c.profile());
        boolean grouped = Groups.used(people, group);
        List<ChooserPopup.Option> rows = ChooserPopup.withAnonymous(Groups.ordered(people, group).stream().map(c -> {
            ChooserPopup.Option row = row(c, editor, anchor);
            return grouped ? row.inGroup(Groups.heading(group.apply(c))) : row;
        }).toList(), nobody.stream().map(c -> row(c, editor, anchor)).toList());
        return !grouped ? rows : rows.stream().map(row -> row.group() == null ? row.inGroup(Groups.NONE) : row).toList();
    }

    private static ChooserPopup.Option row(SessionTargeting.Candidate c, MessageEditorHttpRequestResponse editor, Component anchor) {
        return new ChooserPopup.Option(label(c), detail(c), false, false, c.selectable() ? () -> apply(editor, c, anchor) : null);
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
