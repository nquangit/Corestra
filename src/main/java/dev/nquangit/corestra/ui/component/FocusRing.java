package dev.nquangit.corestra.ui.component;

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

/** The one keyboard focus mark: a 2 px blue ring; a filled part keeps {@link #SPACE} free, so 1 px shows between the two. */
public final class FocusRing {
    /** Ring and gap: how far inside the ring's outer edge the fill of the part starts. */
    public static final int SPACE = 3;

    private FocusRing() {
    }

    /** Draws the ring just inside {@code x, y, w, h}; {@code arc} is the corner diameter of its outer edge. */
    public static void paint(Graphics2D graphics, int x, int y, int w, int h, int arc) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(UiPalette.selectionBar());
        g.setStroke(new BasicStroke(2f));
        int inner = Math.max(0, arc - 2);
        g.draw(new RoundRectangle2D.Float(x + 1, y + 1, w - 2, h - 2, inner, inner));
        g.dispose();
    }
}
