package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Dimension;
import java.util.concurrent.atomic.AtomicInteger;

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

    @Test
    void asksForANewHeightOnceWhenItBecomesWider() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        JPanel bar = new JPanel(new WrapLayout(WrapLayout.LEFT, 0, 0)) {
            @Override public void revalidate() {
                if (asked != null) asked.incrementAndGet();
            }
        };
        for (int i = 0; i < 4; i++) {
            JPanel item = new JPanel();
            item.setPreferredSize(new Dimension(100, 20));
            bar.add(item);
        }
        bar.setSize(120, 80);
        assertEquals(80, bar.getPreferredSize().height);
        bar.doLayout();
        SwingUtilities.invokeAndWait(() -> { });
        asked.set(0);

        bar.setSize(1000, 80); // the parent still uses the height of the narrow bar
        bar.doLayout();
        bar.doLayout();
        SwingUtilities.invokeAndWait(() -> { });

        assertEquals(1, asked.get());
    }
}
