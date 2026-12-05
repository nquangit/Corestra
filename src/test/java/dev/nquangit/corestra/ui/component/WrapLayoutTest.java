package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import java.awt.Dimension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WrapLayoutTest {
    @Test
    void preferredHeightGrowsWhenTheToolbarMustWrap() {
        JPanel bar = new JPanel(new WrapLayout(WrapLayout.LEFT, 0, 0));
        for (int i = 0; i < 4; i++) {
            JPanel item = new JPanel();
            item.setPreferredSize(new Dimension(100, 20));
            bar.add(item);
        }
        bar.setSize(1000, 20);
        assertEquals(20, bar.getPreferredSize().height, "fits on one row");
        bar.setSize(210, 20);
        assertEquals(40, bar.getPreferredSize().height, "two per row");
        bar.setSize(120, 20);
        assertEquals(80, bar.getPreferredSize().height, "one per row");
        assertTrue(bar.getMinimumSize().width == 0, "never forces the parent wider");
    }
}
