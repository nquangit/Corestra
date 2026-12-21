package dev.nquangit.corestra.session;

/**
 * Identifies the request attribute inspected by a session-scope criterion.
 */
public enum SessionCriterionType {
    /**
     * Matches the request method.
     */
    METHOD,

    /**
     * Matches the request host.
     */
    HOST,

    /** Matches the actual destination service port. */
    PORT,

    /** Matches the request transport scheme, http or https. */
    PROTOCOL,

    /**
     * Matches the request path without query string.
     */
    PATH,

    /**
     * Matches a selected request header value.
     */
    HEADER,

    /**
     * Matches the request body.
     */
    BODY,

    /** Matches values a JSONPath in Selector picks from a JSON request body (any value; empty pattern = exists). */
    JSON_PATH,

    /** Matches the GraphQL operations of the body ({@code mutation UpdateUser}; empty pattern = any GraphQL request). */
    GRAPHQL_OPERATION
}
