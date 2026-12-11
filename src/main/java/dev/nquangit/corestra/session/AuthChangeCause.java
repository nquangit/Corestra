package dev.nquangit.corestra.session;

import java.util.Objects;

/**
 * Why a session's authentication last changed (its generation advanced, or the linked actor logged in again):
 * a readable reason, the {@link dev.nquangit.corestra.diagnostics.LogTrace} active at the time and when.
 * Runtime only; shown in binding errors so a tester can find the cause in the Log tab.
 */
public record AuthChangeCause(String reason, String trace, long atEpochMillis) {
    /** Normalizes absent text to empty. */
    public AuthChangeCause {
        reason = Objects.requireNonNullElse(reason, "").strip();
        trace = Objects.requireNonNullElse(trace, "").strip();
    }

    /** "reason (L-4821)", or just the reason without a trace. */
    public String describe() {
        return trace.isEmpty() ? reason : reason + " (" + trace + ")";
    }
}
