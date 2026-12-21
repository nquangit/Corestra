package dev.nquangit.corestra.access.matrix;

/**
 * Defines the assertion type attached to an access test case.
 */
public enum AssertionType {
    STATUS_CODE,
    BODY_CONTAINS,
    BODY_NOT_CONTAINS,
    HEADER_EXISTS,
    HEADER_VALUE,
    JSON_PATH,
    CUSTOM,
    /** Body contains a match of the regex in the expected value. */
    BODY_MATCHES_REGEX,
    /** The header named by the expression has a value matching the regex in the expected value. */
    HEADER_MATCHES_REGEX,
    /** A value the JSON selector in the expression matches has a match of the regex in the expected value. */
    JSON_PATH_MATCHES_REGEX
}
