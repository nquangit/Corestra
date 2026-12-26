package dev.nquangit.corestra.http;

import java.nio.charset.StandardCharsets;

/**
 * Text as Burp puts it on the wire: one char per byte. Burp reads a message into such text and writes text back keeping
 * only the low byte of every char ("ế" went out as 0xBF), so text that people typed must become UTF-8 bytes first, and
 * text that already stands for bytes must stay as it is. Every method leaves its own output unchanged when run again.
 *
 * <p>shortcut: typed text goes out as UTF-8 whatever charset the request names; read Content-Type when a target needs
 * another one.</p>
 */
public final class WireText {
    private WireText() { }

    /** Typed or rendered text: UTF-8 byte sequences stay, every other non-ASCII char becomes its UTF-8 bytes. */
    public static String of(String text) {
        return convert(text, 0, text.length(), false);
    }

    /**
     * Text whose chars up to 0xFF may be raw bytes (a request head, a binary body): those stay, except on a line that
     * also holds a wider char, which can only be text.
     */
    public static String keepBytes(String text) {
        return convert(text, 0, text.length(), true);
    }

    /** {@code after} = {@code before} with some values written into it; a binary {@code before} keeps every byte. */
    public static String edited(String before, String after) {
        if (!isRaw(before)) return of(after);
        int limit = Math.min(before.length(), after.length()), start = 0, end = 0;
        while (start < limit && before.charAt(start) == after.charAt(start)) start++;
        while (end < limit - start && before.charAt(before.length() - 1 - end) == after.charAt(after.length() - 1 - end)) end++;
        return convert(after, start, after.length() - end, true);
    }

    /** One char per byte, but the bytes are not UTF-8 text: a file, or bytes the tester wrote on purpose. */
    public static boolean isRaw(String text) {
        return hasLoneByte(text, 0xFF);
    }

    /** No wide char, and a char 0x80..{@code highest} outside every UTF-8 sequence. */
    private static boolean hasLoneByte(String text, int highest) {
        boolean raw = false;
        for (int i = 0; i < text.length(); ) {
            char c = text.charAt(i);
            if (c > 0xFF) return false;
            int length = c < 0x80 ? 1 : sequence(text, i);
            raw |= length == 0 && c <= highest;
            i += Math.max(1, length);
        }
        return raw;
    }

    /** The bytes of text returned by this class. */
    public static byte[] bytes(String wire) {
        return wire.getBytes(StandardCharsets.ISO_8859_1);
    }

    /**
     * What a reader sees: the UTF-8 byte sequences in {@code text} decoded. For encoders that work on real characters.
     * Nobody types 0x80-0x9F, a file nearly always has some: text with such a lone byte stays. "ú" beside a sequence is
     * a typed letter beside a captured value.
     */
    public static String readable(String text) {
        return isAscii(text) || hasLoneByte(text, 0x9F) ? text : new String(bytes(of(text)), StandardCharsets.UTF_8);
    }

    /** Lone chars 0x80-0xFF become UTF-8 only inside from..to and, with {@code wideLinesOnly}, on a line with a wider char. */
    private static String convert(String text, int from, int to, boolean wideLinesOnly) {
        if (isAscii(text)) return text;
        StringBuilder out = new StringBuilder(text.length() + 16);
        int lineEnd = 0;
        boolean textLine = !wideLinesOnly;
        for (int i = 0; i < text.length(); ) {
            if (wideLinesOnly && i >= lineEnd) {
                int next = text.indexOf('\n', i);
                lineEnd = next < 0 ? text.length() : next + 1;
                textLine = text.substring(i, lineEnd).chars().anyMatch(c -> c > 0xFF);
            }
            char c = text.charAt(i);
            int length = c < 0x80 ? 1 : sequence(text, i);
            if (length > 0) {
                out.append(text, i, i + length);
                i += length;
            } else if (c <= 0xFF && !(textLine && i >= from && i < to)) {
                out.append(c);
                i++;
            } else {
                int codePoint = text.codePointAt(i);
                out.append(new String(Character.toString(codePoint).getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1));
                i += Character.charCount(codePoint);
            }
        }
        return out.toString();
    }

    private static boolean isAscii(String text) {
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) >= 0x80) return false;
        return true;
    }

    /** Length of the well-formed UTF-8 sequence of 2-4 byte-chars at {@code at}, or 0. */
    private static int sequence(String text, int at) {
        char first = text.charAt(at);
        int length = first >= 0xC2 && first <= 0xDF ? 2 : first >= 0xE0 && first <= 0xEF ? 3 : first >= 0xF0 && first <= 0xF4 ? 4 : 0;
        if (length == 0 || at + length > text.length()) return 0;
        for (int i = 1; i < length; i++) {
            char next = text.charAt(at + i);
            if (next < 0x80 || next > 0xBF) return 0;
        }
        char second = text.charAt(at + 1);
        boolean malformed = first == 0xE0 && second < 0xA0 || first == 0xED && second > 0x9F
                || first == 0xF0 && second < 0x90 || first == 0xF4 && second > 0x8F;
        return malformed ? 0 : length;
    }
}
