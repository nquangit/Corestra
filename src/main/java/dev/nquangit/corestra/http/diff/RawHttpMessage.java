package dev.nquangit.corestra.http.diff;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * A raw HTTP message (request or response) split for response comparison (Manual Compare, Access owner diff): start line, headers and body.
 * A gzip body (Content-Encoding: gzip) is decoded, capped at {@link #MAX_BODY}.
 */
public record RawHttpMessage(String startLine, List<Map.Entry<String, String>> headers, byte[] body) {
    /** Largest body parsed as JSON or decoded from gzip; larger bodies are compared by hash and size only. */
    public static final int MAX_BODY = 1_048_576;
    public static final ObjectMapper JSON = new ObjectMapper();

    public RawHttpMessage {
        headers = List.copyOf(headers);
    }

    /** Parses raw bytes (CRLF or LF line endings). Never throws; null gives an empty message. */
    public static RawHttpMessage parse(byte[] raw) {
        if (raw == null) raw = new byte[0];
        int split = -1, skip = 0;
        for (int i = 0; i + 1 < raw.length; i++) {
            if (raw[i] == '\n' && raw[i + 1] == '\n') { split = i; skip = 2; break; }
            if (i + 3 < raw.length && raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') { split = i; skip = 4; break; }
        }
        String head = new String(raw, 0, split < 0 ? raw.length : split, StandardCharsets.ISO_8859_1);
        byte[] body = split < 0 ? new byte[0] : Arrays.copyOfRange(raw, split + skip, raw.length);
        String[] lines = head.split("\r?\n");
        List<Map.Entry<String, String>> headers = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) headers.add(Map.entry(lines[i].substring(0, colon).strip(), lines[i].substring(colon + 1).strip()));
        }
        var message = new RawHttpMessage(lines.length == 0 ? "" : lines[0], headers, body);
        if (message.header("Content-Encoding").toLowerCase(Locale.ROOT).contains("gzip") && body.length > 0) {
            try (var in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                body = in.readNBytes(MAX_BODY + 1);
                message = new RawHttpMessage(message.startLine, headers, body);
            } catch (Exception notGzip) {
                // Burp usually stores decoded bodies; keep the raw bytes when they are not gzip after all.
            }
        }
        return message;
    }

    /** Status code of a response start line ("HTTP/1.1 200 OK"), or -1. */
    public int status() {
        String[] parts = startLine.split(" ", 3);
        try { return parts.length > 1 && parts[0].startsWith("HTTP/") ? Integer.parseInt(parts[1].strip()) : -1; }
        catch (NumberFormatException e) { return -1; }
    }

    /** Request target of a request start line ("GET /a?b=1 HTTP/1.1"), or "". */
    public String target() {
        String[] parts = startLine.split(" ", 3);
        return parts.length > 1 && !parts[0].startsWith("HTTP/") ? parts[1] : "";
    }

    /** First header value with this name (case-insensitive), or "". */
    public String header(String name) {
        return headers.stream().filter(h -> h.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst().orElse("");
    }

    /** Body as ISO-8859-1 text (one char per byte, lossless). */
    public String bodyLatin1() { return new String(body, StandardCharsets.ISO_8859_1); }

    /** Body as UTF-8 text. */
    public String bodyText() { return new String(body, StandardCharsets.UTF_8); }

    /** True for a body with NUL bytes near the start or a binary content type. */
    public boolean binary() {
        String type = header("Content-Type").toLowerCase(Locale.ROOT);
        if (type.startsWith("image/") || type.startsWith("audio/") || type.startsWith("video/") || type.contains("octet-stream")
                || type.contains("application/pdf") || type.contains("zip")) return true;
        for (int i = 0; i < Math.min(body.length, 1024); i++) if (body[i] == 0) return true;
        return false;
    }

    /** Parsed JSON body (object or array, at most {@link #MAX_BODY} bytes), or null. */
    public JsonNode json() {
        if (body.length == 0 || body.length > MAX_BODY) return null;
        int i = 0;
        while (i < body.length && Character.isWhitespace(body[i])) i++;
        if (i == body.length || body[i] != '{' && body[i] != '[') return null;
        try {
            JsonNode node = JSON.readTree(body);
            return node != null && node.isContainerNode() ? node : null;
        } catch (Exception notJson) { return null; }
    }

    /** First 12 hex chars of the body's SHA-256. */
    public String bodyHash() {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)).substring(0, 12); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
