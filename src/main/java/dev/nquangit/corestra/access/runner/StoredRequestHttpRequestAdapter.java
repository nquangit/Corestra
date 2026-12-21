package dev.nquangit.corestra.access.runner;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.flow.StoredRequestTemplate;

/**
 * Converts access-layer stored request templates into Montoya HTTP requests.
 */
public class StoredRequestHttpRequestAdapter {
    /**
     * Builds a Montoya HTTP request from a stored request template.
     *
     * @param request stored request template
     * @return Montoya HTTP request
     */
    public HttpRequest toHttpRequest(StoredRequestTemplate request) {
        Objects.requireNonNull(request, "request");
        boolean secure = "https".equalsIgnoreCase(request.scheme());
        HttpService service = HttpService.httpService(request.host(), request.port(), secure);
        HttpRequest built = HttpRequest.httpRequest(service, head(request));
        byte[] raw = request.rawBody(); // only kept while the body is the captured one (StoredRequestTemplate.with)
        if (raw != null) return built.withBody(burp.api.montoya.core.ByteArray.byteArray(raw));
        // withBody lets Burp frame the body in its own encoding; the captured Content-Length is stale after rendering.
        return framed(request) ? built.withBody(request.body()) : built;
    }

    /**
     * Builds raw HTTP request text for evidence: Host only when the template has none, Content-Length recomputed.
     *
     * @param request stored request template
     * @return raw HTTP request text
     */
    public String rawRequest(StoredRequestTemplate request) {
        Objects.requireNonNull(request, "request");
        String head = head(request);
        if (!framed(request)) return head;
        // shortcut: UTF-8 length for the evidence text; the sent request is framed by Burp (toHttpRequest).
        int length = request.body().getBytes(StandardCharsets.UTF_8).length;
        return head.substring(0, head.length() - 2) + "Content-Length: " + length + "\r\n\r\n" + request.body();
    }

    /** Request line, Host (unless the template carries its own) and header lines without Content-Length, then CRLFCRLF. */
    private static String head(StoredRequestTemplate request) {
        StringBuilder raw = new StringBuilder();
        raw.append(request.method()).append(' ').append(request.pathAndQuery()).append(' ').append(request.httpVersion()).append("\r\n");
        if (request.headerLines().stream().noneMatch(StoredRequestHttpRequestAdapter::isHost)) {
            raw.append("Host: ").append(hostHeader(request)).append("\r\n");
        }
        for (String header : request.headerLines()) {
            if (!isContentLength(header)) raw.append(header).append("\r\n");
        }
        return raw.append("\r\n").toString();
    }

    /** Body present, or an explicitly framed empty body (captured Content-Length). */
    private static boolean framed(StoredRequestTemplate request) {
        return !request.body().isEmpty() || request.headerLines().stream().anyMatch(StoredRequestHttpRequestAdapter::isContentLength);
    }

    private static boolean isHost(String line) {
        return line.regionMatches(true, 0, "Host:", 0, 5);
    }

    private static boolean isContentLength(String line) {
        int colon = line.indexOf(':');
        return colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase("Content-Length");
    }

    private static String hostHeader(StoredRequestTemplate request) {
        boolean defaultPort = ("https".equalsIgnoreCase(request.scheme()) && request.port() == 443)
                || ("http".equalsIgnoreCase(request.scheme()) && request.port() == 80);
        return defaultPort ? request.host() : request.host() + ":" + request.port();
    }
}
