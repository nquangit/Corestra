package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.flow.rule.InjectValueTemplate;
import dev.nquangit.corestra.http.transform.JsonCast;
import dev.nquangit.corestra.http.transform.PlaceholderPipe;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import dev.nquangit.corestra.http.transform.DynamicValues;
import java.util.*;

/** Strict, single-pass inline templates used exclusively by the Manual Testing workspace. */
public final class ManualRequestTemplate {
    /** Execution metadata opting into inline request templates. */
    public static final String ENABLED = "corestra.manual.templates";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ValueTransformService TRANSFORMS = new ValueTransformService();
    private static final DynamicValues DYNAMIC_VALUES = new DynamicValues();
    private ManualRequestTemplate() { }

    /** Renders path, headers and body; the explicit service destination is never variable-controlled. */
    public static StoredRequestTemplate render(StoredRequestTemplate t, Map<String, String> variables) {
        Map<String, String> values = DYNAMIC_VALUES.overlay(variables);
        return t.with(t.method(), t.scheme(), t.host(), t.port(), renderText(t.pathAndQuery(), values),
                t.headerLines().stream().map(line -> renderText(line, values)).toList(), renderText(t.body(), values));
    }

    /** Resolves {{key|transform}} once. Missing keys fail; deliberately empty values are allowed. */
    public static String render(String text, Map<String, String> variables) {
        return renderText(text, DYNAMIC_VALUES.overlay(variables));
    }

    private static String renderText(String text, Map<String, String> variables) {
        StringBuilder result = new StringBuilder();
        for (int cursor = 0; cursor < text.length();) {
            if (text.startsWith("\\{{", cursor)) { result.append("{{"); cursor += 3; continue; }
            if (!text.startsWith("{{", cursor)) { result.append(text.charAt(cursor++)); continue; }
            int start = cursor;
            int end = text.indexOf("}}", cursor + 2);
            if (end < 0) throw new IllegalArgumentException("Unclosed manual template placeholder");
            String expression = text.substring(cursor + 2, end);
            PlaceholderPipe.Expression parsed;
            try {
                parsed = PlaceholderPipe.parse(expression);
            } catch (IllegalArgumentException blank) {
                throw new IllegalArgumentException("Empty manual transform for " + PlaceholderPipe.keyOf(expression));
            }
            String key = parsed.key();
            boolean totp = key.startsWith(InjectValueTemplate.TOTP_PREFIX);
            if (totp) key = key.substring(InjectValueTemplate.TOTP_PREFIX.length());
            if (key.isBlank() || key.chars().anyMatch(c -> Character.isWhitespace(c) || c == '{' || c == '}'))
                throw new IllegalArgumentException("Invalid manual template variable");
            String value = variables.get(key);
            if (value == null) throw new IllegalArgumentException("Missing manual variable: " + key);
            if (totp) value = InjectValueTemplate.totpCode(key, value);
            for (String transform : parsed.transforms()) {
                if (transform.strip().equals("jsonEscape")) value = jsonEscape(value);
                else {
                    var converted = TRANSFORMS.apply(value, List.of(transform));
                    if (!converted.success()) throw new IllegalArgumentException("Manual transform failed for " + key);
                    value = converted.value();
                }
            }
            cursor = end + 2;
            if (JsonCast.of(parsed.transforms()).isPresent() && JsonCast.quoted(text, start, cursor)) {
                result.setLength(result.length() - 1); // "{{id|number}}" -> 42: drop the JSON string's quotes
                cursor++;
            }
            result.append(value);
        }
        return result.toString();
    }

    /**
     * Distinct variable keys the path, headers and body reference, in order: {@code {{key|transform}}} gives
     * {@code key}, {@code {{totp:key}}} gives {@code key}; escaped, malformed, runtime, PKCE and profile placeholders are skipped.
     */
    public static List<String> variableKeys(StoredRequestTemplate t) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        List<String> texts = new ArrayList<>(); texts.add(t.pathAndQuery()); texts.addAll(t.headerLines()); texts.add(t.body());
        for (String text : texts) {
            for (int cursor = 0; cursor < text.length();) {
                if (text.startsWith("\\{{", cursor)) { cursor += 3; continue; }
                if (!text.startsWith("{{", cursor)) { cursor++; continue; }
                int end = text.indexOf("}}", cursor + 2);
                if (end < 0) break;
                String key = PlaceholderPipe.keyOf(text.substring(cursor + 2, end));
                if (key.startsWith(InjectValueTemplate.TOTP_PREFIX)) key = key.substring(InjectValueTemplate.TOTP_PREFIX.length());
                if (!key.isBlank() && key.chars().noneMatch(c -> Character.isWhitespace(c) || c == '{' || c == '}')
                        && !DynamicValues.isRuntimeKey(key) && !dev.nquangit.corestra.http.transform.PkceValues.isPkceKey(key)
                        && !dev.nquangit.corestra.http.transform.ProfileValues.isProfileKey(key)) keys.add(key);
                cursor = end + 2;
            }
        }
        return List.copyOf(keys);
    }

    /** Escapes literal opening braces so copied captured data cannot become executable placeholders. */
    public static String literal(String value) { return value.replace("{{", "\\{{"); }

    /** Escapes the content of a JSON string, without adding surrounding quotes. */
    public static String jsonEscape(String value) {
        try { String json = JSON.writeValueAsString(value); return json.substring(1, json.length() - 1); }
        catch (JsonProcessingException e) { throw new IllegalArgumentException("Could not escape JSON string"); }
    }
}
