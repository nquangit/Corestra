package dev.nquangit.corestra.access.auth;

/**
 * Defines where an AuthProvider injection rule will place rendered auth material.
 */
public enum AuthInjectionLocation {
    HEADER,
    COOKIE,
    QUERY,
    BODY_JSON,
    BODY_FORM,
    PATH,
    /** Signs the final request with AWS SigV4; the value is the {@code key=value} config block. */
    AWS_SIGV4
}
