package dev.nquangit.corestra.http.transform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.http.json.JsonPathSelector;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Applies ordered, persisted transforms to text or raw bytes. Conversion to text is explicit.
 *
 * <p>Supported specifications are {@code trim}, {@code lowercase}, {@code uppercase},
 * {@code urlDecode}, {@code urlEncode}, {@code base64Decode}, {@code base64Encode},
 * {@code base64UrlDecode}, {@code base64UrlEncode}, {@code htmlDecode}, {@code htmlEncode},
 * {@code jsonEscape}, {@code jsonUnescape}, {@code unicodeUnescape}, {@code gunzip},
 * {@code inflate[:raw]}, {@code qrDecode[:all]},
 * {@code substring:START[:END]}, {@code prefix:TEXT}, {@code suffix:TEXT},
 * {@code stripPrefix:TEXT}, {@code stripSuffix:TEXT}, {@code urlOrigin}, {@code urlHost},
 * {@code urlPort}, {@code urlPath}, {@code replaceRegex:PATTERN=>REPLACEMENT}, {@code hexEncode}, and
 * {@code decodeText[:CHARSET]}, checksums, HMAC, PKCE S256, JWT decoding/claims,
 * {@code group:NAME}, and {@code totp[:DIGITS[:PERIOD[:ALGORITHM]]]}. Binary inputs remain bytes until an encoding or decoding
 * operation produces text; the final output must be text for storage in execution variables.</p>
 */
public final class ValueTransformService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern HTML_ENTITY = Pattern.compile(
            "&(#[xX][0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]*);");
    static final int MAX_DECOMPRESSED_BYTES = 16 * 1024 * 1024;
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
     * Applies transforms in declaration order. They see characters: text read from a message (one char per byte,
     * {@link WireText}) is decoded first and the result goes back to that form.
     *
     * @param input source value
     * @param transforms transform specifications
     * @return transformed value or an actionable failure
     */
    public ValueTransformResult apply(String input, List<String> transforms) {
        List<String> chain = transforms == null ? List.of() : transforms;
        if (chain.isEmpty()) return ValueTransformResult.success(Objects.requireNonNull(input, "input"));
        String text = WireText.readable(Objects.requireNonNull(input, "input"));
        // An argument can hold a rendered {{variable}}.
        List<String> readable = chain.stream().map(spec -> spec == null ? "" : WireText.readable(spec)).toList();
        ValueTransformResult result = applyChain(new PipelineValue(text, null, false), readable);
        return !result.success() || text.equals(input) && readable.equals(chain) ? result
                : ValueTransformResult.success(WireText.of(result.value()));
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
        return applyChain(new PipelineValue(null, Objects.requireNonNull(input, "input").clone(), false), transforms);
    }

    /**
     * Checks type transitions for a raw-byte chain without requiring a captured response.
     * Data-dependent checks such as substring bounds or charset validity run during execution.
     *
     * @param transforms ordered transform specifications
     * @return a type error, or empty when the chain explicitly produces text
     */
    public Optional<String> validateBytesChain(List<String> transforms) {
        return validateChain(transforms, PipelineState.RAW);
    }

    /**
     * Checks type transitions for a chain applied to text, such as a non-BODY_RAW extractor,
     * so a chain that leaves raw bytes (for example {@code base64Decode, gunzip}) is rejected.
     *
     * @param transforms ordered transform specifications
     * @return a type error, or empty when the chain ends with text
     */
    public Optional<String> validateTextChain(List<String> transforms) {
        return validateChain(transforms, PipelineState.TEXT);
    }

    private Optional<String> validateChain(List<String> transforms, PipelineState start) {
        List<String> chain = transforms == null ? List.of() : transforms;
        PipelineState state;
        try {
            state = validateBytesSequence(chain, start, 0, new LinkedHashSet<>());
        } catch (ChainValidationFailure failure) {
            return Optional.of(failure.getMessage());
        }
        return state == PipelineState.RAW ? Optional.of(rawResultError()) : Optional.empty();
    }

    private PipelineState validateBytesSequence(List<String> chain, PipelineState state, int depth,
                                                Set<String> activeGroups) {
        for (int index = 0; index < chain.size(); index++) {
            String specification = chain.get(index);
            if (specification == null || specification.isBlank()) continue;
            String stripped = specification.stripLeading();
            if (TransformGroups.isReference(stripped)) {
                String name = TransformGroups.referenceName(stripped);
                try {
                    TransformGroup group = group(name, depth, activeGroups);
                    Set<String> nestedGroups = nestedGroups(activeGroups, name);
                    state = validateBytesSequence(group.transforms(), state, depth + 1, nestedGroups);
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
            if (state == PipelineState.RAW) {
                if (operation.equals("substring") || isDecompress(operation)) continue;
                if (operation.equals("base64encode") || operation.equals("base64urlencode")
                        || operation.equals("hexencode") || operation.equals("decodetext")
                        || operation.equals("qrdecode")
                        || operation.equals("hmac") || operation.equals("hmacbase64")
                        || isChecksum(operation)) {
                    state = PipelineState.TEXT;
                } else {
                    throw new ChainValidationFailure("Transform #" + (index + 1) + ": " + rawTypeError(operation));
                }
            } else if (state == PipelineState.LENIENT && isDecompress(operation)) {
                state = PipelineState.RAW;
            } else if (operation.equals("decodetext")) {
                throw new ChainValidationFailure("Transform #" + (index + 1)
                        + ": decodeText requires raw bytes; current value is text");
            } else if (isDecompress(operation)) {
                throw new ChainValidationFailure("Transform #" + (index + 1) + ": " + operation
                        + " requires raw bytes; current value is text");
            } else if (operation.equals("base64decode") || operation.equals("base64urldecode")) {
                state = PipelineState.LENIENT;
            } else {
                state = PipelineState.TEXT;
            }
        }
        return state;
    }

    private ValueTransformResult applyChain(PipelineValue input, List<String> transforms) {
        List<String> chain = transforms == null ? List.of() : transforms;
        PipelineValue value;
        try {
            value = applySequence(input, chain, 0, new LinkedHashSet<>());
        } catch (TransformFailure failure) {
            boolean secretInput = sendTimeOnlyError(chain).isPresent();
            PipelineValue partial = failure.value();
            String partialText = partial.text() != null ? partial.text()
                    : partial.lenient() ? new String(partial.bytes(), StandardCharsets.UTF_8) : "";
            return ValueTransformResult.failure(secretInput ? "" : partialText,
                    failure.getMessage());
        }
        if (value.bytes() != null) {
            if (value.lenient()) {
                return ValueTransformResult.success(new String(value.bytes(), StandardCharsets.UTF_8));
            }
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
            if (isDecompress(operation)) {
                throw new IllegalArgumentException(operation
                        + " requires raw bytes (BODY_RAW or base64Decode/base64UrlDecode first); the current value is text");
            }
            if (operation.equals("base64decode")) {
                return new PipelineValue(null, Base64.getDecoder().decode(value.text()), true);
            }
            if (operation.equals("base64urldecode")) {
                return new PipelineValue(null, decodeBase64Url(value.text()), true);
            }
            return new PipelineValue(applyOne(value.text(), specification), null, false);
        }
        // base64Decode → qrDecode keeps the image bytes instead of a lossy UTF-8 string
        if (value.lenient() && !isDecompress(operation) && !operation.equals("qrdecode")) {
            return applyOne(new PipelineValue(new String(value.bytes(), StandardCharsets.UTF_8), null, false), specification);
        }
        return switch (operation) {
            case "gunzip" -> new PipelineValue(null, gunzip(value.bytes(), argument(specification)), false);
            case "inflate" -> new PipelineValue(null, inflate(value.bytes(), argument(specification)), false);
            case "base64encode" -> new PipelineValue(Base64.getEncoder().encodeToString(value.bytes()), null, false);
            case "base64urlencode" -> new PipelineValue(
                    Base64.getUrlEncoder().withoutPadding().encodeToString(value.bytes()), null, false);
            case "hexencode" -> new PipelineValue(HexFormat.of().formatHex(value.bytes()), null, false);
            case "hmac", "hmacbase64" -> new PipelineValue(hmac(value.bytes(), argument(specification),
                    operation.equals("hmacbase64")), null, false);
            case "md5", "sha1", "sha256", "sha512", "crc32" ->
                    new PipelineValue(checksum(value.bytes(), operation), null, false);
            case "decodetext" -> new PipelineValue(decodeText(value.bytes(), argument(specification)), null, false);
            case "qrdecode" -> new PipelineValue(qrDecode(value.bytes(), argument(specification)), null, false);
            case "substring" -> {
                Slice slice = slice(value.bytes().length, requiredArgument(operation, argument(specification)));
                yield new PipelineValue(null, Arrays.copyOfRange(value.bytes(), slice.start(), slice.end()), false);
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

    private byte[] gunzip(byte[] bytes, String argument) {
        if (argument != null) throw new IllegalArgumentException("gunzip takes no argument");
        if (bytes.length == 0) throw new IllegalArgumentException("invalid gzip data: empty input");
        try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            return readDecompressed(input);
        } catch (IOException exception) {
            throw new IllegalArgumentException("invalid gzip data: " + exception.getMessage(), exception);
        }
    }

    private byte[] inflate(byte[] bytes, String argument) {
        boolean raw;
        if (argument == null) {
            raw = false;
        } else if (argument.equals("raw")) {
            raw = true;
        } else {
            throw new IllegalArgumentException("expected inflate or inflate:raw");
        }
        if (bytes.length == 0) throw new IllegalArgumentException("invalid deflate data: empty input");
        Inflater inflater = raw ? new Inflater(true) : new Inflater();
        try (InflaterInputStream input = new InflaterInputStream(new ByteArrayInputStream(bytes), inflater)) {
            byte[] output = readDecompressed(input);
            // InflaterInputStream reports EOF instead of failing when the stream needs a preset dictionary.
            if (inflater.needsDictionary()) {
                throw new IllegalArgumentException("zlib stream requires a preset dictionary, which is not supported");
            }
            return output;
        } catch (IOException exception) {
            throw new IllegalArgumentException("invalid deflate data: " + exception.getMessage(), exception);
        } finally {
            inflater.end();
        }
    }

    private byte[] readDecompressed(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() > MAX_DECOMPRESSED_BYTES - count) {
                throw new IllegalArgumentException("decompressed size exceeds 16 MiB limit");
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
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
            case "qrdecode" -> qrDecode(QrCodes.imageBytes(value), argument);
            case "base64urlencode" -> Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(value.getBytes(StandardCharsets.UTF_8));
            case "htmldecode" -> htmlDecode(value);
            case "htmlencode" -> htmlEncode(value);
            case "jsonescape" -> jsonEscape(value);
            case "jsonunescape" -> jsonUnescape(value);
            case "unicodeunescape" -> unicodeUnescape(value);
            case "number", "bool", "json" -> JsonCast.check(operation, value);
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
            case "urlorigin", "urlhost", "urlport", "urlpath" -> urlPart(value, operation);
            case "replaceregex" -> replaceRegex(value, requiredArgument(operation, argument));
            default -> throw new IllegalArgumentException("unknown transform");
        };
    }

    private String htmlDecode(String value) {
        Matcher matcher = HTML_ENTITY.matcher(value);
        StringBuilder decoded = new StringBuilder(value.length());
        while (matcher.find()) {
            String replacement = decodeHtmlEntity(matcher.group(1));
            matcher.appendReplacement(decoded, Matcher.quoteReplacement(
                    replacement == null ? matcher.group() : replacement));
        }
        matcher.appendTail(decoded);
        return decoded.toString();
    }

    private String decodeHtmlEntity(String entity) {
        return switch (entity) {
            case "amp" -> "&";
            case "lt" -> "<";
            case "gt" -> ">";
            case "quot" -> "\"";
            case "apos" -> "'";
            case "nbsp" -> "\u00a0";
            default -> entity.charAt(0) == '#' ? decodeNumericHtmlEntity(entity) : null;
        };
    }

    private String decodeNumericHtmlEntity(String entity) {
        boolean hex = entity.length() > 1 && (entity.charAt(1) == 'x' || entity.charAt(1) == 'X');
        int codePoint;
        try {
            codePoint = Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10);
        } catch (NumberFormatException overflow) {
            return "�";
        }
        // HTML5 numeric character reference rules: NUL, surrogates and out-of-range values become U+FFFD.
        if (codePoint == 0 || !Character.isValidCodePoint(codePoint)
                || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
            return "�";
        }
        if (codePoint >= 0x80 && codePoint <= 0x9F) {
            // C1 controls are remapped through windows-1252; its five undefined bytes keep their code point.
            String mapped = new String(new byte[]{(byte) codePoint}, Charset.forName("windows-1252"));
            if (!mapped.equals("�")) return mapped;
        }
        return new String(Character.toChars(codePoint));
    }

    private String htmlEncode(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private String jsonEscape(String value) {
        try {
            String quoted = JSON.writeValueAsString(value);
            return quoted.substring(1, quoted.length() - 1);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException("could not encode JSON string", impossible);
        }
    }

    private String jsonUnescape(String value) {
        String decoded;
        try {
            decoded = JSON.readerFor(String.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue("\"" + value + "\"");
        } catch (JsonProcessingException exception) {
            // Fixed message: Jackson's text can quote the (possibly secret) input.
            throw new IllegalArgumentException("invalid JSON string escape");
        }
        for (int index = 0; index < decoded.length(); index++) {
            char current = decoded.charAt(index);
            if (Character.isHighSurrogate(current) && index + 1 < decoded.length()
                    && Character.isLowSurrogate(decoded.charAt(index + 1))) {
                index++;
            } else if (Character.isSurrogate(current)) {
                throw new IllegalArgumentException("invalid JSON string escape: unpaired surrogate");
            }
        }
        return decoded;
    }

    private String unicodeUnescape(String value) {
        StringBuilder decoded = new StringBuilder(value.length());
        ByteArrayOutputStream byteRun = new ByteArrayOutputStream();
        int index = 0;
        while (index < value.length()) {
            char current = value.charAt(index);
            if (current == '\\' && isHex(value, index + 2, 2) && value.charAt(index + 1) == 'x') {
                byteRun.write(Integer.parseInt(value.substring(index + 2, index + 4), 16));
                index += 4;
                continue;
            }
            flushByteRun(decoded, byteRun);
            if (current == '\\' && index + 1 < value.length() && value.charAt(index + 1) == '\\') {
                decoded.append("\\\\");
                index += 2;
            } else if (current == '\\' && isHex(value, index + 2, 4) && value.charAt(index + 1) == 'u') {
                decoded.append((char) Integer.parseInt(value.substring(index + 2, index + 6), 16));
                index += 6;
            } else {
                decoded.append(current);
                index++;
            }
        }
        flushByteRun(decoded, byteRun);
        return decoded.toString();
    }

    private static boolean isHex(String value, int start, int length) {
        if (start + length > value.length()) return false;
        for (int index = start; index < start + length; index++) {
            if (Character.digit(value.charAt(index), 16) < 0) return false;
        }
        return true;
    }

    /** Decodes a run of consecutive \xHH bytes as UTF-8, or as Latin-1 per byte when it is not valid UTF-8. */
    private static void flushByteRun(StringBuilder decoded, ByteArrayOutputStream byteRun) {
        if (byteRun.size() == 0) return;
        byte[] bytes = byteRun.toByteArray();
        byteRun.reset();
        try {
            decoded.append(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)));
        } catch (CharacterCodingException notUtf8) {
            decoded.append(new String(bytes, StandardCharsets.ISO_8859_1));
        }
    }

    private String totp(String value, String argument) {
        String[] settings = argument == null ? new String[0] : argument.split(":", -1);
        if (settings.length > 3) {
            throw new IllegalArgumentException("expected totp:DIGITS[:PERIOD[:ALGORITHM]]");
        }
        Integer digits = optionalInteger(settings, 0, "digits");
        Integer period = optionalInteger(settings, 1, "period");
        String algorithm = settings.length < 3 || settings[2].isBlank() ? null : settings[2].strip();
        long now = clockMillis.getAsLong();
        long sendTime = guardTotp ? TotpReplayGuard.sendTime(value, now) : now;
        return Totp.code(value, digits, period, algorithm, sendTime);
    }

    private String qrDecode(byte[] image, String argument) {
        if (argument == null) return QrCodes.decode(image, false).getFirst();
        if (argument.equalsIgnoreCase("all")) return String.join("\n", QrCodes.decode(image, true));
        throw new IllegalArgumentException("expected qrDecode or qrDecode:all");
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

    private String urlPart(String value, String operation) {
        URI uri;
        try {
            uri = URI.create(value.strip());
        } catch (IllegalArgumentException ignored) {
            throw new IllegalArgumentException("expected an absolute http(s) URL with a host");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if ((!scheme.equals("http") && !scheme.equals("https")) || host == null) {
            throw new IllegalArgumentException("expected an absolute http(s) URL with a host");
        }
        int defaultPort = scheme.equals("http") ? 80 : 443;
        int port = uri.getPort();
        return switch (operation) {
            case "urlorigin" -> scheme + "://" + host
                    + (port >= 0 && port != defaultPort ? ":" + port : "");
            case "urlhost" -> host;
            case "urlport" -> Integer.toString(port >= 0 ? port : defaultPort);
            case "urlpath" -> (uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            default -> throw new IllegalArgumentException("unknown URL part transform");
        };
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

    private static boolean isDecompress(String operation) {
        return operation.equals("gunzip") || operation.equals("inflate");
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

    private record PipelineValue(String text, byte[] bytes, boolean lenient) { }
    private enum PipelineState { TEXT, RAW, LENIENT }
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
