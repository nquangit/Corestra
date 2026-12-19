package dev.nquangit.corestra.ui.component;

import java.awt.Container;
import java.awt.Dimension;
import java.awt.GridBagLayout;
import java.awt.GridBagLayoutInfo;

/**
 * A {@link GridBagLayout} for forms in narrow places (drawers, inline editors). When the container is smaller than the
 * preferred size, plain GridBag lays out every cell at its <em>minimum</em> size: a scroll pane (a multi-line field)
 * collapses to a line and labels lose their text. This one keeps preferred sizes and takes the missing width from the
 * columns with {@code weightx > 0} (the fields), as GridBag already does when there is room to spare.
 */
public class ShrinkingGridBagLayout extends GridBagLayout {
    private boolean minimum;

    @Override
    protected GridBagLayoutInfo getLayoutInfo(Container parent, int sizeflag) {
        return super.getLayoutInfo(parent, minimum ? sizeflag : PREFERREDSIZE);
    }

    /** The real minimum (what a parent may shrink this to); layout itself never uses it. */
    @Override
    public Dimension minimumLayoutSize(Container parent) {
        minimum = true;
        try {
            return super.minimumLayoutSize(parent);
        } finally {
            minimum = false;
        }
    }
}
