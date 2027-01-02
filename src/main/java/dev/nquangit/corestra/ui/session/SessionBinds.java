package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.util.UniqueLabels;

import java.util.ArrayList;
import java.util.List;

/** The "⇄ Session" bind choices of one profile, shared by Session Handler's bind strip and the Sessions view. */
final class SessionBinds {
    /** One combo entry: empty id = None (own session); a non-empty problem = shown but refused. */
    record Choice(String id, String label, String problem) {
        @Override public String toString() { return label; }
    }

    private SessionBinds() {
    }

    /** "None" first, then every other profile with an Auth Profile (only for linked sources). */
    static List<Choice> choices(SessionManager sessions, SessionProfile source) {
        List<Choice> choices = new ArrayList<>();
        choices.add(new Choice("", source.idleLinked() ? "None — no user" : "None — own session", ""));
        if (!source.linkedMode()) return choices;
        List<SessionProfile> profiles = sessions.profilesAnonymousLast();
        List<String> names = UniqueLabels.of(profiles.stream()
                .map(profile -> dev.nquangit.corestra.auth.AuthProfile.label(profile.name(), sessions.groupOf(profile))).toList());
        for (int i = 0; i < profiles.size(); i++) {
            SessionProfile candidate = profiles.get(i);
            if (candidate.id().equals(source.id()) || !candidate.usesLinkedAuthProfile()) continue;
            choices.add(new Choice(candidate.id(), names.get(i), sessions.bindProblem(source.id(), candidate.id()).orElse("")));
        }
        return choices;
    }

    /** Binds or unbinds {@code source} as {@code choice} says; returns the status sentence (unchanged = null). */
    static String apply(SessionManager sessions, SessionProfile source, Choice choice) {
        String current = sessions.boundTarget(source.id()).map(SessionProfile::id).orElse("");
        if (choice.id().equals(current)) return null;
        if (!choice.problem().isEmpty()) return "Cannot bind: " + choice.problem();
        if (choice.id().isEmpty()) {
            sessions.unbind(source.id());
            return source.name() + " uses its own session again.";
        }
        try {
            sessions.bind(source.id(), choice.id());
            return source.name() + " → " + choice.label() + " until you pick None or Burp restarts.";
        } catch (IllegalArgumentException refused) {
            return "Cannot bind: " + refused.getMessage();
        }
    }
}
