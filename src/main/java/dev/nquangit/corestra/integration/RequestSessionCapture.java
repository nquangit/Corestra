package dev.nquangit.corestra.integration;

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

    /** Reads every enabled rule; one missing or unreadable field stops the run, and the message names all of them. */
    static RequestSessionCapture read(AuthProvider provider, String pathAndQuery, List<String> headers) {
        List<InjectRule> rules = new ArrayList<>();
        Map<String, String> variables = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        boolean live = false;
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (!rule.enabled()) continue;
            String name = rule.target();
            InjectRule.Target target = switch (rule.location()) {
                case HEADER -> InjectRule.Target.REQUEST_HEADER;
                case COOKIE -> InjectRule.Target.REQUEST_COOKIE;
                case QUERY -> InjectRule.Target.REQUEST_QUERY_PARAMETER;
                case BODY_JSON, BODY_FORM, PATH, AWS_SIGV4 -> null;
            };
            List<String> keys = placeholders(rule.valueTemplate());
            if (target == null || name.isBlank() || name.contains("{{")
                    || keys.stream().anyMatch(key -> key.startsWith("totp:") || key.startsWith("runtime."))) {
                problems.add("rule '" + rule.name() + "' cannot be read back from a request");
                continue;
            }
            String value = rule.valueTemplate(); // a fixed value is not part of the user's session: used as written
            if (!keys.isEmpty()) {
                live = true;
                String place = rule.location().name().toLowerCase(java.util.Locale.ROOT) + " " + name;
                value = switch (rule.location()) {
                    case HEADER -> header(headers, name);
                    case COOKIE -> cookie(headers, name);
                    default -> query(pathAndQuery, name);
                };
                if (value == null || value.isBlank()) {
                    problems.add(place + " is missing");
                    continue;
                }
                if (!readBack(rule.valueTemplate(), value, variables)) {
                    problems.add(place + " does not look like '" + rule.valueTemplate() + "'");
                    continue;
                }
            }
            rules.add(new InjectRule("request-session-" + rule.id(), rule.name(), true, target, name,
                    InjectRule.ValueSourceType.STATIC, "", value, InjectRule.WriteStrategy.OVERWRITE, List.of()));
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

    private static String header(List<String> headers, String name) {
        for (String line : headers) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase(name)) return line.substring(colon + 1).strip();
        }
        return null;
    }

    private static String cookie(List<String> headers, String name) {
        for (String line : headers) {
            int colon = line.indexOf(':');
            if (colon < 0 || !line.substring(0, colon).strip().equalsIgnoreCase("Cookie")) continue;
            for (String pair : line.substring(colon + 1).split(";")) {
                int equals = pair.indexOf('=');
                if (equals > 0 && pair.substring(0, equals).strip().equals(name)) return pair.substring(equals + 1).strip();
            }
        }
        return null;
    }

    private static String query(String pathAndQuery, String name) {
        int start = pathAndQuery == null ? -1 : pathAndQuery.indexOf('?');
        if (start < 0) return null;
        for (String pair : pathAndQuery.substring(start + 1).split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0 && decode(pair.substring(0, equals)).equals(name)) return decode(pair.substring(equals + 1));
        }
        return null;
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
