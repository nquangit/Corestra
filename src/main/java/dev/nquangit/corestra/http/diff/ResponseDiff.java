package dev.nquangit.corestra.http.diff;

import com.fasterxml.jackson.databind.JsonNode;
import dev.nquangit.corestra.http.extract.ResponseExtractionSuggestionService;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Field-by-field facts for two responses (reference ↔ other): Manual Compare pairs, Access owner diffs. JSON bodies are compared per leaf path;
 * arrays by index, or by an {@code id}/{@code uuid} key when every element has a unique one. Other bodies give
 * hash + size only. Ignored fields are reported (flagged), never hidden. No verdict.
 */
public final class ResponseDiff {
    private ResponseDiff() { }

    /** Most fields reported for one pair. */
    public static final int MAX_FIELDS = 2_000;
    /** Deepest JSON nesting walked; deeper values compare as one leaf. */
    public static final int MAX_DEPTH = 32;
    private static final List<String> ID_KEYS = List.of("id", "uuid", "_id", "guid");

    /** ADDED = only in the other response; REMOVED = only in the reference. */
    public enum Change { CHANGED, ADDED, REMOVED, SAME }

    /** One JSON leaf; a side's value is null when that side lacks the path. */
    public record Field(String path, String ref, String other, Change change, boolean ignored) { }

    /** One non-noise header (all values of the name joined by " | "). */
    public record HeaderRow(String name, String ref, String other, Change change, boolean ignored) { }

    /** Diff of one pair. {@code json} is false when either body is not JSON (or too large): then only hashes count. */
    public record Result(boolean json, List<Field> fields, boolean truncated, List<HeaderRow> headers,
                         int refStatus, int otherStatus, int refSize, int otherSize, String refHash, String otherHash) {
        /** Fields with this change that are not ignored. */
        public long count(Change change) { return fields.stream().filter(f -> !f.ignored() && f.change() == change).count(); }
        public long ignoredCount() { return fields.stream().filter(Field::ignored).count(); }
        public boolean bodiesIdentical() { return refHash.equals(otherHash); }
    }

    public static Result diff(RawHttpMessage ref, RawHttpMessage other, DiffIgnoreRules rules) {
        JsonNode a = ref.binary() ? null : ref.json(), b = other.binary() ? null : other.json();
        List<Field> fields = new ArrayList<>();
        boolean[] truncated = {false};
        if (a != null && b != null) walk(a, b, "$", "", false, rules, new Sel(rules.select(a), rules.select(b)), fields, truncated, 0);
        return new Result(a != null && b != null, List.copyOf(fields), truncated[0], headers(ref, other, rules),
                ref.status(), other.status(), ref.body().length, other.body().length, ref.bodyHash(), other.bodyHash());
    }

    /** Fields full-JSONPath ignore rules select on each side; a child counts as ignored when either side selects it. */
    private record Sel(DiffIgnoreRules.Selected a, DiffIgnoreRules.Selected b) {
        boolean hit(JsonNode parentA, JsonNode parentB, String childA, String childB) {
            return a.rule(parentA, childA) >= 0 || b.rule(parentB, childB) >= 0;
        }
    }

    /** Element (by identity) → "[i]" for one array; empty for a missing side. */
    private static Map<JsonNode, String> positions(JsonNode array) {
        Map<JsonNode, String> out = new java.util.IdentityHashMap<>();
        if (array != null) for (int i = 0; i < array.size(); i++) out.put(array.get(i), "[" + i + "]");
        return out;
    }

    private static void walk(JsonNode a, JsonNode b, String path, String key, boolean ignored, DiffIgnoreRules rules,
                             Sel sel, List<Field> out, boolean[] truncated, int depth) {
        if (out.size() >= MAX_FIELDS) { truncated[0] = true; return; }
        ignored = ignored || rules.jsonRule(path, key) >= 0;
        boolean deep = depth > MAX_DEPTH;
        if (!deep && isObject(a, b)) {
            Set<String> names = new LinkedHashSet<>();
            if (a != null) a.fieldNames().forEachRemaining(names::add);
            if (b != null) b.fieldNames().forEachRemaining(names::add);
            for (String name : names)
                walk(a == null ? null : a.get(name), b == null ? null : b.get(name), childPath(path, name), name,
                        ignored || sel.hit(a, b, name, name), rules, sel, out, truncated, depth + 1);
            return;
        }
        if (!deep && isArray(a, b)) {
            String idKey = idKey(a, b);
            if (idKey != null) {
                Map<String, JsonNode> left = byId(a, idKey), right = byId(b, idKey);
                Map<JsonNode, String> leftAt = positions(a), rightAt = positions(b);
                Set<String> ids = new LinkedHashSet<>(left.keySet()); ids.addAll(right.keySet());
                for (String id : ids) {
                    if (out.size() >= MAX_FIELDS) { truncated[0] = true; return; }
                    walk(left.get(id), right.get(id), path + "[" + idKey + "=" + id + "]", "",
                            ignored || sel.hit(a, b, leftAt.getOrDefault(left.get(id), ""), rightAt.getOrDefault(right.get(id), "")),
                            rules, sel, out, truncated, depth + 1);
                }
            } else {
                int size = Math.max(a == null ? 0 : a.size(), b == null ? 0 : b.size());
                for (int i = 0; i < size; i++) {
                    if (out.size() >= MAX_FIELDS) { truncated[0] = true; return; }
                    walk(a == null ? null : a.get(i), b == null ? null : b.get(i), path + "[" + i + "]", "",
                            ignored || sel.hit(a, b, "[" + i + "]", "[" + i + "]"), rules, sel, out, truncated, depth + 1);
                }
            }
            return;
        }
        String left = text(a), right = text(b);
        Change change = a == null ? Change.ADDED : b == null ? Change.REMOVED : a.equals(b) ? Change.SAME : Change.CHANGED;
        out.add(new Field(path, left, right, change, ignored));
    }

    /** Both present sides are objects (a missing side counts as matching). */
    private static boolean isObject(JsonNode a, JsonNode b) {
        return (a != null || b != null) && (a == null || a.isObject()) && (b == null || b.isObject());
    }

    private static boolean isArray(JsonNode a, JsonNode b) {
        return (a != null || b != null) && (a == null || a.isArray()) && (b == null || b.isArray());
    }

    /** An id-like key every element of both arrays has, with unique scalar values per array; null otherwise. */
    public static String idKey(JsonNode a, JsonNode b) {
        for (String key : ID_KEYS) {
            if (hasUniqueKey(a, key) && hasUniqueKey(b, key) && (a == null || !a.isEmpty() || b != null && !b.isEmpty())) return key;
        }
        return null;
    }

    private static boolean hasUniqueKey(JsonNode array, String key) {
        if (array == null) return true;
        if (array.isEmpty()) return true;
        Set<String> seen = new HashSet<>();
        for (JsonNode element : array) {
            JsonNode id = element.isObject() ? element.get(key) : null;
            if (id == null || !id.isValueNode() || id.isNull() || !seen.add(id.asText())) return false;
        }
        return true;
    }

    private static Map<String, JsonNode> byId(JsonNode array, String key) {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        if (array != null) for (JsonNode element : array) out.put(element.get(key).asText(), element);
        return out;
    }

    /** {@code $.a.b}, or {@code $['odd key']} when the key is not a plain identifier. */
    public static String childPath(String path, String key) {
        return key.matches("[A-Za-z_$][A-Za-z0-9_$-]*") ? path + "." + key : path + "['" + key.replace("'", "\\'") + "']";
    }

    private static String text(JsonNode node) {
        return node == null ? null : node.isTextual() ? node.asText() : node.toString();
    }

    public static List<HeaderRow> headers(RawHttpMessage ref, RawHttpMessage other, DiffIgnoreRules rules) {
        Map<String, String> left = joined(ref), right = joined(other);
        Map<String, String> names = new LinkedHashMap<>();
        for (var h : ref.headers()) names.putIfAbsent(h.getKey().toLowerCase(Locale.ROOT), h.getKey());
        for (var h : other.headers()) names.putIfAbsent(h.getKey().toLowerCase(Locale.ROOT), h.getKey());
        List<HeaderRow> rows = new ArrayList<>();
        names.forEach((lower, name) -> {
            if (ResponseExtractionSuggestionService.isNoiseHeader(name)) return;
            String a = left.get(lower), b = right.get(lower);
            Change change = a == null ? Change.ADDED : b == null ? Change.REMOVED : a.equals(b) ? Change.SAME : Change.CHANGED;
            rows.add(new HeaderRow(name, a, b, change, rules.headerRule(name) >= 0));
        });
        return List.copyOf(rows);
    }

    private static Map<String, String> joined(RawHttpMessage message) {
        Map<String, String> out = new LinkedHashMap<>();
        for (var h : message.headers()) out.merge(h.getKey().toLowerCase(Locale.ROOT), h.getValue(), (x, y) -> x + " | " + y);
        return out;
    }
}
