package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.http.inject.RequestMutationResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;

/**
 * Applies string-based injection results through Montoya's immutable request mutation API.
 * This preserves the original service, HTTP version, custom Host value, and untouched binary
 * body while allowing Montoya to maintain framing headers when a body actually changes.
 */
public final class HttpRequestMutationAdapter {
    private HttpRequestMutationAdapter() {
    }

    /**
     * Applies a mutation result to the original request.
     *
     * @param original original Montoya request
     * @param mutated mutation result
     * @return immutable mutated request
     */
    public static HttpRequest apply(HttpRequest original, RequestMutationResult mutated) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(mutated, "mutated");

        RequestLine requestLine = parseRequestLine(mutated.requestLine(), original.method(), original.path());
        String originalBody = Objects.requireNonNullElse(original.bodyToString(), "");
        String mutatedBody = Objects.requireNonNullElse(mutated.body(), "");
        boolean bodyChanged = !originalBody.equals(mutatedBody);

        List<String> originalHeaderLines = original.headers() == null ? List.of() : original.headers().stream()
                .map(header -> header.name() + ": " + header.value())
                .toList();
        if (Objects.equals(normalizeMethod(original.method()), requestLine.method())
                && Objects.equals(normalizePath(original.path()), requestLine.path())
                && originalHeaderLines.equals(mutated.headers())
                && !bodyChanged) {
            return original;
        }

        HttpRequest updated = original.withMethod(requestLine.method()).withPath(WireText.keepBytes(requestLine.path()));

        List<HttpHeader> desiredHeaders = new ArrayList<>();
        for (String line : mutated.headers()) {
            if (line == null || line.isBlank()) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).strip();
            if (bodyChanged && name.toLowerCase(Locale.ROOT).equals("content-length")) {
                continue;
            }
            desiredHeaders.add(HttpHeader.httpHeader(name, WireText.keepBytes(line.substring(colon + 1).stripLeading())));
        }

        updated = applyHeaderChanges(updated, original.headers() == null ? List.of() : original.headers(),
                desiredHeaders, bodyChanged);
        if (bodyChanged) {
            updated = updated.withBody(WireText.edited(originalBody, mutatedBody));
        }
        return updated;
    }

    /**
     * Edits only the header names whose values changed. Removing and re-adding every header (the old way) also
     * removed and re-added Host, which Burp maps to {@code :authority} on HTTP/2, and the Host could go missing
     * from a request whose only change was a rendered placeholder. Unchanged headers keep their place.
     */
    private static HttpRequest applyHeaderChanges(HttpRequest request, List<HttpHeader> originalHeaders,
            List<HttpHeader> desiredHeaders, boolean bodyChanged) {
        Map<String, List<HttpHeader>> before = byName(originalHeaders);
        Map<String, List<HttpHeader>> after = byName(desiredHeaders);
        // withBody refreshes Content-Length itself.
        if (bodyChanged) before.remove("content-length");
        List<HttpHeader> removed = new ArrayList<>();
        List<HttpHeader> added = new ArrayList<>();
        HttpRequest updated = request;
        for (Map.Entry<String, List<HttpHeader>> entry : before.entrySet()) {
            List<HttpHeader> old = entry.getValue();
            List<HttpHeader> now = after.getOrDefault(entry.getKey(), List.of());
            if (lines(old).equals(lines(now))) continue;
            if (old.size() == 1 && now.size() == 1) {
                updated = updated.withUpdatedHeader(now.get(0).name(), now.get(0).value());
            } else {
                removed.addAll(old);
                added.addAll(now);
            }
        }
        after.forEach((name, now) -> {
            if (!before.containsKey(name)) added.addAll(now);
        });
        if (!removed.isEmpty()) updated = updated.withRemovedHeaders(removed);
        if (!added.isEmpty()) updated = updated.withAddedHeaders(added);
        return updated;
    }

    private static Map<String, List<HttpHeader>> byName(List<HttpHeader> headers) {
        Map<String, List<HttpHeader>> grouped = new LinkedHashMap<>();
        for (HttpHeader header : headers) {
            grouped.computeIfAbsent(header.name().toLowerCase(Locale.ROOT), key -> new ArrayList<>()).add(header);
        }
        return grouped;
    }

    private static List<String> lines(List<HttpHeader> headers) {
        return headers.stream().map(header -> header.name() + ": " + header.value()).toList();
    }

    private static RequestLine parseRequestLine(String raw, String fallbackMethod, String fallbackPath) {
        String line = Objects.requireNonNullElse(raw, "").strip();
        int firstSpace = line.indexOf(' ');
        int lastSpace = line.lastIndexOf(' ');
        if (firstSpace <= 0 || lastSpace <= firstSpace) {
            return new RequestLine(normalizeMethod(fallbackMethod), normalizePath(fallbackPath));
        }
        return new RequestLine(
                normalizeMethod(line.substring(0, firstSpace)),
                normalizePath(line.substring(firstSpace + 1, lastSpace)));
    }

    private static String normalizeMethod(String method) {
        return method == null || method.isBlank() ? "GET" : method.strip();
    }

    private static String normalizePath(String path) {
        return path == null || path.isBlank() ? "/" : path.strip();
    }

    private record RequestLine(String method, String path) {
    }
}
