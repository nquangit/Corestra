package dev.nquangit.corestra.access.evaluate;

/**
 * Enumerates response indicator checks supported by evaluation profiles.
 */
public enum IndicatorType {
    STATUS_CODE_IN,
    BODY_CONTAINS,
    BODY_NOT_CONTAINS,
    HEADER_EXISTS,
    HEADER_VALUE_CONTAINS,
    JSON_PATH_EQUALS,
    JSON_PATH_EXISTS,
    JSON_PATH_NOT_EXISTS,
    /** Body contains a match of the regex in the expected value. */
    BODY_MATCHES_REGEX,
    /** The header named by the selector has a value matching the regex in the expected value. */
    HEADER_VALUE_MATCHES_REGEX,
    /** A value the JSON selector matches has a match of the regex in the expected value. */
    JSON_PATH_MATCHES_REGEX
}
