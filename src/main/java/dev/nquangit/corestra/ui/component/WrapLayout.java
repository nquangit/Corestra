package dev.nquangit.corestra.ui.component;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;

/**
 * A {@link FlowLayout} whose preferred size accounts for wrapped rows, so toolbars and field rows
 * move onto a second line on narrow windows instead of being clipped.
 */
public final class WrapLayout extends FlowLayout {
    /** Creates a left-aligned wrapping layout with compact gaps. */
    public WrapLayout() {
        this(LEFT, 6, 3);
    }

    /** Creates a wrapping layout. */
    public WrapLayout(int align, int hgap, int vgap) {
        super(align, hgap, vgap);
    }

    private int answeredHeight, refitWidth;
    /** Parents were told different heights: one further up may have kept the older, larger one. */
    private boolean answersDiffer;

    @Override
    public Dimension preferredLayoutSize(Container target) {
        Dimension size = layoutSize(target, true);
        answersDiffer |= answeredHeight != 0 && answeredHeight != size.height;
        answeredHeight = size.height;
        return size;
    }

    /** A new width can need another number of rows than the height the parent asked for: have it ask again, once per width. */
    @Override
    public void layoutContainer(Container target) {
        super.layoutContainer(target);
        int width = target.getWidth();
        if (width == refitWidth || !(target instanceof JComponent component)) return;
        refitWidth = width;
        boolean stale = answersDiffer || layoutSize(target, true).height != answeredHeight;
        answersDiffer = false;
        if (stale) SwingUtilities.invokeLater(component::revalidate);
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        Dimension minimum = layoutSize(target, false);
        minimum.width = 0;
        return minimum;
    }

    private Dimension layoutSize(Container target, boolean preferred) {
        synchronized (target.getTreeLock()) {
            int targetWidth = target.getWidth();
            Container container = target;
            while (targetWidth == 0 && container.getParent() != null) {
                container = container.getParent();
                targetWidth = container.getWidth();
            }
            if (targetWidth == 0) targetWidth = Integer.MAX_VALUE;
            Insets insets = target.getInsets();
            int maxWidth = targetWidth - insets.left - insets.right - getHgap() * 2;
            int width = 0;
            int height = 0;
            int rowWidth = 0;
            int rowHeight = 0;
            for (Component component : target.getComponents()) {
                if (!component.isVisible()) continue;
                Dimension size = preferred ? component.getPreferredSize() : component.getMinimumSize();
                if (rowWidth > 0 && rowWidth + size.width > maxWidth) { // as FlowLayout decides it, gap not counted
                    width = Math.max(width, rowWidth);
                    height += (height > 0 ? getVgap() : 0) + rowHeight;
                    rowWidth = 0;
                    rowHeight = 0;
                }
                rowWidth += (rowWidth > 0 ? getHgap() : 0) + size.width;
                rowHeight = Math.max(rowHeight, size.height);
            }
            width = Math.max(width, rowWidth);
            height += (height > 0 ? getVgap() : 0) + rowHeight;
            return new Dimension(width + insets.left + insets.right + getHgap() * 2,
                    height + insets.top + insets.bottom + getVgap() * 2);
        }
    }
}
