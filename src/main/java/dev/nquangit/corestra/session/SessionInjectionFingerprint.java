package dev.nquangit.corestra.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/** Compares runtime injection snapshots without retaining authentication values in the handoff/context. */
public final class SessionInjectionFingerprint {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private SessionInjectionFingerprint() { }
    /** {@code <hash of the whole plan>.<hash of the profile/actor epochs>.<live updates>}; compare with {@link #sameSession}. */
    public static String of(SessionInjectionPlan plan) {
        return hash(plan) + "." + hash(List.of(plan.profileId(), plan.authenticationGeneration(), plan.authenticationRevision()))
                + "." + plan.liveUpdates();
    }

    /**
     * Whether two snapshots are the same login: identical, or the same epochs with values live extraction has replaced in
     * between (a rolling token). Values that changed without a live extraction are another session.
     */
    public static boolean sameSession(String before, String now) {
        if (before.equals(now)) return true;
        String[] a = before.split("\\."), b = now.split("\\.");
        return a.length == 3 && b.length == 3 && a[1].equals(b[1]) && !a[2].equals(b[2]);
    }

    private static String hash(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(MAPPER.writeValueAsBytes(value)));
        } catch (Exception exception) { throw new SessionBindingException("Could not verify the session snapshot"); }
    }
}
