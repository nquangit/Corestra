package dev.nquangit.corestra.session;

/** Stops a bound execution instead of changing actors or sending captured authentication. */
public final class SessionBindingException extends RuntimeException {
    /** Fatal failure marker preserved across flow execution boundaries. */
    public static final String PREFIX = "[SESSION_BINDING_ABORTED] ";
    /** Advice for a run whose session was replaced; Manual Testing keeps its session between runs and says how to drop it. */
    public static final String START_NEW_RUN = "start a new run with the current session";
    /** Creates a safe diagnostic without authentication values. */
    public SessionBindingException(String reason) { super(PREFIX + reason); }
    /** Whether a recorded execution failure requires stopping a bound flow. */
    public static boolean isAborted(String message) { return message != null && message.contains(PREFIX); }
}
