package dev.nquangit.corestra.intel.flow;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Reads the named {@code <input>} and {@code <meta>} values and the form action parameters of an HTML page in one
 * forward pass.
 *
 * <p>Not a DOM: every position is visited once, a tag that never ends stops the scan, and only the
 * first {@link #MAX_CHARS} characters are read, so a large or hostile page stays linear.</p>
 */
final class HtmlFields {
    static final int MAX_CHARS = 2_097_152;
    private static final int MAX_ACTION_PARAMETERS = 1_000;
    /** Between the parameters of an action as written in the page: {@code &amp;} or a bare {@code &}. */
    private static final Pattern ACTION_SEPARATOR = Pattern.compile("(?i)\\?|&amp;|&(?!#)|(?<!&)#");

    private HtmlFields() {
    }

    /**
     * One field as written in the page source (entities not decoded, value possibly empty).
     *
     * @param tag {@code input}, {@code meta}, or {@code form} for one parameter of the form's action URL
     * @param form attributes of the enclosing form, empty outside one
     */
    record Field(String tag, String name, String value, Map<String, String> form) {
        /** The attribute that holds the value. */
        static String valueAttribute(String tag) {
            return tag.equals("meta") ? "content" : "value";
        }
    }

    static void scan(String page, Consumer<Field> found) {
        String html = page.length() > MAX_CHARS ? page.substring(0, MAX_CHARS) : page;
        Map<String, String> form = Map.of();
        boolean script = false; // quotes in JavaScript strings would swallow the markup after them
        int at = html.indexOf('<');
        while (at >= 0) {
            int nameStart = html.startsWith("/", at + 1) ? at + 2 : at + 1;
            int position = nameStart;
            while (position < html.length() && Character.isLetter(html.charAt(position))) {
                position++;
            }
            String tag = position - nameStart > 6 ? "" : html.substring(nameStart, position).toLowerCase(Locale.ROOT);
            if (nameStart == at + 2) {
                if (tag.equals("script")) {
                    script = false;
                } else if (tag.equals("form") && !script) {
                    form = Map.of();
                }
            } else if (tag.equals("script")) {
                script = true;
            } else if (!script && (tag.equals("input") || tag.equals("meta") || tag.equals("form"))) {
                Map<String, String> attributes = new HashMap<>();
                position = readAttributes(html, position, attributes);
                if (position < 0) {
                    return;
                }
                if (tag.equals("form")) {
                    form = attributes;
                    String[] parts = ACTION_SEPARATOR.split(form.getOrDefault("action", ""), MAX_ACTION_PARAMETERS);
                    for (int index = 1; index < parts.length; index++) {
                        int equals = parts[index].indexOf('=');
                        if (equals > 0) {
                            found.accept(new Field(tag, parts[index].substring(0, equals),
                                    parts[index].substring(equals + 1), form));
                        }
                    }
                } else {
                    String name = attributes.getOrDefault("name", "");
                    if (!name.isEmpty()) {
                        found.accept(new Field(tag, name, attributes.getOrDefault(Field.valueAttribute(tag), ""), form));
                    }
                }
            }
            at = html.indexOf('<', position);
        }
    }

    /** Fills {@code attributes} (names in lower case) and returns the index after {@code >}, or -1 when the tag never ends. */
    private static int readAttributes(String html, int position, Map<String, String> attributes) {
        int end = html.length();
        while (position < end) {
            char current = html.charAt(position);
            if (current == '>') {
                return position + 1;
            }
            if (current == '/' || Character.isWhitespace(current)) {
                position++;
                continue;
            }
            int start = position++; // a stray '=' is part of a name, so every turn advances
            while (position < end && "=>/".indexOf(html.charAt(position)) < 0
                    && !Character.isWhitespace(html.charAt(position))) {
                position++;
            }
            String name = html.substring(start, position).toLowerCase(Locale.ROOT);
            int next = skipWhitespace(html, position);
            if (next >= end || html.charAt(next) != '=') {
                continue;
            }
            int valueStart = skipWhitespace(html, next + 1);
            if (valueStart >= end) {
                return -1;
            }
            char quote = html.charAt(valueStart);
            if (quote == '"' || quote == '\'') {
                position = html.indexOf(quote, ++valueStart);
                if (position < 0) {
                    return -1;
                }
                attributes.putIfAbsent(name, html.substring(valueStart, position++));
            } else {
                position = valueStart;
                while (position < end && html.charAt(position) != '>' && !Character.isWhitespace(html.charAt(position))) {
                    position++;
                }
                attributes.putIfAbsent(name, html.substring(valueStart, position));
            }
        }
        return -1;
    }

    private static int skipWhitespace(String html, int position) {
        while (position < html.length() && Character.isWhitespace(html.charAt(position))) {
            position++;
        }
        return position;
    }
}
