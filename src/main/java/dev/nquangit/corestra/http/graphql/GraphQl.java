package dev.nquangit.corestra.http.graphql;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * GraphQL over HTTP: finds the operations a request body carries. Bodies: a JSON object {@code {query, operationName,
 * variables}}, a JSON array of those (batch), or an {@code application/graphql} document; GET requests carry them in the
 * query string. A small hand-written tokenizer reads the document (comments, strings, block strings, braces); only what
 * identifies the request is kept (type, name, root fields, aliases, variables). Never throws: anything malformed or not
 * GraphQL is an empty list.
 */
public final class GraphQl {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** shortcut: documents above 1 MiB are not read (live-traffic criteria run this), raise if real APIs need it. */
    static final int MAX_DOCUMENT = 1 << 20;
    /** Tokens read per document; more is refused (bounds the work per live request). */
    static final int MAX_TOKENS = 50_000;
    /** Nesting of inline fragments / fragment spreads followed; deeper is refused (no stack overflow on proxy threads). */
    static final int MAX_DEPTH = 64;

    private GraphQl() { }

    /** Operations in a request body; empty when it is not GraphQL or does not parse. */
    public static List<GraphQlOperation> parse(String contentType, String body) {
        try {
            return parseBody(contentType, body);
        } catch (RuntimeException | StackOverflowError ignored) {
            return List.of();
        }
    }

    /** As {@link #parse}, and for a request without a body the {@code query}/{@code operationName} query-string parameters. */
    public static List<GraphQlOperation> parseRequest(String method, String target, String contentType, String body) {
        if (body != null && !body.isBlank()) return parse(contentType, body);
        try {
            return fromQueryString(target);
        } catch (RuntimeException | StackOverflowError ignored) {
            return List.of();
        }
    }

    /** The first operation, if any. */
    public static Optional<GraphQlOperation> first(String contentType, String body) {
        return parse(contentType, body).stream().findFirst();
    }

    /** Whether the body is GraphQL over HTTP. */
    public static boolean isGraphQl(String contentType, String body) {
        return !parse(contentType, body).isEmpty();
    }

    /** {@code query A, mutation B}: the labels of every operation, comma-separated. */
    public static String label(List<GraphQlOperation> operations) {
        return operations.stream().map(GraphQlOperation::label).collect(Collectors.joining(", "));
    }

    private static List<GraphQlOperation> parseBody(String contentType, String body) {
        if (body == null) return List.of();
        String text = body.strip();
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1).strip();
        if (text.isEmpty()) return List.of();
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("graphql") && !type.contains("json")) {
            ObjectNode envelope = MAPPER.createObjectNode().put("query", text);
            return document(0, text, "", MAPPER.createObjectNode(), envelope.toString(), false).map(List::of).orElse(List.of());
        }
        char c = text.charAt(0);
        if (c != '{' && c != '[') return List.of();
        JsonNode root;
        try {
            root = MAPPER.readTree(text);
        } catch (Exception notJson) {
            return List.of();
        }
        if (root == null) return List.of();
        if (root.isObject()) return element(root, 0, false).map(List::of).orElse(List.of());
        if (!root.isArray()) return List.of();
        List<GraphQlOperation> out = new ArrayList<>();
        for (int i = 0; i < root.size(); i++) element(root.get(i), i, true).ifPresent(out::add);
        return List.copyOf(out);
    }

    private static List<GraphQlOperation> fromQueryString(String target) {
        if (target == null) return List.of();
        int q = target.indexOf('?');
        if (q < 0) return List.of();
        ObjectNode element = MAPPER.createObjectNode();
        for (String pair : target.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            switch (key) {
                case "query", "operationName" -> element.put(key, value);
                case "variables", "extensions" -> {
                    try {
                        element.set(key, MAPPER.readTree(value));
                    } catch (Exception badJson) {
                        element.put(key, value);
                    }
                }
                default -> { }
            }
        }
        return element(element, 0, false).map(List::of).orElse(List.of());
    }

    private static Optional<GraphQlOperation> element(JsonNode element, int index, boolean batched) {
        if (element == null || !element.isObject()) return Optional.empty();
        JsonNode query = element.get("query");
        JsonNode name = element.get("operationName");
        String operationName = name != null && name.isTextual() ? name.asText() : "";
        JsonNode variables = variables(element.get("variables"));
        String envelope = element.toString();
        if (query != null && query.isTextual()) {
            return document(index, query.asText(), operationName, variables, envelope, batched);
        }
        // Persisted query: no text, only the name (and usually extensions.persistedQuery).
        if (query == null && !operationName.isEmpty() && (element.has("extensions") || element.has("variables"))) {
            return Optional.of(new GraphQlOperation(index, "", operationName, List.of(), List.of(), variables, "", envelope, batched));
        }
        return Optional.empty();
    }

    private static JsonNode variables(JsonNode node) {
        if (node != null && node.isObject()) return node;
        if (node != null && node.isTextual()) {
            try {
                JsonNode parsed = MAPPER.readTree(node.asText());
                if (parsed != null && parsed.isObject()) return parsed;
            } catch (Exception ignored) {
                // not JSON: no variables
            }
        }
        return MAPPER.createObjectNode();
    }

    private static Optional<GraphQlOperation> document(int index, String query, String operationName, JsonNode variables,
                                                       String envelope, boolean batched) {
        if (query.length() > MAX_DOCUMENT) return Optional.empty();
        Parser parser;
        try {
            parser = new Parser(query);
            parser.document();
        } catch (ParseError | RuntimeException malformed) {
            return Optional.empty();
        }
        Parser.Operation selected = null;
        if (!operationName.isEmpty()) {
            selected = parser.operations.stream().filter(op -> op.name.equals(operationName)).findFirst().orElse(null);
        }
        if (selected == null) {
            selected = parser.operations.stream().filter(op -> !op.name.isEmpty()).findFirst()
                    .orElse(parser.operations.isEmpty() ? null : parser.operations.getFirst());
        }
        if (selected == null) return Optional.empty();
        List<GraphQlOperation.Field> fields = new ArrayList<>();
        try {
            parser.resolve(selected.selections, fields, new HashSet<>(), 0);
        } catch (ParseError tooDeep) {
            return Optional.empty();
        }
        String name = operationName.isEmpty() ? selected.name : operationName;
        return Optional.of(new GraphQlOperation(index, selected.type, name, fields, selected.variables, variables, query,
                envelope, batched));
    }

    private static final class ParseError extends Exception {
        ParseError(String message) {
            super(message, null, false, false);
        }
    }

    private enum Kind { PUNCT, SPREAD, NAME, NUMBER, STRING }

    private record Token(Kind kind, String text, int start, int end) {
        boolean is(String value) {
            return (kind == Kind.PUNCT || kind == Kind.NAME || kind == Kind.SPREAD) && text.equals(value);
        }
    }

    /** Selection at the root: a field, or a named fragment spread to resolve later. */
    private record Selection(GraphQlOperation.Field field, String spread) { }

    private static final class Parser {
        private final List<Token> tokens;
        private int pos;
        final List<Operation> operations = new ArrayList<>();
        final Map<String, List<Selection>> fragments = new HashMap<>();

        static final class Operation {
            String type = "query";
            String name = "";
            final List<String> variables = new ArrayList<>();
            List<Selection> selections = List.of();
        }

        Parser(String text) throws ParseError {
            this.tokens = tokenize(text);
        }

        void document() throws ParseError {
            if (tokens.isEmpty()) throw new ParseError("empty document");
            while (pos < tokens.size()) {
                Token token = peek();
                if (token.is("{")) {
                    Operation op = new Operation();
                    op.selections = selectionSet(0);
                    operations.add(op);
                } else if (token.is("query") || token.is("mutation") || token.is("subscription")) {
                    operations.add(operation());
                } else if (token.is("fragment")) {
                    pos++;
                    String name = name();
                    if (!next().is("on")) throw new ParseError("fragment without 'on'");
                    name();
                    directives();
                    fragments.put(name, selectionSet(0));
                } else {
                    throw new ParseError("not an executable definition: " + token.text());
                }
            }
        }

        private Operation operation() throws ParseError {
            Operation op = new Operation();
            op.type = next().text();
            if (pos < tokens.size() && peek().kind() == Kind.NAME) op.name = next().text();
            if (pos < tokens.size() && peek().is("(")) {
                pos++;
                int depth = 1;
                while (depth > 0) {
                    Token token = next();
                    if (token.is("$") && depth == 1) op.variables.add(name());
                    else if (opens(token)) depth++;
                    else if (closes(token)) depth--;
                }
            }
            directives();
            op.selections = selectionSet(0);
            return op;
        }

        /** A root selection set: fields and spreads of this level; nested sets are skipped. */
        private List<Selection> selectionSet(int depth) throws ParseError {
            if (depth > MAX_DEPTH) throw new ParseError("nested too deep");
            if (!next().is("{")) throw new ParseError("expected {");
            List<Selection> out = new ArrayList<>();
            while (!peek().is("}")) {
                Token token = next();
                if (token.kind() == Kind.SPREAD) {
                    Token after = peek();
                    if (after.is("on")) {
                        pos++;
                        name();
                        directives();
                        out.addAll(selectionSet(depth + 1));
                    } else if (after.is("@") || after.is("{")) {
                        directives();
                        out.addAll(selectionSet(depth + 1));
                    } else {
                        out.add(new Selection(null, name()));
                        directives();
                    }
                } else if (token.kind() == Kind.NAME) {
                    String alias = "", name = token.text();
                    if (pos < tokens.size() && peek().is(":")) {
                        pos++;
                        alias = name;
                        name = name();
                    }
                    Token last = tokens.get(pos - 1);
                    if (peek().is("(")) last = skipBalanced();
                    last = directives(last);
                    if (peek().is("{")) last = skipBalanced();
                    out.add(new Selection(new GraphQlOperation.Field(name, alias, token.start(), last.end()), null));
                } else {
                    throw new ParseError("unexpected " + token.text());
                }
            }
            pos++;
            if (out.isEmpty()) throw new ParseError("empty selection set");
            return out;
        }

        void resolve(List<Selection> selections, List<GraphQlOperation.Field> out, Set<String> seen, int depth) throws ParseError {
            if (depth > MAX_DEPTH) throw new ParseError("fragment spreads nested too deep");
            for (Selection selection : selections) {
                if (selection.field() != null) {
                    GraphQlOperation.Field f = selection.field();
                    out.add(depth > 0 ? new GraphQlOperation.Field(f.name(), f.alias(), -1, -1) : f);
                } else if (seen.add(selection.spread())) {
                    List<Selection> fragment = fragments.get(selection.spread());
                    if (fragment != null) resolve(fragment, out, seen, depth + 1);
                }
            }
        }

        private void directives() throws ParseError {
            directives(null);
        }

        private Token directives(Token last) throws ParseError {
            while (pos < tokens.size() && peek().is("@")) {
                pos++;
                last = tokens.get(pos);
                name();
                if (pos < tokens.size() && peek().is("(")) last = skipBalanced();
            }
            return last;
        }

        /** Skips a bracketed group starting at the current token; returns its closing token. */
        private Token skipBalanced() throws ParseError {
            int depth = 0;
            do {
                Token token = next();
                if (opens(token)) depth++;
                else if (closes(token)) depth--;
                if (depth == 0) return token;
            } while (true);
        }

        private String name() throws ParseError {
            Token token = next();
            if (token.kind() != Kind.NAME) throw new ParseError("expected a name, got " + token.text());
            return token.text();
        }

        private Token peek() throws ParseError {
            if (pos >= tokens.size()) throw new ParseError("unexpected end");
            return tokens.get(pos);
        }

        private Token next() throws ParseError {
            Token token = peek();
            pos++;
            return token;
        }

        private static boolean opens(Token t) {
            return t.is("{") || t.is("(") || t.is("[");
        }

        private static boolean closes(Token t) {
            return t.is("}") || t.is(")") || t.is("]");
        }

        private static List<Token> tokenize(String s) throws ParseError {
            List<Token> out = new ArrayList<>();
            int i = 0, n = s.length();
            while (i < n) {
                if (out.size() >= MAX_TOKENS) throw new ParseError("too many tokens");
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == ',' || c == '\uFEFF') {
                    i++;
                } else if (c == '#') {
                    while (i < n && s.charAt(i) != '\n' && s.charAt(i) != '\r') i++;
                } else if (c == '.') {
                    if (!s.startsWith("...", i)) throw new ParseError("stray .");
                    out.add(new Token(Kind.SPREAD, "...", i, i + 3));
                    i += 3;
                } else if ("!$&()[]{}:=@|".indexOf(c) >= 0) {
                    out.add(new Token(Kind.PUNCT, String.valueOf(c), i, i + 1));
                    i++;
                } else if (c == '_' || Character.isLetter(c) && c < 128) {
                    int start = i;
                    while (i < n && (s.charAt(i) == '_' || s.charAt(i) < 128 && Character.isLetterOrDigit(s.charAt(i)))) i++;
                    out.add(new Token(Kind.NAME, s.substring(start, i), start, i));
                } else if (c == '-' || c >= '0' && c <= '9') {
                    int start = i++;
                    while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '.'
                            || (s.charAt(i) == '+' || s.charAt(i) == '-') && (s.charAt(i - 1) == 'e' || s.charAt(i - 1) == 'E'))) i++;
                    out.add(new Token(Kind.NUMBER, s.substring(start, i), start, i));
                } else if (c == '"') {
                    int start = i;
                    if (s.startsWith("\"\"\"", i)) {
                        i += 3;
                        while (true) {
                            if (i >= n) throw new ParseError("unterminated block string");
                            if (s.startsWith("\\\"\"\"", i)) i += 4;
                            else if (s.startsWith("\"\"\"", i)) { i += 3; break; }
                            else i++;
                        }
                    } else {
                        i++;
                        while (true) {
                            if (i >= n) throw new ParseError("unterminated string");
                            char d = s.charAt(i);
                            if (d == '\\') i += 2;
                            else if (d == '"') { i++; break; }
                            else i++;
                        }
                    }
                    out.add(new Token(Kind.STRING, "\"", start, i));
                } else {
                    throw new ParseError("unexpected character");
                }
            }
            return out;
        }
    }
}
