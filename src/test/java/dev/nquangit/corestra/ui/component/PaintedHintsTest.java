package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PaintedHintsTest {
    @Test
    void aHintShowsOnlyOverItsSpot() {
        PaintedHints hints = new PaintedHints();
        JPanel cell = new JPanel();
        hints.add(0, 0, 10, 10, "ignored outside a lookup");
        assertEquals("pill", hints.at(cell, new Point(5, 5), g -> hints.add(0, 0, 10, 10, "pill")));
        assertNull(hints.at(cell, new Point(50, 5), g -> hints.add(0, 0, 10, 10, "pill")));
    }
}
