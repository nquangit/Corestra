package dev.nquangit.corestra.flow.rule;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clipboard text for extract/inject rules: {@code {"corestra":"rules","version":1,"extract":[…],"inject":[…]}}, the rules'
 * own Jackson form without ids. Written and read only through {@link #MAPPER}, so every quote, backslash and line break is
 * escaped exactly once; non-ASCII text stays literal.
 */
public final class RuleClipboard {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private static final String MARKER = "rules";
    private static final int VERSION = 1;
    private static final Pattern FENCE = Pattern.compile("```(?:json)?\\s*\\R(.*?)\\R?```", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private RuleClipboard() {
    }

    /** Rules read from the clipboard (with fresh ids) and one "name: reason" line per rule that failed validation. */
    public record Parsed(List<ExtractRule> extract, List<InjectRule> inject, List<String> errors) {
        public boolean isEmpty() {
            return extract.isEmpty() && inject.isEmpty();
        }
    }

    /** Pretty-printed clipboard JSON for the rules, ids omitted. */
    public static String write(List<ExtractRule> extract, List<InjectRule> inject) {
        ObjectNode root = MAPPER.createObjectNode().put("corestra", MARKER).put("version", VERSION);
        root.set("extract", withoutIds(extract));
        root.set("inject", withoutIds(inject));
        try {
            return MAPPER.writeValueAsString(root);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Rules could not be written as JSON", impossible);
        }
    }

    /**
     * Parses clipboard text (BOM, surrounding text of a {@code ```json} block and whitespace are ignored).
     *
     * @throws IllegalArgumentException when the text is not Corestra rule JSON (malformed JSON names line and column)
     */
    public static Parsed read(String text) {
        String json = text == null ? "" : text.replace("﻿", "").strip();
        Matcher fence = FENCE.matcher(json);
        if (fence.find()) json = fence.group(1).strip();
        if (json.isEmpty()) throw new IllegalArgumentException("The clipboard is empty.");
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException malformed) {
            var at = malformed.getLocation();
            throw new IllegalArgumentException("The clipboard is not valid JSON"
                    + (at == null ? "" : " (line " + at.getLineNr() + ", column " + at.getColumnNr() + ")")
                    + ": " + malformed.getOriginalMessage()
                    + ". Curly quotes from Word/Slack must be plain \" quotes.");
        }
        if (root == null || !root.isObject() || !MARKER.equals(root.path("corestra").asText(null))) {
            throw new IllegalArgumentException("The clipboard does not contain Corestra rules (missing \"corestra\": \"rules\").");
        }
        int version = root.path("version").asInt(VERSION);
        if (version > VERSION) {
            throw new IllegalArgumentException("These rules were copied from a newer Corestra (version " + version + "); update Corestra to paste them.");
        }
        List<String> errors = new ArrayList<>();
        return new Parsed(rules(root.path("extract"), ExtractRule.class, errors), rules(root.path("inject"), InjectRule.class, errors),
                List.copyOf(errors));
    }

    /** True when an inject rule carries a literal value (STATIC) or AWS SigV4 credentials, which copy would expose raw. */
    public static boolean hasSecrets(List<InjectRule> rules) {
        return rules.stream().anyMatch(rule -> rule.valueSourceType() == InjectRule.ValueSourceType.STATIC
                || rule.target() == InjectRule.Target.REQUEST_AWS_SIGV4);
    }

    private static ArrayNode withoutIds(List<?> rules) {
        ArrayNode array = MAPPER.createArrayNode();
        for (Object rule : rules) {
            ObjectNode node = MAPPER.valueToTree(rule);
            node.remove("id");
            array.add(node);
        }
        return array;
    }

    private static <T> List<T> rules(JsonNode array, Class<T> type, List<String> errors) {
        List<T> rules = new ArrayList<>();
        if (!array.isArray()) return rules;
        int index = 0;
        for (JsonNode node : array) {
            index++;
            String label = node.path("name").asText("").isBlank() ? type.getSimpleName() + " #" + index : node.path("name").asText();
            if (!node.isObject()) {
                errors.add(label + ": not a rule object");
                continue;
            }
            ObjectNode copy = ((ObjectNode) node).deepCopy().put("id", UUID.randomUUID().toString());
            try {
                rules.add(MAPPER.treeToValue(copy, type));
            } catch (JsonProcessingException | IllegalArgumentException invalid) {
                errors.add(label + ": " + reason(invalid));
            }
        }
        return rules;
    }

    private static String reason(Exception invalid) {
        Throwable cause = invalid;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        String message = cause instanceof JsonProcessingException json ? json.getOriginalMessage() : cause.getMessage();
        return message == null ? cause.getClass().getSimpleName() : message;
    }
}
