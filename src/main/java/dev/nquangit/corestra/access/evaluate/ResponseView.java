package dev.nquangit.corestra.access.evaluate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.nquangit.corestra.http.json.JsonPathSelector;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * A target response as Access rules read it: headers by name, the body decoded from {@code Content-Encoding}
 * gzip/deflate, and JSON found behind an XSSI prefix ({@code )]}'}, {@code while(1);}, {@code for(;;);}) or a
 * JSONP callback. Shared by evaluation profiles, row assertions and post-check assertions.
 */
public final class ResponseView {
    /** Largest decoded body; anything after it is dropped. */
    static final int MAX_DECODED_BODY = 4 * 1024 * 1024;
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Pattern XSSI = Pattern.compile(
            "^\\s*(?:\\)\\]\\}'\\s*,?|while\\s*\\(\\s*1\\s*\\)\\s*;|for\\s*\\(\\s*;\\s*;\\s*\\)\\s*;)");
    private static final Pattern JSONP = Pattern.compile("^\\s*[A-Za-z_$][\\w$.]*\\s*\\((.*)\\)\\s*;?\\s*$",
            Pattern.DOTALL);

    private final int statusCode;
    private final Map<String, String> headers;
    private final String body;
    private JsonNode json;
    private boolean jsonParsed;

    private ResponseView(int statusCode, Map<String, String> headers, String body) {
        this.statusCode = statusCode;
        this.headers = headers;
        this.body = body;
    }

    /**
     * Reads a raw response (status line, headers, blank line, body).
     *
     * @param statusCode response status code
     * @param rawResponse raw response text; the body as Burp's one-char-per-byte text
     * @return the response view
     */
    public static ResponseView of(int statusCode, String rawResponse) {
        String raw = Objects.requireNonNullElse(rawResponse, "");
        String[] sections = raw.split("\\r?\\n\\r?\\n", 2);
        String head = sections[0];
        String body = sections.length > 1 ? sections[1] : "";
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        String[] lines = head.split("\\r?\\n");
        for (int index = 1; index < lines.length; index++) {
            int colon = lines[index].indexOf(':');
            if (colon > 0) {
                headers.put(lines[index].substring(0, colon).strip().toLowerCase(Locale.ROOT),
                        lines[index].substring(colon + 1).strip());
            }
        }
        return new ResponseView(statusCode, Map.copyOf(headers),
                decoded(body, headers.getOrDefault("content-encoding", "")));
    }

    /** @return response status code */
    public int statusCode() {
        return statusCode;
    }

    /** @return body text, decoded from gzip/deflate when the response says so */
    public String body() {
        return body;
    }

    /**
     * Returns a header value.
     *
     * @param name header name, any case
     * @return the value, or empty
     */
    public Optional<String> header(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(headers.get(name.strip().toLowerCase(Locale.ROOT)));
    }

    /** @return the body as JSON (XSSI prefix and JSONP callback removed), or empty */
    public Optional<JsonNode> json() {
        if (!jsonParsed) {
            jsonParsed = true;
            json = parse(unwrapped(body));
        }
        return Optional.ofNullable(json);
    }

    /** @return true when the body has text but no JSON could be read from it, so JSON rules cannot be checked */
    public boolean notJson() {
        return !body.isBlank() && json().isEmpty();
    }

    /**
     * Returns every value a JSON selector matches.
     *
     * @param selector JSON selector (Corestra's shared syntax)
     * @return matches, empty when the selector is blank or the body is not JSON
     */
    public List<JsonNode> jsonValues(String selector) {
        if (selector == null || selector.isBlank()) {
            return List.of();
        }
        return JsonPathSelector.select(json().orElse(null), selector);
    }

    /**
     * Returns whether a regex is found in a text.
     *
     * @param text text to search
     * @param regex user regex
     * @return true when it is found; empty when the regex is invalid or runs too long
     */
    public static Optional<Boolean> finds(String text, String regex) {
        try {
            return Optional.of(dev.nquangit.corestra.http.Regexes.compile(Objects.requireNonNullElse(regex, ""), 0)
                    .matcher(dev.nquangit.corestra.http.Regexes.bounded(Objects.requireNonNullElse(text, ""))).find());
        } catch (PatternSyntaxException | dev.nquangit.corestra.http.Regexes.Timeout invalid) {
            return Optional.empty();
        }
    }

    static String unwrapped(String body) {
        String text = XSSI.matcher(body).replaceFirst("");
        Matcher jsonp = JSONP.matcher(text);
        return jsonp.matches() ? jsonp.group(1) : text;
    }

    private static JsonNode parse(String text) {
        if (text.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(text);
        } catch (IOException | RuntimeException notJson) {
            return null;
        }
    }

    private static String decoded(String body, String contentEncoding) {
        String encoding = contentEncoding.toLowerCase(Locale.ROOT);
        if (body.isEmpty() || !(encoding.contains("gzip") || encoding.contains("deflate"))) {
            return body;
        }
        byte[] bytes = body.getBytes(StandardCharsets.ISO_8859_1);
        try (InputStream input = encoding.contains("gzip")
                ? new GZIPInputStream(new ByteArrayInputStream(bytes))
                : new InflaterInputStream(new ByteArrayInputStream(bytes), new Inflater(!zlibHeader(bytes)))) {
            return new String(input.readNBytes(MAX_DECODED_BODY), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException alreadyDecoded) {
            return body; // Burp usually hands bodies over decoded; keep them when they are not compressed after all
        }
    }

    private static boolean zlibHeader(byte[] bytes) {
        return bytes.length > 1 && (bytes[0] & 0x0F) == 8 && (((bytes[0] & 0xFF) << 8) | (bytes[1] & 0xFF)) % 31 == 0;
    }
}
