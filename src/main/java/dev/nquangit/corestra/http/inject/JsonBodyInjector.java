package dev.nquangit.corestra.http.inject;

import com.fasterxml.jackson.databind.JsonNode;
import dev.nquangit.corestra.http.json.JsonPathSelector;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Injects a value at a dot-path location within a JSON request body.
 *
 * <p>The path notation uses dots to separate object field names, for example
 * {@code "data.user.token"} refers to {@code root → data → user → token}.
 * Intermediate nodes that are missing are created as new {@link ObjectNode} instances.
 *
 * <p>{@link WriteStrategy#OVERWRITE} always writes the value; {@link WriteStrategy#APPEND}
 * and {@link WriteStrategy#SKIP_IF_PRESENT} both skip writing when the target field already
 * contains a non-null, non-missing value.
 *
 * <p>The new value is spliced into the original text at the matched node, so formatting, escapes and
 * duplicate keys elsewhere in the body are kept. A new field goes after the last member of its object.
 * If a location cannot be found in the text, the body is reserialised and the outcome's
 * {@link InjectionOutcome#note()} says so.
 *
 * <p>Failures (invalid JSON, non-object intermediate node) are reported via a returned
 * {@link InjectionOutcome} rather than by throwing exceptions.
 */
public final class JsonBodyInjector {

    private static final JsonNodeFactory EXACT_NODES = JsonNodeFactory.withExactBigDecimals(true);

    private final ObjectMapper mapper;

    /**
     * Creates a {@code JsonBodyInjector} with a default {@link ObjectMapper}.
     */
    public JsonBodyInjector() {
        // Decimals are kept as exact BigDecimals so untouched fields such as 1.10 are re-serialised
        // unchanged instead of being rounded through double.
        this.mapper = new ObjectMapper()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .setNodeFactory(EXACT_NODES);
    }

    /**
     * Injects {@code value} at the dot-path {@code jsonPath} inside {@code body}.
     *
     * @param body      the JSON body string to mutate; must not be {@code null}
     * @param jsonPath  the dot-separated path to the target field; must not be {@code null}
     * @param value     the string value to write; must not be {@code null}
     * @param strategy  {@link WriteStrategy#OVERWRITE} to always write;
     *                  {@link WriteStrategy#APPEND} or {@link WriteStrategy#SKIP_IF_PRESENT}
     *                  to skip if the path already holds a non-null value
     * @return an {@link InjectionOutcome} carrying the mutated JSON or a failure message
     */
    public InjectionOutcome inject(String body, String jsonPath, String value, WriteStrategy strategy) {
        return inject(body, jsonPath, value, strategy, null);
    }

    /**
     * Like {@link #inject(String, String, String, WriteStrategy)}, but {@code cast} ({@code number}, {@code bool},
     * {@code json}; see {@link dev.nquangit.corestra.http.transform.JsonCast}) fixes the written node's type instead
     * of keeping the type of the value being replaced; null keeps the existing behaviour.
     */
    public InjectionOutcome inject(String body, String jsonPath, String value, WriteStrategy strategy, String cast) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(jsonPath, "jsonPath");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(strategy, "strategy");

        if (body.isBlank()) return InjectionOutcome.failure("Empty JSON body");
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (JsonProcessingException e) {
            // Parser messages can include excerpts of credentials or scan payloads. Locations
            // are sufficient to diagnose malformed JSON without copying request data to logs.
            var location = e.getLocation();
            return InjectionOutcome.failure("Invalid JSON body" + (location == null ? ""
                    : " at line " + location.getLineNr() + ", column " + location.getColumnNr()));
        }

        List<PathStep> steps = parsePath(jsonPath);
        if (steps == null && JsonPathSelector.isQuery(jsonPath)) {
            return injectQuery(body, root, jsonPath, value, strategy, cast);
        }
        if (steps == null) {
            return InjectionOutcome.failure("Invalid JSON path '" + jsonPath + "'");
        }
        if (!(root instanceof ObjectNode) && !(root instanceof ArrayNode
                && (steps.getFirst().isIndex() || steps.getFirst().ambiguous()))) {
            return InjectionOutcome.failure("JSON root is not an object");
        }

        JsonNode current = root;
        List<Object> currentPath = new ArrayList<>();
        Edit first = null; // the outermost node this rule changes or creates
        for (int i = 0; i < steps.size() - 1; i++) {
            PathStep step = steps.get(i).resolve(current);
            PathStep nextStep = steps.get(i + 1);
            if (step.isIndex()) {
                if (!(current instanceof ArrayNode array) || step.index() >= array.size()) {
                    return InjectionOutcome.failure("Cannot traverse path '" + jsonPath + "': no array element at index "
                            + step.index());
                }
                current = array.get(step.index());
                currentPath.add(step.index());
                continue;
            }
            if (!(current instanceof ObjectNode object)) {
                return InjectionOutcome.failure(
                        "Cannot traverse path '" + jsonPath + "': node before '" + step.field() + "' is not an object");
            }
            JsonNode child = object.get(step.field());
            if ((child == null || child.isNull()) && !nextStep.isIndex()) {
                if (first == null) first = new Edit(List.copyOf(currentPath), object, step.field(), child == null);
                ObjectNode newNode = mapper.createObjectNode();
                object.set(step.field(), newNode);
                current = newNode;
            } else if (child instanceof ObjectNode || child instanceof ArrayNode) {
                current = child;
            } else {
                return InjectionOutcome.failure(
                        "Cannot traverse path '" + jsonPath + "': node at '" + step.field() + "' is not an object");
            }
            currentPath.add(step.field());
        }

        PathStep leaf = steps.getLast().resolve(current);
        JsonNode existing;
        if (leaf.isIndex()) {
            if (!(current instanceof ArrayNode array) || leaf.index() >= array.size()) {
                return InjectionOutcome.failure("Cannot write path '" + jsonPath + "': no array element at index "
                        + leaf.index());
            }
            existing = array.get(leaf.index());
        } else if (current instanceof ObjectNode object) {
            existing = object.get(leaf.field());
        } else {
            return InjectionOutcome.failure(
                    "Cannot write path '" + jsonPath + "': node before '" + leaf.field() + "' is not an object");
        }

        if (strategy == WriteStrategy.APPEND || strategy == WriteStrategy.SKIP_IF_PRESENT) {
            if (existing != null && !existing.isNull() && !existing.isMissingNode()) {
                String strategyLabel = strategy == WriteStrategy.SKIP_IF_PRESENT ? "SKIP_IF_PRESENT" : "APPEND";
                return InjectionOutcome.skipped("Path '" + jsonPath + "' already has a value; skipped (" + strategyLabel + " strategy)");
            }
        }

        JsonNode replacement;
        try {
            replacement = cast == null ? typedValue(existing, value) : castValue(cast, value);
        } catch (JsonProcessingException | NumberFormatException e) {
            return InjectionOutcome.failure("Value is not valid for cast '" + cast + "'");
        }
        if (leaf.isIndex()) {
            ((ArrayNode) current).set(leaf.index(), replacement);
        } else {
            ((ObjectNode) current).set(leaf.field(), replacement);
        }
        if (first == null) {
            first = new Edit(List.copyOf(currentPath), current, leaf.isIndex() ? leaf.index() : leaf.field(),
                    existing == null);
        }
        return splice(body, root, List.of(first));
    }

    /**
     * Writes every existing node a JSONPath query ({@code $..token}, filters, {@code ['a.b']})
     * selects. Queries never create fields: no match is a failure.
     */
    private InjectionOutcome injectQuery(String body, JsonNode root, String jsonPath, String value, WriteStrategy strategy, String cast) {
        if (JsonPathSelector.validate(jsonPath).isPresent()) {
            return InjectionOutcome.failure("Invalid JSON path '" + jsonPath + "'");
        }
        List<JsonPathSelector.Location> locations = JsonPathSelector.locations(root, jsonPath).stream()
                .filter(location -> location.parent() != null).toList();
        if (locations.isEmpty()) {
            return InjectionOutcome.failure("JSON path '" + jsonPath + "' matched no existing value");
        }
        Map<JsonNode, List<Object>> paths = new IdentityHashMap<>();
        treePaths(root, new ArrayList<>(), paths);
        List<Edit> edits = new ArrayList<>();
        for (JsonPathSelector.Location location : locations) {
            JsonNode existing = location.field() == null ? location.parent().get(location.index())
                    : location.parent().get(location.field());
            if (strategy != WriteStrategy.OVERWRITE && existing != null && !existing.isNull() && !existing.isMissingNode()) {
                continue;
            }
            JsonNode replacement;
            try {
                replacement = cast == null ? typedValue(existing, value) : castValue(cast, value);
            } catch (JsonProcessingException | NumberFormatException e) {
                return InjectionOutcome.failure("Value is not valid for cast '" + cast + "'");
            }
            if (location.field() == null) ((ArrayNode) location.parent()).set(location.index(), replacement);
            else ((ObjectNode) location.parent()).set(location.field(), replacement);
            List<Object> parentPath = paths.get(location.parent());
            edits.add(new Edit(parentPath, location.parent(),
                    location.field() == null ? (Object) location.index() : location.field(), false));
        }
        if (edits.isEmpty()) {
            return InjectionOutcome.skipped("Path '" + jsonPath + "' already has a value; skipped (" + strategy + " strategy)");
        }
        return splice(body, root, edits);
    }

    /**
     * One change: replace the value at {@code parentPath + key}, or insert {@code key} into the object at
     * {@code parentPath}. {@code parent} is the (already mutated) container holding the new node.
     */
    private record Edit(List<Object> parentPath, JsonNode parent, Object key, boolean insert) { }

    /** Writes each edit into the original text; reserialises the tree only when an edit has no place in the text. */
    private InjectionOutcome splice(String body, JsonNode root, List<Edit> edits) {
        try {
            Map<List<Object>, int[]> spans = JsonSpans.index(body, mapper);
            List<int[]> ranges = new ArrayList<>(); // start, end, edit index
            List<String> texts = new ArrayList<>();
            for (Edit edit : edits) {
                JsonNode node = edit.key() instanceof Integer index ? edit.parent().get(index)
                        : edit.parent().get((String) edit.key());
                String text = mapper.writeValueAsString(node);
                int[] span;
                if (edit.parentPath() == null) {
                    span = null;
                } else if (edit.insert()) {
                    span = spans.get(edit.parentPath());
                    if (span != null) {
                        int at = span[1] - 1; // the object's closing brace
                        while (at > span[0] && Character.isWhitespace(body.charAt(at - 1))) at--;
                        boolean empty = body.charAt(at - 1) == '{';
                        text = (empty ? "" : ",") + mapper.writeValueAsString(edit.key()) + ":" + text;
                        span = new int[] {at, at};
                    }
                } else {
                    List<Object> path = new ArrayList<>(edit.parentPath());
                    path.add(edit.key());
                    span = spans.get(path);
                }
                if (span == null) return reserialised(root, "location not found in the original text");
                ranges.add(new int[] {span[0], span[1], texts.size()});
                texts.add(text);
            }
            ranges.sort((a, b) -> Integer.compare(b[0], a[0]));
            StringBuilder out = new StringBuilder(body);
            int limit = Integer.MAX_VALUE;
            for (int[] range : ranges) {
                if (range[1] > limit) return reserialised(root, "matches overlap");
                out.replace(range[0], range[1], texts.get(range[2]));
                limit = range[0];
            }
            return InjectionOutcome.success(out.toString());
        } catch (JsonProcessingException e) {
            return InjectionOutcome.failure("Failed to serialise mutated JSON: " + e.getOriginalMessage());
        }
    }

    private InjectionOutcome reserialised(JsonNode root, String reason) throws JsonProcessingException {
        return InjectionOutcome.success(mapper.writeValueAsString(root),
                "body reserialised (" + reason + "): formatting and escapes outside the value may have changed");
    }

    /**
     * Character spans {@code [start, end)} in {@code body} of every existing value {@code jsonPath} selects, found as
     * {@link #inject} finds them (simple paths walk the same steps, queries use {@link JsonPathSelector#locations}).
     * A string value's span includes its quotes. Empty when the body is not JSON or nothing matches; reads only.
     */
    public static List<int[]> valueSpans(String body, String jsonPath) {
        if (body == null || body.isBlank() || jsonPath == null || jsonPath.isBlank()) return List.of();
        ObjectMapper mapper = readMapper();
        try {
            JsonNode root = mapper.readTree(body);
            if (root == null) return List.of();
            Map<List<Object>, int[]> spans = JsonSpans.index(body, mapper);
            List<PathStep> steps = parsePath(jsonPath);
            if (steps == null) {
                Map<JsonNode, List<Object>> paths = new IdentityHashMap<>();
                treePaths(root, new ArrayList<>(), paths);
                List<int[]> out = new ArrayList<>();
                for (JsonPathSelector.Location location : JsonPathSelector.locations(root, jsonPath)) {
                    List<Object> path = new ArrayList<>(location.parent() == null ? List.of()
                            : paths.getOrDefault(location.parent(), List.of()));
                    if (location.parent() != null) path.add(location.field() == null ? location.index() : location.field());
                    int[] span = spans.get(path);
                    if (span != null) out.add(span.clone());
                }
                return out;
            }
            List<Object> path = walk(root, steps);
            int[] span = path == null ? null : spans.get(path);
            return span == null ? List.of() : List.of(span.clone());
        } catch (JsonProcessingException | RuntimeException notJson) {
            return List.of();
        }
    }

    /**
     * Where {@link #inject} would create {@code jsonPath} in {@code body} when it does not exist yet: the offset right
     * after the last member of the deepest existing object on the path (right after <code>{</code> when it is empty)
     * and the field names that would be created there, outermost first. Empty when the path exists, is a query
     * (queries never create), or cannot be created (a missing array element, a non-object on the way).
     */
    public static java.util.Optional<Creation> creationPoint(String body, String jsonPath) {
        if (body == null || body.isBlank() || jsonPath == null || jsonPath.isBlank()) return java.util.Optional.empty();
        List<PathStep> steps = parsePath(jsonPath);
        if (steps == null) return java.util.Optional.empty();
        ObjectMapper mapper = readMapper();
        try {
            JsonNode current = mapper.readTree(body);
            if (!(current instanceof ObjectNode) && !(current instanceof ArrayNode)) return java.util.Optional.empty();
            List<Object> path = new ArrayList<>();
            for (int i = 0; i < steps.size(); i++) {
                PathStep step = steps.get(i).resolve(current);
                if (step.isIndex()) {
                    if (!(current instanceof ArrayNode array) || step.index() >= array.size()) return java.util.Optional.empty();
                    current = array.get(step.index());
                    path.add(step.index());
                    continue;
                }
                if (!(current instanceof ObjectNode object)) return java.util.Optional.empty();
                if (object.has(step.field())) {
                    current = object.get(step.field());
                    path.add(step.field());
                    continue;
                }
                List<String> created = new ArrayList<>();
                for (int j = i; j < steps.size(); j++) {
                    if (steps.get(j).isIndex()) return java.util.Optional.empty(); // the injector never creates elements
                    created.add(steps.get(j).field());
                }
                int[] span = JsonSpans.index(body, mapper).get(path);
                if (span == null) return java.util.Optional.empty();
                int close = span[1] - 1; // the object's '}'
                int at = close;
                while (at > span[0] + 1 && Character.isWhitespace(body.charAt(at - 1))) at--;
                return java.util.Optional.of(new Creation(at, List.copyOf(created)));
            }
            return java.util.Optional.empty();
        } catch (JsonProcessingException | RuntimeException notJson) {
            return java.util.Optional.empty();
        }
    }

    /** A JSON field {@link #inject} would create: insertion offset in the body and the new field names. */
    public record Creation(int offset, List<String> fields) { }

    /** Path of the node {@code steps} reach the way {@link #inject} walks them, or null when one is missing. */
    private static List<Object> walk(JsonNode root, List<PathStep> steps) {
        JsonNode current = root;
        List<Object> path = new ArrayList<>();
        for (PathStep raw : steps) {
            PathStep step = raw.resolve(current);
            if (step.isIndex()) {
                if (!(current instanceof ArrayNode array) || step.index() >= array.size()) return null;
                current = array.get(step.index());
                path.add(step.index());
            } else {
                if (!(current instanceof ObjectNode object) || !object.has(step.field())) return null;
                current = object.get(step.field());
                path.add(step.field());
            }
        }
        return path;
    }

    private static ObjectMapper readMapper() {
        return new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).setNodeFactory(EXACT_NODES);
    }

    /** Records the path of every container node, by identity, so query locations can be found in the text. */
    private static void treePaths(JsonNode node, List<Object> path, Map<JsonNode, List<Object>> out) {
        if (!node.isContainerNode()) return;
        out.put(node, List.copyOf(path));
        if (node instanceof ArrayNode array) {
            for (int index = 0; index < array.size(); index++) {
                path.add(index);
                treePaths(array.get(index), path, out);
                path.removeLast();
            }
        } else {
            for (var entry : node.properties()) {
                path.add(entry.getKey());
                treePaths(entry.getValue(), path, out);
                path.removeLast();
            }
        }
    }

    /**
     * Character spans {@code [start, end)} of every value in a JSON text Jackson already accepted, keyed by path
     * (field name or array index). A duplicate key maps to its last occurrence, the one Jackson keeps.
     */
    private static final class JsonSpans {
        private final String text;
        private final ObjectMapper mapper;
        private final Map<List<Object>, int[]> spans = new HashMap<>();
        private int pos;

        private JsonSpans(String text, ObjectMapper mapper) {
            this.text = text;
            this.mapper = mapper;
        }

        static Map<List<Object>, int[]> index(String text, ObjectMapper mapper) throws JsonProcessingException {
            JsonSpans scanner = new JsonSpans(text, mapper);
            scanner.value(new ArrayList<>());
            return scanner.spans;
        }

        private void value(List<Object> path) throws JsonProcessingException {
            whitespace();
            int start = pos;
            char c = text.charAt(pos);
            if (c == '{' || c == '[') {
                pos++;
                whitespace();
                if (text.charAt(pos) == (c == '{' ? '}' : ']')) {
                    pos++;
                } else {
                    for (int index = 0; ; index++) {
                        if (c == '{') {
                            whitespace();
                            int nameStart = pos;
                            skipString();
                            String raw = text.substring(nameStart, pos);
                            path.add(raw.indexOf('\\') < 0 ? raw.substring(1, raw.length() - 1)
                                    : mapper.readValue(raw, String.class));
                            whitespace();
                            pos++; // ':'
                        } else {
                            path.add(index);
                        }
                        value(path);
                        path.removeLast();
                        whitespace();
                        if (text.charAt(pos++) != ',') break;
                    }
                }
            } else if (c == '"') {
                skipString();
            } else {
                while (pos < text.length() && "{}[],: \t\r\n".indexOf(text.charAt(pos)) < 0) pos++;
            }
            spans.put(List.copyOf(path), new int[] {start, pos});
        }

        private void skipString() {
            pos++;
            while (text.charAt(pos) != '"') pos += text.charAt(pos) == '\\' ? 2 : 1;
            pos++;
        }

        private void whitespace() {
            while (pos < text.length() && " \t\r\n".indexOf(text.charAt(pos)) >= 0) pos++;
        }
    }

    /**
     * Keeps the JSON type of the value being replaced: a numeric field stays numeric when the new
     * value is a valid number and a boolean stays boolean for {@code true}/{@code false}. New
     * fields and every other case are written as strings, as before.
     */
    private static JsonNode typedValue(JsonNode existing, String value) {
        if (existing != null && existing.isNumber() && plainNumber(value.strip())) {
            try {
                BigDecimal number = new BigDecimal(value.strip());
                if (existing.isIntegralNumber() && number.scale() <= 0) {
                    return EXACT_NODES.numberNode(number.toBigIntegerExact());
                }
                return EXACT_NODES.numberNode(number);
            } catch (NumberFormatException | ArithmeticException ignored) {
                return TextNode.valueOf(value);
            }
        }
        if (existing != null && existing.isBoolean()) {
            String normalized = value.strip();
            if ("true".equals(normalized) || "false".equals(normalized)) {
                return BooleanNode.valueOf(Boolean.parseBoolean(normalized));
            }
        }
        return TextNode.valueOf(value);
    }

    /** A node of the cast's type; the value was already validated by the {@code number}/{@code bool}/{@code json} transform. */
    private JsonNode castValue(String cast, String value) throws JsonProcessingException {
        String text = value.strip();
        return switch (cast) {
            case "number" -> text.matches("-?[0-9]+") ? EXACT_NODES.numberNode(new java.math.BigInteger(text))
                    : EXACT_NODES.numberNode(new BigDecimal(text));
            case "bool" -> BooleanNode.valueOf(Boolean.parseBoolean(text));
            default -> mapper.readTree(text);
        };
    }

    /**
     * Accepts only plain JSON-style numbers ({@code 12}, {@code -3}, {@code 1.50}); values such as
     * {@code 007}, {@code +5} or {@code 1E3} stay strings so leading zeros and formats survive.
     */
    private static boolean plainNumber(String value) {
        return value.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?");
    }

    /**
     * Parses {@code a.b}, {@code $.a.b}, {@code a[0].b}, {@code a.0.b} and {@code $[0].b}.
     * A purely numeric segment is an array index; returns null for malformed paths.
     */
    private static List<PathStep> parsePath(String jsonPath) {
        String path = jsonPath.strip();
        if (path.startsWith("$.")) {
            path = path.substring(2);
        } else if (path.startsWith("$[")) {
            path = path.substring(1);
        }
        if (path.isEmpty()) {
            return null;
        }
        List<PathStep> steps = new ArrayList<>();
        for (String segment : path.split("\\.", -1)) {
            if (segment.isEmpty()) {
                return null;
            }
            int bracket = segment.indexOf('[');
            String field = bracket < 0 ? segment : segment.substring(0, bracket);
            if (!field.isEmpty()) {
                steps.add(isDigits(field) ? PathStep.dottedDigits(field) : PathStep.field(field));
            }
            while (bracket >= 0) {
                int close = segment.indexOf(']', bracket);
                if (close < 0) {
                    return null;
                }
                String inside = segment.substring(bracket + 1, close).strip();
                if (!isDigits(inside)) {
                    return null;
                }
                steps.add(PathStep.index(Integer.parseInt(inside)));
                if (close + 1 == segment.length()) {
                    bracket = -1;
                } else if (segment.charAt(close + 1) == '[') {
                    bracket = close + 1;
                } else {
                    return null;
                }
            }
        }
        return steps.isEmpty() ? null : steps;
    }

    private static boolean isDigits(String value) {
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
     * One path step. A dotted all-digit segment ({@code a.0.b}) is ambiguous: it is an array index
     * when applied to an array and an object key (e.g. {@code scores.2024}) otherwise.
     */
    private record PathStep(String field, int index, boolean ambiguous) {
        static PathStep field(String name) {
            return new PathStep(name, -1, false);
        }

        static PathStep index(int position) {
            return new PathStep(null, position, false);
        }

        static PathStep dottedDigits(String digits) {
            return new PathStep(digits, Integer.parseInt(digits), true);
        }

        boolean isIndex() {
            return field == null;
        }

        PathStep resolve(JsonNode current) {
            if (!ambiguous) {
                return this;
            }
            return current instanceof ArrayNode ? index(index) : field(field);
        }
    }

    /**
     * Represents the outcome of a single JSON injection attempt.
     *
     * <p>Use {@link #success(String)}, {@link #skipped(String)}, or {@link #failure(String)}
     * to construct instances.
     */
    public static final class InjectionOutcome {

        private final String body;
        private final String message;
        private final boolean succeeded;
        private final boolean skipped;
        private final String note;

        private InjectionOutcome(String body, String message, boolean succeeded, boolean skipped, String note) {
            this.body = body;
            this.message = message;
            this.succeeded = succeeded;
            this.skipped = skipped;
            this.note = note;
        }

        /**
         * Creates a successful outcome carrying the mutated JSON body.
         *
         * @param mutatedBody the serialised JSON after injection
         * @return a successful {@code InjectionOutcome}
         */
        public static InjectionOutcome success(String mutatedBody) {
            return new InjectionOutcome(mutatedBody, null, true, false, null);
        }

        /** A successful outcome whose body was reserialised instead of spliced; {@code note} says why. */
        static InjectionOutcome success(String mutatedBody, String note) {
            return new InjectionOutcome(mutatedBody, null, true, false, note);
        }

        /** Why the body was reserialised instead of spliced, or {@code null} when only the value changed. */
        public String note() {
            return note;
        }

        /**
         * Creates a skipped outcome when {@link WriteStrategy#APPEND} suppressed the write.
         *
         * @param reason a human-readable explanation
         * @return a skipped {@code InjectionOutcome} (treated as success for the body value)
         */
        public static InjectionOutcome skipped(String reason) {
            return new InjectionOutcome(null, reason, false, true, null);
        }

        /**
         * Creates a failed outcome carrying an error message.
         *
         * @param reason a human-readable description of the failure
         * @return a failed {@code InjectionOutcome}
         */
        public static InjectionOutcome failure(String reason) {
            return new InjectionOutcome(null, reason, false, false, null);
        }

        /**
         * Returns {@code true} when the injection mutated the JSON body.
         *
         * @return {@code true} on success
         */
        public boolean succeeded() {
            return succeeded;
        }

        /** Returns whether the configured write strategy deliberately preserved an existing value. */
        public boolean skipped() {
            return skipped;
        }

        /**
         * Returns the mutated JSON body, or {@code null} when the injection did not succeed.
         *
         * @return the mutated JSON, or {@code null}
         */
        public String body() {
            return body;
        }

        /**
         * Returns the diagnostic message, or {@code null} on success.
         *
         * @return the diagnostic message, or {@code null}
         */
        public String message() {
            return message;
        }
    }
}
