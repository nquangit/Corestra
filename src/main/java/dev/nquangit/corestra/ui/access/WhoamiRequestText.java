package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.flow.StoredRequestTemplate;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Converts the whoami editor's target + raw request text to a {@link StoredRequestTemplate} and back. */
final class WhoamiRequestText {
    private WhoamiRequestText() { }

    /**
     * Parses {@code raw} ("GET /me HTTP/1.1", headers, blank line, body; the request line may hold a full URL) sent to
     * {@code target} (https://host[:port]; empty = the URL in the request line, else https + the Host header).
     *
     * @return null when {@code raw} is blank (no whoami)
     * @throws IllegalArgumentException naming what is wrong
     */
    static StoredRequestTemplate parse(String target, String raw) {
        String text = raw == null ? "" : raw.replace("\r\n", "\n").strip();
        if (text.isEmpty()) return null;
        int split = text.indexOf("\n\n");
        String head = split < 0 ? text : text.substring(0, split);
        String body = split < 0 ? "" : text.substring(split + 2);
        String[] lines = head.split("\n");
        String[] start = lines[0].strip().split("\\s+");
        if (start.length < 2) throw new IllegalArgumentException("Whoami: the first line must be like GET /api/me HTTP/1.1");
        List<String> headers = new ArrayList<>();
        String hostHeader = null;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty()) continue;
            if (!line.contains(":")) throw new IllegalArgumentException("Whoami: header line without ':' (" + line + ")");
            if (line.toLowerCase(Locale.ROOT).startsWith("host:")) hostHeader = line.substring(5).strip();
            headers.add(line);
        }
        String path = start[1];
        String origin = target == null ? "" : target.strip();
        if (path.matches("(?i)https?://.*")) {
            URI url = uri(path);
            if (origin.isEmpty()) origin = url.getScheme() + "://" + url.getRawAuthority();
            path = (url.getRawPath() == null || url.getRawPath().isEmpty() ? "/" : url.getRawPath())
                    + (url.getRawQuery() == null ? "" : "?" + url.getRawQuery());
        }
        if (origin.isEmpty()) {
            if (hostHeader == null) throw new IllegalArgumentException("Whoami: enter a target (https://host) or a Host header");
            origin = "https://" + hostHeader;
        }
        if (!origin.contains("://")) origin = "https://" + origin;
        URI service = uri(origin);
        String scheme = service.getScheme() == null ? "" : service.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https") || service.getHost() == null) {
            throw new IllegalArgumentException("Whoami: the target must be http(s)://host[:port]");
        }
        int port = service.getPort() > 0 ? service.getPort() : scheme.equals("https") ? 443 : 80;
        return new StoredRequestTemplate(start[0].toUpperCase(Locale.ROOT), scheme, service.getHost(), port,
                path.startsWith("/") ? path : "/" + path, headers, body);
    }

    /** The target field for {@code request} ("" when null); default ports are left out. */
    static String target(StoredRequestTemplate request) {
        if (request == null) return "";
        boolean defaultPort = request.port() == ("https".equalsIgnoreCase(request.scheme()) ? 443 : 80);
        return request.scheme() + "://" + request.host() + (defaultPort ? "" : ":" + request.port());
    }

    /** The raw text for {@code request} ("" when null). */
    static String raw(StoredRequestTemplate request) {
        if (request == null) return "";
        StringBuilder text = new StringBuilder(request.method()).append(' ').append(request.pathAndQuery()).append(" HTTP/1.1");
        request.headerLines().forEach(line -> text.append('\n').append(line));
        if (!request.body().isEmpty()) text.append("\n\n").append(request.body());
        return text.toString();
    }

    private static URI uri(String text) {
        try {
            return new URI(text);
        } catch (java.net.URISyntaxException invalid) {
            throw new IllegalArgumentException("Whoami: not a valid URL: " + text);
        }
    }
}
