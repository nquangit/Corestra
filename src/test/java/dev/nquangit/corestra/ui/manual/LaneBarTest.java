package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.manual.ManualLane;
import dev.nquangit.corestra.manual.ManualRunOptions;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LaneBarTest {
    private final List<String> calls = new ArrayList<>();
    private final LaneBar bar = new LaneBar(new LaneBar.Actions() {
        @Override public void select(String id) { calls.add("select " + id); }
        @Override public void edit(String id) { calls.add("edit " + id); }
        @Override public void duplicate(String id) { calls.add("duplicate " + id); }
        @Override public void reset(String id) { calls.add("reset " + id); }
        @Override public void remove(String id) { calls.add("remove " + id); }
        @Override public void add() { calls.add("add"); }
    });
    private static ManualLane lane(String id, String name) { return new ManualLane(id, name, "", "", ManualRunOptions.Mode.NONE, ""); }
    private static final List<ManualLane> TWO = List.of(lane("a", "A1"), lane("b", "an.extremely.long.actor.name@corp.example.test"));

    private List<LaneBar.Chip> chips() {
        List<LaneBar.Chip> out = new ArrayList<>();
        for (var c : bar.getComponents()) if (c instanceof LaneBar.Chip chip) out.add(chip);
        return out;
    }
    private static void click(JComponent c, int count) {
        c.dispatchEvent(new MouseEvent(c, MouseEvent.MOUSE_CLICKED, 0, 0, 3, 3, count, false, MouseEvent.BUTTON1));
    }

    @Test void clickSelectsDoubleClickAndEnterEditAndSelectionKeepsTheChips() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            bar.setLanes(TWO, "a", l -> "no session", l -> "desc");
            var before = chips();
            assertTrue(bar.getComponent(0) instanceof JSeparator); // separator instead of an "Actors" label
            assertEquals("Actors", bar.getAccessibleContext().getAccessibleName());
            click(before.get(1), 1);
            bar.setLanes(TWO, "b", l -> "no session", l -> "desc"); // selection change only
            assertSame(before.get(1), chips().get(1)); assertTrue(chips().get(1).isSelectedChip()); assertFalse(chips().get(0).isSelectedChip());
            click(chips().get(1), 2);
            chips().get(0).getActionMap().get("laneEdit").actionPerformed(null);
            assertEquals(List.of("select b", "edit b", "edit a"), calls);
            bar.setLanes(List.of(lane("a", "renamed"), TWO.get(1)), "b", l -> "no session", l -> "desc");
            assertNotSame(before.get(1), chips().get(1)); // real changes rebuild
        });
    }
    @Test void xAndDeleteRemoveOnlyWithTwoActorsAndNothingWorksWhileLocked() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            bar.setLanes(TWO, "a", l -> "default", l -> "desc");
            chips().get(1).close.doClick();
            chips().get(0).getActionMap().get("laneRemove").actionPerformed(null);
            assertEquals(List.of("remove b", "remove a"), calls);
            var long_ = chips().get(1);
            assertTrue(long_.getComponent(0).getPreferredSize().width <= LaneBar.NAME_WIDTH);
            assertTrue(long_.getToolTipText().startsWith(TWO.get(1).name()));
            bar.setEditable(false); calls.clear();
            assertFalse(chips().get(0).close.isEnabled());
            click(chips().get(0), 2); chips().get(0).getActionMap().get("laneRemove").actionPerformed(null);
            assertTrue(calls.isEmpty());
            bar.setEditable(true);
            bar.setLanes(List.of(TWO.get(0)), "a", l -> "default", l -> "desc");
            assertFalse(chips().get(0).close.isVisible());
            chips().get(0).getActionMap().get("laneRemove").actionPerformed(null);
            assertTrue(calls.isEmpty());
        });
    }
    @Test void selectedChipKeepsItsColoursAndSummaryShowsOnlyAfterARun() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            bar.setLanes(TWO, "a", l -> "default", l -> "desc");
            var selected = (JLabel) chips().get(0).getComponent(0); var other = (JLabel) chips().get(1).getComponent(0);
            assertTrue(chips().get(0).isSelectedChip()); assertEquals(other.getFont(), selected.getFont());
            assertEquals(other.getForeground(), selected.getForeground()); // only the bar marks the selection
            assertFalse(chips().get(0).summary.isOpaque());
            assertFalse(chips().get(0).summary.isVisible());
            var flow = new dev.nquangit.corestra.flow.FlowDefinition("f", "F", "", true, List.of(), null, null, null);
            bar.setSummaries(java.util.Map.of("b", new dev.nquangit.corestra.manual.ManualRunProgress(flow, 0, -1, false)));
            assertFalse(chips().get(0).summary.isVisible());
            assertTrue(chips().get(1).summary.isVisible()); assertEquals("—", chips().get(1).summary.getText());
            bar.setLanes(List.of(lane("a", "x"), TWO.get(1)), "a", l -> "default", l -> "desc"); // rebuild keeps summaries
            assertTrue(chips().get(1).summary.isVisible());
        });
    }
    @Test void shortOfRoomOnlyADefaultSessionLosesItsText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var plain = lane("a", "Alice");
            var fixed = new ManualLane("b", "Bob", "", "", dev.nquangit.corestra.manual.ManualRunOptions.Mode.FIXED, "s-b");
            var none = new ManualLane("c", "Carol", "", "", dev.nquangit.corestra.manual.ManualRunOptions.Mode.NONE, "");
            bar.setLanes(List.of(plain, fixed, none), "a", l -> l == plain ? "default" : l == fixed ? "" : "no session", l -> "desc");
            chips().forEach(chip -> chip.setCompact(true));
            assertFalse(chips().get(0).getComponent(1).isVisible());
            assertEquals("", ((JLabel) chips().get(1).getComponent(1)).getText(), "its own session needs no words");
            assertTrue(chips().get(2).getComponent(1).isVisible(), "no session changes what is sent");
            assertEquals(" · no session", ((JLabel) chips().get(2).getComponent(1)).getText());
        });
    }
    @Test void chipMenuStartsWithBoldEditActor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            bar.setLanes(TWO, "a", l -> "default", l -> "desc");
            JPopupMenu menu = chips().get(0).menu;
            List<String> labels = new ArrayList<>();
            for (var c : menu.getComponents()) labels.add(c instanceof JMenuItem i ? i.getText() : "-");
            assertEquals(List.of("Edit actor…", "Duplicate actor", "Reset this actor", "-", "Remove actor"), labels);
            assertTrue(((JMenuItem) menu.getComponent(0)).getFont().isBold());
        });
    }

    @Test void fitShowsAllThenCompactsThenOverflowsKeepingTheSelectedChip() {
        int[] full = {100, 100, 100, 100}, compact = {60, 60, 60, 60};
        assertFalse(LaneBar.fit(500, full, compact, 3, 40, 0).compact());
        LaneBar.Fit compacted = LaneBar.fit(300, full, compact, 3, 40, 0);
        assertTrue(compacted.compact());
        assertEquals(0, compacted.hidden());
        // room for two compact chips plus the overflow button; the selected fourth replaces the second
        LaneBar.Fit overflowed = LaneBar.fit(170, full, compact, 3, 40, 3);
        assertArrayEquals(new boolean[]{true, false, false, true}, overflowed.visible());
        assertEquals(2, overflowed.hidden());
    }

    @Test void barLaysOutOnOneLineWithAnOverflowButton() {
        List<ManualLane> eight = new ArrayList<>();
        for (int i = 1; i <= 8; i++) eight.add(lane("l" + i, "A" + i + "AAAAAAAAAAAA"));
        bar.setLanes(eight, "l8", l -> "no session", l -> "tip");
        bar.setSize(700, 40);
        bar.doLayout();
        List<LaneBar.Chip> chips = chips();
        assertTrue(chips.get(7).isVisible(), "selected chip stays visible");
        assertTrue(chips.stream().anyMatch(c -> !c.isVisible()), "some chips overflow");
        int y = chips.get(7).getY();
        assertTrue(chips.stream().filter(java.awt.Component::isVisible).count() > 1);
        chips.stream().filter(java.awt.Component::isVisible).forEach(c -> assertEquals(y, c.getY(), "one line"));
        JButton more = null;
        for (var c : bar.getComponents()) if ("laneOverflow".equals(c.getName())) more = (JButton) c;
        assertNotNull(more);
        assertTrue(more.isVisible());
        assertTrue(more.getText().startsWith("+"));
    }
}
