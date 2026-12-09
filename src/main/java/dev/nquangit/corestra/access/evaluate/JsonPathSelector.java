package dev.nquangit.corestra.access.evaluate;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import com.jayway.jsonpath.spi.json.JacksonJsonNodeJsonProvider;
import com.jayway.jsonpath.spi.mapper.JacksonMappingProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Corestra's single JSON selector: every rule that picks a value out of a JSON body uses it.
 *
 * <p>Simple paths keep their historical meaning: {@code user.ssn}, {@code $.user.ssn},
 * {@code items[0].id}, {@code items[*].id}, {@code items.0.id}, {@code $[0].id}; a field name
 * applied to an array is applied to every element, so {@code ssn} also matches
 * {@code [{"ssn":"…"}]}. Any other path is standard JSONPath (Jayway): {@code $..id},
 * {@code $.items[?(@.role=='admin')].id}, {@code $['a.b']}, {@code $.items[-1]},
 * {@code [0,1]}; a path without {@code $} is rooted automatically. {@code pointer:/a/0} is
 * JSON Pointer. Missing and JSON {@code null} nodes are never returned.</p>
 */
public final class JsonPathSelector {
    private static final int MAX_RESULTS = 10_000;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    static {
        // Jayway builds internal configurations from its global defaults (e.g. for [?(@.flag)] filters);
        // the stock defaults need json-smart, which the shaded jar excludes.
        Configuration.setDefaults(new Configuration.Defaults() {
            private final JacksonJsonNodeJsonProvider json = new JacksonJsonNodeJsonProvider(MAPPER);
            private final JacksonMappingProvider mapping = new JacksonMappingProvider(MAPPER);
            @Override public com.jayway.jsonpath.spi.json.JsonProvider jsonProvider() { return json; }
            @Override public java.util.Set<Option> options() { return java.util.EnumSet.noneOf(Option.class); }
            @Override public com.jayway.jsonpath.spi.mapper.MappingProvider mappingProvider() { return mapping; }
        });
    }

    /** Jayway configuration over Jackson trees, shared by every JSONPath query in Corestra. */
    public static final Configuration JAYWAY = Configuration.builder()
            .jsonProvider(new JacksonJsonNodeJsonProvider(MAPPER))
            .mappingProvider(new JacksonMappingProvider(MAPPER)).build();
    private static final Configuration PATHS = JAYWAY.addOptions(Option.AS_PATH_LIST, Option.SUPPRESS_EXCEPTIONS);
    private static final Pattern NORMALIZED_STEP = Pattern.compile("\\['((?:[^'\\\\]|\\\\.)*)'\\]|\\[(\\d+)\\]");

    /** Where a JSONPath match lives: its container and field name, or array index (field null). */
    public record Location(JsonNode parent, String field, int index) { }

    private JsonPathSelector() {
    }

    /**
     * Returns every node matching the path.
     *
     * @param root parsed JSON document, or null
     * @param path path expression
     * @return matching nodes in document order; empty when nothing matches or the path is blank
     */
    public static List<JsonNode> select(JsonNode root, String path) {
        if (root == null || path == null || path.isBlank()) {
            return List.of();
        }
        String trimmed = path.strip();
        if (trimmed.startsWith("pointer:")) {
            try {
                JsonNode node = root.at(JsonPointer.compile(trimmed.substring(8)));
                return node.isMissingNode() || node.isNull() ? List.of() : List.of(node);
            } catch (IllegalArgumentException invalid) {
                return List.of();
            }
        }
        List<String> steps = steps(trimmed);
        if (steps == null) {
            return query(root, rooted(trimmed));
        }
        List<JsonNode> current = List.of(root);
        for (String step : steps) {
            List<JsonNode> next = new ArrayList<>();
            for (JsonNode node : current) {
                apply(node, step, next);
                if (next.size() > MAX_RESULTS) {
                    break;
                }
            }
            current = next;
            if (current.isEmpty()) {
                return List.of();
            }
        }
        return current.stream().filter(node -> !node.isMissingNode() && !node.isNull()).toList();
    }

    /**
     * Whether a JSON body holds a non-null value at {@code path}; with {@code expected} set, whether
     * any match's text equals it. A body that is not JSON never matches.
     */
    public static boolean bodyMatches(String body, String path, String expected) {
        List<String> values = bodyValues(body, path);
        String want = expected == null ? "" : expected.strip();
        return want.isEmpty() ? !values.isEmpty() : values.contains(want);
    }

    /** Comparable text of every value {@code path} selects in a JSON body; empty when the body is not JSON. */
    public static List<String> bodyValues(String body, String path) {
        if (body == null || body.isBlank() || path == null || path.isBlank()) {
            return List.of();
        }
        try {
            return select(MAPPER.readTree(body), path).stream().map(JsonPathSelector::comparableText).toList();
        } catch (Exception notJson) {
            return List.of();
        }
    }

    /** Returns a syntax error for the path, or empty when it is usable (legacy, JSONPath or pointer:). */
    public static Optional<String> validate(String path) {
        if (path == null || path.isBlank()) {
            return Optional.of("JSON path is empty");
        }
        String trimmed = path.strip();
        try {
            if (trimmed.startsWith("pointer:")) {
                JsonPointer.compile(trimmed.substring(8));
            } else if (steps(trimmed) == null) {
                JsonPath.compile(rooted(trimmed));
            }
            return Optional.empty();
        } catch (RuntimeException invalid) {
            return Optional.of("Invalid JSON path: " + Objects.requireNonNullElse(invalid.getMessage(),
                    invalid.getClass().getSimpleName()));
        }
    }

    /** Whether the path needs the JSONPath engine (it is not a simple dot/index path or pointer:). */
    public static boolean isQuery(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String trimmed = path.strip();
        return !trimmed.startsWith("pointer:") && steps(trimmed) == null;
    }

    /**
     * Returns where each JSONPath match sits, so callers can replace or skip it in place.
     * A match on the document root has a null parent. Invalid paths return no locations.
     */
    public static List<Location> locations(JsonNode root, String path) {
        if (root == null || path == null || path.isBlank()) {
            return List.of();
        }
        List<String> normalized = new ArrayList<>();
        try {
            Object result = JsonPath.compile(rooted(path.strip())).read(root, PATHS);
            if (result instanceof Iterable<?> items) {
                for (Object item : items) {
                    normalized.add(item instanceof JsonNode node ? node.asText() : String.valueOf(item));
                }
            }
        } catch (RuntimeException invalid) {
            return List.of();
        }
        List<Location> out = new ArrayList<>();
        for (String location : normalized) {
            JsonNode parent = null;
            JsonNode current = root;
            String field = null;
            int index = -1;
            Matcher step = NORMALIZED_STEP.matcher(location);
            while (step.find() && current != null) {
                parent = current;
                field = step.group(1) == null ? null : step.group(1).replace("\\'", "'").replace("\\\\", "\\");
                index = field == null ? Integer.parseInt(step.group(2)) : -1;
                current = field == null ? current.get(index) : current.get(field);
            }
            if (current != null && out.size() < MAX_RESULTS) {
                out.add(new Location(parent, field, index));
            }
        }
        return out;
    }

    /** Prefixes {@code $} (or {@code $.}) to a JSONPath written without its root. */
    public static String rooted(String path) {
        if (path.startsWith("$")) return path;
        return path.startsWith(".") || path.startsWith("[") ? "$" + path : "$." + path;
    }

    private static List<JsonNode> query(JsonNode root, String path) {
        try {
            JsonPath compiled = JsonPath.compile(path);
            Object result = compiled.read(root, JAYWAY);
            JsonNode value = result instanceof JsonNode node ? node : MAPPER.valueToTree(result);
            List<JsonNode> matches = new ArrayList<>();
            if (!compiled.isDefinite() && value != null && value.isArray()) {
                value.forEach(matches::add);
            } else if (value != null) {
                matches.add(value);
            }
            return matches.stream().filter(node -> !node.isMissingNode() && !node.isNull()).limit(MAX_RESULTS).toList();
        } catch (RuntimeException notFoundOrInvalid) {
            return List.of();
        }
    }

    private static void apply(JsonNode node, String step, List<JsonNode> out) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }
        if ("[*]".equals(step)) {
            if (node.isArray() || node.isObject()) {
                node.forEach(out::add);
            }
            return;
        }
        if (step.startsWith("[")) {
            int index = Integer.parseInt(step.substring(1, step.length() - 1));
            if (node.isArray() && index < node.size()) {
                out.add(node.get(index));
            }
            return;
        }
        if (node.isObject()) {
            JsonNode child = node.get(step);
            if (child != null) {
                out.add(child);
            }
            return;
        }
        if (node.isArray()) {
            if (isIndex(step)) {
                int index = Integer.parseInt(step);
                if (index < node.size()) {
                    out.add(node.get(index));
                }
                return;
            }
            for (JsonNode element : node) {
                if (element.isObject()) {
                    JsonNode child = element.get(step);
                    if (child != null) {
                        out.add(child);
                    }
                }
            }
        }
    }

    /**
     * Splits a path into field names and bracket steps ({@code [3]}, {@code [*]}).
     *
     * @return steps, or null when the path is malformed
     */
    private static List<String> steps(String path) {
        String value = path;
        if (value.equals("$")) {
            return List.of();
        }
        if (value.startsWith("$.")) {
            value = value.substring(2);
        } else if (value.startsWith("$[")) {
            value = value.substring(1);
        }
        List<String> steps = new ArrayList<>();
        for (String segment : value.split("\\.", -1)) {
            String remaining = segment.strip();
            if (remaining.isEmpty()) {
                return null;
            }
            int bracket = remaining.indexOf('[');
            String field = bracket < 0 ? remaining : remaining.substring(0, bracket);
            if (!field.isEmpty()) {
                steps.add(field);
            }
            while (bracket >= 0) {
                int close = remaining.indexOf(']', bracket);
                if (close < 0) {
                    return null;
                }
                String inside = remaining.substring(bracket + 1, close).strip();
                if (!"*".equals(inside) && !isIndex(inside)) {
                    return null;
                }
                steps.add("[" + inside + "]");
                if (close + 1 == remaining.length()) {
                    bracket = -1;
                } else if (remaining.charAt(close + 1) == '[') {
                    bracket = close + 1;
                } else {
                    return null;
                }
            }
        }
        return steps;
    }

    private static boolean isIndex(String value) {
        if (value.isEmpty() || value.length() > 9) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if (!Character.isDigit(value.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns a node's comparable text: plain text for scalars, JSON for containers.
     *
     * @param node JSON node
     * @return comparable text
     */
    public static String comparableText(JsonNode node) {
        Objects.requireNonNull(node, "node");
        return node.isValueNode() ? node.asText() : node.toString();
    }
}
