package dev.nquangit.corestra.http.transform;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pipe syntax shared by every placeholder renderer: {@code {{key | transform | transform:arg}}} resolves
 * {@code key}, then applies the transforms in order with {@link ValueTransformService}. {@code \|} is a literal
 * pipe inside an argument. Spaces around a transform name are ignored; an argument keeps its spaces
 * ({@code prefix:Bearer }).
 */
public final class PlaceholderPipe {
    private PlaceholderPipe() {
    }

    /**
     * A parsed placeholder expression.
     *
     * @param key the variable part before the first pipe, stripped (may carry a {@code totp:} prefix)
     * @param transforms transform specifications in order
     */
    public record Expression(String key, List<String> transforms) {
        public Expression {
            transforms = List.copyOf(transforms);
        }

        /** Whether at least one transform follows the key. */
        public boolean piped() {
            return !transforms.isEmpty();
        }
    }

    /** Parses {@code inner} (the text between the braces); a blank transform is rejected. */
    public static Expression parse(String inner) {
        List<String> parts = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        String text = Objects.requireNonNullElse(inner, "");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length() && text.charAt(i + 1) == '|') {
                part.append('|');
                i++;
            } else if (c == '|') {
                parts.add(part.toString());
                part.setLength(0);
            } else {
                part.append(c);
            }
        }
        parts.add(part.toString());
        List<String> transforms = new ArrayList<>();
        for (String spec : parts.subList(1, parts.size())) {
            String transform = spec.stripLeading();
            if (!transform.contains(":")) transform = transform.strip();
            if (transform.isBlank()) throw new IllegalArgumentException("Empty transform after '|'");
            transforms.add(transform);
        }
        return new Expression(parts.getFirst().strip(), transforms);
    }

    /** The key part of {@code inner}, or {@code inner} stripped when it cannot be parsed. */
    public static String keyOf(String inner) {
        try {
            return parse(inner).key();
        } catch (IllegalArgumentException malformed) {
            return Objects.requireNonNullElse(inner, "").strip();
        }
    }

    /**
     * Applies {@code transforms} to {@code value}.
     *
     * @throws IllegalArgumentException naming {@code key} (never the value) when a transform fails
     */
    public static String apply(String key, String value, List<String> transforms, ValueTransformService service) {
        if (transforms.isEmpty()) return value;
        ValueTransformResult result = service.apply(value, transforms);
        if (!result.success()) {
            throw new IllegalArgumentException("Transform failed for '" + key + "': " + result.error());
        }
        return result.value();
    }
}
