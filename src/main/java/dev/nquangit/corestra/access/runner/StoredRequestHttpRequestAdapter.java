package dev.nquangit.corestra.access.runner;

import java.util.Objects;

import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.http.WireText;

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
        HttpRequest built = HttpRequest.httpRequest(service, WireText.keepBytes(head(request)));
        byte[] raw = request.rawBody(); // a binary body, with any rendered values in it (StoredRequestTemplate.with)
        if (raw != null) return built.withBody(burp.api.montoya.core.ByteArray.byteArray(raw));
        // withBody lets Burp frame the body; the captured Content-Length is stale after rendering.
        return framed(request) ? built.withBody(request.wireBody()) : built;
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
        int length = request.wireBody().length(); // the evidence shows readable text, the header counts the bytes sent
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
