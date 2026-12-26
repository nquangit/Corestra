package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProportionalSplitPaneTest {
    @Test void keepsTheRatioAcrossResizeThemeChangeAndAfterADrag() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var split = new ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JPanel(), new JPanel(), 0.5);
            split.setSize(1000, 400); split.doLayout();
            int extent = 1000 - split.getDividerSize();
            assertEquals(extent / 2.0, split.getDividerLocation(), 2);
            split.setDividerLocation(100); // e.g. reset by a theme change / content swap
            split.updateUI(); split.doLayout();
            assertEquals(extent / 2.0, split.getDividerLocation(), 2);
            // The user drags to 30 %.
            var divider = ((javax.swing.plaf.basic.BasicSplitPaneUI) split.getUI()).getDivider();
            divider.dispatchEvent(new MouseEvent(divider, MouseEvent.MOUSE_PRESSED, 0, 0, 1, 1, 1, false, MouseEvent.BUTTON1));
            int moveBy = (int) (extent * 0.3) - split.getDividerLocation();
            divider.dispatchEvent(new MouseEvent(divider, MouseEvent.MOUSE_RELEASED, 0, 0, 1 + moveBy, 1, 1, false, MouseEvent.BUTTON1));
            assertEquals(0.3, split.ratio(), 0.01);
            split.setSize(2000, 400); split.doLayout();
            assertEquals((2000 - split.getDividerSize()) * 0.3, split.getDividerLocation(), 2);
        });
    }

    @Test void aSmallWindowKeepsTheSecondPartsMinimumButNotAsTheUsersRatio() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var split = new ProportionalSplitPane(JSplitPane.VERTICAL_SPLIT, new JPanel(), new JPanel(), 0.4).secondAtLeast(220);
            split.setSize(800, 300); split.doLayout();
            int extent = 300 - split.getDividerSize();
            assertEquals(extent - 220, split.getDividerLocation(), 2);
            var divider = ((javax.swing.plaf.basic.BasicSplitPaneUI) split.getUI()).getDivider();
            for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED}) { // a click is no drag
                divider.dispatchEvent(new MouseEvent(divider, id, 0, 0, 1, 1, 1, false, MouseEvent.BUTTON1));
            }
            assertEquals(0.4, split.ratio());
            split.setSize(800, 1000); split.doLayout();
            assertEquals((1000 - split.getDividerSize()) * 0.4, split.getDividerLocation(), 2);
        });
    }
}
