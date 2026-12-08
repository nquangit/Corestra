package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValueTransformServiceTest {
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private final ValueTransformService service = new ValueTransformService();

    @Test
    void supportsCommonTextEncodingAndSlicingTransforms() {
        ValueTransformResult result = service.apply("  hello world  ", List.of(
                "trim", "uppercase", "substring:0:5", "suffix:-OK", "base64Encode", "base64Decode"));

        assertTrue(result.success());
        assertEquals("HELLO-OK", result.value());
    }

    @Test
    void replaceRegexSupportsCaptureGroups() {
        ValueTransformResult result = service.apply("user-123", List.of("replaceRegex:user-(\\d+)=>id:$1"));

        assertTrue(result.success());
        assertEquals("id:123", result.value());
    }

    @Test
    void unknownTransformFailsWithItsPositionAndName() {
        ValueTransformResult result = service.apply("value", List.of("trim", "explode"));

        assertFalse(result.success());
        assertTrue(result.error().contains("#2"));
        assertTrue(result.error().contains("explode"));
    }

    @Test
    void generatesTotpWithAClockAndOptionalOverrides() {
        ValueTransformService fixed = new ValueTransformService(() -> 59_000L);

        assertEquals("287082", fixed.apply(SECRET, List.of("totp")).value());
        assertEquals("94287082", fixed.apply(SECRET, List.of("totp:8")).value());
        assertEquals("755224", fixed.apply(SECRET, List.of("totp::60")).value());
        assertEquals("69342147", fixed.apply(SECRET, List.of("totp:8:30:SHA512")).value());
    }

    @Test
    void generatesTotpFromUriSettings() {
        ValueTransformService fixed = new ValueTransformService(() -> 59_000L);
        String uri = "otpauth://totp/Corestra?secret="
                + "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA"
                + "&digits=8&period=30&algorithm=SHA256";

        var result = fixed.apply(uri, List.of("totp"));

        assertTrue(result.success(), result.error());
        assertEquals("46119246", result.value());
    }

    @Test
    void totpRequiresTextForRawByteInputs() {
        var result = service.applyBytes(new byte[]{1}, List.of("totp"));

        assertFalse(result.success());
        assertTrue(result.error().contains("totp requires text"));
    }

    @Test
    void identifiesTotpAsSendTimeOnlyAndKeepsOriginalPosition() {
        var error = ValueTransformService.sendTimeOnlyError(
                Arrays.asList(null, " ", "trim", "  ToTp:8"));

        assertTrue(error.isPresent());
        assertEquals("Transform #4 'totp' generates a time-based one-time code and is only allowed "
                + "where a value is sent (inject rules, templates). An extracted variable would store an expired code.",
                error.orElseThrow());
        assertTrue(ValueTransformService.sendTimeOnlyError(List.of("trim", "prefix:x")).isEmpty());
        assertTrue(ValueTransformService.sendTimeOnlyError(null).isEmpty());
    }

    @Test
    void failedTotpChainNeverReturnsTheSecretAsPartialValue() {
        ValueTransformResult result = new ValueTransformService(() -> 0L)
                .apply("NOT!BASE32SECRET", List.of("trim", "totp"));
        assertFalse(result.success());
        assertEquals("", result.value());
        assertFalse(result.error().contains("NOT!BASE32SECRET"));
    }

    @Test
    void computesStandardChecksumsAsLowercaseHex() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", service.apply("abc", List.of("md5")).value());
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", service.apply("abc", List.of("sha1")).value());
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                service.apply("abc", List.of("sha256")).value());
        assertEquals("ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a"
                        + "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
                service.apply("abc", List.of("sha512")).value());
        assertEquals("352441c2", service.apply("abc", List.of("crc32")).value());
    }
}
