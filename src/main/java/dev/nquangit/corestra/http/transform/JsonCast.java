package dev.nquangit.corestra.http.transform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * JSON type casts {@code number}, {@code bool} and {@code json}. As transforms they only validate the value.
 * As the last transform of a placeholder that fills a whole JSON string ({@code "{{id|number}}"}) the
 * renderers drop the surrounding quotes, and a JSON path inject rule writes a node of that type, so a
 * template stays valid JSON while the request carries a typed value.
 */
public final class JsonCast {
    private static final Set<String> CASTS = Set.of("number", "bool", "json");
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private JsonCast() {
    }

    /** Validates {@code value} for {@code cast}; messages never echo the value. Returns it stripped. */
    static String check(String cast, String value) {
        String text = value.strip();
        switch (cast) {
            case "number" -> {
                if (!NUMBER.matcher(text).matches()) throw new IllegalArgumentException("not a JSON number");
            }
            case "bool" -> {
                if (!text.equals("true") && !text.equals("false")) throw new IllegalArgumentException("not true or false");
            }
            default -> {
                try {
                    if (text.isEmpty() || JSON.readTree(text) == null) throw new IllegalArgumentException("not valid JSON");
                } catch (JsonProcessingException e) {
                    throw new IllegalArgumentException("not valid JSON");
                }
            }
        }
        return text;
    }

    /** Whether {@code value} passes {@code cast}. */
    public static boolean valid(String cast, String value) {
        try {
            check(cast, value);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** The cast that keeps a JSON node's type: number, bool, json (object/array), or null for strings and null. */
    public static String forNode(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null) return null;
        return node.isNumber() ? "number" : node.isBoolean() ? "bool" : node.isContainerNode() ? "json" : null;
    }

    /** The cast ({@code number}, {@code bool} or {@code json}) when it is the last transform of the chain. */
    public static Optional<String> of(List<String> transforms) {
        if (transforms == null || transforms.isEmpty()) return Optional.empty();
        String last = transforms.getLast().strip().toLowerCase(Locale.ROOT);
        return CASTS.contains(last) ? Optional.of(last) : Optional.empty();
    }

    /**
     * Whether the placeholder at {@code text[start, end)} fills a whole JSON string: an unescaped {@code "} right
     * before it and a {@code "} right after it.
     */
    public static boolean quoted(CharSequence text, int start, int end) {
        return start > 0 && end < text.length() && text.charAt(start - 1) == '"' && text.charAt(end) == '"'
                && (start < 2 || text.charAt(start - 2) != '\\');
    }
}
