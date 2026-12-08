package dev.nquangit.corestra.http.inject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/** Configuration used to sign an HTTP request with AWS Signature Version 4. */
public record AwsSigV4Config(
        String accessKey,
        String secretKey,
        String sessionToken,
        String region,
        String service,
        List<String> signedHeaders,
        boolean unsignedPayload,
        boolean contentSha256Header) {

    /** Creates an immutable signing configuration. */
    public AwsSigV4Config {
        Objects.requireNonNull(accessKey, "accessKey");
        Objects.requireNonNull(secretKey, "secretKey");
        Objects.requireNonNull(sessionToken, "sessionToken");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(service, "service");
        signedHeaders = List.copyOf(Objects.requireNonNull(signedHeaders, "signedHeaders"));
    }

    /** Parses one {@code key=value} setting per line. */
    public static AwsSigV4Config parse(String text) {
        Objects.requireNonNull(text, "text");
        Map<String, String> values = new HashMap<>();
        String[] lines = text.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 0) {
                throw new IllegalArgumentException("AWS SigV4 config line " + (index + 1)
                        + " is not key=value");
            }
            String key = line.substring(0, equals).strip();
            if (!knownKey(key)) {
                throw new IllegalArgumentException("AWS SigV4 config line " + (index + 1)
                        + " has an unknown key");
            }
            values.put(key, line.substring(equals + 1).strip());
        }

        String accessKey = required(values, "accessKey");
        String secretKey = required(values, "secretKey");
        String region = required(values, "region");
        String service = required(values, "service");
        String sessionToken = values.getOrDefault("sessionToken", "");
        List<String> signedHeaders = parseSignedHeaders(values.getOrDefault("signedHeaders", ""));

        String payload = values.getOrDefault("payload", "signed");
        boolean unsignedPayload;
        if (payload.equals("signed")) {
            unsignedPayload = false;
        } else if (payload.equals("unsigned")) {
            unsignedPayload = true;
        } else {
            throw new IllegalArgumentException("AWS SigV4 config: payload must be signed or unsigned");
        }

        boolean contentSha256Header = service.equalsIgnoreCase("s3");
        if (values.containsKey("contentSha256")) {
            String contentSha256 = values.get("contentSha256");
            if (contentSha256.equals("true")) {
                contentSha256Header = true;
            } else if (contentSha256.equals("false")) {
                contentSha256Header = false;
            } else {
                throw new IllegalArgumentException("AWS SigV4 config: contentSha256 must be true or false");
            }
        }

        return new AwsSigV4Config(accessKey, secretKey, sessionToken, region, service,
                signedHeaders, unsignedPayload, contentSha256Header);
    }

    /** Formats every setting as canonical text accepted by {@link #parse(String)}. */
    public String format() {
        return "accessKey=" + accessKey + '\n'
                + "secretKey=" + secretKey + '\n'
                + "sessionToken=" + sessionToken + '\n'
                + "region=" + region + '\n'
                + "service=" + service + '\n'
                + "signedHeaders=" + (signedHeaders.isEmpty() ? "all" : String.join(";", signedHeaders)) + '\n'
                + "payload=" + (unsignedPayload ? "unsigned" : "signed") + '\n'
                + "contentSha256=" + contentSha256Header + '\n';
    }

    /** Returns whether this configuration targets Amazon S3. */
    public boolean s3() {
        return service.equalsIgnoreCase("s3");
    }

    /** Omits credential secrets from diagnostic output. */
    @Override
    public String toString() {
        return "AwsSigV4Config[accessKey=" + accessKey
                + ", secretKey=***, sessionToken=***, region=" + region
                + ", service=" + service + ", signedHeaders=" + signedHeaders
                + ", unsignedPayload=" + unsignedPayload
                + ", contentSha256Header=" + contentSha256Header + ']';
    }

    private static boolean knownKey(String key) {
        return switch (key) {
            case "accessKey", "secretKey", "sessionToken", "region", "service",
                    "signedHeaders", "payload", "contentSha256" -> true;
            default -> false;
        };
    }

    private static String required(Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("AWS SigV4 config: missing " + key);
        }
        return value;
    }

    private static List<String> parseSignedHeaders(String text) {
        if (text.isBlank() || text.equalsIgnoreCase("all")) {
            return List.of();
        }
        TreeSet<String> names = new TreeSet<>();
        for (String name : text.split("[;,]")) {
            String normalized = name.strip().toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                names.add(normalized);
            }
        }
        return new ArrayList<>(names);
    }
}
