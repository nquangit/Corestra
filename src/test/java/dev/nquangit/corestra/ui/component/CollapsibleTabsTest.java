package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.ui.component.CollapsibleTabs.Mode;
import dev.nquangit.corestra.ui.component.CollapsibleTabs.State;
import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollapsibleTabsTest {
    @Test void stateRemembersTheNormalDividerAcrossCollapseAndMaximize() {
        State collapsed = State.NORMAL.toggle(Mode.COLLAPSED, 400);
        assertEquals(new State(Mode.COLLAPSED, 400), collapsed);
        assertEquals(550, collapsed.divider(550, 0));
        State maximized = collapsed.toggle(Mode.MAXIMIZED, 550);
        assertEquals(new State(Mode.MAXIMIZED, 400), maximized, "switching modes keeps the normal divider");
        assertEquals(0, maximized.divider(550, 0));
        State normal = maximized.toggle(Mode.MAXIMIZED, 0);
        assertEquals(new State(Mode.NORMAL, 400), normal);
        assertEquals(400, normal.divider(550, 0));
        assertEquals(normal, normal.enter(Mode.NORMAL, 123), "entering the current mode changes nothing");
        assertEquals(new State(Mode.COLLAPSED, 123), normal.enter(Mode.COLLAPSED, 123));
    }

    @Test void aThemeChangeWhileSmallAndHiddenKeepsTheSharesWhenTheSplitGrowsBack() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("Rules", new JPanel());
            JPanel steps = new JPanel();
            CollapsibleTabs split = new CollapsibleTabs(steps, tabs);
            split.setResizeWeight(0.45);
            layout(split, 600);
            split.setDividerLocation(270);
            layout(split, 600);
            paint(split);
            layout(split, 200);
            assertEquals(90, steps.getHeight(), 2);

            SwingUtilities.updateComponentTreeUI(split); // not painted: its root tab is hidden
            layout(split, 200);
            layout(split, 600);
            assertEquals(270, steps.getHeight(), 2);

            paint(split);
            layout(split, 200);
            layout(split, 600);
            assertEquals(270, steps.getHeight(), 2, "shares the height once, not twice, after painting");
        });
    }

    private static void paint(CollapsibleTabs split) {
        var graphics = new java.awt.image.BufferedImage(400, 600, java.awt.image.BufferedImage.TYPE_INT_ARGB).createGraphics();
        split.paint(graphics);
        graphics.dispose();
    }

    @Test void collapseMaximizeAndDragMoveTheDivider() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("Rules", new JPanel());
            tabs.addTab("Notes", new JPanel());
            CollapsibleTabs split = new CollapsibleTabs(new JPanel(), tabs);
            layout(split, 600);
            split.setDividerLocation(400);
            layout(split, 600);

            split.toggleCollapsed();
            layout(split, 600);
            assertEquals(Mode.COLLAPSED, split.mode());
            int collapsedAt = split.getDividerLocation();
            assertTrue(collapsedAt > 500 && collapsedAt < 600, "only the tab strip stays: " + collapsedAt);
            assertEquals(400, split.normalDividerLocation());
            layout(split, 700);
            assertEquals(collapsedAt + 100, split.getDividerLocation(), "stays collapsed when the split grows");

            split.toggleMaximized();
            layout(split, 700);
            assertEquals(Mode.MAXIMIZED, split.mode());
            assertEquals(split.maximizedLocation(), split.getDividerLocation());

            split.toggleMaximized();
            layout(split, 700);
            assertEquals(Mode.NORMAL, split.mode());
            assertEquals(400, split.getDividerLocation());

            split.toggleCollapsed();
            layout(split, 700);
            split.setDividerLocation(300); // a drag
            layout(split, 700);
            assertEquals(Mode.NORMAL, split.mode());
            assertEquals(300, split.getDividerLocation());

            split.setMode(Mode.MAXIMIZED);
            split.setMode(Mode.NORMAL);
            layout(split, 700);
            assertEquals(300, split.getDividerLocation());
        });
    }

    private static void layout(CollapsibleTabs split, int height) {
        split.setSize(800, height);
        split.doLayout();
    }
}
