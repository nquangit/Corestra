package dev.nquangit.corestra.http.inject;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/** Signs raw HTTP request parts with AWS Signature Version 4 using JDK cryptography. */
public final class AwsSigV4Signer {

    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter
            .ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE = DateTimeFormatter
            .ofPattern("yyyyMMdd", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final Set<String> REPLACED_HEADERS = Set.of(
            "authorization", "x-amz-date", "x-amz-security-token", "x-amz-content-sha256");
    private static final Set<String> ALL_POLICY_EXCLUSIONS = Set.of(
            "authorization", "user-agent", "expect", "content-length", "connection",
            "x-amzn-trace-id", "x-corestra-user");
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    // Burp turns Strings into bytes with its own configurable encoding; bootstrap installs that conversion.
    private static volatile Function<String, byte[]> burpEncoding;

    private final Clock clock;

    /**
     * Installs Burp's String-to-bytes conversion (Montoya {@code ByteArray.byteArray(text).getBytes()}) so the
     * path, query, headers and payload are hashed exactly as Burp will send them. Without it, or when it fails
     * outside Burp, a String is read as Latin-1 bytes (Burp's byte-per-char form) or UTF-8 when it holds wider chars.
     */
    public static void useBurpEncoding(Function<String, byte[]> encoding) {
        burpEncoding = encoding;
    }

    /** Creates a signer whose timestamps come from {@code clock}. */
    public AwsSigV4Signer(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Signs a request and returns its replacement signing headers and canonical forms.
     *
     * @param requestLine request method, target, and optional HTTP version
     * @param headers original header lines
     * @param body raw request body
     * @param defaultAuthority authority used only when no Host header exists
     * @param config signing credentials and policy
     * @return signed headers and signature intermediates
     */
    public Result sign(String requestLine, List<String> headers, String body,
                       String defaultAuthority, AwsSigV4Config config) {
        Objects.requireNonNull(requestLine, "requestLine");
        Objects.requireNonNull(headers, "headers");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(config, "config");

        RequestTarget request = parseRequestLine(requestLine);
        int queryStart = request.target().indexOf('?');
        String rawPath = queryStart < 0 ? request.target() : request.target().substring(0, queryStart);
        String rawQuery = queryStart < 0 ? "" : request.target().substring(queryStart + 1);
        String canonicalUri = config.s3() ? canonicalS3Path(rawPath) : canonicalPath(rawPath);
        String canonicalQuery = canonicalQuery(rawQuery);
        String payloadHash = config.unsignedPayload()
                ? "UNSIGNED-PAYLOAD" : hex(sha256(wireBytes(body)));

        List<String> outputHeaders = new ArrayList<>();
        for (String header : headers) {
            if (!REPLACED_HEADERS.contains(headerName(header))) {
                outputHeaders.add(header);
            }
        }

        Instant now = clock.instant();
        String amzDate = AMZ_DATE.format(now);
        String date = DATE.format(now);
        outputHeaders.add("X-Amz-Date: " + amzDate);
        boolean sendToken = !config.sessionToken().isBlank();
        if (sendToken) {
            outputHeaders.add("X-Amz-Security-Token: " + config.sessionToken());
        }
        if (config.contentSha256Header()) {
            outputHeaders.add("X-Amz-Content-Sha256: " + payloadHash);
        }

        if (outputHeaders.removeIf(header -> headerName(header).equals("content-length"))) {
            // Burp recomputes Content-Length from the final body, so sign (and send) that value, not a stale one.
            outputHeaders.add(outputHeaders.indexOf("X-Amz-Date: " + amzDate),
                    "Content-Length: " + wireBytes(body).length);
        }
        Map<String, List<String>> valuesByName = headerValues(outputHeaders);
        if (!valuesByName.containsKey("host")) {
            if (defaultAuthority == null || defaultAuthority.isBlank()) {
                throw new IllegalArgumentException("AWS SigV4 needs a Host header");
            }
            valuesByName.put("host", List.of(defaultAuthority));
        }

        TreeSet<String> signedNames = new TreeSet<>();
        if (config.signedHeaders().isEmpty()) {
            for (String name : valuesByName.keySet()) {
                if (!ALL_POLICY_EXCLUSIONS.contains(name)) {
                    signedNames.add(name);
                }
            }
        } else {
            for (String name : config.signedHeaders()) {
                if (valuesByName.containsKey(name)) {
                    signedNames.add(name);
                }
            }
        }
        signedNames.add("host");
        signedNames.add("x-amz-date");
        if (sendToken) {
            signedNames.add("x-amz-security-token");
        }
        if (config.contentSha256Header()) {
            signedNames.add("x-amz-content-sha256");
        }

        StringBuilder canonicalHeaders = new StringBuilder();
        for (String name : signedNames) {
            List<String> values = valuesByName.get(name);
            canonicalHeaders.append(name).append(':');
            for (int index = 0; index < values.size(); index++) {
                if (index > 0) {
                    canonicalHeaders.append(',');
                }
                canonicalHeaders.append(normalizeHeaderValue(values.get(index)));
            }
            canonicalHeaders.append('\n');
        }
        String signedHeaderNames = String.join(";", signedNames);
        String canonicalRequest = request.method() + '\n' + canonicalUri + '\n' + canonicalQuery + '\n'
                + canonicalHeaders + '\n' + signedHeaderNames + '\n' + payloadHash;
        String scope = date + '/' + config.region() + '/' + config.service() + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + '\n' + scope + '\n'
                + hex(sha256(wireBytes(canonicalRequest)));
        byte[] signingKey = hmac(utf8("AWS4" + config.secretKey()), date);
        signingKey = hmac(signingKey, config.region());
        signingKey = hmac(signingKey, config.service());
        signingKey = hmac(signingKey, "aws4_request");
        String signature = hex(hmac(signingKey, stringToSign));
        String authorization = "AWS4-HMAC-SHA256 Credential=" + config.accessKey() + '/' + scope
                + ", SignedHeaders=" + signedHeaderNames + ", Signature=" + signature;
        outputHeaders.add("Authorization: " + authorization);
        return new Result(outputHeaders, canonicalRequest, stringToSign, authorization);
    }

    /** The signed headers and deterministic signature intermediates. */
    public record Result(List<String> headers, String canonicalRequest,
                         String stringToSign, String authorization) {

        /** Creates an immutable signing result. */
        public Result {
            headers = List.copyOf(headers);
            Objects.requireNonNull(canonicalRequest, "canonicalRequest");
            Objects.requireNonNull(stringToSign, "stringToSign");
            Objects.requireNonNull(authorization, "authorization");
        }

        /** Omits all header values and signature intermediates from diagnostic output. */
        @Override
        public String toString() {
            List<String> names = headers.stream().map(AwsSigV4Signer::headerName).toList();
            return "Result[headers=" + names
                    + ", canonicalRequest=***, stringToSign=***, authorization=***]";
        }
    }

    private static RequestTarget parseRequestLine(String requestLine) {
        int firstSpace = requestLine.indexOf(' ');
        if (firstSpace <= 0 || firstSpace == requestLine.length() - 1) {
            throw new IllegalArgumentException("AWS SigV4 request line is invalid");
        }
        String method = requestLine.substring(0, firstSpace);
        String remainder = requestLine.substring(firstSpace + 1);
        int lastSpace = remainder.lastIndexOf(' ');
        String target = lastSpace < 0 ? remainder : remainder.substring(0, lastSpace);
        if (target.isEmpty()) {
            throw new IllegalArgumentException("AWS SigV4 request line is invalid");
        }
        return new RequestTarget(method, target);
    }

    private static String canonicalPath(String rawPath) {
        if (rawPath.isEmpty()) {
            return "/";
        }
        boolean trailingSlash = rawPath.endsWith("/") || rawPath.endsWith("/.") || rawPath.endsWith("/..");
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : rawPath.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                if (!segments.isEmpty()) {
                    segments.removeLast();
                }
            } else {
                segments.addLast(segment);
            }
        }
        if (segments.isEmpty()) {
            return "/";
        }
        StringBuilder result = new StringBuilder();
        for (String segment : segments) {
            result.append('/').append(percentEncode(wireBytes(segment)));
        }
        if (trailingSlash) {
            result.append('/');
        }
        return result.toString();
    }

    private static String canonicalS3Path(String rawPath) {
        if (rawPath.isEmpty()) {
            return "/";
        }
        String[] segments = rawPath.split("/", -1);
        StringBuilder result = new StringBuilder();
        for (int index = 0; index < segments.length; index++) {
            if (index > 0) {
                result.append('/');
            }
            result.append(percentEncode(percentDecode(segments[index])));
        }
        return result.toString();
    }

    private static String canonicalQuery(String rawQuery) {
        if (rawQuery.isEmpty()) {
            return "";
        }
        List<QueryPart> parts = new ArrayList<>();
        for (String piece : rawQuery.split("&", -1)) {
            if (piece.isEmpty()) {
                continue;
            }
            int equals = piece.indexOf('=');
            String name = equals < 0 ? piece : piece.substring(0, equals);
            String value = equals < 0 ? "" : piece.substring(equals + 1);
            parts.add(new QueryPart(percentEncode(percentDecode(name)),
                    percentEncode(percentDecode(value))));
        }
        parts.sort((left, right) -> {
            int byName = left.name().compareTo(right.name());
            return byName != 0 ? byName : left.value().compareTo(right.value());
        });
        StringBuilder result = new StringBuilder();
        for (QueryPart part : parts) {
            if (!result.isEmpty()) {
                result.append('&');
            }
            result.append(part.name()).append('=').append(part.value());
        }
        return result.toString();
    }

    private static Map<String, List<String>> headerValues(List<String> headers) {
        Map<String, List<String>> result = new HashMap<>();
        for (String header : headers) {
            int colon = header.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String name = header.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            if (!name.isEmpty()) {
                result.computeIfAbsent(name, ignored -> new ArrayList<>())
                        .add(header.substring(colon + 1));
            }
        }
        return result;
    }

    private static String headerName(String header) {
        int colon = header.indexOf(':');
        return colon < 0 ? "" : header.substring(0, colon).strip().toLowerCase(Locale.ROOT);
    }

    private static String normalizeHeaderValue(String value) {
        return value.strip().replaceAll("\\s+", " ");
    }

    private static byte[] percentDecode(String text) {
        byte[] source = wireBytes(text);
        byte[] decoded = new byte[source.length];
        int size = 0;
        for (int index = 0; index < source.length; index++) {
            int current = source[index] & 0xff;
            if (current == '%' && index + 2 < source.length) {
                int high = hexDigit(source[index + 1]);
                int low = hexDigit(source[index + 2]);
                if (high >= 0 && low >= 0) {
                    decoded[size++] = (byte) ((high << 4) | low);
                    index += 2;
                    continue;
                }
            }
            decoded[size++] = source[index];
        }
        byte[] result = new byte[size];
        System.arraycopy(decoded, 0, result, 0, size);
        return result;
    }

    private static int hexDigit(byte value) {
        int character = value & 0xff;
        if (character >= '0' && character <= '9') {
            return character - '0';
        }
        if (character >= 'a' && character <= 'f') {
            return character - 'a' + 10;
        }
        if (character >= 'A' && character <= 'F') {
            return character - 'A' + 10;
        }
        return -1;
    }

    private static String percentEncode(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length);
        for (byte value : bytes) {
            int unsigned = value & 0xff;
            if ((unsigned >= 'A' && unsigned <= 'Z') || (unsigned >= 'a' && unsigned <= 'z')
                    || (unsigned >= '0' && unsigned <= '9') || unsigned == '-'
                    || unsigned == '_' || unsigned == '.' || unsigned == '~') {
                result.append((char) unsigned);
            } else {
                result.append('%').append(HEX[unsigned >>> 4]).append(HEX[unsigned & 0x0f]);
            }
        }
        return result.toString();
    }

    private static byte[] wireBytes(String value) {
        Function<String, byte[]> encoding = burpEncoding;
        if (encoding != null) {
            try {
                return encoding.apply(value);
            } catch (RuntimeException outsideBurp) {
                // Montoya factories are unavailable outside Burp (unit tests); fall back below.
            }
        }
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) > 0xff) {
                return utf8(value);
            }
        }
        return value.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("AWS SigV4 SHA-256 is unavailable", exception);
        }
    }

    private static byte[] hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(utf8(value));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("AWS SigV4 HMAC-SHA256 is unavailable", exception);
        }
    }

    private static String hex(byte[] value) {
        return HexFormat.of().formatHex(value);
    }

    private record RequestTarget(String method, String target) {
    }

    private record QueryPart(String name, String value) {
    }
}
