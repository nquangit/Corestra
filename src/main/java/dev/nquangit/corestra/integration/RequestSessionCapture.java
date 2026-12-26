package dev.nquangit.corestra.integration;

import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.session.SessionBindingException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The session a live request carries, read by running an Auth Provider's injection rules backwards: each enabled rule
 * says where a value sits (header, cookie, query parameter) and what it looks like ({@code Bearer {{auth.token}}}).
 *
 * @param rules     the same places with the request's own values, ready to inject into other steps
 * @param variables what the placeholders stood for ({@code auth.token}, and {@code token} as Auth Profile inputs have)
 */
record RequestSessionCapture(List<InjectRule> rules, Map<String, String> variables) {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^{}]*?)\\s*\\}\\}");

    /** Why a rule gave nothing ({@link #NONE} = it did, or it is a fixed value). */
    enum Problem { NONE, UNREADABLE, MISSING, OTHER_SHAPE }

    /**
     * One rule run backwards on a request.
     *
     * @param target    where the rule writes, null when that place cannot be read back
     * @param place     "header X-Token"
     * @param value     the field as the request carries it; the rule's own text when it is a fixed value
     * @param keys      the rule's placeholders, as written between the braces
     * @param variables what the placeholders stood for
     */
    record Field(AuthInjectionRule rule, InjectRule.Target target, String place, String value, List<String> keys,
                 Map<String, String> variables, Problem problem) { }

    /** Reads the field {@code rule} writes. */
    static Field field(AuthInjectionRule rule, String pathAndQuery, List<String> headers) {
        String name = rule.target();
        String place = rule.location().name().toLowerCase(java.util.Locale.ROOT) + " " + name;
        InjectRule.Target target = switch (rule.location()) {
            case HEADER -> InjectRule.Target.REQUEST_HEADER;
            case COOKIE -> InjectRule.Target.REQUEST_COOKIE;
            case QUERY -> InjectRule.Target.REQUEST_QUERY_PARAMETER;
            case BODY_JSON, BODY_FORM, PATH, AWS_SIGV4 -> null;
        };
        List<String> keys = placeholders(rule.valueTemplate());
        if (target == null || name.isBlank() || name.contains("{{")
                || keys.stream().anyMatch(key -> key.startsWith("totp:") || key.startsWith("runtime."))) {
            return new Field(rule, target, place, "", keys, Map.of(), Problem.UNREADABLE);
        }
        // a fixed value is not part of the user's session: used as written
        if (keys.isEmpty()) return new Field(rule, target, place, rule.valueTemplate(), keys, Map.of(), Problem.NONE);
        String value = switch (rule.location()) {
            case HEADER -> header(headers, name);
            case COOKIE -> cookie(headers, name);
            default -> first(queryValues(pathAndQuery, name));
        };
        if (value == null || value.isBlank()) return new Field(rule, target, place, "", keys, Map.of(), Problem.MISSING);
        Map<String, String> variables = new LinkedHashMap<>();
        boolean read = readBack(rule.valueTemplate(), value, variables);
        return new Field(rule, target, place, value, keys, variables, read ? Problem.NONE : Problem.OTHER_SHAPE);
    }

    /** Reads every enabled rule; one missing or unreadable field stops the run, and the message names all of them. */
    static RequestSessionCapture read(AuthProvider provider, String pathAndQuery, List<String> headers) {
        List<InjectRule> rules = new ArrayList<>();
        Map<String, String> variables = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        boolean live = false;
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (!rule.enabled()) continue;
            Field field = field(rule, pathAndQuery, headers);
            if (field.problem() != Problem.UNREADABLE && !field.keys().isEmpty()) live = true;
            switch (field.problem()) {
                case UNREADABLE -> problems.add("rule '" + rule.name() + "' cannot be read back from a request");
                case MISSING -> problems.add(field.place() + " is missing");
                case OTHER_SHAPE -> problems.add(field.place() + " does not look like '" + rule.valueTemplate() + "'");
                case NONE -> {
                    variables.putAll(field.variables());
                    rules.add(new InjectRule("request-session-" + rule.id(), rule.name(), true, field.target(), rule.target(),
                            InjectRule.ValueSourceType.STATIC, "", field.value(), InjectRule.WriteStrategy.OVERWRITE, List.of()));
                }
            }
        }
        if (problems.isEmpty() && !live) problems.add("it has no enabled injection rule with a session value");
        if (!problems.isEmpty()) {
            throw new SessionBindingException("The triggering request's own session cannot be read with the rules of '"
                    + provider.name() + "': " + String.join("; ", problems));
        }
        return new RequestSessionCapture(List.copyOf(rules), Map.copyOf(variables));
    }

    /** The variables {@link #read} gives when the request carries everything {@code provider}'s rules look for. */
    static Set<String> variableNames(AuthProvider provider) {
        Set<String> names = new LinkedHashSet<>();
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (rule.enabled()) placeholders(rule.valueTemplate()).forEach(key -> addName(names, key));
        }
        return names;
    }

    private static void addName(Set<String> names, String key) {
        if (key.contains("|")) return;
        names.add(key);
        if (key.startsWith("auth.")) names.add(key.substring("auth.".length()));
    }

    private static List<String> placeholders(String template) {
        return PLACEHOLDER.matcher(template).results().map(match -> match.group(1)).toList();
    }

    /** Matches {@code value} against the template; a transformed placeholder ({@code {{x | t}}}) has no way back, so it gives no variable. */
    private static boolean readBack(String template, String value, Map<String, String> variables) {
        StringBuilder regex = new StringBuilder();
        Matcher placeholder = PLACEHOLDER.matcher(template);
        int from = 0;
        while (placeholder.find()) {
            regex.append(Pattern.quote(template.substring(from, placeholder.start()))).append("(.+?)");
            from = placeholder.end();
        }
        regex.append(Pattern.quote(template.substring(from)));
        Matcher match = Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE).matcher(value);
        if (!match.matches()) return false;
        List<String> keys = placeholders(template);
        for (int i = 0; i < keys.size(); i++) {
            Set<String> names = new LinkedHashSet<>();
            addName(names, keys.get(i));
            for (String name : names) variables.put(name, match.group(i + 1));
        }
        return true;
    }

    /** Every different value the request has where {@code location} and {@code name} point; {@link #field} reads the first. */
    static List<String> values(AuthInjectionLocation location, String pathAndQuery, List<String> headers, String name) {
        List<String> all = switch (location) {
            case HEADER -> headerValues(headers, name);
            case COOKIE -> cookieValues(headers, name);
            case QUERY -> queryValues(pathAndQuery, name);
            case BODY_JSON, BODY_FORM, PATH, AWS_SIGV4 -> List.of();
        };
        return all.stream().distinct().toList();
    }

    private static String first(List<String> values) {
        return values.isEmpty() ? null : values.getFirst();
    }

    static String header(List<String> headers, String name) {
        return first(headerValues(headers, name));
    }

    /** Every {@code Cookie} line joined into one value, as HTTP/2 may split them. */
    private static List<String> headerValues(List<String> headers, String name) {
        List<String> values = headers.stream().filter(line -> line.indexOf(':') > 0
                        && line.substring(0, line.indexOf(':')).strip().equalsIgnoreCase(name))
                .map(line -> line.substring(line.indexOf(':') + 1).strip()).toList();
        return values.isEmpty() || !name.equalsIgnoreCase("Cookie") ? values : List.of(String.join("; ", values));
    }

    static String cookie(List<String> headers, String name) {
        return first(cookieValues(headers, name));
    }

    private static List<String> cookieValues(List<String> headers, String name) {
        List<String> values = new ArrayList<>();
        for (String line : headers) {
            int colon = line.indexOf(':');
            if (colon < 0 || !line.substring(0, colon).strip().equalsIgnoreCase("Cookie")) continue;
            for (String pair : line.substring(colon + 1).split(";")) {
                int equals = pair.indexOf('=');
                if (equals > 0 && pair.substring(0, equals).strip().equals(name)) values.add(pair.substring(equals + 1).strip());
            }
        }
        return values;
    }

    private static List<String> queryValues(String pathAndQuery, String name) {
        List<String> values = new ArrayList<>();
        int start = pathAndQuery == null ? -1 : pathAndQuery.indexOf('?');
        if (start < 0) return values;
        for (String pair : pathAndQuery.substring(start + 1).split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0 && decode(pair.substring(0, equals)).equals(name)) values.add(decode(pair.substring(equals + 1)));
        }
        return values;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return text;
        }
    }

    /** Never prints the captured values. */
    @Override
    public String toString() {
        return "RequestSessionCapture[" + rules.size() + " rules]";
    }
}
