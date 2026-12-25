package dev.nquangit.corestra.http.transform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * Plans an early JWT refresh that can only shorten configured expiry. The minimum delay guards
 * against login loops. With {@code iat}, the earlier of {@code exp} and {@code now + (exp - iat)} is
 * used: never late when the server clock runs ahead or a cached token is returned; a server clock
 * running behind only causes earlier (at least 10 s apart) re-authentication.
 */
public final class JwtExpiry {
    static final long MAX_LEAD_MILLIS = 30_000L;
    static final long MIN_DELAY_MILLIS = 10_000L;
    static final int MAX_VALUE_LENGTH = 65_536;
    private static final Pattern JWT = Pattern.compile(
            "^[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]*)?$");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static volatile boolean enabled;

    private JwtExpiry() { }

    /** Enables or disables JWT expiry planning for authentication integrations. */
    public static void setEnabled(boolean value) {
        enabled = value;
    }

    /** Returns whether authentication integrations should use JWT expiry planning. */
    public static boolean enabled() {
        return enabled;
    }

    /** Restores the process-wide default, which is disabled outside bootstrap. */
    public static void reset() {
        enabled = false;
    }

    /**
     * Returns the earliest safe refresh time found in JWT values, independently of
     * {@link #enabled()}.
     */
    public static OptionalLong refreshAt(Collection<String> values, long nowMillis) {
        if (values == null || values.isEmpty()) {
            return OptionalLong.empty();
        }
        long earliest = Long.MAX_VALUE;
        boolean found = false;
        for (String value : values) {
            try {
                OptionalLong candidate = refreshAt(value, nowMillis);
                if (candidate.isPresent()) {
                    earliest = Math.min(earliest, candidate.getAsLong());
                    found = true;
                }
            } catch (RuntimeException ignored) {
                // Extracted values are untrusted; a malformed token must not break authentication.
            }
        }
        return found ? OptionalLong.of(earliest) : OptionalLong.empty();
    }

    /**
     * Returns the values whose key a template references as {@code {{key}}}, {@code {{ns.key}}} or
     * {@code {{ns.key|transform}}}, so only the injected credential (not an id_token, CSRF or MFA
     * JWT that happens to be extracted) can plan re-authentication.
     */
    public static List<String> referencedValues(Map<String, String> values, Collection<String> templates) {
        if (values == null || values.isEmpty() || templates == null || templates.isEmpty()) {
            return List.of();
        }
        ArrayList<String> referenced = new ArrayList<>();
        values.forEach((key, value) -> {
            if (key == null || key.isBlank() || value == null) {
                return;
            }
            Pattern reference = Pattern.compile("\\{\\{\\s*(?:[^{}|]*\\.)?" + Pattern.quote(key.strip())
                    + "\\s*(?:\\|[^{}]*)?\\}\\}");
            if (templates.stream().anyMatch(t -> t != null && reference.matcher(t).find())) {
                referenced.add(value);
            }
        });
        return referenced;
    }

    /** Returns the earlier configured or JWT-derived expiry, never a later one. */
    public static long combine(long currentExpiresAt, OptionalLong jwtRefreshAt) {
        if (jwtRefreshAt.isEmpty()) {
            return currentExpiresAt;
        }
        return currentExpiresAt <= 0L
                ? jwtRefreshAt.getAsLong()
                : Math.min(currentExpiresAt, jwtRefreshAt.getAsLong());
    }

    /** The {@code exp} of a JWT (a {@code Bearer } prefix is ignored) in epoch milliseconds; empty for any other value. */
    public static OptionalLong expiresAt(String rawValue) {
        try {
            JsonNode payload = payload(rawValue);
            return payload == null ? OptionalLong.empty() : expMillis(payload);
        } catch (RuntimeException malformed) {
            return OptionalLong.empty();
        }
    }

    private static OptionalLong expMillis(JsonNode payload) {
        double exp = payload.get("exp").asDouble();
        double expMillis = exp * 1_000D;
        return exp <= 0D || !Double.isFinite(expMillis) || expMillis > Long.MAX_VALUE
                ? OptionalLong.empty() : OptionalLong.of((long) expMillis);
    }

    /** The payload of a JWT that has a numeric {@code exp}, or null. */
    private static JsonNode payload(String rawValue) {
        if (rawValue == null) {
            return null;
        }
        String token = rawValue.strip();
        if (token.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length())) {
            token = token.substring("Bearer ".length()).strip();
        }
        if (token.isEmpty() || token.length() > MAX_VALUE_LENGTH || !JWT.matcher(token).matches()) {
            return null;
        }

        JsonNode header = jsonPart(token, 0);
        JsonNode payload = jsonPart(token, 1);
        JsonNode algorithm = header.get("alg");
        JsonNode expiration = payload.get("exp");
        if (!header.isObject() || algorithm == null || !algorithm.isTextual()
                || !payload.isObject() || expiration == null || !expiration.isNumber()) {
            return null;
        }
        return payload;
    }

    private static OptionalLong refreshAt(String rawValue, long nowMillis) {
        JsonNode payload = payload(rawValue);
        OptionalLong expires = payload == null ? OptionalLong.empty() : expMillis(payload);
        if (expires.isEmpty()) return expires;
        double exp = payload.get("exp").asDouble();
        long expiry = expires.getAsLong();
        JsonNode issuedAt = payload.get("iat");
        if (issuedAt != null && issuedAt.isNumber()) {
            double iat = issuedAt.asDouble();
            if (iat > 0D && iat <= exp) {
                long lifetimeMillis = (long) ((exp - iat) * 1_000D);
                long lifetimeExpiry = lifetimeMillis > Long.MAX_VALUE - nowMillis
                        ? Long.MAX_VALUE : nowMillis + lifetimeMillis;
                expiry = Math.min(expiry, lifetimeExpiry);
            }
        }

        long remaining = expiry - nowMillis;
        long candidate = remaining <= 0L
                ? expiry
                : expiry - Math.min(MAX_LEAD_MILLIS, remaining / 5L);
        return candidate < nowMillis + MIN_DELAY_MILLIS
                ? OptionalLong.empty() : OptionalLong.of(candidate);
    }

    private static JsonNode jsonPart(String token, int index) {
        try {
            return JSON.readTree(ValueTransformService.jwtPart(token, index));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("invalid JWT JSON", exception);
        }
    }
}
