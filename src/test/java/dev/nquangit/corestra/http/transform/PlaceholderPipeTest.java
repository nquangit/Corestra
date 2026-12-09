package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaceholderPipeTest {
    private final ValueTransformService service = ValueTransformService.preview();

    @Test
    void splitsKeyAndTransformsKeepingArgumentSpacesAndEscapedPipes() {
        PlaceholderPipe.Expression e = PlaceholderPipe.parse(" session.token | uppercase |prefix:Bearer |replaceRegex:a\\|b=>c");
        assertEquals("session.token", e.key());
        assertEquals(List.of("uppercase", "prefix:Bearer ", "replaceRegex:a|b=>c"), e.transforms());
        assertTrue(e.piped());
        assertFalse(PlaceholderPipe.parse("runtime.uuid").piped());
        assertEquals("runtime.uuid", PlaceholderPipe.keyOf("runtime.uuid|upper"));
    }

    @Test
    void blankTransformIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> PlaceholderPipe.parse("a||upper"));
        assertThrows(IllegalArgumentException.class, () -> PlaceholderPipe.parse("a| "));
    }

    @Test
    void appliesTheChainAndNamesTheKeyOnFailure() {
        assertEquals("9F3A", PlaceholderPipe.apply("k", "9f3a", List.of("uppercase"), service));
        assertEquals("P%40ss", PlaceholderPipe.apply("k", "P@ss", List.of("urlEncode"), service));
        assertEquals("abc", PlaceholderPipe.apply("k", "abc", List.of(), service));
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> PlaceholderPipe.apply("credentials.password", "s3cr3t-value", List.of("noSuchTransform"), service));
        assertTrue(failure.getMessage().contains("credentials.password"), failure.getMessage());
        assertFalse(failure.getMessage().contains("s3cr3t-value"), failure.getMessage());
    }
}
