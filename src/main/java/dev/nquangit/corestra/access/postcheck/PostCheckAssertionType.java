package dev.nquangit.corestra.access.postcheck;

/**
 * Enumerates assertion checks supported for post-check responses.
 */
public enum PostCheckAssertionType {
    STATUS_CODE,
    BODY_CONTAINS,
    BODY_NOT_CONTAINS,
    HEADER_EXISTS,
    HEADER_VALUE_CONTAINS,
    JSON_PATH_EXISTS,
    JSON_PATH_EQUALS,
    JSON_PATH_NOT_EQUALS,
    /** Body contains a match of the regex in the expected value. */
    BODY_MATCHES_REGEX,
    /** The header named by the expression has a value matching the regex in the expected value. */
    HEADER_VALUE_MATCHES_REGEX,
    /** A value the JSON selector in the expression matches has a match of the regex in the expected value. */
    JSON_PATH_MATCHES_REGEX
}
