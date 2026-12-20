package dev.nquangit.corestra.session;

import dev.nquangit.corestra.auth.runtime.AuthFlowPurpose;

/**
 * What a user can run on a Session profile on demand ({@link SessionManager#run}). The flow actions run exactly one
 * flow with no fallback; {@link #AUTO} runs the provider's fallback policy even when the state is still fresh.
 */
public enum SessionAction {
    LOGIN("Login", AuthFlowPurpose.LOGIN),
    REFRESH("Refresh", AuthFlowPurpose.REFRESH),
    VALIDATE("Validate", AuthFlowPurpose.VALIDATE),
    KEEP_ALIVE("Keep-alive", AuthFlowPurpose.KEEP_ALIVE),
    AUTO("Auto (provider policy)", null),
    EXPIRE_NOW("Expire now", null),
    CLEAR("Clear state", null);

    private final String label;
    private final AuthFlowPurpose purpose;

    SessionAction(String label, AuthFlowPurpose purpose) {
        this.label = label;
        this.purpose = purpose;
    }

    /** Menu label. */
    public String label() {
        return label;
    }

    /** The single auth flow this action runs, or null for {@link #AUTO} and the state actions. */
    AuthFlowPurpose purpose() {
        return purpose;
    }

    /** True when the action runs an auth flow (sends traffic). */
    public boolean runsFlow() {
        return this != EXPIRE_NOW && this != CLEAR;
    }
}
