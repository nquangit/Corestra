package dev.nquangit.corestra.auth;

import java.util.List;
import java.util.Optional;

/** Where Auth Providers and Auth Profiles are stored; lets auth and session code stay independent of Access Testing. */
public interface AuthStore {
    Optional<AuthProvider> authProvider(String id);

    List<AuthProfile> authProfiles();

    Optional<AuthProfile> authProfile(String id);

    void saveAuthProfile(AuthProfile profile);
}
