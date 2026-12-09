package dev.nquangit.corestra.session;

import dev.nquangit.corestra.http.transform.JsonCast;
import dev.nquangit.corestra.http.transform.PlaceholderPipe;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import dev.nquangit.corestra.http.transform.ValueTransformService;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Renders session-owned placeholders in request text. */
public final class RequestTemplateRenderer {
    /** Placeholder namespaces owned by this renderer. */
    public static final List<String> NAMESPACES = List.of("auth", "session", "credentials", "data", "runtime");

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{\\{\\s*(totp:)?((?:auth|session|credentials|data|runtime)\\.[A-Za-z0-9_.-]+)\\s*(\\|[^{}]*)?\\}\\}");
    private static final ValueTransformService TRANSFORMS = new ValueTransformService();

    private RequestTemplateRenderer() { }

    /**
     * Rendered request text and unresolved original placeholders.
     *
     * @param text rendered text
     * @param unresolved unresolved placeholders in first-seen order
     * @param changed whether at least one placeholder was replaced
     */
    public record Rendered(String text, List<String> unresolved, boolean changed) {
    }

    /** Renders owned placeholders using the supplied values and time. */
    public static Rendered render(String text, Map<String, String> values, long epochMillis) {
        String source = text == null ? "" : text;
        Map<String, String> variables = values == null ? Map.of() : values;
        Set<String> unresolved = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(source);
        StringBuilder output = new StringBuilder();
        boolean changed = false;
        int last = 0;
        while (matcher.find()) {
            String value = variables.get(matcher.group(2));
            if (value != null && matcher.group(1) != null) {
                try {
                    value = Totp.code(value, TotpReplayGuard.sendTime(value, epochMillis));
                } catch (IllegalArgumentException invalidSecret) {
                    value = null;
                }
            }
            List<String> transforms = List.of();
            try {
                if (matcher.group(3) != null) transforms = PlaceholderPipe.parse("x" + matcher.group(3)).transforms();
            } catch (IllegalArgumentException blankTransform) {
                value = null;
            }
            if (value != null && !transforms.isEmpty()) {
                try { // {{key|transform|...}}: a failing chain leaves the placeholder unresolved
                    value = PlaceholderPipe.apply(matcher.group(2), value, transforms, TRANSFORMS);
                } catch (IllegalArgumentException failedTransform) {
                    value = null;
                }
            }
            if (value == null) {
                unresolved.add(matcher.group());
                continue;
            }
            int start = matcher.start();
            int end = matcher.end();
            if (JsonCast.of(transforms).isPresent() && JsonCast.quoted(source, start, end)) { // "{{id|number}}" -> 42
                start--;
                end++;
            }
            output.append(source, last, start).append(value);
            last = end;
            changed = true;
        }
        output.append(source, last, source.length());
        return new Rendered(output.toString(), List.copyOf(unresolved), changed);
    }

    /** Returns whether text contains an owned placeholder. */
    public static boolean hasPlaceholder(String text) {
        return text != null && PLACEHOLDER.matcher(text).find();
    }

    /** Returns the ordinary placeholder for a key. */
    public static String placeholder(String key) {
        return "{{" + key + "}}";
    }

    /** Returns the TOTP placeholder for a key. */
    public static String totpPlaceholder(String key) {
        return "{{totp:" + key + "}}";
    }
}
