package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EncodingTransformTest {
    private final ValueTransformService service = new ValueTransformService();

    @Test
    void textTransformsAcceptEmptyInputAndNamesAreCaseInsensitive() {
        for (String operation : List.of(
                "htmlDecode", "htmlEncode", "jsonEscape", "jsonUnescape", "unicodeUnescape")) {
            assertEquals("", success(service.apply("", List.of(operation))));
        }
        assertEquals("&", success(service.apply("&amp;", List.of("HTMLDECODE"))));
    }

    @Test
    void htmlDecodeSupportsKnownEntitiesAndValidUnicodeCodePointsInOnePass() {
        String encoded = "&amp;&lt;&gt;&quot;&apos;&nbsp; &#65; &#x41; &#X1F600; &#128512;";

        assertEquals("&<>\"'\u00a0 A A 😀 😀", success(service.apply(encoded, List.of("htmlDecode"))));
        assertEquals("&foo; &amp &#xZZ; &#1114112; &lt;",
                success(service.apply("&foo; &amp &#xZZ; &#1114112; &amp;lt;", List.of("htmlDecode"))));
        assertEquals("&#55296;", success(service.apply("&#55296;", List.of("htmlDecode"))));
    }

    @Test
    void htmlEncodeEscapesMarkupOnlyAndRoundTrips() {
        String value = "<a href=\"x\">'&'</a>";

        assertEquals("&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;",
                success(service.apply(value, List.of("htmlEncode"))));
        assertEquals("Tiếng Việt", success(service.apply("Tiếng Việt", List.of("htmlEncode"))));
        assertEquals(value, success(service.apply(value, List.of("htmlEncode", "htmlDecode"))));
    }

    @Test
    void jsonEscapesExactlyAndRoundTripsUnicodeAndControlCharacters() {
        assertEquals("a\\\"b\\\\c\\n", success(service.apply("a\"b\\c\n", List.of("jsonEscape"))));
        String value = "quote \" slash \\ newline\n tab\t control \u0001 Tiếng Việt 😀";

        assertEquals(value, success(service.apply(value, List.of("jsonEscape", "jsonUnescape"))));
        assertEquals("😀", success(service.apply("\\uD83D\\uDE00", List.of("jsonUnescape"))));
        assertEquals("café", success(service.apply("café", List.of("jsonUnescape"))));
    }

    @Test
    void jsonUnescapeRejectsMalformedOrTrailingContent() {
        for (String value : List.of("\\q", "\\u12", "\\", "a\"b")) {
            ValueTransformResult result = service.apply(value, List.of("jsonUnescape"));

            assertFalse(result.success());
            assertTrue(result.error().contains("invalid JSON string"), result::error);
        }
    }

    @Test
    void unicodeUnescapeReplacesOnlyCompleteHexEscapes() {
        assertEquals("AB", success(service.apply("A\\x42", List.of("unicodeUnescape"))));
        assertEquals("😀", success(service.apply("\\uD83D\\uDE00", List.of("unicodeUnescape"))));
        assertEquals("é", success(service.apply("é", List.of("unicodeUnescape"))));
        assertEquals("\\u12G4 \\xZ \\n \\",
                success(service.apply("\\u12G4 \\xZ \\n \\", List.of("unicodeUnescape"))));
        // A regex-style single pass leaves the first of two backslashes and decodes from the second.
        assertEquals("\\A", success(service.apply("\\\\u0041", List.of("unicodeUnescape"))));
    }

    @Test
    void gunzipWorksAfterTextBase64AndOnRawBytes() throws IOException {
        String text = "Tiếng Việt 😀";
        byte[] compressed = gzip(text.getBytes(StandardCharsets.UTF_8));

        assertEquals(text, success(service.apply(Base64.getEncoder().encodeToString(compressed),
                List.of("base64Decode", "gunzip", "decodeText"))));
        assertEquals(text, success(service.apply(Base64.getUrlEncoder().withoutPadding().encodeToString(compressed),
                List.of("base64UrlDecode", "gunzip", "decodeText"))));
        assertEquals(text, success(service.applyBytes(compressed, List.of("gunzip", "decodeText"))));
    }

    @Test
    void inflateSupportsZlibAndRawStreams() throws IOException {
        String text = "Tiếng Việt 😀";
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        byte[] zlib = deflate(bytes, false);
        byte[] raw = deflate(bytes, true);

        assertEquals(text, success(service.apply(Base64.getEncoder().encodeToString(zlib),
                List.of("base64Decode", "inflate", "decodeText"))));
        assertEquals(text, success(service.apply(Base64.getUrlEncoder().withoutPadding().encodeToString(raw),
                List.of("base64UrlDecode", "inflate:raw", "decodeText"))));
        assertEquals(text, success(service.applyBytes(zlib, List.of("inflate", "decodeText"))));
        assertEquals(text, success(service.applyBytes(raw, List.of("inflate:raw", "decodeText"))));
    }

    @Test
    void decompressionRejectsWrongFormatsArgumentsCorruptionTruncationAndEmptyInput() throws IOException {
        byte[] content = "content".getBytes(StandardCharsets.UTF_8);
        assertFailureContains(service.applyBytes(gzip(content), List.of("inflate", "decodeText")), "deflate");
        assertFailureContains(service.applyBytes(deflate(content, false), List.of("inflate:raw", "decodeText")),
                "deflate");
        assertFailureContains(service.applyBytes(deflate(content, false), List.of("inflate:bogus")),
                "expected inflate or inflate:raw");
        assertFailureContains(service.applyBytes(new byte[]{1, 2, 3}, List.of("gunzip", "decodeText")), "gzip");
        assertFailureContains(service.applyBytes(new byte[]{1, 2, 3}, List.of("inflate", "decodeText")), "deflate");

        byte[] gzip = gzip(content);
        byte[] zlib = deflate(content, false);
        assertFailureContains(service.applyBytes(java.util.Arrays.copyOf(gzip, gzip.length - 2),
                List.of("gunzip", "decodeText")), "gzip");
        assertFailureContains(service.applyBytes(java.util.Arrays.copyOf(zlib, zlib.length - 2),
                List.of("inflate", "decodeText")), "deflate");
        assertFailureContains(service.applyBytes(new byte[0], List.of("gunzip", "decodeText")), "gzip");
        assertFailureContains(service.applyBytes(new byte[0], List.of("inflate", "decodeText")), "deflate");
    }

    @Test
    void decompressionEnforcesTheSizeLimitAndAllowsExactlyTheLimit() throws IOException {
        byte[] tooLargeGzip = compressedZeros(ValueTransformService.MAX_DECOMPRESSED_BYTES + 1, true);
        byte[] tooLargeDeflate = compressedZeros(ValueTransformService.MAX_DECOMPRESSED_BYTES + 1, false);

        assertFailureContains(service.applyBytes(tooLargeGzip, List.of("gunzip", "md5")), "16 MiB");
        assertFailureContains(service.applyBytes(tooLargeDeflate, List.of("inflate", "md5")), "16 MiB");

        byte[] exactGzip = compressedZeros(ValueTransformService.MAX_DECOMPRESSED_BYTES, true);
        assertEquals(md5OfZeros(ValueTransformService.MAX_DECOMPRESSED_BYTES),
                success(service.applyBytes(exactGzip, List.of("gunzip", "md5"))));
    }

    @Test
    void bytePipelinePreservesLegacyBase64TextAndRequiresExplicitRawConversion() throws IOException {
        byte[] gzip = gzip("  hello  ".getBytes(StandardCharsets.UTF_8));
        String base64 = Base64.getEncoder().encodeToString(gzip);

        assertFailureContains(service.apply(base64, List.of("base64Decode", "gunzip")), "raw bytes");
        assertFailureContains(service.apply("plain", List.of("gunzip")), "requires raw bytes");
        assertFailureContains(service.applyBytes(gzip, List.of("gunzip", "trim")), "raw bytes");
        assertEquals("  hello  ", success(service.apply("ICBoZWxsbyAg", List.of("base64Decode"))));
        assertEquals("HELLO", success(service.apply("ICBoZWxsbyAg",
                List.of("base64Decode", "trim", "uppercase"))));
    }

    @Test
    void validatesRawLenientAndTextTransitions() {
        assertTrue(service.validateBytesChain(List.of("gunzip", "decodeText")).isEmpty());
        assertTrue(service.validateBytesChain(List.of("gunzip")).orElseThrow().contains("raw bytes"));
        assertTrue(service.validateBytesChain(List.of("inflate:raw", "base64Encode")).isEmpty());
        assertTrue(service.validateBytesChain(
                List.of("decodeText", "base64Decode", "gunzip", "decodeText")).isEmpty());
        assertTrue(service.validateBytesChain(List.of("decodeText", "gunzip")).orElseThrow()
                .contains("gunzip requires raw bytes; current value is text"));
    }

    private static String success(ValueTransformResult result) {
        assertTrue(result.success(), result.error());
        return result.value();
    }

    private static void assertFailureContains(ValueTransformResult result, String message) {
        assertFalse(result.success());
        assertTrue(result.error().contains(message), result::error);
    }

    private static byte[] gzip(byte[] input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(input);
        }
        return output.toByteArray();
    }

    private static byte[] deflate(byte[] input, boolean raw) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, raw);
        try (DeflaterOutputStream stream = new DeflaterOutputStream(output, deflater)) {
            stream.write(input);
        } finally {
            deflater.end();
        }
        return output.toByteArray();
    }

    private static byte[] compressedZeros(int size, boolean gzip) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        if (gzip) {
            try (GZIPOutputStream stream = new GZIPOutputStream(output)) {
                writeZeros(stream, chunk, size);
            }
        } else {
            try (DeflaterOutputStream stream = new DeflaterOutputStream(output)) {
                writeZeros(stream, chunk, size);
            }
        }
        return output.toByteArray();
    }

    private static void writeZeros(java.io.OutputStream output, byte[] chunk, int size) throws IOException {
        for (int remaining = size; remaining > 0; remaining -= Math.min(remaining, chunk.length)) {
            output.write(chunk, 0, Math.min(remaining, chunk.length));
        }
    }

    private static String md5OfZeros(int size) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] chunk = new byte[8192];
            for (int remaining = size; remaining > 0; remaining -= Math.min(remaining, chunk.length)) {
                digest.update(chunk, 0, Math.min(remaining, chunk.length));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
