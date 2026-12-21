package dev.nquangit.corestra.access.security;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Default case-insensitive matcher for common secret and sensitive-data keys, plus the header, cookie and
 * query names the project's Auth Providers inject (the names an actor's identity travels in).
 */
public final class DefaultSensitiveKeyMatcher implements SensitiveKeyMatcher {
    private static final Set<String> EXACT_KEYS = Set.of(
            "authorization",
            "proxy-authorization",
            "cookie",
            "set-cookie",
            "x-csrf-token",
            "x-access-token",
            "x-refresh-token",
            "x-api-key",
            "x-auth-token",
            "x-session-token",
            "x-amz-security-token",
            "accesstoken",
            "refreshtoken",
            "idtoken",
            "authtoken",
            "sessiontoken",
            "csrftoken",
            "sessionid",
            "apikey",
            "clientsecret",
            "privatekey",
            "password",
            "deviceid",
            "accountnumber",
            "cardnumber",
            "nationalid",
            "otp",
            "totp",
            "otpsecret",
            "totpsecret",
            "mfasecret",
            "twofactorsecret",
            "token",
            "secret",
            "jwt");
    /** Name endings that mark a secret whatever comes before them (x-session-token, client_secret, php-session). */
    private static final Set<String> SUFFIXES = Set.of("token", "secret", "session");

    private final Supplier<Set<String>> extraNames;
    private final boolean suffixes;

    /** Creates the matcher with the built-in exact names only (project exports: scenario values such as {@code confirmToken} stay). */
    public DefaultSensitiveKeyMatcher() {
        this(Set::of, false);
    }

    private DefaultSensitiveKeyMatcher(Supplier<Set<String>> extraNames, boolean suffixes) {
        this.extraNames = Objects.requireNonNull(extraNames, "extraNames");
        this.suffixes = suffixes;
    }

    /**
     * A matcher for run evidence: also every name ending in token, secret or session, and the extra names read on
     * every check, such as those the project's Auth Providers inject (so {@code X-Tenant-Key} is redacted).
     *
     * @param extraNames supplier of extra sensitive names, any case
     * @return the evidence matcher
     */
    public static DefaultSensitiveKeyMatcher forEvidence(Supplier<Set<String>> extraNames) {
        return new DefaultSensitiveKeyMatcher(extraNames, true);
    }

    /**
     * Returns whether a key should be redacted.
     *
     * @param key field, header, cookie, or variable key
     * @return true when the key is sensitive
     */
    @Override
    public boolean isSensitive(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String normalized = key.strip().toLowerCase(Locale.ROOT);
        String compact = normalized.replace("-", "").replace("_", "");
        if (EXACT_KEYS.contains(normalized) || EXACT_KEYS.contains(compact)
                || suffixes && SUFFIXES.stream().anyMatch(compact::endsWith)) {
            return true;
        }
        Set<String> extra = extraNames.get();
        return extra != null && extra.stream().anyMatch(name -> name != null && name.strip().equalsIgnoreCase(normalized));
    }
}
