package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroups;
import dev.nquangit.corestra.flow.FlowStep;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Human-readable flow and step labels for pickers, logs and summaries. IDs are never shown:
 * colliding names are disambiguated by their 1-based position ("Login (#2)").
 */
final class FlowLabels {
    private FlowLabels() {
    }

    /** Flow id → label, in flow order. */
    static Map<String, String> flowLabels(List<FlowDefinition> flows) {
        List<FlowDefinition> all = Objects.requireNonNullElse(flows, List.of());
        Map<String, String> labels = new LinkedHashMap<>();
        for (int i = 0; i < all.size(); i++) {
            labels.put(all.get(i).id(), label(FlowGroups.displayName(all.get(i)), "Flow", i,
                    all.stream().map(FlowGroups::displayName).toList()));
        }
        return labels;
    }

    /** Label of one flow, or "(missing flow)" when the id is unknown. */
    static String flowLabel(List<FlowDefinition> flows, String flowId) {
        return flowLabels(flows).getOrDefault(flowId, "(missing flow)");
    }

    /** Label of a step inside its flow, or "(missing step)" when the id is unknown. */
    static String stepLabel(FlowDefinition flow, String stepId) {
        if (flow == null) return "(missing step)";
        List<String> names = flow.steps().stream().map(FlowStep::name).toList();
        for (int i = 0; i < flow.steps().size(); i++) {
            if (flow.steps().get(i).id().equals(stepId)) return label(names.get(i), "Step", i, names);
        }
        return "(missing step)";
    }

    /** Label of a step looked up by flow id. */
    static String stepLabel(List<FlowDefinition> flows, String flowId, String stepId) {
        return stepLabel(Objects.requireNonNullElse(flows, List.<FlowDefinition>of()).stream()
                .filter(flow -> flow.id().equals(flowId)).findFirst().orElse(null), stepId);
    }

    private static String label(String name, String kind, int index, List<String> allNames) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) return kind + " " + (index + 1);
        long same = allNames.stream().filter(other -> other != null && other.strip().equals(trimmed)).count();
        return same > 1 ? trimmed + " (#" + (index + 1) + ")" : trimmed;
    }
}
