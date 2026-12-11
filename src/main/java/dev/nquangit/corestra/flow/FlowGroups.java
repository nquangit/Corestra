package dev.nquangit.corestra.flow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** Pure operations on flow groups. Inputs are never modified; results are immutable. */
public final class FlowGroups {
    private FlowGroups() { }

    // shortcut: process-wide like TransformGroups (one Flowise workspace per extension); installed by bootstrap.
    private static volatile Supplier<List<FlowGroup>> installed = List::of;

    /** Installs the project's flow groups used by {@link #displayName}. */
    public static void install(Supplier<List<FlowGroup>> groups) {
        installed = groups == null ? List::of : groups;
    }

    /** "Group → Flow" for a flow in an installed group, else the flow name. */
    public static String displayName(FlowDefinition flow) {
        List<FlowGroup> groups;
        try {
            groups = installed.get();
        } catch (RuntimeException e) {
            return flow.name();
        }
        return groupOf(groups == null ? List.of() : groups, flow.id()).filter(g -> !g.name().isBlank())
                .map(g -> g.name() + " → " + flow.name()).orElse(flow.name());
    }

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

    /** Result of a drag: the new flow order (ids) and the new groups. */
    public record Move(List<String> flowOrder, List<FlowGroup> groups) { }

    /**
     * Moves a flow next to a tab-strip entry. On a tab it lands before/after that tab and takes the tab's group
     * (ungrouped when the tab is); on a group label it becomes that group's first flow; a null target appends it
     * ungrouped. Dropping a flow on itself changes nothing.
     */
    public static Move moveFlow(List<FlowDefinition> flows, List<FlowGroup> groups, String flowId,
                                Entry target, boolean after) {
        List<String> ids = new ArrayList<>(flows.stream().map(FlowDefinition::id).toList());
        if (!ids.remove(flowId) || target instanceof Tab t && t.flow().id().equals(flowId)) {
            return new Move(flows.stream().map(FlowDefinition::id).toList(), List.copyOf(groups));
        }
        List<FlowGroup> out;
        if (target instanceof Tab t) {
            ids.add(ids.indexOf(t.flow().id()) + (after ? 1 : 0), flowId);
            out = t.group() == null ? unassign(groups, flowId) : assign(groups, flowId, t.group().id());
        } else if (target instanceof Label l) {
            int first = indexOfFirst(ids, l.group());
            ids.add(first < 0 ? ids.size() : first, flowId);
            out = assign(groups, flowId, l.group().id());
        } else {
            ids.add(flowId);
            out = unassign(groups, flowId);
        }
        return new Move(List.copyOf(ids), out);
    }

    /**
     * Moves a whole group block before/after the block of the target entry (a group, or a single ungrouped tab);
     * a null target moves it to the end. Groups are unchanged.
     */
    public static List<String> moveGroup(List<FlowDefinition> flows, List<FlowGroup> groups, String groupId,
                                         Entry target, boolean after) {
        List<String> ids = flows.stream().map(FlowDefinition::id).toList();
        List<String> members = ids.stream().filter(id -> inGroup(groups, id, groupId)).toList();
        List<String> rest = new ArrayList<>(ids.stream().filter(id -> !members.contains(id)).toList());
        FlowGroup anchorGroup = target instanceof Label l ? l.group() : target instanceof Tab t ? t.group() : null;
        if (members.isEmpty() || anchorGroup != null && anchorGroup.id().equals(groupId)) return ids;
        List<String> block = anchorGroup != null
                ? rest.stream().filter(id -> inGroup(groups, id, anchorGroup.id())).toList()
                : target instanceof Tab t ? List.of(t.flow().id()) : List.of();
        int at = block.isEmpty() ? rest.size()
                : after ? rest.indexOf(block.getLast()) + 1 : rest.indexOf(block.getFirst());
        rest.addAll(at, members);
        return List.copyOf(rest);
    }

    private static boolean inGroup(List<FlowGroup> groups, String flowId, String groupId) {
        return groupOf(groups, flowId).map(g -> g.id().equals(groupId)).orElse(false);
    }

    private static int indexOfFirst(List<String> ids, FlowGroup group) {
        for (int i = 0; i < ids.size(); i++) if (group.contains(ids.get(i))) return i;
        return -1;
    }

    private static List<FlowGroup> dropEmpty(List<FlowGroup> groups) {
        return groups.stream().filter(g -> !g.flowIds().isEmpty()).toList();
    }
}
