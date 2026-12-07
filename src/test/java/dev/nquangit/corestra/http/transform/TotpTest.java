package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TotpTest {
    private static final String SHA1_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private static final String SHA256_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA";
    private static final String SHA512_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
            + "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA";
    private static final long[] TIMES = {
            59L, 1_111_111_109L, 1_111_111_111L, 1_234_567_890L, 2_000_000_000L, 20_000_000_000L
    };

    @Test
    void matchesRfc6238AppendixBVectors() {
        assertCodes(SHA1_SECRET, "SHA1", "94287082", "07081804", "14050471", "89005924", "69279037", "65353130");
        assertCodes(SHA256_SECRET, "SHA256", "46119246", "68084774", "67062674", "91819424", "90698825", "77737706");
        assertCodes(SHA512_SECRET, "SHA512", "90693936", "25091201", "99943326", "93441116", "38618901", "47863826");
    }

    @Test
    void acceptsLowercaseBase32WithFormattingNoise() {
        String formatted = "gezd gnbv-gy3t qojq gezd gnbv gy3t qojq====";

        assertEquals("94287082", Totp.code(formatted, 8, null, null, 59_000L));
    }

    @Test
    void parsesUriParametersAndDefensivelyCopiesTheSecret() {
        String uri = "otpauth://totp/Corestra?secret=" + SHA256_SECRET
                + "&digits=8&period=30&algorithm=sha256";
        Totp.Params params = Totp.parse(uri);
        byte[] expected = "12345678901234567890123456789012".getBytes(StandardCharsets.US_ASCII);

        assertEquals(8, params.digits());
        assertEquals(30, params.periodSeconds());
        assertEquals("SHA256", params.algorithm());
        assertArrayEquals(expected, params.secret());
        byte[] exposed = params.secret();
        exposed[0] = 0;
        assertArrayEquals(expected, params.secret());
        assertEquals("46119246", Totp.code(uri, 59_000L));
    }

    @Test
    void rejectsHotpMissingSecretsInvalidBase32AndInvalidSettingsWithoutLeakingSecrets() {
        IllegalArgumentException hotp = assertThrows(IllegalArgumentException.class,
                () -> Totp.parse("otpauth://hotp/Corestra?secret=" + SHA1_SECRET + "&counter=1"));
        assertTrue(hotp.getMessage().contains("HOTP (counter-based) is not supported"));

        for (String value : new String[]{null, "", "otpauth://totp/Corestra", "A", "NEVER-LEAK!"}) {
            assertThrows(IllegalArgumentException.class, () -> Totp.parse(value));
        }

        String privateSecret = Base64.getEncoder().encodeToString("private-value".getBytes(StandardCharsets.UTF_8));
        String uri = "otpauth://totp/Corestra?secret=" + privateSecret + "&digits=9";
        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class, () -> Totp.parse(uri));
        assertFalse(invalid.getMessage().contains(privateSecret));
    }

    @Test
    void reportsSecondsUntilTheCurrentWindowEnds() {
        assertEquals(30, Totp.secondsRemaining(SHA1_SECRET, 0L));
        assertEquals(1, Totp.secondsRemaining(SHA1_SECRET, 29_999L));
        assertEquals(30, Totp.secondsRemaining(SHA1_SECRET, 30_000L));
    }

    @Test
    void canonicalizesBase32ButPreservesValidUris() {
        String uri = "  otpauth://totp/Corestra?secret=" + SHA1_SECRET + "&digits=8  ";

        assertTrue(Totp.isUri(uri));
        assertFalse(Totp.isUri("  " + SHA1_SECRET));
        assertEquals("otpauth://totp/Corestra?secret=" + SHA1_SECRET,
                Totp.canonicalUri("gezd gnbv-gy3t qojq gezd gnbv gy3t qojq=="));
        assertEquals(uri.strip(), Totp.canonicalUri(uri));
    }

    private void assertCodes(String secret, String algorithm, String... expected) {
        for (int index = 0; index < TIMES.length; index++) {
            assertEquals(expected[index], Totp.code(secret, 8, 30, algorithm, TIMES[index] * 1_000L));
        }
    }

    @Test
    void acceptsRawSpacesInTheLabelAndHidesTheUriInErrors() {
        String uri = "otpauth://totp/ACME Co:alice?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        assertEquals("287082", Totp.code(uri, 59_000L));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> Totp.parse("otpauth://totp/x?secret=SEEDSEED|bad"));
        assertFalse(error.getMessage().contains("SEEDSEED"));
        if (error.getCause() != null) assertFalse(error.getCause().getMessage().contains("SEEDSEED"));
    }
}
