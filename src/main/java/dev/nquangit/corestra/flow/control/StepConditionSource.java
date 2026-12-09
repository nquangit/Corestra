package dev.nquangit.corestra.flow.control;

/**
 * Identifies the value source inspected by a step condition.
 */
public enum StepConditionSource {
    /** True when the step failed to execute, independently of HTTP status codes. */
    EXECUTION_FAILURE,
    /** Stable category such as TIMEOUT, NO_RESPONSE, or TRANSPORT_ERROR. */
    FAILURE_TYPE,
    /** The diagnostic from a failed step; empty on success. */
    ERROR_MESSAGE,
    /**
     * Reads the HTTP status code from the step response.
     */
    RESPONSE_STATUS,

    /**
     * Reads a response header value by name.
     */
    RESPONSE_HEADER,

    /**
     * Reads the full response body.
     */
    RESPONSE_BODY,

    /**
     * Reads a response JSON body value through Corestra's shared JSON selector (dot path or JSONPath).
     */
    RESPONSE_JSON_PATH,

    /**
     * Reads a response body field from urlencoded form data.
     */
    RESPONSE_FORM_FIELD,

    /**
     * Reads a rendered request header value by name.
     */
    REQUEST_HEADER,

    /**
     * Reads the rendered request body.
     */
    REQUEST_BODY,

    /**
     * Reads a rendered request JSON body value through Corestra's shared JSON selector (dot path or JSONPath).
     */
    REQUEST_JSON_PATH,

    /**
     * Reads a rendered request body field from urlencoded form data.
     */
    REQUEST_FORM_FIELD,

    /**
     * Reads a variable from the current flow execution context.
     */
    VARIABLE,

    /**
     * Reads the whole received response: status line, headers, blank line and body. Absent
     * when no response was received. Useful with regex operators spanning several sections.
     */
    RESPONSE_FULL_MESSAGE,

    /**
     * Reads the whole rendered request: request line, headers, blank line and body.
     */
    REQUEST_FULL_MESSAGE;

    /** Returns whether this source reads the condition selector (header, JSON path, form field or variable name). */
    public boolean usesSelector() {
        return switch (this) {
            case RESPONSE_HEADER, RESPONSE_JSON_PATH, RESPONSE_FORM_FIELD,
                    REQUEST_HEADER, REQUEST_JSON_PATH, REQUEST_FORM_FIELD, VARIABLE -> true;
            default -> false;
        };
    }
}
