package dev.nquangit.corestra.ui.manual;

import javax.swing.Icon;
import java.awt.*;
import java.awt.geom.*;

/**
 * Small vector run-control glyphs. Drawn with Graphics2D instead of emoji/Unicode media symbols,
 * which Burp's UI fonts do not render consistently across platforms. Uses the button's themed
 * foreground, so StyledButton variants colour it and disabled buttons fade it.
 */
enum RunIcon implements Icon {
    PLAY, PLAY_FROM, PLAY_TO, PLAY_ALL, STOP, RESET;

    private static final int SIZE = 14;

    @Override public int getIconWidth() { return SIZE; }
    @Override public int getIconHeight() { return SIZE; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color fg = c == null ? Color.DARK_GRAY : c.getForeground();
            if (c != null && !c.isEnabled()) fg = new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 90);
            g2.setColor(fg);
            g2.translate(x, y);
            switch (this) {
                case PLAY -> g2.fill(triangle(3, 2, 12));
                case PLAY_FROM -> { g2.fillRect(2, 2, 2, 10); g2.fill(triangle(6, 2, 12)); }
                case PLAY_TO -> { g2.fill(triangle(2, 2, 8)); g2.fillRect(10, 2, 2, 10); }
                case PLAY_ALL -> { g2.fill(triangle(1, 2, 7)); g2.fill(triangle(7, 2, 13)); }
                case STOP -> g2.fillRect(3, 3, 8, 8);
                case RESET -> {
                    g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g2.draw(new Arc2D.Double(2.5, 2.5, 9, 9, 100, 270, Arc2D.OPEN));
                    // Arrow head at the arc start (top), pointing clockwise.
                    g2.fill(new Polygon(new int[]{5, 9, 5}, new int[]{0, 3, 6}, 3));
                }
            }
        } finally {
            g2.dispose();
        }
    }

    private static Shape triangle(int left, int top, int right) {
        Path2D p = new Path2D.Double();
        p.moveTo(left, top); p.lineTo(right, top + 5); p.lineTo(left, top + 10); p.closePath();
        return p;
    }
}
