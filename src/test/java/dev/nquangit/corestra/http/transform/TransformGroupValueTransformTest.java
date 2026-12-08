package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("TransformGroups")
class TransformGroupValueTransformTest {
    private final ValueTransformService service = new ValueTransformService(() -> 59_000L);

    @AfterEach
    void resetGroups() {
        TransformGroups.reset();
    }

    @Test
    void expandsTextRawAndNestedGroupsInPlace() {
        install(List.of(
                new TransformGroup("normalize", List.of("trim", "uppercase")),
                new TransformGroup("wrapped", List.of("group:normalize", "prefix:ID-")),
                new TransformGroup("raw", List.of("substring:1:3", "hexEncode"))));

        assertEquals("ID-ABC", service.apply(" abc ", List.of("group:wrapped")).value());
        assertEquals("ff80", service.applyBytes(new byte[]{0, (byte) 0xff, (byte) 0x80, 1},
                List.of("group:raw")).value());
    }

    @Test
    void reportsUnknownCyclesAndDepthOverflow() {
        install(List.of(
                new TransformGroup("a", List.of("group:b")),
                new TransformGroup("b", List.of("group:a")),
                new TransformGroup("one", List.of("group:two")),
                new TransformGroup("two", List.of("group:three")),
                new TransformGroup("three", List.of("group:four")),
                new TransformGroup("four", List.of("group:five")),
                new TransformGroup("five", List.of("group:six")),
                new TransformGroup("six", List.of("trim"))));

        assertTrue(service.apply("x", List.of("group:missing")).error()
                .contains("unknown transform group 'missing'"));
        assertTrue(service.apply("x", List.of("group:a")).error().toLowerCase().contains("cycle"));
        assertTrue(service.apply("x", List.of("group:one")).error().toLowerCase().contains("depth"));
    }

    @Test
    void nestedFailureNamesOuterAndInnerPositions() {
        install(List.of(new TransformGroup("jwt", List.of("trim", "substring:0:99"))));

        ValueTransformResult result = service.apply(" value ", List.of("prefix:x", "group:jwt"));

        assertFalse(result.success());
        assertTrue(result.error().contains("#2 'group:jwt'"), result::error);
        assertTrue(result.error().contains("#2 'substring:0:99'"), result::error);
    }

    @Test
    void totpInsideGroupIsSendTimeOnlyAndNeverReturnsTheSecretOnFailure() {
        install(List.of(new TransformGroup("otp", List.of("trim", "totp"))));

        String safetyError = ValueTransformService.sendTimeOnlyError(List.of("group:otp")).orElseThrow();
        ValueTransformResult result = service.apply("NOT!BASE32SECRET", List.of("group:otp"));

        assertTrue(safetyError.contains("group:otp"), safetyError);
        assertFalse(result.success());
        assertEquals("", result.value());
        assertFalse(result.error().contains("NOT!BASE32SECRET"));
    }

    @Test
    void validatesRawByteTransitionsThroughGroups() {
        install(List.of(new TransformGroup("digest", List.of("substring:0:3", "sha256"))));

        assertTrue(service.validateBytesChain(List.of("group:digest", "uppercase")).isEmpty());
        assertTrue(service.validateBytesChain(List.of("group:missing")).orElseThrow()
                .contains("unknown transform group 'missing'"));
    }

    private static void install(List<TransformGroup> groups) {
        AtomicReference<List<TransformGroup>> stored = new AtomicReference<>(groups);
        TransformGroups.install(stored::get, stored::set);
    }
}
