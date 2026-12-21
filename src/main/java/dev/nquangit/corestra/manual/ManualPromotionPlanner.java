package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.ManualRequestTemplate;
import dev.nquangit.corestra.access.flow.FlowInjectionOverride;
import dev.nquangit.corestra.access.flow.FlowInjectionOverrideTarget;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectValueTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Plans an Access Testing flow target plus one matrix row per actor from a manual flow. Swing-free and
 * side-effect free: nothing is saved or sent here, and no verdict is inferred (expected results come from the tester).
 */
public final class ManualPromotionPlanner {
    private static final List<String> RUNTIME_PREFIXES = List.of("auth.", "env.", "scenario.", "runtime.");

    private ManualPromotionPlanner() { }

    /**
     * One actor.
     *
     * @param laneId lane id (matches swap lane ids)
     * @param name lane name
     * @param authProfileId Auth Profile id, blank when the lane has none
     * @param dataProfileId Data Profile id, or blank
     * @param knownVariables variable names the lane's profiles provide, e.g. {@code data.orderId}, {@code credentials.username}
     * @param expected expected result chosen by the tester (null = REVIEW)
     */
    public record Lane(String laneId, String name, String authProfileId, String dataProfileId,
                       Set<String> knownVariables, ExpectedResult expected) {
        public Lane {
            laneId = Objects.requireNonNullElse(laneId, "");
            name = Objects.requireNonNullElse(name, "Actor");
            authProfileId = Objects.requireNonNullElse(authProfileId, "").strip();
            dataProfileId = Objects.requireNonNullElse(dataProfileId, "").strip();
            knownVariables = Set.copyOf(Objects.requireNonNullElse(knownVariables, Set.of()));
            expected = Objects.requireNonNullElse(expected, ExpectedResult.REVIEW);
        }
    }

    /** A recorded value swap: at {@code stepId}, lane {@code toLaneId} used {@code fromLaneId}'s value of {@code key}. */
    public record Swap(String stepId, String key, String fromLaneId, String toLaneId, String value) { }

    /** How a manual-only variable is supplied in Access: a Data Profile key ({@code data.KEY}) or a static value. */
    public record Mapping(boolean dataKey, String value) {
        public static Mapping toDataKey(String key) { return new Mapping(true, key); }
        public static Mapping staticValue(String value) { return new Mapping(false, value); }
    }

    /** Everything the tester chose. */
    public record Request(FlowDefinition flow, String targetStepId, List<Lane> lanes, List<Swap> swaps,
                          Map<String, ManualMark> marks, Map<String, Mapping> mappings) {
        public Request {
            Objects.requireNonNull(flow, "flow");
            lanes = List.copyOf(Objects.requireNonNullElse(lanes, List.of()));
            swaps = List.copyOf(Objects.requireNonNullElse(swaps, List.of()));
            marks = Map.copyOf(Objects.requireNonNullElse(marks, Map.of()));
            mappings = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNullElse(mappings, Map.of())));
        }
    }

    /** One matrix row to create. */
    public record Row(String laneName, String authProfileId, String dataProfileId, ExpectedResult expected, String name) { }

    /** A lane that gets no row, and why. */
    public record Excluded(String laneName, String reason) { }

    /** A variable the flow references that Access cannot supply for the listed lanes. */
    public record ManualOnlyVariable(String key, List<String> laneNames) { }

    /** The plan; {@link #canCreate()} is false while a manual-only variable is unmapped or no lane qualifies. */
    public record Plan(FlowDefinition flow, String targetStepId, List<FlowInjectionOverride> overrides, List<Row> rows,
                       List<Excluded> excluded, List<ManualOnlyVariable> manualOnly, List<String> unmapped) {
        public boolean canCreate() { return !rows.isEmpty() && unmapped.isEmpty(); }
    }

    /** Builds the plan. */
    public static Plan plan(Request request) {
        FlowDefinition flow = request.flow();
        if (!flow.hasStep(request.targetStepId())) throw new IllegalArgumentException("Choose a target step of this flow");
        FlowStep target = flow.steps().stream().filter(s -> s.id().equals(request.targetStepId())).findFirst().orElseThrow();
        Map<String, String> laneNames = new LinkedHashMap<>();
        request.lanes().forEach(l -> laneNames.put(l.laneId(), l.name()));

        // Overrides: swaps first (last swap per key wins), then the tester's mappings, which win over swaps.
        LinkedHashMap<String, FlowInjectionOverride> overrides = new LinkedHashMap<>();
        Set<String> stepsThrough = stepIdsThrough(flow, target.id());
        for (Swap swap : request.swaps()) {
            if (swap.key() == null || swap.key().isBlank() || !stepsThrough.contains(swap.stepId())) continue;
            String key = swap.key().strip();
            overrides.put(key, new FlowInjectionOverride("swap-" + key,
                    "Swap " + key + " from " + laneNames.getOrDefault(swap.fromLaneId(), "another actor"), true,
                    FlowInjectionOverrideTarget.VALUE_SOURCE_KEY, key, Objects.requireNonNullElse(swap.value(), "")));
        }
        request.mappings().forEach((key, mapping) -> {
            if (key == null || key.isBlank() || mapping == null) return;
            String value = mapping.dataKey() ? "{{data." + mapping.value().strip() + "}}" : Objects.requireNonNullElse(mapping.value(), "");
            overrides.put(key.strip(), new FlowInjectionOverride("map-" + key.strip(), "Manual variable " + key.strip(), true,
                    FlowInjectionOverrideTarget.VALUE_SOURCE_KEY, key.strip(), value));
        });

        ArrayList<Row> rows = new ArrayList<>();
        ArrayList<Excluded> excluded = new ArrayList<>();
        ArrayList<Lane> included = new ArrayList<>();
        String label = request.marks().getOrDefault(target.id(), ManualMark.NONE).label();
        for (Lane lane : request.lanes()) {
            if (lane.authProfileId().isEmpty()) {
                excluded.add(new Excluded(lane.name(), "No Auth Profile: Access Testing needs one per matrix row"));
                continue;
            }
            included.add(lane);
            rows.add(new Row(lane.name(), lane.authProfileId(), lane.dataProfileId(), lane.expected(),
                    "Manual: " + flow.name() + " / " + target.name() + " as " + lane.name()
                            + (label.isEmpty() ? "" : " [" + label + "]")));
        }

        // Manual-only variables: referenced through the target step, not extracted earlier, not overridden,
        // and not provided by an included lane's profiles.
        LinkedHashMap<String, List<String>> missing = new LinkedHashMap<>();
        Set<String> extracted = new LinkedHashSet<>();
        for (FlowStep step : flow.steps()) {
            if (!stepsThrough.contains(step.id())) continue;
            for (String key : references(step)) {
                if (overrides.containsKey(key) || extracted.contains(key)
                        || RUNTIME_PREFIXES.stream().anyMatch(key::startsWith)) continue;
                for (Lane lane : included) {
                    if (!lane.knownVariables().contains(key) && !lane.knownVariables().contains("data." + key))
                        missing.computeIfAbsent(key, k -> new ArrayList<>()).add(lane.name());
                }
            }
            for (ExtractRule rule : step.extractRules()) {
                if (!rule.enabled() || rule.targetVariableName().isBlank()) continue;
                String name = rule.targetVariableName().strip();
                extracted.add(name);
                int dot = name.indexOf('.');
                if (dot > 0 && dot + 1 < name.length()) extracted.add(name.substring(dot + 1));
            }
        }
        List<ManualOnlyVariable> manualOnly = missing.entrySet().stream()
                .map(e -> new ManualOnlyVariable(e.getKey(), List.copyOf(new LinkedHashSet<>(e.getValue())))).toList();
        List<String> unmapped = manualOnly.stream().map(ManualOnlyVariable::key)
                .filter(k -> !request.mappings().containsKey(k)).toList();
        return new Plan(flow, target.id(), List.copyOf(overrides.values()), List.copyOf(rows), List.copyOf(excluded),
                manualOnly, unmapped);
    }

    /** Ids of enabled steps up to and including the target (what a stop-at-step flow target sends). */
    private static Set<String> stepIdsThrough(FlowDefinition flow, String targetStepId) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (FlowStep step : flow.steps()) {
            if (step.enabled()) ids.add(step.id());
            if (step.id().equals(targetStepId)) break;
        }
        return ids;
    }

    /** Variable names in a step's inline {@code {{key|transform}}} templates, same grammar as {@link ManualRequestTemplate}. */
    static Set<String> references(FlowStep step) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        var template = step.requestTemplate();
        List<String> texts = new ArrayList<>(template.headerLines());
        texts.add(template.pathAndQuery());
        texts.add(template.body());
        for (String text : texts) {
            for (int cursor = 0; cursor < text.length(); ) {
                if (text.startsWith("\\{{", cursor)) { cursor += 3; continue; }
                if (!text.startsWith("{{", cursor)) { cursor++; continue; }
                int end = text.indexOf("}}", cursor + 2);
                if (end < 0) break;
                String key = text.substring(cursor + 2, end).split("\\|", -1)[0].strip();
                if (key.startsWith(InjectValueTemplate.TOTP_PREFIX)) key = key.substring(InjectValueTemplate.TOTP_PREFIX.length());
                if (!key.isBlank()) keys.add(key);
                cursor = end + 2;
            }
        }
        return keys;
    }
}
