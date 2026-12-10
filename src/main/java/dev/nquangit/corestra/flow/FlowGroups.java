package dev.nquangit.corestra.flow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Pure operations on flow groups. Inputs are never modified; results are immutable. */
public final class FlowGroups {
    private FlowGroups() { }

    /** Returns the first group containing the flow. */
    public static Optional<FlowGroup> groupOf(List<FlowGroup> groups, String flowId) {
        return groups.stream().filter(g -> g.contains(flowId)).findFirst();
    }

    /** Appends a new group, moving its flows out of other groups; empty groups are dropped. */
    public static List<FlowGroup> add(List<FlowGroup> groups, FlowGroup group) {
        List<FlowGroup> out = new ArrayList<>();
        for (FlowGroup g : groups) out.add(g.withFlowIds(g.flowIds().stream().filter(f -> !group.contains(f)).toList()));
        out.add(group);
        return dropEmpty(out);
    }

    /** Moves a flow to the end of {@code groupId}; an unknown group leaves the list unchanged. */
    public static List<FlowGroup> assign(List<FlowGroup> groups, String flowId, String groupId) {
        if (groups.stream().noneMatch(g -> g.id().equals(groupId))) return List.copyOf(groups);
        List<FlowGroup> out = new ArrayList<>();
        for (FlowGroup g : groups) {
            List<String> ids = new ArrayList<>(g.flowIds());
            if (g.id().equals(groupId)) { if (!ids.contains(flowId)) ids.add(flowId); }
            else ids.remove(flowId);
            out.add(g.withFlowIds(ids));
        }
        return dropEmpty(out);
    }

    /** Removes a flow from every group; empty groups are dropped. */
    public static List<FlowGroup> unassign(List<FlowGroup> groups, String flowId) {
        return dropEmpty(groups.stream()
                .map(g -> g.withFlowIds(g.flowIds().stream().filter(f -> !f.equals(flowId)).toList())).toList());
    }

    /** Replaces the group with the same id. */
    public static List<FlowGroup> replace(List<FlowGroup> groups, FlowGroup updated) {
        return groups.stream().map(g -> g.id().equals(updated.id()) ? updated : g).toList();
    }

    /** Removes a group; its flows become ungrouped. */
    public static List<FlowGroup> ungroup(List<FlowGroup> groups, String groupId) {
        return groups.stream().filter(g -> !g.id().equals(groupId)).toList();
    }

    /** Drops member ids that no longer exist, then empty groups. */
    public static List<FlowGroup> prune(List<FlowGroup> groups, Collection<String> existingFlowIds) {
        Set<String> existing = new HashSet<>(existingFlowIds);
        return dropEmpty(groups.stream()
                .map(g -> g.withFlowIds(g.flowIds().stream().filter(existing::contains).toList())).toList());
    }

    /** One cell of the Flowise tab strip. */
    public sealed interface Entry permits Label, Tab { }

    /** A group label followed by its tabs; {@code size} counts the group's existing flows. */
    public record Label(FlowGroup group, int size) implements Entry { }

    /** A flow tab; {@code group} is null when the flow is ungrouped. */
    public record Tab(FlowDefinition flow, FlowGroup group) implements Entry { }

    /**
     * Lays out the tab strip in flow order: ungrouped flows stay in place; a group appears where its first flow
     * is, as a label followed by all its flows. A collapsed group shows only the active flow.
     */
    public static List<Entry> layout(List<FlowDefinition> flows, List<FlowGroup> groups, String activeFlowId) {
        List<Entry> out = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        for (FlowDefinition flow : flows) {
            Optional<FlowGroup> group = groupOf(groups, flow.id());
            if (group.isEmpty()) { out.add(new Tab(flow, null)); continue; }
            FlowGroup g = group.get();
            if (!placed.add(g.id())) continue;
            List<FlowDefinition> members = flows.stream()
                    .filter(f -> groupOf(groups, f.id()).map(x -> x.id().equals(g.id())).orElse(false)).toList();
            out.add(new Label(g, members.size()));
            for (FlowDefinition m : members) {
                if (!g.collapsed() || m.id().equals(activeFlowId)) out.add(new Tab(m, g));
            }
        }
        return List.copyOf(out);
    }

    private static List<FlowGroup> dropEmpty(List<FlowGroup> groups) {
        return groups.stream().filter(g -> !g.flowIds().isEmpty()).toList();
    }
}
