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
        assertEquals("&foo; &amp &#xZZ; &lt;",
                success(service.apply("&foo; &amp &#xZZ; &amp;lt;", List.of("htmlDecode"))));
    }

    @Test
    void htmlDecodeNumericReferencesFollowHtml5Replacements() {
        assertEquals("\uFFFD \uFFFD \uFFFD \uFFFD \uFFFD",
                success(service.apply("&#0; &#1114112; &#55296; &#xDFFF; &#99999999999;", List.of("htmlDecode"))));
        assertEquals("\u2019 \u20ac \u0178 \u0081 \u00a0",
                success(service.apply("&#146; &#x80; &#159; &#129; &#160;", List.of("htmlDecode"))));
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
        for (String value : List.of("\\q", "\\u12", "\\", "a\"b", "\\uD83D", "x\\uDE00y", "\\uD83D\\u0041")) {
            ValueTransformResult result = service.apply(value, List.of("jsonUnescape"));

            assertFalse(result.success(), value);
            assertTrue(result.error().contains("invalid JSON string escape"), result::error);
        }
        ValueTransformResult secret = service.apply("SECRET\\qVALUE", List.of("jsonUnescape"));
        assertFalse(secret.error().contains("SECRET") || secret.error().contains("VALUE"), secret::error);
    }

    @Test
    void unicodeUnescapeReplacesOnlyCompleteHexEscapes() {
        assertEquals("AB", success(service.apply("A\\x42", List.of("unicodeUnescape"))));
        assertEquals("😀", success(service.apply("\\uD83D\\uDE00", List.of("unicodeUnescape"))));
        assertEquals("é", success(service.apply("é", List.of("unicodeUnescape"))));
        assertEquals("\\u12G4 \\xZ \\n \\",
                success(service.apply("\\u12G4 \\xZ \\n \\", List.of("unicodeUnescape"))));
        // An escaped backslash is one token: the following u/x is literal text.
        assertEquals("\\\\u0041", success(service.apply("\\\\u0041", List.of("unicodeUnescape"))));
        assertEquals("C:\\\\x86", success(service.apply("C:\\\\x86", List.of("unicodeUnescape"))));
        assertEquals("\\\\A", success(service.apply("\\\\\\u0041", List.of("unicodeUnescape"))));
    }

    @Test
    void unicodeUnescapeDecodesByteRunsAsUtf8WithLatin1Fallback() {
        assertEquals("\u2019", success(service.apply("\\xE2\\x80\\x99", List.of("unicodeUnescape"))));
        assertEquals("caf\u00e9!", success(service.apply("caf\\xC3\\xA9\\x21", List.of("unicodeUnescape"))));
        assertEquals("\u00e9", success(service.apply("\\xE9", List.of("unicodeUnescape"))));
        assertEquals("\u00ffA", success(service.apply("\\xFF\\x41", List.of("unicodeUnescape"))));
        assertEquals("\u00e9 \u00e9", success(service.apply("\\xC3\\xA9 \\xE9", List.of("unicodeUnescape"))));
        assertEquals("\u00c3\u00a9", success(service.apply("\\xC3\\u00a9", List.of("unicodeUnescape"))));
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
        assertFailureContains(service.applyBytes(zlibWithDictionary(content), List.of("inflate", "decodeText")),
                "preset dictionary");
    }

    @Test
    void decompressionEnforcesTheSizeLimitAndAllowsExactlyTheLimit() throws IOException {
        int over = ValueTransformService.MAX_DECOMPRESSED_BYTES + 1;

        assertFailureContains(service.applyBytes(compressedZeros(over, Format.GZIP), List.of("gunzip", "md5")), "16 MiB");
        assertFailureContains(service.applyBytes(compressedZeros(over, Format.ZLIB), List.of("inflate", "md5")), "16 MiB");
        assertFailureContains(service.applyBytes(compressedZeros(over, Format.RAW), List.of("inflate:raw", "md5")),
                "16 MiB");

        byte[] exactGzip = compressedZeros(ValueTransformService.MAX_DECOMPRESSED_BYTES, Format.GZIP);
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
        assertTrue(service.validateBytesChain(List.of("decodeText", "inflate:raw")).orElseThrow()
                .contains("inflate requires raw bytes; current value is text"));
        assertTrue(service.validateBytesChain(List.of("decodeText", "base64Decode")).isEmpty());
        assertTrue(service.validateBytesChain(List.of("decodeText", "base64UrlDecode", "trim")).isEmpty());
        assertTrue(service.validateBytesChain(List.of("decodeText", "base64Decode", "decodeText")).orElseThrow()
                .contains("decodeText requires raw bytes"));
    }

    @Test
    void validatesTextChainsStartingFromText() {
        assertTrue(service.validateTextChain(List.of("trim", "base64Decode")).isEmpty());
        assertTrue(service.validateTextChain(List.of("base64Decode", "gunzip", "decodeText")).isEmpty());
        assertTrue(service.validateTextChain(List.of("base64Decode", "gunzip")).orElseThrow()
                .contains("raw bytes"));
        assertTrue(service.validateTextChain(List.of("gunzip")).orElseThrow()
                .contains("gunzip requires raw bytes; current value is text"));
        assertTrue(service.validateTextChain(List.of("decodeText")).orElseThrow()
                .contains("decodeText requires raw bytes"));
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

    private enum Format { GZIP, ZLIB, RAW }

    private static byte[] compressedZeros(int size, Format format) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        if (format == Format.GZIP) {
            try (GZIPOutputStream stream = new GZIPOutputStream(output)) {
                writeZeros(stream, chunk, size);
            }
        } else {
            Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, format == Format.RAW);
            try (DeflaterOutputStream stream = new DeflaterOutputStream(output, deflater)) {
                writeZeros(stream, chunk, size);
            } finally {
                deflater.end();
            }
        }
        return output.toByteArray();
    }

    private static byte[] zlibWithDictionary(byte[] input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Deflater deflater = new Deflater();
        deflater.setDictionary("content dictionary".getBytes(StandardCharsets.UTF_8));
        try (DeflaterOutputStream stream = new DeflaterOutputStream(output, deflater)) {
            stream.write(input);
        } finally {
            deflater.end();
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
