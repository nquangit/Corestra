package dev.nquangit.corestra.auth;

import java.util.List;
import java.util.Optional;

/** Where Auth Providers and Auth Profiles are stored; lets auth and session code stay independent of Access Testing. */
public interface AuthStore {
    Optional<AuthProvider> authProvider(String id);

    List<AuthProfile> authProfiles();

    Optional<AuthProfile> authProfile(String id);

    /** Why {@code profile} is out of use (it or its Auth Provider is archived), or blank. */
    default String archivedReason(AuthProfile profile) {
        return profile.archivedReason(id -> authProvider(id).orElse(null));
    }

    void saveAuthProfile(AuthProfile profile);
}
