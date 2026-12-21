package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.http.diff.RawHttpMessage;
import dev.nquangit.corestra.http.diff.ResponseDiff;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.nquangit.corestra.flow.FlowStep;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Steps × actors facts for the Compare tab. A cell is status, body size and an equality group: per step, actors
 * whose status and body are equal after the ignore rules share a letter (the reference actor gets A). Groups are
 * facts, never a verdict. Pure: no Swing, no traffic.
 */
public final class ManualLaneMatrix {
    private ManualLaneMatrix() { }

    static final int MAX_DEPTH = ResponseDiff.MAX_DEPTH;

    /** Latest exchange of one step for one actor: raw request and response text as retained by the Flow Log. */
    public record Exchange(String request, String response, long durationMillis, long completedAt) {
        public Exchange {
            request = Objects.requireNonNullElse(request, ""); response = Objects.requireNonNullElse(response, "");
        }
        /** Raw response bytes (the log keeps one char per byte). Converted lazily, off the EDT. */
        public byte[] responseBytes() { return response.getBytes(StandardCharsets.ISO_8859_1); }
        /** Identity used by caches: same completion time and length means the same retained exchange. */
        String identity() { return completedAt + ":" + response.length(); }
    }

    /** One actor: exchanges by step id and its runtime variables (for "seen values"). */
    public record Lane(String id, String name, Map<String, Exchange> exchanges, Map<String, String> variables) {
        public Lane {
            exchanges = Map.copyOf(exchanges); variables = Map.copyOf(variables);
        }
        /** Latest completion time of any exchange, or 0 when the actor has not run. */
        public long lastRun() { return exchanges.values().stream().mapToLong(Exchange::completedAt).max().orElse(0); }
    }

    /**
     * One actor's facts for one step. {@code status}/{@code size} are -1 when the actor has no response;
     * {@code seen} counts reference values found in this response (0 for the reference itself), {@code seenEcho}
     * how many of those also appear in this actor's own request.
     */
    public record Cell(int status, int size, String group, String redirect, boolean binary, long durationMillis,
                       int seen, int seenEcho) {
        public static final Cell MISSING = new Cell(-1, -1, "", "", false, 0, 0, 0);
        public boolean missing() { return status < 0 && size < 0; }
    }

    /** One step; cells by lane id. */
    public record Row(String stepId, String stepName, int position, Map<String, Cell> cells) {
        /** True when every actor has a response and all share one group. */
        public boolean allEqual() {
            return !cells.isEmpty() && cells.values().stream().noneMatch(Cell::missing)
                    && cells.values().stream().map(Cell::group).distinct().count() == 1;
        }
    }

    /** The matrix plus how often each ignore rule matched (indices of {@link ManualIgnoreRules#rules()}). */
    public record Result(String referenceLaneId, List<Row> rows, int[] hits) { }

    /** Normalized facts of one response, cached by lane, step and exchange identity. */
    public record Normalized(int status, int size, String bodyKey, String redirect, boolean binary, int[] hits) { }

    /** Reusable cache; clear it when the ignore rules change. Not thread-safe: use from one worker at a time. */
    public static final class Cache {
        private final Map<String, Normalized> entries = new HashMap<>();
        int computed;
        public void clear() { entries.clear(); }
        /** How many responses were normalized (not served from the cache); for tests. */
        public int computed() { return computed; }
    }

    /**
     * Builds the matrix. The reference lane (or the first lane when unknown) gets group A wherever it has a response.
     */
    public static Result build(List<FlowStep> steps, List<Lane> lanes, String referenceLaneId, ManualIgnoreRules rules, Cache cache) {
        Lane reference = lanes.stream().filter(l -> l.id().equals(referenceLaneId)).findFirst().orElse(lanes.isEmpty() ? null : lanes.getFirst());
        int[] hits = new int[rules.rules().size()];
        List<Lane> ordered = new ArrayList<>();
        if (reference != null) ordered.add(reference);
        lanes.stream().filter(l -> l != reference).forEach(ordered::add);
        var candidates = reference == null ? null : ManualSeenValues.candidates(reference.variables(), steps, reference.exchanges());
        List<Row> rows = new ArrayList<>();
        int position = 0;
        for (FlowStep step : steps) {
            position++;
            Map<String, String> letters = new HashMap<>();
            Map<String, Cell> cells = new LinkedHashMap<>();
            for (Lane lane : ordered) {
                Exchange exchange = lane.exchanges().get(step.id());
                if (exchange == null) { cells.put(lane.id(), Cell.MISSING); continue; }
                String key = lane.id() + "|" + step.id() + "|" + exchange.identity();
                Normalized n = cache.entries.get(key);
                if (n == null) { n = normalize(exchange.responseBytes(), rules); cache.entries.put(key, n); cache.computed++; }
                for (int i = 0; i < hits.length && i < n.hits().length; i++) hits[i] += n.hits()[i];
                String group = letters.computeIfAbsent(n.status() + "|" + n.bodyKey(), ignored -> letter(letters.size()));
                int seen = 0, echo = 0;
                if (lane != reference && candidates != null) {
                    var found = ManualSeenValues.find(candidates, RawHttpMessage.parse(exchange.responseBytes()), exchange.request(), lane.variables());
                    seen = found.seen().size(); echo = (int) found.seen().stream().filter(ManualSeenValues.Seen::echo).count();
                }
                cells.put(lane.id(), new Cell(n.status(), n.size(), group, n.redirect(), n.binary(), exchange.durationMillis(), seen, echo));
            }
            // Columns keep the caller's lane order.
            Map<String, Cell> inLaneOrder = new LinkedHashMap<>();
            lanes.forEach(l -> inLaneOrder.put(l.id(), cells.get(l.id())));
            rows.add(new Row(step.id(), ManualRequestIdentity.stepLabel(step), position, inLaneOrder));
        }
        return new Result(reference == null ? null : reference.id(), List.copyOf(rows), hits);
    }

    static String letter(int index) {
        return index < 26 ? String.valueOf((char) ('A' + index)) : "Z" + (index - 25);
    }

    /** Status, size and a body key after {@code rules} (equal keys = equal bodies); shared with Shadow replay. */
    public static Normalized normalize(byte[] raw, ManualIgnoreRules rules) {
        RawHttpMessage message = RawHttpMessage.parse(raw);
        int[] hits = new int[rules.rules().size()];
        for (var header : message.headers()) { int rule = rules.headerRule(header.getKey()); if (rule >= 0) hits[rule]++; }
        int status = message.status();
        String redirect = status >= 300 && status < 400 ? message.header("Location") : "";
        boolean binary = message.binary();
        String bodyKey;
        JsonNode json = binary ? null : message.json();
        if (json != null) {
            JsonNode stripped = strip(json, "$", "", rules, rules.select(json), hits, 0);
            try {
                Object plain = RawHttpMessage.JSON.treeToValue(stripped, Object.class);
                bodyKey = sha256(RawHttpMessage.JSON.writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsBytes(plain));
            } catch (Exception e) { bodyKey = message.bodyHash(); }
        } else if (binary || message.body().length > RawHttpMessage.MAX_BODY) {
            bodyKey = message.bodyHash();
        } else {
            bodyKey = sha256(rules.stripBody(message.bodyLatin1(), hits).getBytes(StandardCharsets.ISO_8859_1));
        }
        return new Normalized(status, message.body().length, bodyKey, redirect, binary, hits);
    }

    /** Copy of the node without ignored fields (counted into {@code hits}); deeper than {@link #MAX_DEPTH} is kept as is. */
    static JsonNode strip(JsonNode node, String path, String key, ManualIgnoreRules rules, ManualIgnoreRules.Selected selected,
                          int[] hits, int depth) {
        if (depth > MAX_DEPTH) return node;
        if (node.isObject()) {
            ObjectNode copy = RawHttpMessage.JSON.createObjectNode();
            for (var field : node.properties()) {
                String child = childPath(path, field.getKey());
                int rule = rules.jsonRule(child, field.getKey());
                if (rule < 0) rule = selected.rule(node, field.getKey());
                if (rule >= 0) { hits[rule]++; continue; }
                copy.set(field.getKey(), strip(field.getValue(), child, field.getKey(), rules, selected, hits, depth + 1));
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = RawHttpMessage.JSON.createArrayNode();
            for (int i = 0; i < node.size(); i++) {
                int rule = selected.rule(node, "[" + i + "]");
                if (rule >= 0) { hits[rule]++; continue; }
                copy.add(strip(node.get(i), path + "[" + i + "]", "", rules, selected, hits, depth + 1));
            }
            return copy;
        }
        return node;
    }

    /** {@code $.a.b}, or {@code $['odd key']} when the key is not a plain identifier. */
    static String childPath(String path, String key) {
        return ResponseDiff.childPath(path, key);
    }

    static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
