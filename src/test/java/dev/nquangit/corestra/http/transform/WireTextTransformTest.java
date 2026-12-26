package dev.nquangit.corestra.http.transform;

import dev.nquangit.corestra.http.WireText;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Values read from a response hold one char per byte; a transform must see the text and not its bytes. */
class WireTextTransformTest {
    private static final String TYPED = "Tú Quế";
    private static final String CAPTURED = WireText.of(TYPED);

    private final ValueTransformService service = new ValueTransformService();

    @Test
    void encodersAndHashesGiveTheSameResultForTypedAndCapturedText() {
        assertEquals("T%C3%BA+Qu%E1%BA%BF", apply(CAPTURED, "urlEncode"));
        assertEquals("VMO6IFF14bq/", apply(CAPTURED, "base64Encode"));
        assertEquals("54c3ba205175e1babf", apply(CAPTURED, "hexEncode"));
        for (String transform : List.of("base64UrlEncode", "md5", "sha256", "crc32", "hmac:sha256:key", "hmacBase64:sha1:key")) {
            assertEquals(apply(TYPED, transform), apply(CAPTURED, transform), transform);
        }
    }

    @Test
    void anHmacKeyReadFromAResponseCountsAsText() {
        assertEquals(apply("message", "hmac:sha256:" + TYPED), apply("message", "hmac:sha256:" + CAPTURED));
    }

    @Test
    void textOperationsWorkOnCharactersAndKeepTheCapturedForm() {
        assertEquals(WireText.of("TÚ QUẾ"), apply(CAPTURED, "uppercase"));
        assertEquals(WireText.of("ú"), apply(CAPTURED, "substring:1:2"));
        assertEquals(CAPTURED, apply(" " + CAPTURED, "trim"));
        assertEquals("T-", apply(CAPTURED, "replaceRegex:[^ -~].*=>-"));
    }

    @Test
    void anArgumentReadFromAResponseKeepsTheCapturedForm() {
        assertEquals(CAPTURED + "x", apply("x", "prefix:" + CAPTURED));
        assertEquals("T%C3%BA+Qu%E1%BA%BFx", apply("x", "prefix:" + CAPTURED, "urlEncode"));
    }

    @Test
    void aTypedLetterBesideACapturedValueIsText() {
        String mixed = "Tú " + WireText.of("Huế"); // the template "Tú {{name}}"
        assertEquals("T%C3%BA+Hu%E1%BA%BF", apply(mixed, "urlEncode"));
        assertEquals(WireText.of("TÚ HUẾ"), apply(mixed, "uppercase"));
    }

    @Test
    void typedTextAndBytesThatAreNotUtf8StayAsTheyWere() {
        assertEquals("TÚ QUẾ", apply(TYPED, "uppercase"));
        assertEquals("\u0089PNG\u00ff", apply(" \u0089PNG\u00ff", "trim"));
        String file = "\u0089PNG\u00c3\u00ba\u00ff"; // holds the UTF-8 bytes of "ú" by chance
        assertEquals(file, apply(" " + file, "trim"));
        assertEquals("ế", apply("4bq/", "base64Decode"));
    }

    private String apply(String input, String... transforms) {
        ValueTransformResult result = service.apply(input, List.of(transforms));
        assertTrue(result.success(), result.error());
        return result.value();
    }
}
