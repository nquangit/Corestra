package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class StableSidebarSplitPaneTest {
    @Test void preservesUserWidthAcrossContentChangesWindowResizeAndTemporaryZeroSize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel sidebar = new JPanel(new BorderLayout()), content = new JPanel(new BorderLayout());
            JLabel title = new JLabel("Requests"); sidebar.add(title);
            var split = new StableSidebarSplitPane(sidebar, content, 270);
            layout(split, 1000); assertEquals(270, sidebar.getWidth());
            title.setText("A request name and status that is deliberately much longer than the available sidebar space".repeat(4));
            var huge = new JTextArea("Long response data".repeat(1000)); huge.setMinimumSize(new Dimension(3000, 1500)); content.add(huge);
            layout(split, 1000); assertEquals(270, sidebar.getWidth());
            layout(split, 1300); assertEquals(270, sidebar.getWidth());
            split.setDividerLocation(340); layout(split, 1300); assertEquals(340, sidebar.getWidth());
            layout(split, 200); assertTrue(sidebar.getWidth() <= 200);
            layout(split, 1300); assertEquals(340, sidebar.getWidth());
            split.setSize(0, 0); split.doLayout(); layout(split, 1000); assertEquals(340, sidebar.getWidth());
            split.updateUI(); layout(split, 1000); assertEquals(340, sidebar.getWidth());
        });
    }
    @Test void remembersTheDraggedWidthUnderItsKey() throws Exception {
        java.util.Map<String, String> prefs = new java.util.HashMap<>();
        FormDialogs.installSizeStore(prefs::get, prefs::put);
        try {
            SwingUtilities.invokeAndWait(() -> {
                JPanel sidebar = new JPanel(), content = new JPanel();
                var split = new StableSidebarSplitPane(sidebar, content, 300).rememberWidth("sidebar.test");
                layout(split, 1200); assertEquals(300, sidebar.getWidth());
                split.setDividerLocation(360); split.saveWidth();
                assertEquals("360", prefs.get(FormDialogs.SIZE_PREFIX + "sidebar.test"));
                JPanel again = new JPanel();
                var reopened = new StableSidebarSplitPane(again, new JPanel(), 300).rememberWidth("sidebar.test");
                layout(reopened, 1200); assertEquals(360, again.getWidth());
                prefs.put(FormDialogs.SIZE_PREFIX + "sidebar.test", "junk");
                JPanel bad = new JPanel();
                var fallback = new StableSidebarSplitPane(bad, new JPanel(), 300).rememberWidth("sidebar.test");
                layout(fallback, 1200); assertEquals(300, bad.getWidth());
            });
        } finally {
            FormDialogs.installSizeStore(null, null);
        }
    }
    @Test void maxRatioCapsSidebarOnResizeAndKeepsDragsWithinTheCap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel sidebar = new JPanel(), content = new JPanel();
            var split = new StableSidebarSplitPane(sidebar, content, 380);
            split.setMaxSidebarRatio(1 / 3.0);
            layout(split, 1805); assertEquals(380, sidebar.getWidth());
            layout(split, 905); assertEquals(300, sidebar.getWidth());
            split.setDividerLocation(700); layout(split, 905); assertEquals(300, sidebar.getWidth());
            layout(split, 1805); assertEquals(300, sidebar.getWidth());
            split.setDividerLocation(500); layout(split, 1805); assertEquals(500, sidebar.getWidth());
            layout(split, 905); assertEquals(300, sidebar.getWidth());
            layout(split, 1805); assertEquals(500, sidebar.getWidth());
            layout(split, 305); assertEquals(100, sidebar.getWidth());
        });
    }
    @Test void collapsesToANarrowStripAndRestoresThePreviousWidth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel sidebar = new JPanel(), content = new JPanel();
            var split = new StableSidebarSplitPane(sidebar, content, 380);
            layout(split, 1200); split.setDividerLocation(420); layout(split, 1200);
            split.setSidebarCollapsed(true); layout(split, 1200);
            assertTrue(split.isSidebarCollapsed());
            assertNotSame(sidebar, split.getLeftComponent());
            assertEquals(StableSidebarSplitPane.COLLAPSED_WIDTH, split.getLeftComponent().getWidth());
            layout(split, 1600); assertEquals(StableSidebarSplitPane.COLLAPSED_WIDTH, split.getLeftComponent().getWidth());
            split.setSidebarCollapsed(false); layout(split, 1200);
            assertSame(sidebar, split.getLeftComponent()); assertEquals(420, sidebar.getWidth());
            split.setSidebarCollapsed(true); layout(split, 1200);
            split.setDividerLocation(300); layout(split, 1200); // dragging the strip out restores at the dragged width
            assertFalse(split.isSidebarCollapsed()); assertEquals(300, sidebar.getWidth());
        });
    }
    @Test void oneToggleButtonHidesAndShowsAndTravelsWithTheSidebar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel header = new JPanel(new BorderLayout()), sidebar = new JPanel(new BorderLayout());
            sidebar.add(header, BorderLayout.NORTH);
            var split = new StableSidebarSplitPane(sidebar, new JPanel(), 300);
            IconButton toggle = split.collapseButton();
            assertSame(toggle, split.collapseButton(), "one button");
            header.add(toggle, BorderLayout.EAST);
            toggle.doClick();
            assertTrue(split.isSidebarCollapsed());
            assertEquals(IconButton.Glyph.CHEVRONS_RIGHT, toggle.glyph());
            assertTrue(SwingUtilities.isDescendingFrom(toggle, split.getLeftComponent()), "moved onto the strip");
            toggle.doClick();
            assertFalse(split.isSidebarCollapsed());
            assertEquals(IconButton.Glyph.CHEVRONS_LEFT, toggle.glyph());
            assertSame(header, toggle.getParent(), "back in its header");
            assertEquals(BorderLayout.EAST, ((BorderLayout) header.getLayout()).getConstraints(toggle));
        });
    }

    @Test void aToggleOutsideTheSidebarStaysWhereItIs() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel toolbar = new JPanel();
            var split = new StableSidebarSplitPane(new JPanel(), new JPanel(), 300);
            toolbar.add(split.collapseButton());
            split.collapseButton().doClick();
            assertSame(toolbar, split.collapseButton().getParent());
            assertEquals(IconButton.Glyph.CHEVRONS_RIGHT, split.collapseButton().glyph());
        });
    }

    private static void layout(JSplitPane split, int width) { split.setSize(width, 600); split.doLayout(); }
}
