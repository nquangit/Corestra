package dev.nquangit.corestra.ui.component;

import java.awt.Rectangle;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Swing-free rules behind {@link OverlayHost}: drawer geometry, the single-drawer slot with its close veto,
 * and the tab-visibility rule.
 *
 * @param <D> the open drawer type
 */
final class DrawerState<D> {
    private D current;

    /** The open drawer, or {@code null}. */
    D current() {
        return current;
    }

    /**
     * Asks the open drawer to close.
     *
     * @param mayClose veto: {@code false} keeps the drawer open
     * @param onClosed called with the drawer that was closed
     * @return {@code true} when no drawer is open afterwards
     */
    boolean requestClose(Predicate<D> mayClose, Consumer<D> onClosed) {
        if (current == null) return true;
        if (!mayClose.test(current)) return false;
        forceClose(onClosed);
        return true;
    }

    /** Closes the open drawer without asking. */
    void forceClose(Consumer<D> onClosed) {
        D closed = current;
        current = null;
        if (closed != null) onClosed.accept(closed);
    }

    /**
     * Replaces the open drawer with {@code next} once the open one agrees to close.
     *
     * @return {@code false} when the open drawer refused to close (nothing changes)
     */
    boolean open(D next, Predicate<D> mayClose, Consumer<D> onClosed) {
        if (!requestClose(mayClose, onClosed)) return false;
        current = next;
        return true;
    }

    /**
     * A drawer belongs to the tab that opened it and is shown only while that tab is selected.
     * A drawer without an owner tab (host without tabs) is always shown.
     */
    static boolean shownFor(Object ownerTab, Object selectedTab) {
        return ownerTab == null || ownerTab == selectedTab;
    }

    /**
     * Drawer bounds inside {@code area}: right-aligned, full height, width {@code ratio} of the area clamped to
     * {@code [min, max]} and never wider than the area. No slide-in: a drawer appears at full width in one frame.
     */
    static Rectangle bounds(Rectangle area, double ratio, int min, int max) {
        int width = (int) Math.round(area.width * ratio);
        width = Math.min(Math.max(width, min), Math.max(min, max));
        width = Math.max(0, Math.min(width, area.width));
        return new Rectangle(area.x + area.width - width, area.y, width, area.height);
    }
}
