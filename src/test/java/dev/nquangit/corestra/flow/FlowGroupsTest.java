package dev.nquangit.corestra.flow;

import dev.nquangit.corestra.flow.FlowGroups.Label;
import dev.nquangit.corestra.flow.FlowGroups.Tab;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowGroupsTest {
    private static FlowDefinition flow(String id) {
        return new FlowDefinition(id, id, "", true, List.of(), FlowRuleSet.empty(),
                AggregationPlan.disabled(), FlowTriggerConfig.none());
    }

    private static FlowGroup group(String id, boolean collapsed, String... flowIds) {
        return new FlowGroup(id, id, 0, collapsed, List.of(flowIds));
    }

    @Test
    void normalizesColorNameAndMembers() {
        FlowGroup g = new FlowGroup("g", "  Login ", 9, false, java.util.Arrays.asList("a", null, " ", "a", "b"));
        assertEquals("Login", g.name());
        assertEquals(1, g.color());
        assertEquals(List.of("a", "b"), g.flowIds());
        assertEquals(7, g.withColor(-1).color());
        assertThrows(IllegalArgumentException.class, () -> new FlowGroup(" ", "x", 0, false, List.of()));
    }

    @Test
    void addMovesFlowsOutOfOtherGroupsAndDropsEmptyOnes() {
        List<FlowGroup> groups = List.of(group("g1", false, "a"), group("g2", false, "b", "c"));
        List<FlowGroup> out = FlowGroups.add(groups, group("g3", false, "a", "b"));
        assertEquals(List.of(group("g2", false, "c"), group("g3", false, "a", "b")), out);
    }

    @Test
    void assignAndUnassign() {
        List<FlowGroup> groups = List.of(group("g1", false, "a"), group("g2", false, "b"));
        assertEquals(List.of(group("g2", false, "b", "a")), FlowGroups.assign(groups, "a", "g2"));
        assertEquals(groups, FlowGroups.assign(groups, "a", "missing"));
        assertEquals(groups, FlowGroups.assign(groups, "a", "g1"));
        assertEquals(List.of(group("g2", false, "b")), FlowGroups.unassign(groups, "a"));
        assertEquals("g2", FlowGroups.groupOf(groups, "b").orElseThrow().id());
        assertTrue(FlowGroups.groupOf(groups, "z").isEmpty());
    }

    @Test
    void replaceUngroupAndPrune() {
        List<FlowGroup> groups = List.of(group("g1", false, "a", "x"), group("g2", false, "y"));
        assertEquals("New", FlowGroups.replace(groups, groups.get(0).withName("New")).get(0).name());
        assertEquals(List.of(group("g2", false, "y")), FlowGroups.ungroup(groups, "g1"));
        assertEquals(List.of(group("g1", false, "a")), FlowGroups.prune(groups, List.of("a", "b")));
    }

    @Test
    void layoutPlacesGroupAtFirstMemberAndKeepsFlowOrder() {
        List<FlowDefinition> flows = List.of(flow("a"), flow("b"), flow("c"), flow("d"));
        FlowGroup g = group("g", false, "d", "b", "orphan");
        assertEquals(List.of(new Tab(flows.get(0), null), new Label(g, 2), new Tab(flows.get(1), g),
                        new Tab(flows.get(3), g), new Tab(flows.get(2), null)),
                FlowGroups.layout(flows, List.of(g), null));
    }

    @Test
    void moveFlowTakesTheTargetTabsGroupAndPosition() {
        List<FlowDefinition> flows = List.of(flow("a"), flow("b"), flow("c"), flow("d"));
        FlowGroup g = group("g", false, "b", "c");
        List<FlowGroup> groups = List.of(g);

        FlowGroups.Move into = FlowGroups.moveFlow(flows, groups, "d", new Tab(flows.get(1), g), true);
        assertEquals(List.of("a", "b", "d", "c"), into.flowOrder());
        assertEquals(List.of(group("g", false, "b", "c", "d")), into.groups());

        FlowGroups.Move out = FlowGroups.moveFlow(flows, groups, "b", new Tab(flows.get(0), null), false);
        assertEquals(List.of("b", "a", "c", "d"), out.flowOrder());
        assertEquals(List.of(group("g", false, "c")), out.groups());

        FlowGroups.Move onLabel = FlowGroups.moveFlow(flows, groups, "d", new Label(g, 2), false);
        assertEquals(List.of("a", "d", "b", "c"), onLabel.flowOrder());
        assertTrue(onLabel.groups().getFirst().contains("d"));

        FlowGroups.Move toEnd = FlowGroups.moveFlow(flows, groups, "b", null, false);
        assertEquals(List.of("a", "c", "d", "b"), toEnd.flowOrder());
        assertEquals(List.of(group("g", false, "c")), toEnd.groups());

        FlowGroups.Move self = FlowGroups.moveFlow(flows, groups, "b", new Tab(flows.get(1), g), true);
        assertEquals(List.of("a", "b", "c", "d"), self.flowOrder());
        assertEquals(groups, self.groups());
    }

    @Test
    void moveGroupMovesTheWholeBlockAroundTabsOrOtherGroups() {
        List<FlowDefinition> flows = List.of(flow("a"), flow("b"), flow("c"), flow("d"), flow("e"));
        FlowGroup g = group("g", false, "b", "c");
        FlowGroup h = group("h", true, "d", "e");
        List<FlowGroup> groups = List.of(g, h);

        assertEquals(List.of("b", "c", "a", "d", "e"), FlowGroups.moveGroup(flows, groups, "g", new Tab(flows.get(0), null), false));
        assertEquals(List.of("a", "d", "e", "b", "c"), FlowGroups.moveGroup(flows, groups, "g", new Label(h, 2), true));
        assertEquals(List.of("a", "d", "e", "b", "c"), FlowGroups.moveGroup(flows, groups, "g", new Tab(flows.get(3), h), true));
        assertEquals(List.of("a", "d", "e", "b", "c"), FlowGroups.moveGroup(flows, groups, "g", null, false));
        assertEquals(List.of("a", "b", "c", "d", "e"), FlowGroups.moveGroup(flows, groups, "g", new Tab(flows.get(2), g), true));
    }

    @Test
    void collapsedGroupShowsOnlyTheActiveFlow() {
        List<FlowDefinition> flows = List.of(flow("a"), flow("b"), flow("c"));
        FlowGroup g = group("g", true, "a", "b");
        assertEquals(List.of(new Label(g, 2), new Tab(flows.get(2), null)), FlowGroups.layout(flows, List.of(g), "c"));
        assertEquals(List.of(new Label(g, 2), new Tab(flows.get(1), g), new Tab(flows.get(2), null)),
                FlowGroups.layout(flows, List.of(g), "b"));
    }
}
