package dev.nquangit.corestra.http.transform;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.AbstractMap;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Supplies a stable RFC 7636 S256 pair for one flow execution run. */
public final class PkceValues {
    /** Variable key for the per-run PKCE verifier. */
    public static final String VERIFIER = "pkce.verifier";
    /** Variable key for the S256 challenge derived from {@link #VERIFIER}. */
    public static final String CHALLENGE = "pkce.challenge";

    private static final byte[] KEY = new byte[32];

    static {
        new SecureRandom().nextBytes(KEY);
    }

    private PkceValues() { }

    /** Returns whether the stripped key is one of the two generated PKCE keys. */
    public static boolean isPkceKey(String key) {
        if (key == null) return false;
        String normalized = key.strip();
        return VERIFIER.equals(normalized) || CHALLENGE.equals(normalized);
    }

    static String verifier(String runId) {
        return verifier(runId, KEY);
    }

    static String verifier(String runId, byte[] key) {
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(Objects.requireNonNull(key, "key"), "HmacSHA256"));
            return encode(hmac.doFinal(Objects.requireNonNull(runId, "runId").getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }

    static String challenge(String verifier) {
        try {
            return encode(MessageDigest.getInstance("SHA-256")
                    .digest(Objects.requireNonNull(verifier, "verifier").getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    /**
     * Returns a read-only view that overrides PKCE keys with values derived from {@code runId}.
     * Blank run identifiers leave the original variable map unchanged.
     */
    public static Map<String, String> overlay(Map<String, String> variables, String runId) {
        Map<String, String> underlying = Objects.requireNonNull(variables, "variables");
        if (runId == null || runId.isBlank()) return underlying;
        return new AbstractMap<>() {
            private final Map<String, String> generated = new HashMap<>();

            @Override
            public String get(Object key) {
                if (VERIFIER.equals(key)) {
                    return generated.computeIfAbsent(VERIFIER, ignored -> verifier(runId));
                }
                if (CHALLENGE.equals(key)) {
                    String currentVerifier = generated.computeIfAbsent(VERIFIER, ignored -> verifier(runId));
                    return generated.computeIfAbsent(CHALLENGE, ignored -> challenge(currentVerifier));
                }
                return underlying.get(key);
            }

            @Override
            public boolean containsKey(Object key) {
                return VERIFIER.equals(key) || CHALLENGE.equals(key) || underlying.containsKey(key);
            }

            @Override
            public Set<Entry<String, String>> entrySet() {
                return Collections.unmodifiableMap(underlying).entrySet();
            }
        };
    }

    private static String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
}
