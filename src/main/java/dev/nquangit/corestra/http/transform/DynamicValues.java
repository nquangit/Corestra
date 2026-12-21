package dev.nquangit.corestra.http.transform;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.AbstractMap;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Generates shared {@code runtime.*} values and caches them for one render/send. */
public final class DynamicValues {
    private static final char[] ALPHANUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final char[] DIGITS = "0123456789".toCharArray();
    private static final int DEFAULT_LENGTH = 16;

    private final Clock clock;
    private final SecureRandom secureRandom;

    /** Creates generators backed by the UTC system clock and a secure random source. */
    public DynamicValues() {
        this(Clock.systemUTC(), new SecureRandom());
    }

    /** Creates generators with injectable dependencies for deterministic tests. */
    public DynamicValues(Clock clock, SecureRandom secureRandom) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
    }

    /** Generates a key without the {@code runtime.} prefix, or empty for invalid/unknown keys. */
    public Optional<String> generate(String key) {
        if (key == null || key.isBlank()) return Optional.empty();
        String[] parts = key.split("\\.", -1);
        try {
            return switch (parts[0]) {
                case "uuid" -> simple(parts, randomUuid());
                case "timestamp" -> simple(parts, String.valueOf(clock.millis()));
                case "epoch" -> simple(parts, String.valueOf(clock.instant().getEpochSecond()));
                case "isoTime" -> simple(parts, clock.instant().truncatedTo(ChronoUnit.MILLIS).toString());
                case "nonce" -> simple(parts, randomNonce());
                case "randomAlnum" -> randomAlnum(parts);
                case "randomHex" -> sized(parts, HEX);
                case "randomDigits" -> sized(parts, DIGITS);
                case "randomInt" -> randomInt(parts);
                default -> Optional.empty();
            };
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    /** Marks a map returned by {@link #overlay}, so overlaying it again keeps its generated values. */
    private abstract static class Overlay extends AbstractMap<String, String> {
    }

    /** Returns whether a full variable key names a non-blank runtime value. */
    public static boolean isRuntimeKey(String fullKey) {
        return fullKey != null && fullKey.startsWith("runtime.")
                && !fullKey.substring("runtime.".length()).isBlank();
    }

    /**
     * Returns a read-only view that generates and caches missing runtime keys once.
     * Iteration and size expose only variables physically present in the underlying map. An overlay is returned as is.
     */
    public Map<String, String> overlay(Map<String, String> variables) {
        Map<String, String> underlying = Objects.requireNonNull(variables, "variables");
        if (underlying instanceof Overlay) return underlying; // one send = one set of runtime values, however many renderers
        return new Overlay() {
            private final Map<String, String> generated = new HashMap<>();
            private final Set<String> attempted = new HashSet<>();

            @Override
            public String get(Object key) {
                if (underlying.containsKey(key)) return underlying.get(key);
                if (!(key instanceof String text) || !isRuntimeKey(text)) return null;
                if (generated.containsKey(text)) return generated.get(text);
                if (!attempted.add(text)) return null;
                Optional<String> value = generate(text.substring("runtime.".length()));
                value.ifPresent(result -> generated.put(text, result));
                return value.orElse(null);
            }

            @Override
            public boolean containsKey(Object key) {
                return underlying.containsKey(key) || get(key) != null;
            }

            @Override
            public Set<Map.Entry<String, String>> entrySet() {
                return Collections.unmodifiableMap(underlying).entrySet();
            }
        };
    }

    private Optional<String> simple(String[] parts, String value) {
        return parts.length == 1 || parts.length == 2 && !parts[1].isBlank()
                ? Optional.of(value) : Optional.empty();
    }

    private Optional<String> randomAlnum(String[] parts) {
        if (parts.length == 1) return Optional.of(random(ALPHANUM, DEFAULT_LENGTH));
        if (parts.length == 2 && !parts[1].isBlank()) {
            Integer length = integer(parts[1]);
            return Optional.of(random(ALPHANUM, length == null ? DEFAULT_LENGTH : checkedLength(length)));
        }
        if (parts.length == 3 && !parts[2].isBlank()) {
            Integer length = integer(parts[1]);
            if (length == null) return Optional.empty();
            return Optional.of(random(ALPHANUM, checkedLength(length)));
        }
        return Optional.empty();
    }

    private Optional<String> sized(String[] parts, char[] alphabet) {
        if ((parts.length != 2 && parts.length != 3) || parts.length == 3 && parts[2].isBlank()) {
            return Optional.empty();
        }
        Integer length = integer(parts[1]);
        return length == null ? Optional.empty() : Optional.of(random(alphabet, checkedLength(length)));
    }

    private Optional<String> randomInt(String[] parts) {
        if ((parts.length != 3 && parts.length != 4) || parts.length == 4 && parts[3].isBlank()) {
            return Optional.empty();
        }
        Integer minimum = integer(parts[1]);
        Integer maximum = integer(parts[2]);
        if (minimum == null || maximum == null || minimum < 0 || maximum < minimum) return Optional.empty();
        long range = (long) maximum - minimum + 1;
        return Optional.of(String.valueOf(minimum + secureRandom.nextLong(range)));
    }

    private int checkedLength(int length) {
        if (length < 1 || length > 256) throw new IllegalArgumentException("length must be in 1..256");
        return length;
    }

    private Integer integer(String value) {
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private String random(char[] alphabet, int length) {
        StringBuilder value = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            value.append(alphabet[secureRandom.nextInt(alphabet.length)]);
        }
        return value.toString();
    }

    private String randomUuid() {
        byte[] bytes = new byte[16];
        secureRandom.nextBytes(bytes);
        bytes[6] = (byte) ((bytes[6] & 0x0f) | 0x40);
        bytes[8] = (byte) ((bytes[8] & 0x3f) | 0x80);
        long most = 0;
        long least = 0;
        for (int index = 0; index < 8; index++) most = most << 8 | bytes[index] & 0xffL;
        for (int index = 8; index < 16; index++) least = least << 8 | bytes[index] & 0xffL;
        return new UUID(most, least).toString();
    }

    private String randomNonce() {
        byte[] bytes = new byte[16];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
