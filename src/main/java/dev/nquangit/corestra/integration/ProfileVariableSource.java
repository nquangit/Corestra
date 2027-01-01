package dev.nquangit.corestra.integration;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.session.SessionProfile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What {@code {{profile.*}}} can read: Auth Profiles, Data Profiles and standalone Session profiles. */
public final class ProfileVariableSource {
    private ProfileVariableSource() { }

    /** Snapshot of the given profiles. Anonymous Auth Profiles and linked Session profiles hold no values of their own. */
    public static List<ProfileValues.Profile> of(Iterable<AuthProfile> auth, Iterable<DataProfile> data,
                                                 Iterable<SessionProfile> sessions, java.util.function.Predicate<AuthProfile> archived) {
        List<ProfileValues.Profile> profiles = new ArrayList<>();
        java.util.Set<String> inUse = new java.util.HashSet<>();
        for (AuthProfile profile : auth) if (!profile.anonymous() && !archived.test(profile)) inUse.add(ProfileValues.slug(profile.name()));
        for (AuthProfile profile : auth) {
            if (profile.anonymous()) continue;
            boolean away = archived.test(profile);
            if (away && inUse.contains(ProfileValues.slug(profile.name()))) continue; // never makes a name ambiguous
            profiles.add(new ProfileValues.Profile(profile.name(), Set.of("auth", "credentials"), profile.enabled() && !away,
                    profile.state().expiresAtEpochMillis(), values(profile), profile.group()));
        }
        for (SessionProfile profile : sessions) {
            if (profile.linkedMode()) continue;
            Map<String, String> values = new LinkedHashMap<>();
            add(values, "session.", profile.state().values());
            profiles.add(new ProfileValues.Profile(profile.name(), Set.of("session"), profile.enabled(),
                    profile.state().expiresAtEpochMillis(), values));
        }
        for (DataProfile profile : data) {
            Map<String, String> values = new LinkedHashMap<>();
            add(values, "data.", profile.values());
            profiles.add(new ProfileValues.Profile(profile.name(), Set.of("data"), profile.enabled(), 0, values));
        }
        return profiles;
    }

    /** An Auth Profile's {@code auth.*} and {@code credentials.*} values. */
    public static Map<String, String> values(AuthProfile profile) {
        Map<String, String> values = new LinkedHashMap<>();
        add(values, "auth.", AuthState.withoutCookieJar(profile.state().variables()));
        add(values, "auth.header.", profile.state().headers());
        add(values, "auth.cookie.", profile.state().cookies());
        add(values, "credentials.", profile.credentials());
        return values;
    }

    private static void add(Map<String, String> target, String prefix, Map<String, String> values) {
        values.forEach((key, value) -> target.put(prefix + key, value));
    }
}
