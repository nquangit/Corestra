package dev.nquangit.corestra.integration;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.responses.HttpResponse;

import java.nio.charset.StandardCharsets;

/** The response Corestra gives Burp in place of the server's when it stops a request. */
final class StoppedResponse {
    /** On every such response, so Corestra's own response handlers never retry it or read a session from it. */
    static final String HEADER = "X-Corestra-Blocked";

    private StoppedResponse() {
    }

    /** A 503 with {@code body} as UTF-8 text; {@code headline} (ASCII) goes into {@link #HEADER}. */
    static HttpResponse create(String headline, String body) {
        byte[] content = body.getBytes(StandardCharsets.UTF_8);
        byte[] head = ("HTTP/1.1 503 Service Unavailable\r\nContent-Type: text/plain; charset=utf-8\r\n"
                + HEADER + ": " + headline + "\r\nContent-Length: " + content.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] raw = java.util.Arrays.copyOf(head, head.length + content.length);
        System.arraycopy(content, 0, raw, head.length, content.length);
        return HttpResponse.httpResponse(ByteArray.byteArray(raw)); // bytes: Burp's String conversion is not UTF-8
    }

    /** Whether Corestra, not the server, wrote {@code response}. */
    static boolean is(HttpResponse response) {
        return response.statusCode() == 503
                && response.headers().stream().anyMatch(header -> HEADER.equalsIgnoreCase(header.name()));
    }
}
