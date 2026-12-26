package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.ui.component.EnabledToggle;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/** What stops working when a record is disabled, computed from current data (pure; shown by {@link EnabledToggle}). */
final class DisableConsequences {
    private DisableConsequences() {
    }

    /** Auth Provider: its users cannot log in, their linked Session profiles stop injecting. */
    static List<String> provider(String providerId, List<AuthProfile> profiles, Function<String, List<String>> linkedSessions) {
        return provider(providerId, profiles, linkedSessions, false);
    }

    /** {@code deleted}: the 503 stop belongs to a provider that is off, not to one that is gone. */
    static List<String> provider(String providerId, List<AuthProfile> profiles, Function<String, List<String>> linkedSessions, boolean deleted) {
        List<AuthProfile> users = profiles.stream().filter(p -> providerId.equals(p.providerId())).toList();
        List<String> lines = new ArrayList<>();
        if (users.isEmpty()) return lines;
        lines.add(plural(users.size(), "Auth Profile uses", "Auth Profiles use") + " it and can no longer log in or refresh: "
                + EnabledToggle.names(users.stream().map(AuthProfile::name).toList()));
        LinkedHashSet<String> sessions = new LinkedHashSet<>();
        for (AuthProfile user : users) sessions.addAll(linkedSessions.apply(user.id()));
        if (!sessions.isEmpty()) lines.add(deleted ? stopInjecting(sessions) : sessionLine(sessions));
        lines.add("Access Testing runs as these actors fail authentication");
        return lines;
    }

    /** Auth Profile: linked Session profiles stop injecting; Matrix generation skips the actor and its data. */
    static List<String> profile(AuthProfile profile, List<DataProfile> dataProfiles, List<AccessTestCase> rows,
                                Function<String, List<String>> linkedSessions) {
        List<String> lines = new ArrayList<>();
        List<String> sessions = linkedSessions.apply(profile.id());
        if (!sessions.isEmpty()) lines.add(sessionLine(sessions));
        lines.add("Access Testing Matrix generation skips this actor");
        List<String> owned = dataProfiles.stream().filter(d -> profile.id().equals(d.ownerAuthProfileId()))
                .map(DataProfile::name).toList();
        if (!owned.isEmpty()) lines.add(plural(owned.size(), "Data Profile it owns has", "Data Profiles it owns have")
                + " no enabled owner for Matrix generation: " + EnabledToggle.names(owned));
        rowsLine(rows, row -> profile.id().equals(row.target().targetAuthProfileId()), lines);
        return lines;
    }

    /** Deleting it: its Session profile goes too, so nothing stops its live requests any more. */
    static List<String> profileDeleted(AuthProfile profile, List<DataProfile> dataProfiles, List<AccessTestCase> rows,
                                       Function<String, List<String>> linkedSessions) {
        List<String> lines = profile(profile, dataProfiles, rows, id -> List.of());
        List<String> sessions = linkedSessions.apply(profile.id());
        if (!sessions.isEmpty()) lines.addFirst("Live requests that used " + EnabledToggle.names(sessions)
                + " go out without this user's session, or with the next matching profile's");
        return lines;
    }

    static List<String> dataProfile(String id, List<AccessTestCase> rows) {
        List<String> lines = new ArrayList<>(List.of("Access Testing Matrix generation skips it"));
        rowsLine(rows, row -> id.equals(row.target().dataProfileId()), lines);
        return lines;
    }

    static List<String> template(String id, List<AccessTestCase> rows) {
        List<String> lines = new ArrayList<>(List.of("Access Testing Matrix generation skips it"));
        rowsLine(rows, row -> id.equals(row.templateId()), lines);
        return lines;
    }

    static List<String> flowTarget(String id, List<AccessTestCase> rows) {
        List<String> lines = new ArrayList<>();
        rowsLine(rows, row -> id.equals(row.flowTargetId()), lines);
        return lines;
    }

    private static void rowsLine(List<AccessTestCase> rows, Predicate<AccessTestCase> uses, List<String> lines) {
        long count = rows.stream().filter(AccessTestCase::enabled).filter(uses).count();
        if (count > 0) lines.add("Still used by " + plural((int) count, "enabled Matrix row", "enabled Matrix rows")
                + " (validation warns)");
    }

    private static String sessionLine(java.util.Collection<String> sessions) {
        return stopInjecting(sessions) + ". Live requests in scope are stopped (503) unless the profile's live policy says otherwise";
    }

    private static String stopInjecting(java.util.Collection<String> sessions) {
        return (sessions.size() == 1 ? "Linked Session Handler profile stops injecting: "
                : "Linked Session Handler profiles stop injecting: ") + EnabledToggle.names(sessions);
    }

    private static String plural(int count, String one, String many) {
        return count + " " + (count == 1 ? one : many);
    }
}
