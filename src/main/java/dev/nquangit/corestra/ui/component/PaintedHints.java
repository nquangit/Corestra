package dev.nquangit.corestra.ui.component;

import javax.swing.JList;
import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Tooltips for painted cells (cards, rows): the paint code names a few hot spots (a pill, a chip, clipped text) and a
 * tooltip shows only over one of them, never over the whole cell. The spots are collected by running the same paint
 * code on a scratch image, so they always match what is on screen.
 */
public final class PaintedHints {
    /** A cell renderer that can say which hint is under a point of its cell. */
    public interface Source {
        String hintAt(Point point);
    }

    private List<Map.Entry<Rectangle, String>> spots; // non-null only while at() looks for a hint

    /** Notes a hot spot while {@link #at} is looking for one; does nothing during normal paint. */
    public void add(int x, int y, int width, int height, String text) {
        if (spots != null && text != null && !text.isBlank()) spots.add(Map.entry(new Rectangle(x, y, width, height), text));
    }

    /** Clipped text: the full text is the hint only when {@code shown} (drawn at x/baseline) is a shortened copy. */
    public void clipped(String full, String shown, int x, int baseline, FontMetrics metrics) {
        if (spots == null || full == null || full.equals(shown)) return;
        add(x, baseline - metrics.getAscent(), Math.max(metrics.getHeight(), metrics.stringWidth(shown)),
                metrics.getHeight(), full);
    }

    /** Runs {@code paint} on a scratch image like {@code component}'s screen and returns the hint at {@code point}. */
    public String at(Component component, Point point, Consumer<Graphics2D> paint) {
        BufferedImage scratch = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scratch.createGraphics();
        spots = new ArrayList<>();
        try {
            GraphicsConfiguration screen = component.getGraphicsConfiguration();
            if (screen != null) g.transform(screen.getDefaultTransform()); // same text widths as on a scaled screen
            paint.accept(g);
            String found = null;
            for (Map.Entry<Rectangle, String> spot : spots) {
                if (spot.getKey().contains(point)) found = spot.getValue(); // the last painted is on top
            }
            return found == null ? null : Tooltips.text(found);
        } finally {
            spots = null;
            g.dispose();
        }
    }

    /** Hint of the list cell under {@code point}: configures the renderer for that cell at its real size first. */
    public static <T> String inList(JList<T> list, Point point) {
        int index = list.locationToIndex(point);
        Rectangle cell = index < 0 ? null : list.getCellBounds(index, index);
        if (cell == null || !cell.contains(point)) return null;
        Component renderer = list.getCellRenderer().getListCellRendererComponent(list,
                list.getModel().getElementAt(index), index, list.isSelectedIndex(index), false);
        if (!(renderer instanceof Source source)) return null;
        renderer.setSize(cell.width, cell.height);
        return source.hintAt(new Point(point.x - cell.x, point.y - cell.y));
    }
}
