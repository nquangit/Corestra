package dev.nquangit.corestra.http.extract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/** Reads a response body that Burp handed over still compressed. */
public final class ContentDecoding {
    /** One byte over the largest page a caller reads, so a longer one is seen to be too large. */
    private static final int MAX_BODY = 5 * 1024 * 1024 + 1;

    private ContentDecoding() { }

    /** {@code body} (one char per byte) decoded from a gzip/deflate {@code Content-Encoding}, at most 5 MB; else unchanged. */
    public static String text(String body, String contentEncoding) {
        String encoding = contentEncoding.toLowerCase(Locale.ROOT);
        if (body.isEmpty() || !(encoding.contains("gzip") || encoding.contains("deflate"))) {
            return body;
        }
        byte[] bytes = body.getBytes(StandardCharsets.ISO_8859_1);
        try (InputStream input = encoding.contains("gzip")
                ? new GZIPInputStream(new ByteArrayInputStream(bytes))
                : new InflaterInputStream(new ByteArrayInputStream(bytes), new Inflater(!zlibHeader(bytes)))) {
            return new String(input.readNBytes(MAX_BODY), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException alreadyDecoded) {
            return body; // Burp usually hands bodies over decoded; keep them when they are not compressed after all
        }
    }

    private static boolean zlibHeader(byte[] bytes) {
        return bytes.length > 1 && (bytes[0] & 0x0F) == 8 && (((bytes[0] & 0xFF) << 8) | (bytes[1] & 0xFF)) % 31 == 0;
    }
}
