package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import dev.nquangit.corestra.http.WireText;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Stores a transport-neutral HTTP request template for a flow step.
 *
 * <p>{@code httpVersion} and {@code bodyBase64} are written only when they carry something: a version other than
 * HTTP/1.1, and the captured body bytes when they are not plain UTF-8 text (binary, multipart uploads). The raw bytes are
 * sent while the rendered body still equals {@link #body()}; a value written into it leaves the other bytes as they are.</p>
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
public final class StoredRequestTemplate {
    private final String method;
    private final String scheme;
    private final String host;
    private final int port;
    private final String pathAndQuery;
    private final List<String> headerLines;
    private final String body;
    @JsonInclude(JsonInclude.Include.NON_NULL) private final String httpVersion;
    @JsonInclude(JsonInclude.Include.NON_NULL) private final String bodyBase64;

    /**
     * Creates a stored request template.
     *
     * @param method the HTTP method
     * @param scheme the URL scheme
     * @param host the target host
     * @param port the target port
     * @param pathAndQuery the request path and query string
     * @param headerLines the raw header lines in wire order
     * @param body the request body as text
     */
    public StoredRequestTemplate(String method, String scheme, String host, int port, String pathAndQuery,
                                 List<String> headerLines, String body) {
        this(method, scheme, host, port, pathAndQuery, headerLines, body, null, (String) null);
    }

    /** A template that keeps the captured HTTP version (null = HTTP/1.1) and body bytes (null = {@code body} as text). */
    public StoredRequestTemplate(String method, String scheme, String host, int port, String pathAndQuery,
                                 List<String> headerLines, String body, String httpVersion, byte[] rawBody) {
        this(method, scheme, host, port, pathAndQuery, headerLines, body, httpVersion,
                rawBody == null ? null : java.util.Base64.getEncoder().encodeToString(rawBody));
    }

    @JsonCreator
    StoredRequestTemplate(
            @JsonProperty("method") String method,
            @JsonProperty("scheme") String scheme,
            @JsonProperty("host") String host,
            @JsonProperty("port") int port,
            @JsonProperty("pathAndQuery") String pathAndQuery,
            @JsonProperty("headerLines") List<String> headerLines,
            @JsonProperty("body") String body,
            @JsonProperty("httpVersion") String httpVersion,
            @JsonProperty("bodyBase64") String bodyBase64) {
        this.method = normalizeRequiredText(method, "method");
        this.scheme = normalizeRequiredText(scheme, "scheme");
        this.host = normalizeRequiredText(host, "host");
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }
        this.port = port;
        this.pathAndQuery = normalizeRequiredText(pathAndQuery, "pathAndQuery");
        this.headerLines = normalizeHeaders(headerLines);
        this.body = body == null ? "" : body;
        String version = httpVersion == null ? "" : httpVersion.strip().toUpperCase(java.util.Locale.ROOT);
        this.httpVersion = version.isEmpty() || version.equals(DEFAULT_HTTP_VERSION) ? null : version;
        this.bodyBase64 = bodyBase64 == null || bodyBase64.isBlank() ? null : bodyBase64;
    }

    private static final String DEFAULT_HTTP_VERSION = "HTTP/1.1";

    /** A copy with these parts; the HTTP version is kept, and so are the raw body bytes around an edit of {@code body}. */
    public StoredRequestTemplate with(String method, String scheme, String host, int port, String pathAndQuery,
                                      List<String> headerLines, String body) {
        String next = body == null ? "" : body;
        if (bodyBase64 == null || next.equals(this.body)) {
            return new StoredRequestTemplate(method, scheme, host, port, pathAndQuery, headerLines, next, httpVersion, bodyBase64);
        }
        String edited = WireText.edited(this.body, next);
        return new StoredRequestTemplate(method, scheme, host, port, pathAndQuery, headerLines, edited, httpVersion,
                WireText.isRaw(edited) && WireText.isRaw(this.body) ? WireText.bytes(edited) : null);
    }

    /** {@link #body()} as Burp writes it, one char per byte: typed text as UTF-8, binary bytes as they are. */
    public String wireBody() {
        return bodyBase64 == null ? WireText.of(body) : body;
    }

    /** The HTTP version of the request line ({@code HTTP/1.1} unless captured otherwise, e.g. {@code HTTP/2}). */
    public String httpVersion() {
        return httpVersion == null ? DEFAULT_HTTP_VERSION : httpVersion;
    }

    /** The captured body bytes when they are not plain text, else null (send {@link #body()}). */
    @JsonIgnore
    public byte[] rawBody() {
        try {
            return bodyBase64 == null ? null : java.util.Base64.getDecoder().decode(bodyBase64);
        } catch (IllegalArgumentException corrupt) {
            return null; // a hand-edited document: fall back to the text body
        }
    }

    /**
     * Returns the HTTP method.
     *
     * @return the HTTP method
     */
    public String method() {
        return method;
    }

    /**
     * Returns the URL scheme.
     *
     * @return the URL scheme
     */
    public String scheme() {
        return scheme;
    }

    /**
     * Returns the target host.
     *
     * @return the target host
     */
    public String host() {
        return host;
    }

    /**
     * Returns the target port.
     *
     * @return the target port
     */
    public int port() {
        return port;
    }

    /** Returns the Host header value sent for this template: the host, plus the port when it is not the scheme default. */
    public String authority() {
        boolean defaultPort = ("https".equalsIgnoreCase(scheme) && port == 443)
                || ("http".equalsIgnoreCase(scheme) && port == 80);
        return defaultPort ? host : host + ":" + port;
    }

    /**
     * Returns the request path and query string.
     *
     * @return the request path and query string
     */
    public String pathAndQuery() {
        return pathAndQuery;
    }

    /**
     * Returns the raw header lines.
     *
     * @return the raw header lines
     */
    public List<String> headerLines() {
        return headerLines;
    }

    /**
     * Returns the request body text.
     *
     * @return the request body text
     */
    public String body() {
        return body;
    }

    /**
     * Compares this template to another object.
     *
     * @param other the candidate object
     * @return {@code true} when the objects are equal, otherwise {@code false}
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof StoredRequestTemplate that)) {
            return false;
        }
        return port == that.port
                && Objects.equals(method, that.method)
                && Objects.equals(scheme, that.scheme)
                && Objects.equals(host, that.host)
                && Objects.equals(pathAndQuery, that.pathAndQuery)
                && Objects.equals(headerLines, that.headerLines)
                && Objects.equals(body, that.body)
                && Objects.equals(httpVersion, that.httpVersion)
                && Objects.equals(bodyBase64, that.bodyBase64);
    }

    /**
     * Returns the hash code for this template.
     *
     * @return the hash code for this template
     */
    @Override
    public int hashCode() {
        return Objects.hash(method, scheme, host, port, pathAndQuery, headerLines, body, httpVersion, bodyBase64);
    }

    /**
     * Returns a diagnostic string representation.
     *
     * @return a diagnostic string representation
     */
    @Override
    public String toString() {
        return "StoredRequestTemplate{" +
                "method='" + method + '\'' +
                ", scheme='" + scheme + '\'' +
                ", host='" + host + '\'' +
                ", port=" + port +
                ", pathAndQuery='" + pathAndQuery + '\'' +
                ", headerLines=" + headerLines +
                ", bodyLength=" + body.length() +
                '}';
    }

    private static String normalizeRequiredText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.strip();
    }

    private static List<String> normalizeHeaders(List<String> headerLines) {
        if (headerLines == null) {
            return List.of();
        }

        List<String> normalized = new ArrayList<>();
        for (String headerLine : headerLines) {
            if (headerLine != null && !headerLine.isBlank()) {
                normalized.add(headerLine.strip());
            }
        }
        return List.copyOf(normalized);
    }
}
