package dev.nquangit.corestra.access.template;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.http.graphql.GraphQl;
import dev.nquangit.corestra.http.graphql.GraphQlOperation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GraphQL helpers for Access templates: split a batch into one request per operation, and repeat a root field under
 * aliases with other argument values (one request asking for many objects: the GraphQL IDOR / rate-limit bypass).
 * Template placeholders ({@code {{data.id}}}, also unquoted JSON values) survive both.
 */
public final class GraphQlTemplates {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{[^{}]+}}");
    private static final Pattern ARGUMENT = Pattern.compile(
            "([_A-Za-z]\\w*)\\s*:\\s*(\\$\\w+|\"(?:[^\"\\\\]|\\\\.)*\"|-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?|[_A-Za-z]\\w*)");
    private static final Pattern DIGITS = Pattern.compile("-?\\d+");

    private GraphQlTemplates() { }

    /** One request of a split batch. */
    public record Part(String label, StoredRequestTemplate request) { }

    /** One request per operation of a batch body; empty unless the body is a JSON array of 2+ operations. */
    public static List<Part> split(StoredRequestTemplate request) {
        Protected body = Protected.of(request.body(), json(request));
        List<GraphQlOperation> operations = GraphQl.parse(contentType(request), body.text);
        if (operations.size() < 2 || !operations.getFirst().batched()) return List.of();
        List<Part> parts = new ArrayList<>();
        for (GraphQlOperation operation : operations) {
            parts.add(new Part(operation.label(), withBody(request, body.restore(operation.envelope()))));
        }
        return List.copyOf(parts);
    }

    /** Root field names of a single-operation body, in order (empty when there is none or it is a batch). */
    public static List<String> fieldNames(StoredRequestTemplate request) {
        GraphQlOperation operation = single(request, Protected.of(request.body(), json(request)));
        return operation == null ? List.of() : operation.rootFields().stream().map(GraphQlOperation.Field::name).toList();
    }

    /** Argument names of root field {@code fieldIndex}, in order. */
    public static List<String> arguments(StoredRequestTemplate request, int fieldIndex) {
        GraphQlOperation operation = single(request, Protected.of(request.body(), json(request)));
        if (operation == null || fieldIndex < 0 || fieldIndex >= operation.rootFields().size()) return List.of();
        return argumentsOf(operation, operation.rootFields().get(fieldIndex)).keySet().stream().toList();
    }

    /**
     * A copy whose root field {@code fieldIndex} is followed by one aliased copy ({@code v1}, {@code v2}, …) per value, with
     * {@code argument} set to that value. The original field stays first (its variables stay used). Values that are
     * whole numbers are written as numbers unless the original was a string literal.
     *
     * @throws IllegalArgumentException with a readable reason when the body cannot be rewritten
     */
    public static StoredRequestTemplate aliasVariants(StoredRequestTemplate request, int fieldIndex, String argument, List<String> values) {
        if (values.isEmpty()) throw new IllegalArgumentException("Give at least one value");
        boolean json = json(request);
        Protected body = Protected.of(request.body(), json);
        GraphQlOperation operation = single(request, body);
        if (operation == null) throw new IllegalArgumentException("The body is not a single GraphQL operation (split a batch first)");
        if (fieldIndex < 0 || fieldIndex >= operation.rootFields().size()) throw new IllegalArgumentException("No such root field");
        GraphQlOperation.Field field = operation.rootFields().get(fieldIndex);
        if (field.start() < 0) throw new IllegalArgumentException("'" + field.name() + "' comes from a fragment; inline it first");
        Map<String, int[]> arguments = argumentsOf(operation, field);
        int[] span = arguments.get(argument);
        if (span == null) throw new IllegalArgumentException("'" + field.name() + "' has no argument '" + argument + "'");
        String query = operation.query();
        String text = query.substring(field.start(), field.end());
        int nameAt = field.alias().isEmpty() ? 0 : text.indexOf(field.name(), text.indexOf(':') + 1);
        int relStart = span[0] - field.start() - nameAt, relEnd = span[1] - field.start() - nameAt;
        String bare = text.substring(nameAt);
        boolean quoted = query.charAt(span[0]) == '"';
        StringBuilder copies = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);
            String literal = !quoted && DIGITS.matcher(value).matches() ? value : quote(value);
            copies.append(" v").append(i + 1).append(": ").append(bare, 0, relStart).append(literal).append(bare.substring(relEnd));
        }
        String rewritten = query.substring(0, field.end()) + copies + query.substring(field.end());
        String newBody;
        if (json) {
            try {
                ObjectNode root = (ObjectNode) MAPPER.readTree(body.text);
                root.put("query", rewritten);
                newBody = root.toString();
            } catch (JsonProcessingException | ClassCastException e) {
                throw new IllegalArgumentException("The JSON body cannot be rewritten");
            }
        } else {
            newBody = rewritten;
        }
        return withBody(request, body.restore(newBody));
    }

    /** Argument name → [start, end) of its value in the query text, for the field's own argument list. */
    private static Map<String, int[]> argumentsOf(GraphQlOperation operation, GraphQlOperation.Field field) {
        Map<String, int[]> out = new LinkedHashMap<>();
        if (field.start() < 0) return out;
        String query = operation.query();
        int open = query.indexOf(field.name(), field.alias().isEmpty() ? field.start() : query.indexOf(':', field.start()) + 1)
                + field.name().length();
        while (open < field.end() && Character.isWhitespace(query.charAt(open))) open++;
        if (open >= field.end() || query.charAt(open) != '(') return out;
        int close = matchingParen(query, open, field.end());
        if (close < 0) return out;
        // Only top-level arguments: blank nested objects/lists out so their keys do not count.
        String inner = flatten(query.substring(open + 1, close));
        Matcher matcher = ARGUMENT.matcher(inner);
        while (matcher.find()) {
            out.putIfAbsent(matcher.group(1), new int[]{open + 1 + matcher.start(2), open + 1 + matcher.end(2)});
        }
        return out;
    }

    private static int matchingParen(String s, int open, int limit) {
        int depth = 0;
        for (int i = open; i < limit; i++) {
            char c = s.charAt(i);
            if (c == '"') {
                i++;
                while (i < limit && s.charAt(i) != '"') i += s.charAt(i) == '\\' ? 2 : 1;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** Replaces nested {@code {…}} / {@code […]} groups with spaces (same length), strings kept. */
    private static String flatten(String args) {
        char[] out = args.toCharArray();
        int depth = 0;
        for (int i = 0; i < out.length; i++) {
            char c = out[i];
            if (c == '"') {
                int start = i;
                i++;
                while (i < out.length && out[i] != '"') i += out[i] == '\\' ? 2 : 1;
                if (depth > 0) for (int j = start; j <= Math.min(i, out.length - 1); j++) out[j] = ' ';
                continue;
            }
            if (c == '{' || c == '[') depth++;
            if (depth > 0) out[i] = ' ';
            if ((c == '}' || c == ']') && depth > 0) depth--;
        }
        return new String(out);
    }

    private static GraphQlOperation single(StoredRequestTemplate request, Protected body) {
        List<GraphQlOperation> operations = GraphQl.parse(contentType(request), body.text);
        return operations.size() == 1 && !operations.getFirst().batched() ? operations.getFirst() : null;
    }

    private static String quote(String value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static StoredRequestTemplate withBody(StoredRequestTemplate request, String body) {
        return request.with(request.method(), request.scheme(), request.host(), request.port(), request.pathAndQuery(),
                request.headerLines(), body);
    }

    private static String contentType(StoredRequestTemplate request) {
        return request.headerLines().stream().filter(line -> line.regionMatches(true, 0, "Content-Type:", 0, 13))
                .map(line -> line.substring(13).strip()).findFirst().orElse("");
    }

    private static boolean json(StoredRequestTemplate request) {
        String type = contentType(request).toLowerCase(Locale.ROOT);
        return !(type.contains("graphql") && !type.contains("json"));
    }

    /** A body whose {@code {{placeholders}}} are swapped for markers the parsers accept, and back. */
    private static final class Protected {
        final String text;
        private final Map<String, String> markers = new LinkedHashMap<>();

        private Protected(String original, boolean json) {
            StringBuilder out = new StringBuilder();
            Matcher matcher = PLACEHOLDER.matcher(original);
            int last = 0;
            boolean inString = false;
            for (int i = 0; matcher.find(); i++) {
                for (int j = last; j < matcher.start(); j++) {
                    char c = original.charAt(j);
                    if (c == '\\') j++;
                    else if (c == '"') inString = !inString;
                }
                String marker = "__corestra_ph_" + i + "__";
                boolean bare = json && !inString;
                out.append(original, last, matcher.start()).append(bare ? "\"" + marker + "\"" : marker);
                markers.put(bare ? "\"" + marker + "\"" : marker, matcher.group());
                last = matcher.end();
            }
            this.text = out.append(original.substring(last)).toString();
        }

        static Protected of(String body, boolean json) {
            return new Protected(body == null ? "" : body, json);
        }

        String restore(String value) {
            String out = value;
            for (Map.Entry<String, String> marker : markers.entrySet()) out = out.replace(marker.getKey(), marker.getValue());
            return out;
        }
    }

    /** Whether a template body is GraphQL (any operation). */
    public static boolean isGraphQl(StoredRequestTemplate request) {
        return !GraphQl.parse(contentType(request), Protected.of(request.body(), json(request)).text).isEmpty();
    }

}
