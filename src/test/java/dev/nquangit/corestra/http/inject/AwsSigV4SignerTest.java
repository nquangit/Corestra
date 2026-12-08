package dev.nquangit.corestra.http.inject;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class AwsSigV4SignerTest {

    static final String SECRET = "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY";
    static final Clock SUITE_CLOCK = Clock.fixed(Instant.parse("2015-08-30T12:36:00Z"), ZoneOffset.UTC);
    static final String EMPTY_HASH = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    /*
     * Official AWS SigV4 test suite, copied unchanged from awslabs/aws-c-auth
     * tests/aws-signing-test-suite/v4 (Apache-2.0), see src/test/resources/fixtures/aws-sigv4/README.md.
     * All use AKIDEXAMPLE, region us-east-1, service "service", 20150830T123600Z. The "*-unnormalized"
     * vectors (S3-style paths), get-header-value-multiline (obs-fold, never produced by Burp header lines)
     * and post-sts-header-after (token added after signing) are not included.
     */
    static final List<String> VECTORS = List.of(
            "get-header-key-duplicate", "get-header-value-order", "get-header-value-trim",
            "get-relative-normalized", "get-relative-relative-normalized", "get-slash-dot-slash-normalized",
            "get-slash-normalized", "get-slash-pointless-dot-normalized", "get-slashes-normalized",
            "get-space-normalized", "get-unreserved", "get-utf8", "get-vanilla-empty-query-key",
            "get-vanilla-query-order-encoded", "get-vanilla-query-order-key-case", "get-vanilla-query-unreserved",
            "get-vanilla-query", "get-vanilla-utf8-query", "get-vanilla-with-session-token", "get-vanilla",
            "post-header-key-case", "post-header-key-sort", "post-header-value-case", "post-sts-header-before",
            "post-vanilla-empty-query-value", "post-vanilla-query", "post-vanilla",
            "post-x-www-form-urlencoded-parameters", "post-x-www-form-urlencoded");

    static Stream<String> vectors() {
        return VECTORS.stream();
    }

    @ParameterizedTest
    @MethodSource("vectors")
    void officialSuiteVector(String name) throws IOException {
        JsonNode context = new ObjectMapper().readTree(fixture(name, "context.json"));
        String[] lines = fixture(name, "request.txt").split("\n", -1);
        List<String> headers = new ArrayList<>();
        int index = 1;
        for (; index < lines.length && !lines[index].isEmpty(); index++) headers.add(lines[index]);
        String body = index + 1 < lines.length ? String.join("\n", Arrays.copyOfRange(lines, index + 1, lines.length)) : "";
        String expectedCanonical = fixture(name, "header-canonical-request.txt");
        String[] canonicalLines = expectedCanonical.split("\n", -1);
        String signedHeaderLine = canonicalLines[canonicalLines.length - 2];
        boolean hasContentLength = headers.stream().anyMatch(h -> h.toLowerCase(Locale.ROOT).startsWith("content-length:"));
        // "all" excludes Content-Length (Burp rewrites it), so vectors that sign it name their headers explicitly.
        String policy = hasContentLength ? Arrays.stream(signedHeaderLine.split(";"))
                .filter(h -> !Set.of("host", "x-amz-date", "x-amz-security-token", "x-amz-content-sha256").contains(h))
                .collect(Collectors.joining(";")) : "all";
        JsonNode credentials = context.get("credentials");
        String config = "accessKey=" + credentials.get("access_key_id").asText() + "\n"
                + "secretKey=" + credentials.get("secret_access_key").asText() + "\n"
                + (credentials.has("token") ? "sessionToken=" + credentials.get("token").asText() + "\n" : "")
                + "region=" + context.get("region").asText() + "\n"
                + "service=" + context.get("service").asText() + "\n"
                + "signedHeaders=" + policy + "\n"
                + "contentSha256=" + context.get("sign_body").asBoolean() + "\n";
        Clock clock = Clock.fixed(Instant.parse(context.get("timestamp").asText()), ZoneOffset.UTC);

        AwsSigV4Signer.Result result = new AwsSigV4Signer(clock)
                .sign(lines[0], headers, body, "", AwsSigV4Config.parse(config));

        assertEquals(expectedCanonical, result.canonicalRequest(), name + " canonical request");
        Set<String> expectedHeaders = normalized(Arrays.stream(fixture(name, "header-signed-request.txt").split("\n"))
                .skip(1).takeWhile(line -> !line.isEmpty()).toList());
        assertEquals(expectedHeaders, normalized(result.headers()), name + " signed headers");
    }

    @Test
    void vanillaAuthorizationMatchesPublishedSignature() {
        AwsSigV4Signer.Result result = sign("GET / HTTP/1.1", List.of("Host: example.amazonaws.com"), "", base());
        assertEquals("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, "
                + "SignedHeaders=host;x-amz-date, "
                + "Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31", result.authorization());
        assertEquals(List.of("Host: example.amazonaws.com", "X-Amz-Date: 20150830T123600Z",
                "Authorization: " + result.authorization()), result.headers());
    }

    @Test
    void sessionTokenIsSentAndSigned() {
        AwsSigV4Signer.Result result = sign("GET / HTTP/1.1", List.of("Host: example.amazonaws.com"), "",
                base() + "sessionToken=TOKEN-123\n");
        assertTrue(result.headers().contains("X-Amz-Security-Token: TOKEN-123"));
        assertTrue(result.authorization().contains("SignedHeaders=host;x-amz-date;x-amz-security-token,"));
    }

    @Test
    void replacesExistingSigningHeadersInsteadOfDuplicatingAndResigningIsStable() {
        List<String> stale = List.of("Host: example.amazonaws.com", "authorization: AWS4-HMAC-SHA256 old",
                "X-AMZ-DATE: 19990101T000000Z", "x-amz-security-token: old", "X-Amz-Content-Sha256: old");
        String config = base() + "sessionToken=T\ncontentSha256=true\n";
        AwsSigV4Signer.Result first = sign("GET / HTTP/1.1", stale, "", config);
        for (String name : List.of("authorization", "x-amz-date", "x-amz-security-token", "x-amz-content-sha256")) {
            assertEquals(1, first.headers().stream().filter(h -> h.toLowerCase(Locale.ROOT).startsWith(name + ":")).count(), name);
        }
        AwsSigV4Signer.Result again = sign("GET / HTTP/1.1", first.headers(), "", config);
        assertEquals(first.headers(), again.headers());
    }

    @Test
    void headerValuesAreTrimmedCollapsedAndDuplicatesJoined() {
        AwsSigV4Signer.Result result = sign("GET / HTTP/1.1", List.of("Host: example.amazonaws.com",
                "X-Custom:   a   b \t c  ", "x-custom: second"), "", base());
        assertTrue(result.canonicalRequest().contains("\nx-custom:a b c,second\n"), result.canonicalRequest());
        assertTrue(result.authorization().contains("SignedHeaders=host;x-amz-date;x-custom,"));
    }

    @Test
    void allPolicySkipsVolatileHeadersAndListPolicySignsOnlyNamedHeaders() {
        List<String> headers = List.of("Host: h", "User-Agent: burp", "Content-Length: 3", "Connection: close",
                "X-Corestra-User: alice", "Content-Type: text/plain", "X-Api-Key: k");
        assertTrue(sign("POST / HTTP/1.1", headers, "abc", base()).authorization()
                .contains("SignedHeaders=content-type;host;x-amz-date;x-api-key,"));
        assertTrue(sign("POST / HTTP/1.1", headers, "abc", base() + "signedHeaders=X-Api-Key; content-length\n")
                .authorization().contains("SignedHeaders=content-length;host;x-amz-date;x-api-key,"));
    }

    @Test
    void signedContentLengthIsTheRealBodyLengthNotTheStaleCapturedHeader() {
        AwsSigV4Signer.Result result = sign("POST / HTTP/1.1", List.of("Host: h", "Content-Length: 99"), "abcé",
                base() + "signedHeaders=content-length\n");
        assertTrue(result.canonicalRequest().contains("\ncontent-length:4\n"), result.canonicalRequest());
        assertTrue(result.headers().contains("Content-Length: 4"), result.headers().toString());
    }

    @Test
    void queryIsDecodedReencodedAndSortedByNameThenValue() {
        AwsSigV4Signer.Result result = sign("GET /?b=2&a=1&a=0&c&d=&e=%7E+x%2f&f=a b&g=%zz HTTP/1.1",
                List.of("Host: h"), "", base());
        assertEquals("a=0&a=1&b=2&c=&d=&e=~%2Bx%2F&f=a%20b&g=%25zz", result.canonicalRequest().split("\n")[2]);
    }

    @Test
    void emptyBodyUsesEmptyStringHash() {
        AwsSigV4Signer.Result result = sign("POST /x HTTP/1.1", List.of("Host: h"), "", base() + "contentSha256=true\n");
        assertTrue(result.canonicalRequest().endsWith("\n" + EMPTY_HASH));
        assertTrue(result.headers().contains("X-Amz-Content-Sha256: " + EMPTY_HASH));
    }

    @Test
    void nonS3PathIsNormalizedAndEncodedAgainWhileS3KeepsSingleEncoding() {
        assertEquals("/a%2520b/c", sign("GET /x/../a%20b/./c HTTP/1.1", List.of("Host: h"), "", base())
                .canonicalRequest().split("\n")[1]);
        AwsSigV4Signer.Result s3 = sign("PUT /bucket/a%20b/./c~d HTTP/1.1", List.of("Host: h"), "data",
                base().replace("service=service", "service=s3") + "payload=unsigned\n");
        String[] canonical = s3.canonicalRequest().split("\n");
        assertEquals("/bucket/a%20b/./c~d", canonical[1]);
        assertEquals("UNSIGNED-PAYLOAD", canonical[canonical.length - 1]);
        assertTrue(s3.headers().contains("X-Amz-Content-Sha256: UNSIGNED-PAYLOAD"), "s3 sends the payload header by default");
    }

    @Test
    void defaultAuthorityIsSignedWhenTheRequestHasNoHostHeader() {
        AwsSigV4Signer.Result result = new AwsSigV4Signer(SUITE_CLOCK)
                .sign("GET / HTTP/1.1", List.of(), "", "example.amazonaws.com", AwsSigV4Config.parse(base()));
        assertTrue(result.authorization().endsWith("5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31"));
        assertTrue(result.headers().stream().noneMatch(h -> h.toLowerCase(Locale.ROOT).startsWith("host:")));
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () -> new AwsSigV4Signer(SUITE_CLOCK)
                .sign("GET / HTTP/1.1", List.of(), "", "", AwsSigV4Config.parse(base())));
        assertFalse(missing.getMessage().contains(SECRET));
    }

    @Test
    void configRoundTripsAndAppliesDefaults() {
        AwsSigV4Config config = AwsSigV4Config.parse("# comment\n\n accessKey = AK \nsecretKey=s=e/c+\nregion=eu-west-1\nservice=s3\n");
        assertEquals("s=e/c+", config.secretKey());
        assertEquals(List.of(), config.signedHeaders());
        assertFalse(config.unsignedPayload());
        assertTrue(config.contentSha256Header());
        assertEquals(config, AwsSigV4Config.parse(config.format()));
        assertFalse(AwsSigV4Config.parse(base()).contentSha256Header());
    }

    @Test
    void secretsNeverAppearInErrorsOrToString() {
        String token = "TOKEN-SECRET-999";
        String config = base() + "sessionToken=" + token + "\n";
        AwsSigV4Config parsed = AwsSigV4Config.parse(config);
        assertFalse(parsed.toString().contains(SECRET));
        assertFalse(parsed.toString().contains(token));
        for (String broken : List.of(
                config + SECRET + "\n",                          // a pasted secret without key=
                config + SECRET + "=x\n",                        // unknown key that is a secret
                config.replace("region=us-east-1\n", ""),       // missing required field
                config + "payload=" + SECRET + "\n",            // bad enum value
                config + "contentSha256=" + token + "\n")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> AwsSigV4Config.parse(broken));
            assertFalse(error.getMessage().contains(SECRET), error.getMessage());
            assertFalse(error.getMessage().contains(token), error.getMessage());
        }
    }

    static String base() {
        return "accessKey=AKIDEXAMPLE\nsecretKey=" + SECRET + "\nregion=us-east-1\nservice=service\n";
    }

    static AwsSigV4Signer.Result sign(String requestLine, List<String> headers, String body, String config) {
        return new AwsSigV4Signer(SUITE_CLOCK).sign(requestLine, headers, body, "", AwsSigV4Config.parse(config));
    }

    private static Set<String> normalized(List<String> headers) {
        return headers.stream().map(h -> {
            int colon = h.indexOf(':');
            return h.substring(0, colon).trim().toLowerCase(Locale.ROOT) + ":" + h.substring(colon + 1).strip();
        }).collect(Collectors.toCollection(TreeSet::new));
    }

    private static String fixture(String vector, String file) throws IOException {
        try (InputStream in = AwsSigV4SignerTest.class.getResourceAsStream("/fixtures/aws-sigv4/" + vector + "/" + file)) {
            assertNotNull(in, vector + "/" + file);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
