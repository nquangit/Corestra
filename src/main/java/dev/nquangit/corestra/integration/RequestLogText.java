package dev.nquangit.corestra.integration;

import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.handler.HttpRequestToBeSent;
import burp.api.montoya.http.message.requests.HttpRequest;

/** Short, never-throwing request text for Log entries: {@code METHOD URL} and the sending tool. */
public final class RequestLogText {
    private RequestLogText() {
    }

    /** {@code METHOD URL} of a request, or "" when it cannot be read. Logging must never break traffic. */
    public static String of(HttpRequest request) {
        if (request == null) return "";
        try {
            return request.method() + " " + request.url();
        } catch (RuntimeException noUrl) {
            try {
                HttpService service = request.httpService();
                String origin = service == null ? "" : (service.secure() ? "https://" : "http://") + service.host();
                return request.method() + " " + origin + (request.path() == null ? "" : request.path());
            } catch (RuntimeException unreadable) {
                return "";
            }
        }
    }

    /** {@link dev.nquangit.corestra.diagnostics.LogTrace#live} id of a live message, or "" when its id cannot be read. */
    public static String trace(java.util.function.IntSupplier messageId) {
        try {
            return dev.nquangit.corestra.diagnostics.LogTrace.live(messageId.getAsInt());
        } catch (RuntimeException unknown) {
            return "";
        }
    }

    /** Burp tool name of a live request (e.g. {@code REPEATER}), or "" when unknown. */
    public static String tool(HttpRequestToBeSent request) {
        try {
            return request.toolSource().toolType().name();
        } catch (RuntimeException unknown) {
            return "";
        }
    }
}
