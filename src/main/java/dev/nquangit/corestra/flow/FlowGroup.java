package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * A named, coloured group of Flowise flows (Burp Repeater tab-group style). A flow belongs to at most one group.
 *
 * @param id        stable group id
 * @param name      display name
 * @param color     index into the Flowise tab palette (0..7)
 * @param collapsed whether the group's tabs are hidden
 * @param flowIds   member flow ids
 */
public record FlowGroup(
        @JsonProperty("id") String id,
        @JsonProperty("name") String name,
        @JsonProperty("color") int color,
        @JsonProperty("collapsed") boolean collapsed,
        @JsonProperty("flowIds") List<String> flowIds) {

    /** Number of colours in the Flowise tab palette. */
    public static final int COLORS = 8;

    /** Validates the id and normalizes name, colour and member ids. */
    public FlowGroup {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("flow group id is required");
        name = name == null ? "" : name.strip();
        color = Math.floorMod(color, COLORS);
        flowIds = flowIds == null ? List.of() : List.copyOf(new LinkedHashSet<>(
                flowIds.stream().filter(f -> f != null && !f.isBlank()).toList()));
    }

    public FlowGroup withName(String value) { return new FlowGroup(id, value, color, collapsed, flowIds); }
    public FlowGroup withColor(int value) { return new FlowGroup(id, name, value, collapsed, flowIds); }
    public FlowGroup withCollapsed(boolean value) { return new FlowGroup(id, name, color, value, flowIds); }
    public FlowGroup withFlowIds(List<String> value) { return new FlowGroup(id, name, color, collapsed, value); }

    /** Returns whether the flow is a member. */
    public boolean contains(String flowId) { return flowIds.contains(Objects.requireNonNullElse(flowId, "")); }
}
