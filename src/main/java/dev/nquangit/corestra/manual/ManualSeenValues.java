package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.http.diff.RawHttpMessage;
import com.fasterxml.jackson.databind.JsonNode;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.intel.access.ObjectIdentifierDetector;
import dev.nquangit.corestra.intel.flow.ValueCorrelationService;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Reference's values seen in X's response": the reference actor's variables and the identifiers in its own
 * responses, looked up in another actor's response. Facts only: a value found there is not a verdict.
 */
public final class ManualSeenValues {
    private ManualSeenValues() { }

    /** Most leaves read from one JSON response. */
    static final int MAX_VALUES = 2_000;
    private static final int MAX_WHERE = 3;

    /** A reference value and where it came from (variable name, or "step N $.path"). */
    public record Candidate(String value, String source) { }

    /** Candidate values plus how many were skipped as too short or too common. */
    public record Candidates(List<Candidate> values, int skipped) { }

    /** A value found in the other response; {@code echo} when the other actor's own request carries it too. */
    public record Seen(String value, String source, List<String> where, boolean echo) { }

    /** Values found, plus candidates skipped as short/common or because the other actor has them too. */
    public record Result(List<Seen> seen, int skipped) { }

    /** An actor's own variables: values swapped in at a breakpoint are left out, the ones it gave away are back. */
    public static Map<String, String> beforeSwaps(Map<String, String> variables, String laneId, List<ManualSwapModel.SwapEvent> swaps) {
        Map<String, String> own = new LinkedHashMap<>(variables);
        for (var swap : swaps) if (swap.toLaneId().equals(laneId)) own.remove(swap.key(), swap.value());
        for (var swap : swaps) if (swap.fromLaneId().equals(laneId) && swap.value() != null) own.putIfAbsent(swap.key(), swap.value());
        return own;
    }

    /** Reference variables, then identifiers from the reference's own responses (first source wins). */
    public static Candidates candidates(Map<String, String> variables, List<FlowStep> steps, Map<String, ManualLaneMatrix.Exchange> exchanges) {
        Map<String, Candidate> out = new LinkedHashMap<>();
        Set<String> skipped = new HashSet<>();
        variables.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
            String value = e.getValue();
            if (value == null || value.isEmpty()) return;
            if (ValueCorrelationService.eligible(value)) out.putIfAbsent(value, new Candidate(value, e.getKey()));
            else skipped.add(value);
        });
        var detector = new ObjectIdentifierDetector();
        int position = 0;
        for (FlowStep step : steps) {
            position++;
            var exchange = exchanges.get(step.id());
            if (exchange == null) continue;
            var message = RawHttpMessage.parse(exchange.responseBytes());
            if (message.binary() || message.body().length > RawHttpMessage.MAX_BODY) continue;
            for (var found : detector.detectJson(message.bodyText())) {
                if (found.parameterized()) continue;
                if (ValueCorrelationService.eligible(found.value()))
                    out.putIfAbsent(found.value(), new Candidate(found.value(), "step " + position + " $" + (found.selector().startsWith("[") ? "" : ".") + found.selector()));
                else skipped.add(found.value());
            }
        }
        skipped.removeAll(out.keySet());
        return new Candidates(List.copyOf(out.values()), skipped.size());
    }

    /**
     * Looks the candidates up in another actor's response. Values that actor also has as a variable are left out
     * (counted as skipped); values also present in its own request are kept and flagged as echo.
     */
    public static Result find(Candidates candidates, RawHttpMessage response, String request, Map<String, String> otherVariables) {
        Set<String> own = new HashSet<>(otherVariables.values());
        List<Map.Entry<String, String>> leaves = new ArrayList<>();
        JsonNode json = response.json();
        if (json != null) leaves(json, "$", leaves, 0);
        String body = json == null && !response.binary() && response.body().length <= RawHttpMessage.MAX_BODY ? response.bodyText() : "";
        List<Seen> seen = new ArrayList<>();
        int skipped = candidates.skipped();
        for (Candidate candidate : candidates.values()) {
            String value = candidate.value();
            if (own.contains(value)) { skipped++; continue; }
            List<String> where = new ArrayList<>();
            for (var leaf : leaves) if (where.size() < MAX_WHERE && occurs(leaf.getValue(), value)) where.add(leaf.getKey());
            for (var header : response.headers())
                if (where.size() < MAX_WHERE && occurs(header.getValue(), value)) where.add("header " + header.getKey());
            if (where.isEmpty() && occurs(body, value)) where.add("body");
            if (!where.isEmpty()) seen.add(new Seen(value, candidate.source(), List.copyOf(where), request != null && occurs(request, value)));
        }
        return new Result(List.copyOf(seen), skipped);
    }

    /** Substring match; an all-digit value must not touch other digits (1009 is not in 10091). */
    static boolean occurs(String text, String value) {
        if (!value.chars().allMatch(Character::isDigit)) return text.contains(value);
        for (int at = text.indexOf(value); at >= 0; at = text.indexOf(value, at + 1)) {
            int end = at + value.length();
            if ((at == 0 || !Character.isDigit(text.charAt(at - 1))) && (end == text.length() || !Character.isDigit(text.charAt(end)))) return true;
        }
        return false;
    }

    private static void leaves(JsonNode node, String path, List<Map.Entry<String, String>> out, int depth) {
        if (depth > ManualLaneMatrix.MAX_DEPTH || out.size() >= MAX_VALUES) return;
        if (node.isObject()) {
            for (var field : node.properties()) leaves(field.getValue(), ManualLaneMatrix.childPath(path, field.getKey()), out, depth + 1);
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) leaves(node.get(i), path + "[" + i + "]", out, depth + 1);
        } else if (node.isValueNode() && !node.isNull()) {
            out.add(Map.entry(path, node.asText()));
        }
    }
}
