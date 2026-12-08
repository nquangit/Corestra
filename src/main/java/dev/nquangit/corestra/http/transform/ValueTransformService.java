package dev.nquangit.corestra.http.transform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.access.evaluate.JsonPathSelector;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.charset.Charset;
import java.nio.charset.CharacterCodingException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.PatternSyntaxException;
import java.util.zip.CRC32;

/**
 * Applies ordered, persisted transforms to text or raw bytes. Conversion to text is explicit.
 *
 * <p>Supported specifications are {@code trim}, {@code lowercase}, {@code uppercase},
 * {@code urlDecode}, {@code urlEncode}, {@code base64Decode}, {@code base64Encode},
 * {@code base64UrlDecode}, {@code base64UrlEncode},
 * {@code substring:START[:END]}, {@code prefix:TEXT}, {@code suffix:TEXT},
 * {@code stripPrefix:TEXT}, {@code stripSuffix:TEXT}, and
 * {@code replaceRegex:PATTERN=>REPLACEMENT}, {@code hexEncode}, and
 * {@code decodeText[:CHARSET]}, checksums, HMAC, PKCE S256, JWT decoding/claims,
 * {@code group:NAME}, and {@code totp[:DIGITS[:PERIOD[:ALGORITHM]]]}. Binary inputs remain bytes until an encoding or decoding
 * operation produces text; the final output must be text for storage in execution variables.</p>
 */
public final class ValueTransformService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final LongSupplier clockMillis;
    private final boolean guardTotp;

    /** Creates a transform service using the system clock. */
    public ValueTransformService() {
        this(System::currentTimeMillis, true);
    }

    /** Creates a transform service using the supplied millisecond clock. */
    public ValueTransformService(LongSupplier clockMillis) {
        this(clockMillis, true);
    }

    private ValueTransformService(LongSupplier clockMillis, boolean guardTotp) {
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
        this.guardTotp = guardTotp;
    }

    /** Creates a service whose TOTP transform is safe for preview and does not reserve a code. */
    public static ValueTransformService preview() {
        return new ValueTransformService(System::currentTimeMillis, false);
    }

    /**
     * Reports the first TOTP transform, which must only run when a value is sent.
     *
     * @param transforms transform specifications
     * @return an extraction-safety error, or empty when no TOTP transform is present
     */
    public static Optional<String> sendTimeOnlyError(List<String> transforms) {
        return sendTimeOnlyError(transforms == null ? List.of() : transforms, new LinkedHashSet<>());
    }

    private static Optional<String> sendTimeOnlyError(List<String> chain, Set<String> activeGroups) {
        for (int index = 0; index < chain.size(); index++) {
            String specification = chain.get(index);
            if (specification == null || specification.isBlank()) continue;
            String stripped = specification.stripLeading();
            if (TransformGroups.isReference(stripped)) {
                String name = TransformGroups.referenceName(stripped);
                String key = name.toLowerCase(Locale.ROOT);
                if (activeGroups.contains(key)) continue;
                Optional<TransformGroup> group = TransformGroups.find(name);
                if (group.isEmpty()) continue;
                Set<String> nestedGroups = new LinkedHashSet<>(activeGroups);
                nestedGroups.add(key);
                Optional<String> nested = sendTimeOnlyError(group.orElseThrow().transforms(), nestedGroups);
                if (nested.isPresent()) {
                    return Optional.of("Transform #" + (index + 1) + " '" + specification
                            + "' contains " + nested.orElseThrow());
                }
                continue;
            }
            int separator = stripped.indexOf(':');
            String operation = separator < 0 ? stripped : stripped.substring(0, separator);
            if (operation.equalsIgnoreCase("totp")) {
                return Optional.of("Transform #" + (index + 1)
                        + " 'totp' generates a time-based one-time code and is only allowed where a value is sent "
                        + "(inject rules, templates). An extracted variable would store an expired code.");
            }
        }
        return Optional.empty();
    }

    /**
     * Applies transforms in declaration order.
     *
     * @param input source value
     * @param transforms transform specifications
     * @return transformed value or an actionable failure
     */
    public ValueTransformResult apply(String input, List<String> transforms) {
        return applyChain(new PipelineValue(Objects.requireNonNull(input, "input"), null), transforms);
    }

    /**
     * Applies transforms to exact bytes, with no implicit charset conversion.
     * {@code substring} slices bytes, {@code base64Encode}/{@code hexEncode} serialize bytes,
     * and {@code decodeText[:CHARSET]} strictly decodes text. Other text operations require
     * a prior conversion. A chain ending with bytes fails rather than inventing a string value.
     *
     * @param input exact source bytes, defensively copied
     * @param transforms ordered transform specifications
     * @return final text value, or a failure describing the incompatible operation
     */
    public ValueTransformResult applyBytes(byte[] input, List<String> transforms) {
        return applyChain(new PipelineValue(null, Objects.requireNonNull(input, "input").clone()), transforms);
    }

    /**
     * Checks type transitions for a raw-byte chain without requiring a captured response.
     * Data-dependent checks such as substring bounds or charset validity run during execution.
     *
     * @param transforms ordered transform specifications
     * @return a type error, or empty when the chain explicitly produces text
     */
    public Optional<String> validateBytesChain(List<String> transforms) {
        List<String> chain = transforms == null ? List.of() : transforms;
        boolean raw;
        try {
            raw = validateBytesSequence(chain, true, 0, new LinkedHashSet<>());
        } catch (ChainValidationFailure failure) {
            return Optional.of(failure.getMessage());
        }
        return raw ? Optional.of(rawResultError()) : Optional.empty();
    }

    private boolean validateBytesSequence(List<String> chain, boolean raw, int depth, Set<String> activeGroups) {
        for (int index = 0; index < chain.size(); index++) {
            String specification = chain.get(index);
            if (specification == null || specification.isBlank()) continue;
            String stripped = specification.stripLeading();
            if (TransformGroups.isReference(stripped)) {
                String name = TransformGroups.referenceName(stripped);
                try {
                    TransformGroup group = group(name, depth, activeGroups);
                    Set<String> nestedGroups = nestedGroups(activeGroups, name);
                    raw = validateBytesSequence(group.transforms(), raw, depth + 1, nestedGroups);
                } catch (ChainValidationFailure failure) {
                    throw new ChainValidationFailure("Transform #" + (index + 1) + " '" + specification
                            + "': " + failure.getMessage());
                } catch (IllegalArgumentException failure) {
                    throw new ChainValidationFailure("Transform #" + (index + 1) + " '" + specification
                            + "': " + failure.getMessage());
                }
                continue;
            }
            String operation = operation(stripped).toLowerCase(Locale.ROOT);
            if (raw) {
                if (operation.equals("substring")) continue;
                if (operation.equals("base64encode") || operation.equals("base64urlencode")
                        || operation.equals("hexencode") || operation.equals("decodetext")
                        || operation.equals("hmac") || operation.equals("hmacbase64")
                        || isChecksum(operation)) {
                    raw = false;
                } else {
                    throw new ChainValidationFailure("Transform #" + (index + 1) + ": " + rawTypeError(operation));
                }
            } else if (operation.equals("decodetext")) {
                throw new ChainValidationFailure("Transform #" + (index + 1)
                        + ": decodeText requires raw bytes; current value is text");
            }
        }
        return raw;
    }

    private ValueTransformResult applyChain(PipelineValue input, List<String> transforms) {
        List<String> chain = transforms == null ? List.of() : transforms;
        PipelineValue value;
        try {
            value = applySequence(input, chain, 0, new LinkedHashSet<>());
        } catch (TransformFailure failure) {
            boolean secretInput = sendTimeOnlyError(chain).isPresent();
            PipelineValue partial = failure.value();
            return ValueTransformResult.failure(partial.text() == null || secretInput ? "" : partial.text(),
                    failure.getMessage());
        }
        if (value.bytes() != null) {
            return ValueTransformResult.failure("", rawResultError());
        }
        return ValueTransformResult.success(value.text());
    }

    private PipelineValue applySequence(PipelineValue input, List<String> chain, int depth,
                                        Set<String> activeGroups) {
        PipelineValue value = input;
        for (int index = 0; index < chain.size(); index++) {
            String specification = chain.get(index);
            if (specification == null || specification.isBlank()) {
                continue;
            }
            try {
                // Leading whitespace is formatting noise, while trailing whitespace may be
                // an intentional prefix/suffix argument (for example "prefix:Bearer ").
                String stripped = specification.stripLeading();
                if (TransformGroups.isReference(stripped)) {
                    String name = TransformGroups.referenceName(stripped);
                    TransformGroup group = group(name, depth, activeGroups);
                    value = applySequence(value, group.transforms(), depth + 1, nestedGroups(activeGroups, name));
                } else {
                    value = applyOne(value, stripped);
                }
            } catch (TransformFailure failure) {
                throw new TransformFailure(failure.value(), "Transform #" + (index + 1) + " '" + safeSpecification(specification)
                        + "' failed: " + failure.getMessage());
            } catch (IllegalArgumentException | IndexOutOfBoundsException exception) {
                throw new TransformFailure(value, "Transform #" + (index + 1) + " '" + safeSpecification(specification)
                        + "' failed: " + exception.getMessage());
            }
        }
        return value;
    }

    private TransformGroup group(String name, int depth, Set<String> activeGroups) {
        if (depth >= 5) {
            throw new IllegalArgumentException("transform group nesting depth exceeds 5");
        }
        String key = name.toLowerCase(Locale.ROOT);
        if (activeGroups.contains(key)) {
            throw new IllegalArgumentException("transform group cycle detected at '" + name + "'");
        }
        return TransformGroups.find(name)
                .orElseThrow(() -> new IllegalArgumentException("unknown transform group '" + name + "'"));
    }

    private Set<String> nestedGroups(Set<String> activeGroups, String name) {
        Set<String> nested = new LinkedHashSet<>(activeGroups);
        nested.add(name.toLowerCase(Locale.ROOT));
        return nested;
    }

    private PipelineValue applyOne(PipelineValue value, String specification) {
        String operation = operation(specification).toLowerCase(Locale.ROOT);
        if (value.bytes() == null) {
            if (operation.equals("decodetext")) {
                throw new IllegalArgumentException("decodeText requires raw bytes, but the current value is text");
            }
            return new PipelineValue(applyOne(value.text(), specification), null);
        }
        return switch (operation) {
            case "base64encode" -> new PipelineValue(Base64.getEncoder().encodeToString(value.bytes()), null);
            case "base64urlencode" -> new PipelineValue(
                    Base64.getUrlEncoder().withoutPadding().encodeToString(value.bytes()), null);
            case "hexencode" -> new PipelineValue(HexFormat.of().formatHex(value.bytes()), null);
            case "hmac", "hmacbase64" -> new PipelineValue(hmac(value.bytes(), argument(specification),
                    operation.equals("hmacbase64")), null);
            case "md5", "sha1", "sha256", "sha512", "crc32" ->
                    new PipelineValue(checksum(value.bytes(), operation), null);
            case "decodetext" -> new PipelineValue(decodeText(value.bytes(), argument(specification)), null);
            case "substring" -> {
                Slice slice = slice(value.bytes().length, requiredArgument(operation, argument(specification)));
                yield new PipelineValue(null, Arrays.copyOfRange(value.bytes(), slice.start(), slice.end()));
            }
            default -> throw new IllegalArgumentException(rawTypeError(operation));
        };
    }

    private String rawTypeError(String operation) {
        return operation + " requires text; the current value is raw bytes. "
                + "Use base64Encode, base64UrlEncode, hexEncode, or decodeText[:CHARSET] first";
    }

    private String rawResultError() {
        return "Result is still raw bytes; add base64Encode, base64UrlEncode, hexEncode, "
                + "or decodeText[:CHARSET] before storing a text variable";
    }

    private String decodeText(byte[] bytes, String charsetName) {
        Charset charset = charsetName == null ? StandardCharsets.UTF_8 : Charset.forName(charsetName);
        try {
            return charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException exception) {
            throw new IllegalArgumentException("raw bytes are not valid " + charset.name() + " text", exception);
        }
    }

    private String applyOne(String value, String specification) {
        String operation = operation(specification).toLowerCase(Locale.ROOT);
        String argument = argument(specification);
        return switch (operation) {
            case "trim" -> value.strip();
            case "lowercase", "lower" -> value.toLowerCase(Locale.ROOT);
            case "uppercase", "upper" -> value.toUpperCase(Locale.ROOT);
            case "urldecode" -> URLDecoder.decode(value, StandardCharsets.UTF_8);
            case "urlencode" -> URLEncoder.encode(value, StandardCharsets.UTF_8);
            case "base64decode" -> new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
            case "base64encode" -> Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
            case "base64urldecode" -> new String(decodeBase64Url(value), StandardCharsets.UTF_8);
            case "base64urlencode" -> Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(value.getBytes(StandardCharsets.UTF_8));
            case "hexencode" -> HexFormat.of().formatHex(value.getBytes(StandardCharsets.UTF_8));
            case "md5", "sha1", "sha256", "sha512", "crc32" ->
                    checksum(value.getBytes(StandardCharsets.UTF_8), operation);
            case "totp" -> totp(value, argument);
            case "hmac", "hmacbase64" -> hmac(value.getBytes(StandardCharsets.UTF_8), argument,
                    operation.equals("hmacbase64"));
            case "pkces256" -> Base64.getUrlEncoder().withoutPadding().encodeToString(
                    digest(value.getBytes(StandardCharsets.US_ASCII), "SHA-256"));
            case "jwtheader" -> jwtPart(value, 0);
            case "jwtpayload" -> jwtPart(value, 1);
            case "jwtclaim" -> jwtClaim(value, requiredArgument(operation, argument));
            case "substring" -> substring(value, requiredArgument(operation, argument));
            case "prefix" -> requiredArgument(operation, argument) + value;
            case "suffix" -> value + requiredArgument(operation, argument);
            case "stripprefix" -> value.startsWith(requiredArgument(operation, argument))
                    ? value.substring(argument.length()) : value;
            case "stripsuffix" -> value.endsWith(requiredArgument(operation, argument))
                    ? value.substring(0, value.length() - argument.length()) : value;
            case "replaceregex" -> replaceRegex(value, requiredArgument(operation, argument));
            default -> throw new IllegalArgumentException("unknown transform");
        };
    }

    private String totp(String value, String argument) {
        String[] settings = argument == null ? new String[0] : argument.split(":", -1);
        if (settings.length > 3) {
            throw new IllegalArgumentException("expected totp:DIGITS[:PERIOD[:ALGORITHM]]");
        }
        Integer digits = optionalInteger(settings, 0, "digits");
        Integer period = optionalInteger(settings, 1, "period");
        String algorithm = settings.length < 3 || settings[2].isBlank() ? null : settings[2].strip();
        long now = TotpClockSkew.correct(clockMillis.getAsLong());
        long sendTime = guardTotp ? TotpReplayGuard.sendTime(value, now) : now;
        return Totp.code(value, digits, period, algorithm, sendTime);
    }

    private Integer optionalInteger(String[] settings, int index, String name) {
        if (settings.length <= index || settings[index].isBlank()) return null;
        try {
            return Integer.valueOf(settings[index].strip());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("TOTP " + name + " must be an integer", exception);
        }
    }

    private String substring(String value, String argument) {
        Slice slice = slice(value.length(), argument);
        return value.substring(slice.start(), slice.end());
    }

    private Slice slice(int length, String argument) {
        String[] bounds = argument.split(":", -1);
        if (bounds.length > 2 || bounds[0].isBlank()) {
            throw new IllegalArgumentException("expected substring:START[:END]");
        }
        int start = parseIndex(bounds[0], "start");
        int end = bounds.length == 2 && !bounds[1].isBlank()
                ? parseIndex(bounds[1], "end") : length;
        if (start < 0 || end < start || end > length) {
            throw new IndexOutOfBoundsException(
                    "range " + start + ":" + end + " is outside value length " + length);
        }
        return new Slice(start, end);
    }

    private String replaceRegex(String value, String argument) {
        int separator = argument.indexOf("=>");
        if (separator < 0) {
            throw new IllegalArgumentException("expected replaceRegex:PATTERN=>REPLACEMENT");
        }
        String pattern = argument.substring(0, separator);
        String replacement = argument.substring(separator + 2);
        try {
            return value.replaceAll(pattern, replacement);
        } catch (PatternSyntaxException exception) {
            throw new IllegalArgumentException("invalid regex: " + exception.getDescription(), exception);
        }
    }

    private int parseIndex(String raw, String name) {
        try {
            return Integer.parseInt(raw.strip());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " index is not an integer: " + raw, exception);
        }
    }

    private String requiredArgument(String operation, String argument) {
        if (argument == null) {
            throw new IllegalArgumentException(operation + " requires an argument");
        }
        return argument;
    }

    private static boolean isChecksum(String operation) {
        return operation.equals("md5") || operation.equals("sha1") || operation.equals("sha256")
                || operation.equals("sha512") || operation.equals("crc32");
    }

    private static String checksum(byte[] value, String operation) {
        if (operation.equals("crc32")) {
            CRC32 crc = new CRC32();
            crc.update(value);
            return "%08x".formatted(crc.getValue());
        }
        String algorithm = switch (operation) {
            case "md5" -> "MD5";
            case "sha1" -> "SHA-1";
            case "sha256" -> "SHA-256";
            case "sha512" -> "SHA-512";
            default -> throw new IllegalArgumentException("unknown checksum");
        };
        return HexFormat.of().formatHex(digest(value, algorithm));
    }

    private static byte[] digest(byte[] value, String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm).digest(value);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(algorithm + " is unavailable", impossible);
        }
    }

    private static String hmac(byte[] message, String argument, boolean base64) {
        if (argument == null) throw new IllegalArgumentException("expected hmac:ALG:KEY");
        int separator = argument.indexOf(':');
        if (separator < 0) throw new IllegalArgumentException("expected hmac:ALG:KEY");
        String algorithm = switch (argument.substring(0, separator).strip().toLowerCase(Locale.ROOT)) {
            case "md5" -> "HmacMD5";
            case "sha1" -> "HmacSHA1";
            case "sha256" -> "HmacSHA256";
            case "sha384" -> "HmacSHA384";
            case "sha512" -> "HmacSHA512";
            default -> throw new IllegalArgumentException("HMAC algorithm must be md5, sha1, sha256, sha384, or sha512");
        };
        String key = argument.substring(separator + 1);
        if (key.isEmpty()) throw new IllegalArgumentException("HMAC key must not be empty");
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), algorithm));
            byte[] result = mac.doFinal(message);
            return base64 ? Base64.getEncoder().encodeToString(result) : HexFormat.of().formatHex(result);
        } catch (java.security.GeneralSecurityException impossible) {
            throw new IllegalStateException("HMAC algorithm is unavailable", impossible);
        }
    }

    static byte[] decodeBase64Url(String value) {
        String encoded = value.strip();
        int remainder = encoded.length() % 4;
        if (remainder == 1) throw new IllegalArgumentException("invalid Base64URL value");
        if (remainder > 1) encoded += "=".repeat(4 - remainder);
        return Base64.getUrlDecoder().decode(encoded);
    }

    static String jwtPart(String value, int index) {
        try {
            String token = value.strip();
            String[] parts = token.split("\\.", -1);
            if ((parts.length != 2 && parts.length != 3) || parts[0].isEmpty() || parts[1].isEmpty()) {
                throw new IllegalArgumentException();
            }
            String header = new String(decodeBase64Url(parts[0]), StandardCharsets.UTF_8);
            String payload = new String(decodeBase64Url(parts[1]), StandardCharsets.UTF_8);
            if (JSON.readTree(header) == null || JSON.readTree(payload) == null) {
                throw new IllegalArgumentException();
            }
            return index == 0 ? header : payload;
        } catch (IllegalArgumentException | JsonProcessingException exception) {
            throw new IllegalArgumentException("not a JWT");
        }
    }

    private static String jwtClaim(String value, String path) {
        try {
            JsonNode root = JSON.readTree(jwtPart(value, 1));
            List<JsonNode> matches = JsonPathSelector.select(root, path);
            if (matches.isEmpty()) throw new IllegalArgumentException("claim not found: " + path);
            return JsonPathSelector.comparableText(matches.getFirst());
        } catch (JsonProcessingException impossible) {
            throw new IllegalArgumentException("not a JWT");
        }
    }

    private static String safeSpecification(String specification) {
        String stripped = specification.stripLeading();
        String operation = operationOf(stripped);
        if (!operation.equalsIgnoreCase("hmac") && !operation.equalsIgnoreCase("hmacBase64")) return specification;
        String argument = argumentOf(stripped);
        if (argument == null) return operation;
        int separator = argument.indexOf(':');
        return separator < 0 ? operation + ":" + argument
                : operation + ":" + argument.substring(0, separator) + ":<redacted>";
    }

    private static String operationOf(String specification) {
        int separator = specification.indexOf(':');
        return separator < 0 ? specification : specification.substring(0, separator);
    }

    private static String argumentOf(String specification) {
        int separator = specification.indexOf(':');
        return separator < 0 ? null : specification.substring(separator + 1);
    }

    private String operation(String specification) {
        int separator = specification.indexOf(':');
        return separator < 0 ? specification : specification.substring(0, separator);
    }

    private String argument(String specification) {
        int separator = specification.indexOf(':');
        return separator < 0 ? null : specification.substring(separator + 1);
    }

    private record PipelineValue(String text, byte[] bytes) { }
    private record Slice(int start, int end) { }
    private static final class TransformFailure extends RuntimeException {
        private final PipelineValue value;

        private TransformFailure(PipelineValue value, String message) {
            super(message);
            this.value = value;
        }

        private PipelineValue value() { return value; }
    }
    private static final class ChainValidationFailure extends RuntimeException {
        private ChainValidationFailure(String message) { super(message); }
    }
}
