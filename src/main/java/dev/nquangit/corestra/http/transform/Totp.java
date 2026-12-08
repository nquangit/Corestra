package dev.nquangit.corestra.http.transform;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Locale;

/** Generates RFC 6238 time-based one-time passwords. */
public final class Totp {
    private static final int DEFAULT_DIGITS = 6;
    private static final int DEFAULT_PERIOD_SECONDS = 30;
    private static final String DEFAULT_ALGORITHM = "SHA1";
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private Totp() { }

    /** Parsed settings. {@code secret} is a defensive copy. */
    public record Params(byte[] secret, int digits, int periodSeconds, String algorithm) {
        /** Creates validated parsed settings with a defensive secret copy. */
        public Params {
            if (secret == null) {
                throw new IllegalArgumentException("TOTP secret is required");
            }
            secret = secret.clone();
        }

        /** Returns a defensive copy of the decoded secret. */
        @Override
        public byte[] secret() {
            return secret.clone();
        }
    }

    /**
     * Parses a Base32 secret or an {@code otpauth://totp/} URI.
     * Defaults are 6 digits, a 30-second period, and SHA1.
     *
     * @param secretOrUri Base32 secret or provisioning URI
     * @return parsed settings
     */
    public static Params parse(String secretOrUri) {
        String value = requiredValue(secretOrUri);
        if (!isUri(value)) {
            return params(value, DEFAULT_DIGITS, DEFAULT_PERIOD_SECONDS, DEFAULT_ALGORITHM);
        }

        URI uri;
        try {
            // Authenticator exports often keep raw spaces in the label ("ACME Co:alice").
            uri = URI.create(value.replace(" ", "%20"));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid otpauth URI"); // cause dropped: its message holds the secret
        }
        String type = uri.getHost();
        if (type != null && type.equalsIgnoreCase("hotp")) {
            throw new IllegalArgumentException("HOTP (counter-based) is not supported");
        }
        if (type == null || !type.equalsIgnoreCase("totp")) {
            throw new IllegalArgumentException("Only otpauth://totp URIs are supported");
        }

        String secret = null;
        Integer digits = null;
        Integer period = null;
        String algorithm = null;
        String query = uri.getRawQuery();
        if (query != null) {
            for (String pair : query.split("&")) {
                int separator = pair.indexOf('=');
                String key = decodeQuery(separator < 0 ? pair : pair.substring(0, separator));
                String queryValue = decodeQuery(separator < 0 ? "" : pair.substring(separator + 1));
                switch (key.toLowerCase(Locale.ROOT)) {
                    case "secret" -> secret = queryValue;
                    case "digits" -> digits = parseInteger(queryValue, "digits");
                    case "period" -> period = parseInteger(queryValue, "period");
                    case "algorithm" -> algorithm = queryValue;
                    default -> { }
                }
            }
        }
        return params(secret, digits == null ? DEFAULT_DIGITS : digits,
                period == null ? DEFAULT_PERIOD_SECONDS : period,
                algorithm == null ? DEFAULT_ALGORITHM : algorithm);
    }

    /** Largest accepted manual clock offset, in seconds (one hour either way). */
    public static final int MAX_CLOCK_OFFSET_SECONDS = 3_600;
    private static volatile long clockOffsetMillis;

    /**
     * Sets the process-wide offset added to the system clock for every TOTP code, for a target
     * whose clock is wrong. TOTP uses Unix time (UTC), so time zones never need correcting.
     */
    public static void setClockOffsetSeconds(int seconds) {
        if (Math.abs(seconds) > MAX_CLOCK_OFFSET_SECONDS) {
            throw new IllegalArgumentException("TOTP clock offset must be within ±" + MAX_CLOCK_OFFSET_SECONDS + " s");
        }
        clockOffsetMillis = seconds * 1_000L;
    }

    /** Returns the configured clock offset in milliseconds (0 by default). */
    public static long clockOffsetMillis() {
        return clockOffsetMillis;
    }

    /** Generates a code for the supplied time using parsed settings. */
    public static String code(String secretOrUri, long epochMillis) {
        return code(secretOrUri, null, null, null, epochMillis);
    }

    /** Generates a code with non-null settings overriding parsed values. */
    public static String code(String secretOrUri, Integer digits, Integer periodSeconds,
                              String algorithm, long epochMillis) {
        Params parsed = parse(secretOrUri);
        int effectiveDigits = validateDigits(digits == null ? parsed.digits() : digits);
        int effectivePeriod = validatePeriod(periodSeconds == null ? parsed.periodSeconds() : periodSeconds);
        String effectiveAlgorithm = validateAlgorithm(algorithm == null ? parsed.algorithm() : algorithm);
        long counter = Math.floorDiv(epochMillis + clockOffsetMillis, effectivePeriod * 1_000L);

        try {
            Mac mac = Mac.getInstance("Hmac" + effectiveAlgorithm);
            mac.init(new SecretKeySpec(parsed.secret(), mac.getAlgorithm()));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(counter).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            int modulus = switch (effectiveDigits) {
                case 6 -> 1_000_000;
                case 7 -> 10_000_000;
                case 8 -> 100_000_000;
                default -> throw new IllegalStateException("Unexpected TOTP digit count");
            };
            return String.format(Locale.ROOT, "%0" + effectiveDigits + "d", binary % modulus);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("TOTP algorithm is unavailable", exception);
        }
    }

    /** Returns the number of seconds until the current code changes, from 1 through the period. */
    public static int secondsRemaining(String secretOrUri, long epochMillis) {
        int period = parse(secretOrUri).periodSeconds();
        long periodMillis = period * 1_000L;
        long remainingMillis = periodMillis - Math.floorMod(epochMillis + clockOffsetMillis, periodMillis);
        return (int) ((remainingMillis + 999L) / 1_000L);
    }

    /** Returns whether a stripped value starts with {@code otpauth://}, ignoring case. */
    public static boolean isUri(String value) {
        return value != null && value.strip().regionMatches(true, 0, "otpauth://", 0, "otpauth://".length());
    }

    /** Returns a validated provisioning URI, canonicalizing a plain Base32 secret. */
    public static String canonicalUri(String secretOrUri) {
        String value = requiredValue(secretOrUri);
        parse(value);
        return isUri(value) ? value : "otpauth://totp/Corestra?secret=" + normalizeBase32(value);
    }

    private static Params params(String secret, int digits, int period, String algorithm) {
        return new Params(decodeBase32(secret), validateDigits(digits), validatePeriod(period),
                validateAlgorithm(algorithm));
    }

    private static String requiredValue(String value) {
        if (value == null || value.strip().isEmpty()) {
            throw new IllegalArgumentException("TOTP secret is required");
        }
        return value.strip();
    }

    private static String decodeQuery(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid otpauth URI query", exception);
        }
    }

    private static int parseInteger(String value, String name) {
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("TOTP " + name + " must be an integer", exception);
        }
    }

    private static int validateDigits(int digits) {
        if (digits < 6 || digits > 8) {
            throw new IllegalArgumentException("TOTP digits must be between 6 and 8");
        }
        return digits;
    }

    private static int validatePeriod(int period) {
        if (period < 1 || period > 3_600) {
            throw new IllegalArgumentException("TOTP period must be between 1 and 3600 seconds");
        }
        return period;
    }

    private static String validateAlgorithm(String algorithm) {
        String normalized = algorithm == null ? "" : algorithm.strip().toUpperCase(Locale.ROOT);
        if (!normalized.equals("SHA1") && !normalized.equals("SHA256") && !normalized.equals("SHA512")) {
            throw new IllegalArgumentException("TOTP algorithm must be SHA1, SHA256, or SHA512");
        }
        return normalized;
    }

    private static byte[] decodeBase32(String secret) {
        String normalized = normalizeBase32(requiredValue(secret));
        ByteArrayOutputStream decoded = new ByteArrayOutputStream(normalized.length() * 5 / 8);
        int buffer = 0;
        int bits = 0;
        for (int index = 0; index < normalized.length(); index++) {
            buffer = (buffer << 5) | BASE32_ALPHABET.indexOf(normalized.charAt(index));
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                decoded.write((buffer >> bits) & 0xff);
            }
        }
        if (decoded.size() == 0) {
            throw new IllegalArgumentException("TOTP secret must decode to at least one byte");
        }
        return decoded.toByteArray();
    }

    private static String normalizeBase32(String secret) {
        StringBuilder normalized = new StringBuilder(secret.length());
        for (int index = 0; index < secret.length(); index++) {
            char character = secret.charAt(index);
            if (Character.isWhitespace(character) || character == '-' || character == '=') {
                continue;
            }
            char upper = Character.toUpperCase(character);
            if (BASE32_ALPHABET.indexOf(upper) < 0) {
                throw new IllegalArgumentException("TOTP secret contains invalid Base32 characters");
            }
            normalized.append(upper);
        }
        return normalized.toString();
    }
}
