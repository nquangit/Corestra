package dev.nquangit.corestra.manual;

import burp.api.montoya.persistence.PersistedObject;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import dev.nquangit.corestra.access.evaluate.JsonPathSelector;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Volatile fields the Compare tab leaves out when it groups equal responses. Ignored fields stay visible in the
 * pair diff (marked ignored); they only stop counting for grouping. Built-in rules are fixed; user rules are
 * stored per project under {@link #STORAGE_KEY}.
 */
public final class ManualIgnoreRules {
    /** Project extension-data key; a malformed document is moved to {@code STORAGE_KEY + ".quarantine"}. */
    public static final String STORAGE_KEY = "corestra.manual.compare.ignore";

    /** What a rule's pattern is matched against. */
    public enum Where {
        /** Regex over a JSON object key name, anywhere in the body. */
        JSON_KEY("JSON key"),
        /** A JSON path such as {@code $.meta.serverTime}; {@code [*]} matches any array element. */
        JSON_PATH("JSON path"),
        /** Comma-separated header names, case-insensitive. */
        HEADER("Header"),
        /** Regex over a non-JSON body; matches are removed before grouping. */
        BODY_REGEX("Body regex");

        private final String label;
        Where(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    /** One rule. {@code builtIn} rules are never stored. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Rule(Where where, String pattern, boolean builtIn) {
        public Rule {
            Objects.requireNonNull(where, "where");
            pattern = Objects.requireNonNullElse(pattern, "").strip();
        }

        /** Throws IllegalArgumentException for an empty pattern or an invalid regex. */
        public Rule validated() {
            if (pattern.isEmpty()) throw new IllegalArgumentException("Pattern is required");
            if (where == Where.JSON_KEY || where == Where.BODY_REGEX) Pattern.compile(pattern);
            if (where == Where.JSON_PATH && !pattern.startsWith("$")) throw new IllegalArgumentException("A JSON path starts with $, e.g. $.meta.serverTime");
            if (where == Where.JSON_PATH) JsonPathSelector.validate(pattern).ifPresent(error -> { throw new IllegalArgumentException(error); });
            return this;
        }

    }

    public static final List<Rule> BUILT_IN = List.of(
            new Rule(Where.JSON_KEY, "^(?:.+At|(?i:.+_at|timestamp|time|date|fetched.*))$", true),
            new Rule(Where.JSON_KEY, "(?i)^(?:requestId|request_id|traceId|trace_id|correlationId|nonce|jti|iat|exp|nbf)$", true),
            new Rule(Where.JSON_KEY, "(?i)^(?:csrf.*|_csrf|xsrf.*|_token)$", true),
            new Rule(Where.HEADER, "Date, ETag, Set-Cookie, X-Request-Id, Content-Length", true));

    private final List<Rule> rules;
    private final List<Pattern> compiled = new ArrayList<>();

    /** Built-ins followed by the given user rules; user rules that do not validate are skipped. */
    public ManualIgnoreRules(List<Rule> userRules) {
        List<Rule> all = new ArrayList<>(BUILT_IN);
        for (Rule rule : userRules) {
            try { all.add(new Rule(rule.where(), rule.pattern(), false).validated()); }
            catch (RuntimeException invalid) { /* stored by hand or by an older version: not applied */ }
        }
        rules = List.copyOf(all);
        for (Rule rule : rules) compiled.add(rule.where() == Where.JSON_KEY || rule.where() == Where.BODY_REGEX ? Pattern.compile(rule.pattern()) : null);
    }

    /** Built-ins only. */
    public static ManualIgnoreRules builtIn() { return new ManualIgnoreRules(List.of()); }

    /** Every rule, built-ins first; hit-count arrays use these indices. */
    public List<Rule> rules() { return rules; }

    /** User rules only. */
    public List<Rule> userRules() { return rules.stream().filter(r -> !r.builtIn()).toList(); }

    /** Index of the first rule ignoring this JSON field, or -1. {@code key} is the field's own name ("" for array elements). */
    public int jsonRule(String path, String key) {
        String wildcard = path.replaceAll("\\[[^\\]]*]", "[*]");
        for (int i = 0; i < rules.size(); i++) {
            Rule rule = rules.get(i);
            if (rule.where() == Where.JSON_KEY && !key.isEmpty() && compiled.get(i).matcher(key).matches()) return i;
            if (rule.where() == Where.JSON_PATH && (rule.pattern().equals(path) || rule.pattern().equals(wildcard)
                    || path.startsWith(rule.pattern() + ".") || path.startsWith(rule.pattern() + "[")
                    || wildcard.startsWith(rule.pattern() + ".") || wildcard.startsWith(rule.pattern() + "["))) return i;
        }
        return -1;
    }

    /**
     * Fields that full-JSONPath rules (filters, {@code ..}, {@code ['a.b']}) select in one document.
     * Simple paths stay with {@link #jsonRule}, which needs no document.
     */
    public Selected select(JsonNode root) {
        Map<JsonNode, Map<String, Integer>> byParent = new IdentityHashMap<>();
        for (int i = 0; i < rules.size(); i++) {
            Rule rule = rules.get(i);
            if (rule.where() != Where.JSON_PATH || !JsonPathSelector.isQuery(rule.pattern())) continue;
            for (JsonPathSelector.Location at : JsonPathSelector.locations(root, rule.pattern())) {
                if (at.parent() != null) byParent.computeIfAbsent(at.parent(), p -> new HashMap<>())
                        .putIfAbsent(at.field() == null ? "[" + at.index() + "]" : at.field(), i);
            }
        }
        return new Selected(byParent);
    }

    /** Result of {@link #select}: parent container (by identity) → child key or {@code [i]} → rule index. */
    public record Selected(Map<JsonNode, Map<String, Integer>> byParent) {
        public static final Selected NONE = new Selected(Map.of());

        /** Rule index ignoring {@code parent}'s child (field name, or {@code [i]}), or -1. */
        public int rule(JsonNode parent, String child) {
            Map<String, Integer> children = parent == null ? null : byParent.get(parent);
            return children == null ? -1 : children.getOrDefault(child, -1);
        }
    }

    /** Index of the first rule ignoring this header, or -1. */
    public int headerRule(String name) {
        String lower = name.strip().toLowerCase(Locale.ROOT);
        for (int i = 0; i < rules.size(); i++)
            if (rules.get(i).where() == Where.HEADER && Arrays.stream(rules.get(i).pattern().split(","))
                    .anyMatch(n -> n.strip().toLowerCase(Locale.ROOT).equals(lower))) return i;
        return -1;
    }

    /** Removes body-regex matches from a non-JSON body, counting hits per rule into {@code hits} (may be null). */
    public String stripBody(String body, int[] hits) {
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).where() != Where.BODY_REGEX) continue;
            var matcher = compiled.get(i).matcher(body);
            StringBuilder out = new StringBuilder(); int count = 0;
            while (matcher.find()) { count++; matcher.appendReplacement(out, ""); }
            matcher.appendTail(out);
            if (hits != null) hits[i] += count;
            body = out.toString();
        }
        return body;
    }

    /** Loads user rules; a malformed document is quarantined and no user rules are returned. */
    public static List<Rule> load(PersistedObject data) {
        String raw = data.getString(STORAGE_KEY);
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<Rule> loaded = ManualHttpMessage.JSON.readValue(raw, new TypeReference<List<Rule>>() { });
            return loaded == null ? List.of() : loaded.stream().filter(Objects::nonNull).map(r -> new Rule(r.where(), r.pattern(), false)).toList();
        } catch (Exception malformed) {
            dev.nquangit.corestra.diagnostics.CorestraLog.reportQuarantine("Manual Testing compare ignore rules", STORAGE_KEY + ".quarantine");
            data.setString(STORAGE_KEY + ".quarantine", raw);
            data.deleteString(STORAGE_KEY);
            return List.of();
        }
    }

    /** Validates and saves user rules (built-ins are dropped); an empty list removes the key. */
    public static void save(PersistedObject data, List<Rule> userRules) {
        List<Rule> stored = userRules.stream().filter(r -> !r.builtIn()).map(r -> new Rule(r.where(), r.pattern(), false).validated()).toList();
        if (stored.isEmpty()) { data.deleteString(STORAGE_KEY); return; }
        try { data.setString(STORAGE_KEY, ManualHttpMessage.JSON.writeValueAsString(stored)); }
        catch (Exception e) { throw new IllegalStateException("Could not save ignore rules", e); }
    }
}
