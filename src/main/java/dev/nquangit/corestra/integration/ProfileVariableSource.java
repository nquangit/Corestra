package dev.nquangit.corestra.integration;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.auth.AuthProfile;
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
                                                 Iterable<SessionProfile> sessions) {
        List<ProfileValues.Profile> profiles = new ArrayList<>();
        for (AuthProfile profile : auth) {
            if (profile.anonymous()) continue;
            Map<String, String> values = new LinkedHashMap<>();
            add(values, "auth.", profile.state().variables());
            add(values, "auth.header.", profile.state().headers());
            add(values, "auth.cookie.", profile.state().cookies());
            add(values, "credentials.", profile.credentials());
            profiles.add(new ProfileValues.Profile(profile.name(), Set.of("auth", "credentials"), profile.enabled(),
                    profile.state().expiresAtEpochMillis(), values));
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

    private static void add(Map<String, String> target, String prefix, Map<String, String> values) {
        values.forEach((key, value) -> target.put(prefix + key, value));
    }
}
