package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.ManualRequestTemplate;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.InjectRule;

import java.util.*;

/**
 * Editable variable grid of one breakpoint pause (rows = variable keys, columns = lanes), Swing-free. Tracks changed
 * cells, session swaps and the {@link SwapEvent}s of cross-lane copies so a confirmed swap can later become an Access
 * Testing case. Values are kept raw; a {@code null} value means the lane has no such variable.
 */
public final class ManualSwapModel {
    /** One value carried from a lane to another before {@code stepId}. */
    public record SwapEvent(String stepId, String key, String fromLaneId, String toLaneId, String value) { }

    private final String stepId;
    private final List<String> laneIds;
    private final List<String> usedKeys;
    private final Map<String, Map<String, String>> original = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> current = new LinkedHashMap<>();
    private final Map<String, String> sessionFrom = new HashMap<>();
    private final List<SwapEvent> events = new ArrayList<>();

    public ManualSwapModel(ManualLaneRunner.Pause pause) {
        stepId = pause.nextStep().id();
        usedKeys = usedKeys(pause.nextStep());
        laneIds = pause.lanes().stream().map(s -> s.lane().laneId()).toList();
        for (var snapshot : pause.lanes()) {
            original.put(snapshot.lane().laneId(), Map.copyOf(snapshot.lane().variables()));
            current.put(snapshot.lane().laneId(), new HashMap<>(snapshot.lane().variables()));
        }
    }

    /** Keys a step reads: its inline template placeholders, plus enabled inject rules when Manual applies them. */
    public static List<String> usedKeys(FlowStep step) {
        LinkedHashSet<String> keys = new LinkedHashSet<>(ManualRequestTemplate.variableKeys(step.requestTemplate()));
        if (step.manualInjectRulesEnabled()) for (InjectRule rule : step.injectRules()) if (rule.enabled()) keys.addAll(rule.referencedVariableKeys());
        return List.copyOf(keys);
    }

    public String stepId() { return stepId; }
    public List<String> laneIds() { return laneIds; }

    /** Row keys: the step's keys first, then (unless {@code onlyUsed}) every other key any lane has, sorted. */
    public List<String> rows(boolean onlyUsed, boolean includeAuth) {
        LinkedHashSet<String> keys = new LinkedHashSet<>(usedKeys);
        if (!onlyUsed) {
            TreeSet<String> rest = new TreeSet<>();
            current.values().forEach(values -> rest.addAll(values.keySet()));
            keys.addAll(rest);
        }
        return keys.stream().filter(key -> includeAuth || !key.startsWith("auth.")).toList();
    }

    public String value(String lane, String key) { return lane(lane).get(key); }
    public boolean changed(String lane, String key) { return !Objects.equals(original.get(lane).get(key), value(lane, key)); }
    /** Whether any cell or session differs from the pause snapshot. */
    public boolean dirty() { return !sessionFrom.isEmpty() || laneIds.stream().anyMatch(l -> !original.get(l).equals(current.get(l))); }

    /** Inline edit; not a swap event. */
    public void edit(String lane, String key, String value) { put(lane, key, value); }

    /** Copies {@code from}'s value into {@code to}. */
    public void copy(String key, String from, String to) {
        String value = value(from, key);
        if (Objects.equals(value, value(to, key))) return;
        put(to, key, value);
        events.add(new SwapEvent(stepId, key, from, to, value));
    }

    /** Exchanges one row between two lanes. */
    public void swap(String key, String a, String b) {
        String va = value(a, key), vb = value(b, key);
        if (Objects.equals(va, vb)) return;
        put(a, key, vb); put(b, key, va);
        events.add(new SwapEvent(stepId, key, a, b, va));
        events.add(new SwapEvent(stepId, key, b, a, vb));
    }

    /** Exchanges every given row between two lanes. */
    public void swapAll(List<String> keys, String a, String b) { keys.forEach(key -> swap(key, a, b)); }

    /** Exchanges which session (run options + binding) the two lanes use for the rest of the run. */
    public void swapSessions(String a, String b) {
        lane(a); lane(b);
        String sa = sessionOf(a), sb = sessionOf(b);
        set(a, sb); set(b, sa);
    }

    /** The lane whose session {@code lane} will use. */
    public String sessionOf(String lane) { return sessionFrom.getOrDefault(lane, lane); }

    /** Restores every value and session to the pause snapshot and forgets the swap events. */
    public void undo() {
        original.forEach((lane, values) -> current.put(lane, new HashMap<>(values)));
        sessionFrom.clear();
        events.clear();
    }

    public List<SwapEvent> events() { return List.copyOf(events); }

    /** The runner decision: full variable maps of changed lanes and non-identity session sources. */
    public ManualLaneRunner.Decision decision(ManualLaneRunner.Action action) {
        Map<String, Map<String, String>> variables = new LinkedHashMap<>();
        for (String lane : laneIds) if (!original.get(lane).equals(current.get(lane))) variables.put(lane, current.get(lane));
        return new ManualLaneRunner.Decision(action, variables, sessionFrom);
    }

    private void set(String lane, String source) { if (lane.equals(source)) sessionFrom.remove(lane); else sessionFrom.put(lane, source); }

    private void put(String lane, String key, String value) {
        if (value == null) lane(lane).remove(key); else lane(lane).put(key, value);
    }

    private Map<String, String> lane(String lane) {
        var values = current.get(lane);
        if (values == null) throw new IllegalArgumentException("Unknown lane");
        return values;
    }
}
