package dev.nquangit.corestra.ui.component;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Pure stacking rules for {@link Toast}: at most {@link #MAX} items, newest at the bottom, older ones above it. */
final class ToastStack<T> {
    static final int MAX = 3;
    static final int MARGIN = 12;
    static final int GAP = 6;

    private final List<T> items = new ArrayList<>();

    /** Adds {@code item} as the newest; returns the oldest item it pushed out, if the stack was full. */
    Optional<T> push(T item) {
        items.add(item);
        return items.size() > MAX ? Optional.of(items.removeFirst()) : Optional.empty();
    }

    /** Removes {@code item}; false if it was not stacked (already evicted or removed). */
    boolean remove(T item) {
        return items.remove(item);
    }

    /** Oldest first. */
    List<T> items() {
        return List.copyOf(items);
    }

    /**
     * Top-left corners (oldest first, matching {@code sizes}) for toasts right-aligned at the bottom-right of
     * {@code host} (screen coordinates): the newest sits {@link #MARGIN} above the bottom, each older one
     * {@link #GAP} above the next.
     */
    static List<Point> layout(Rectangle host, List<Dimension> sizes) {
        List<Point> points = new ArrayList<>(sizes.size());
        int bottom = host.y + host.height - MARGIN;
        for (int i = sizes.size() - 1; i >= 0; i--) {
            Dimension size = sizes.get(i);
            int x = Math.max(host.x + MARGIN, host.x + host.width - MARGIN - size.width);
            points.addFirst(new Point(x, bottom - size.height));
            bottom -= size.height + GAP;
        }
        return points;
    }

    /** How long a toast stays: errors and toasts with an action (e.g. Undo) stay longer. */
    static int visibleMillis(UiPalette.Tone tone, boolean hasAction) {
        if (hasAction) return 8000;
        return tone == UiPalette.Tone.BAD || tone == UiPalette.Tone.WARN ? 4500 : 2500;
    }
}
