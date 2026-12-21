package dev.nquangit.corestra.shadow;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A request as raw text: the target service, request line, header lines and body. The body is ISO-8859-1 text, so
 * every byte survives a round trip (the injection rules edit text).
 */
public record ShadowRequest(boolean secure, String host, int port, String requestLine, List<String> headers, String body) {
    public ShadowRequest {
        host = Objects.requireNonNullElse(host, "");
        requestLine = Objects.requireNonNullElse(requestLine, "");
        headers = headers == null ? List.of() : List.copyOf(headers);
        body = Objects.requireNonNullElse(body, "");
    }

    /** Parses raw request bytes sent to {@code host:port}. */
    public static ShadowRequest parse(boolean secure, String host, int port, byte[] raw) {
        String text = new String(raw == null ? new byte[0] : raw, StandardCharsets.ISO_8859_1);
        int end = text.indexOf("\r\n\r\n");
        int bodyStart = end < 0 ? text.length() : end + 4;
        String head = end < 0 ? text : text.substring(0, end);
        String[] lines = head.split("\r\n", -1);
        List<String> headers = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) if (!lines[i].isEmpty()) headers.add(lines[i]);
        return new ShadowRequest(secure, host, port, lines[0], headers, text.substring(bodyStart));
    }

    /** First token of the request line, upper case as sent. */
    public String method() {
        int space = requestLine.indexOf(' ');
        return space < 0 ? requestLine : requestLine.substring(0, space);
    }

    /** Second token of the request line (path and query). */
    public String path() {
        String[] parts = requestLine.split(" ");
        return parts.length > 1 ? parts[1] : "/";
    }

    /** {@code host} or {@code host:port} when the port is not the scheme's default. */
    public String authority() {
        return (secure && port == 443) || (!secure && port == 80) || port <= 0 ? host : host + ":" + port;
    }

    /** {@code https://host[:port]/path?query}. */
    public String url() {
        return (secure ? "https://" : "http://") + authority() + path();
    }

    /** A copy with another request line, headers and body (same service). */
    public ShadowRequest with(String line, List<String> newHeaders, String newBody) {
        return new ShadowRequest(secure, host, port, line, newHeaders, newBody);
    }

    /** Value of the first header named {@code name}, or null. */
    public String header(String name) {
        for (String line : headers) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase(name)) return line.substring(colon + 1).strip();
        }
        return null;
    }

    /** The message as bytes, CRLF line ends. */
    public byte[] raw() {
        StringBuilder text = new StringBuilder(requestLine).append("\r\n");
        for (String header : headers) text.append(header).append("\r\n");
        return text.append("\r\n").append(body).toString().getBytes(StandardCharsets.ISO_8859_1);
    }
}
