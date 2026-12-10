package dev.nquangit.corestra.access.auth;

/** Controls whether TOTP codes may be reused for an auth profile. */
public enum TotpReuse {
    /** Follow the project-wide fresh-code setting. */
    PROJECT_DEFAULT,
    /** Wait for a fresh code when the current window was already used. */
    WAIT_FOR_FRESH,
    /** Allow reuse of a code within its current time window. */
    ALLOW_REUSE
}
