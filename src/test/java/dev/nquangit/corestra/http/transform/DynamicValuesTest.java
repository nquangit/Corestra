package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DynamicValuesTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-02T10:15:30.123456Z"), ZoneOffset.UTC);

    @Test
    void overlayingAnOverlayKeepsItsValuesSoOneSendSeesOneUuid() {
        Map<String, String> once = new DynamicValues().overlay(Map.of("a", "1"));
        String uuid = once.get("runtime.uuid");
        Map<String, String> twice = new DynamicValues().overlay(once);
        assertSame(once, twice);
        assertEquals(uuid, twice.get("runtime.uuid"));
    }

    @Test
    void generatesClockAndExistingRandomValues() {
        DynamicValues values = values();

        assertEquals("1780395330123", values.generate("timestamp").orElseThrow());
        assertEquals("1780395330", values.generate("epoch").orElseThrow());
        assertEquals("2026-06-02T10:15:30.123Z", values.generate("isoTime").orElseThrow());
        assertEquals("00010203-0405-4607-8809-0a0b0c0d0e0f", values.generate("uuid").orElseThrow());

        byte[] nonceBytes = new byte[16];
        for (int index = 0; index < nonceBytes.length; index++) nonceBytes[index] = (byte) (16 + index);
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes),
                values.generate("nonce").orElseThrow());
        assertEquals("ABCDEFGHIJKLMNOP", values.generate("randomAlnum").orElseThrow());
    }

    @Test
    void generatesSizedAndRangedRandomValuesWithOptionalLabels() {
        assertEquals("ABCDE", values().generate("randomAlnum.5.label").orElseThrow());
        assertEquals("01234567", values().generate("randomHex.8.request").orElseThrow());
        assertEquals("012345", values().generate("randomDigits.6").orElseThrow());
        assertEquals("11", values().generate("randomInt.10.12.choice").orElseThrow());
        assertTrue(values().generate("uuid.label").isPresent());
    }

    @Test
    void invalidArgumentsAndUnknownKeysReturnEmpty() {
        DynamicValues values = values();

        for (String key : java.util.List.of("", "missing", "randomHex", "randomHex.0", "randomDigits.257",
                "randomAlnum.8.a.b", "randomInt.-1.2", "randomInt.3.2", "randomInt.1.nope")) {
            assertTrue(values.generate(key).isEmpty(), key);
        }
    }

    @Test
    void overlayCachesPerFullKeyAndLeavesRealVariablesAuthoritative() {
        Map<String, String> overlay = values().overlay(Map.of(
                "real", "stored", "runtime.uuid", "fixed"));

        assertEquals("fixed", overlay.get("runtime.uuid"));
        assertEquals("stored", overlay.get("real"));
        String first = overlay.get("runtime.randomHex.8.first");
        assertEquals(first, overlay.get("runtime.randomHex.8.first"));
        assertNotEquals(first, overlay.get("runtime.randomHex.8.second"));
        assertTrue(overlay.containsKey("runtime.randomHex.8.first"));
        assertFalse(overlay.containsKey("runtime.missing"));
        assertEquals(2, overlay.entrySet().size(), "iteration exposes only real variables");
        assertThrows(UnsupportedOperationException.class, () -> overlay.put("x", "y"));
    }

    @Test
    void recognizesOnlyNonBlankRuntimeKeys() {
        assertTrue(DynamicValues.isRuntimeKey("runtime.uuid"));
        assertFalse(DynamicValues.isRuntimeKey("runtime."));
        assertFalse(DynamicValues.isRuntimeKey("runtime.   "));
        assertFalse(DynamicValues.isRuntimeKey("Runtime.uuid"));
    }

    private static DynamicValues values() {
        return new DynamicValues(CLOCK, new DeterministicSecureRandom());
    }

    private static final class DeterministicSecureRandom extends SecureRandom {
        private int byteCounter;
        private int intCounter;

        @Override
        public void nextBytes(byte[] bytes) {
            for (int index = 0; index < bytes.length; index++) bytes[index] = (byte) byteCounter++;
        }

        @Override
        public int nextInt(int bound) {
            return Math.floorMod(intCounter++, bound);
        }

        @Override
        public long nextLong(long bound) {
            return bound == 1 ? 0 : 1;
        }
    }
}
