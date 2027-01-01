package dev.nquangit.corestra.flow.rule;

import dev.nquangit.corestra.http.transform.JsonCast;
import dev.nquangit.corestra.http.transform.PlaceholderPipe;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import dev.nquangit.corestra.http.transform.ValueTransformService;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Parses injection templates against the flat variable keys used by Flowise execution.
 * {@code {{totp:key}}} renders the current TOTP code of the secret stored in {@code key}.
 */
public final class InjectValueTemplate {
    /** Placeholder prefix that turns a stored TOTP secret into its current code at render time. */
    public static final String TOTP_PREFIX = "totp:";
    private static final ValueTransformService TRANSFORMS = new ValueTransformService();

    private InjectValueTemplate() { }

    /** Validates a template and returns its distinct variable keys in declaration order. */
    public static List<String> variableKeys(String template) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        placeholders(template).forEach(placeholder -> keys.add(placeholder.key()));
        return List.copyOf(keys);
    }

    /** The keys among {@link #variableKeys} that hold a TOTP secret: {@code {{totp:key}}} or {@code {{key|totp}}}. */
    public static List<String> totpKeys(String template) {
        return placeholders(template).stream()
                .filter(placeholder -> placeholder.totp() || ValueTransformService.sendTimeOnlyError(placeholder.transforms()).isPresent())
                .map(Placeholder::key).distinct().toList();
    }

    /** Resolves every placeholder once; a missing value rejects the entire template. */
    public static String render(String template, Map<String, String> variables) {
        Objects.requireNonNull(variables, "variables");
        return replace(template, key -> {
            String value = variables.get(key);
            if (value == null) {
                throw new IllegalArgumentException("context variable '" + key + "' not found");
            }
            return value;
        }, true);
    }

    /** Renames placeholder keys without touching literal text or other variable names. */
    public static String rename(String template, Map<String, String> renames) {
        return replace(template, key -> renames.getOrDefault(key, key), false);
    }

    private static String replace(String template, Function<String, String> replacement, boolean resolve) {
        StringBuilder result = new StringBuilder();
        int cursor = 0;
        for (Placeholder placeholder : placeholders(template)) {
            result.append(template, cursor, placeholder.start());
            String value = replacement.apply(placeholder.key());
            if (!resolve) {
                value = "{{" + (placeholder.totp() ? TOTP_PREFIX : "") + value + placeholder.suffix() + "}}";
            } else {
                if (placeholder.totp()) value = totpCode(placeholder.key(), value);
                value = PlaceholderPipe.apply(placeholder.key(), value, placeholder.transforms(), TRANSFORMS);
            }
            cursor = placeholder.end();
            if (resolve && JsonCast.of(placeholder.transforms()).isPresent()
                    && JsonCast.quoted(template, placeholder.start(), cursor)) { // "{{id|number}}" -> 42
                result.setLength(result.length() - 1);
                cursor++;
            }
            result.append(value);
        }
        return result.append(template, cursor, template.length()).toString();
    }

    /** Current code for a stored secret; the error names the variable, never the secret. */
    public static String totpCode(String key, String secret) {
        try {
            long now = System.currentTimeMillis();
            return Totp.code(secret, TotpReplayGuard.sendTime(secret, now));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("TOTP secret in '" + key + "' is invalid: " + exception.getMessage(),
                    exception);
        }
    }

    private static List<Placeholder> placeholders(String template) {
        Objects.requireNonNull(template, "template");
        List<Placeholder> result = new ArrayList<>();
        int cursor = 0;
        while (cursor < template.length()) {
            int open = template.indexOf("{{", cursor);
            int close = template.indexOf("}}", cursor);
            if (close >= 0 && (open < 0 || close < open)) {
                throw new IllegalArgumentException("Template contains stray closing braces at " + close);
            }
            if (open < 0) break;
            close = template.indexOf("}}", open + 2);
            if (close < 0) {
                throw new IllegalArgumentException("Template contains an unclosed placeholder at " + open);
            }
            String inner = template.substring(open + 2, close);
            PlaceholderPipe.Expression expression = PlaceholderPipe.parse(inner); // {{key|transform|...}}
            int pipe = inner.indexOf('|');
            String suffix = pipe < 0 ? "" : inner.substring(inner.substring(0, pipe).stripTrailing().length());
            String key = expression.key();
            if (key.isEmpty() || key.chars().anyMatch(ch -> Character.isWhitespace(ch) || ch == '{' || ch == '}')
                    || (close + 2 < template.length() && template.charAt(close + 2) == '}')) {
                throw new IllegalArgumentException("Template needs {{variableKey}}; blank, nested or malformed placeholders are not supported");
            }
            boolean totp = key.startsWith(TOTP_PREFIX);
            if (totp) {
                key = key.substring(TOTP_PREFIX.length());
                if (key.isEmpty()) {
                    throw new IllegalArgumentException("Template needs {{totp:variableKey}}; the secret's variable key is missing");
                }
            }
            result.add(new Placeholder(open, close + 2, key, totp, expression.transforms(), suffix));
            cursor = close + 2;
        }
        return result;
    }

    private record Placeholder(int start, int end, String key, boolean totp, List<String> transforms, String suffix) { }
}
