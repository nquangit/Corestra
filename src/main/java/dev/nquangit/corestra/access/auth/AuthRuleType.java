package dev.nquangit.corestra.access.auth;

/**
 * Defines the type of an AuthProvider success or failure rule.
 */
public enum AuthRuleType {
    STATUS_CODE,
    HEADER_EXISTS,
    BODY_CONTAINS,
    BODY_NOT_CONTAINS,
    JSON_PATH,
    CUSTOM,
    /** A response header's value (selector = header name). */
    HEADER,
    /** The response body. */
    BODY,
    /** The whole response: status line, headers and body. */
    FULL_RESPONSE,
    /** Body length in characters. */
    BODY_LENGTH,
    /** A value the auth flow extracted (selector = variable name, e.g. auth.accessToken). */
    VARIABLE
}
