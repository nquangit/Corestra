package dev.nquangit.corestra.http;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class WireTextTest {
    /** What Burp shows for the UTF-8 bytes of {@code text}. */
    private static String wire(String text) {
        return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
    }

    @Test void typedTextBecomesUtf8AndCapturedTextIsNotEncodedTwice() {
        for (String text : new String[]{"plain", "T\u00fa", "Qu\u1ebf \u00fa", "\u20ac", "\uD83D\uDE00", "\u00e9\u00e9"}) {
            assertEquals(wire(text), WireText.of(text), text);
            assertEquals(wire(text), WireText.of(wire(text)), "already on the wire: " + text);
            assertEquals(text, WireText.readable(wire(text)));
            assertEquals(text, WireText.readable(text));
        }
        assertEquals(wire("Hu\u1ebf=Qu\u1ebf \u00fa"), WireText.of(wire("Hu\u1ebf=") + "Qu\u1ebf \u00fa"), "captured text around a typed value");
    }

    @Test void everyByteSurvivesInRawText() {
        byte[] all = new byte[256];
        for (int i = 0; i < 256; i++) all[i] = (byte) i;
        String raw = new String(all, StandardCharsets.ISO_8859_1);
        assertTrue(WireText.isRaw(raw));
        assertArrayEquals(all, WireText.bytes(WireText.keepBytes(raw)));
        assertArrayEquals(all, WireText.bytes(WireText.edited(raw, raw)));
        assertFalse(WireText.isRaw(wire("Qu\u1ebf")));
        assertFalse(WireText.isRaw("Qu\u1ebf"));
    }

    @Test void aTypedValueInABinaryBodyLeavesTheFileAlone() {
        String file = "\u0089PNG\u00ff\u00fa", before = "name=old\r\n" + file;
        assertEquals(wire("name=Qu\u1ebf \u00fa") + "\r\n" + file, WireText.edited(before, "name=Qu\u1ebf \u00fa\r\n" + file));
        assertEquals(before + wire("\u1ebf"), WireText.edited(before, before + "\u1ebf"), "appended right after the file bytes");
    }

    @Test void malformedSequencesAreNotTakenForUtf8() {
        for (String bad : new String[]{"\u00c0\u0080", "\u00e0\u0080\u0080", "\u00ed\u00a0\u0080", "\u00f4\u0090\u0080\u0080", "\u00e1\u00ba"}) {
            assertTrue(WireText.isRaw(bad));
            assertEquals(bad, WireText.keepBytes(bad));
        }
    }
}
