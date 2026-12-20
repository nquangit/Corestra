package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnabledToggleListTest {
    @Test
    void paintedSwitchTogglesOnOneClickAndDoesNotOpenTheEditorOnDoubleClick() throws Exception {
        AtomicBoolean enabled = new AtomicBoolean();
        AtomicInteger edits = new AtomicInteger();
        JList<String> list = list();
        EnabledToggle.install(list, "record", () -> true, "locked",
                index -> Optional.of(row(enabled)), (index, point) -> point.x >= 70, null);
        RowActions.on(list).edit(edits::incrementAndGet).install();

        SwingUtilities.invokeAndWait(() -> {
            list.dispatchEvent(click(list, 1));
            list.dispatchEvent(click(list, 2));
        });

        assertTrue(enabled.get());
        assertEquals(0, edits.get());
    }

    @Test
    void spaceTogglesTheSelectedListRow() throws Exception {
        AtomicBoolean enabled = new AtomicBoolean();
        JList<String> list = list();
        EnabledToggle.install(list, "record", () -> true, "locked",
                index -> Optional.of(row(enabled)), (index, point) -> false, null);

        SwingUtilities.invokeAndWait(() -> list.getActionMap().get("corestra.toggleEnabled")
                .actionPerformed(new java.awt.event.ActionEvent(list, 0, "space")));

        assertTrue(enabled.get());
    }

    @Test
    void clicksOutsideTheSwitchDoNotToggleAndDoubleClickStillEdits() throws Exception {
        AtomicBoolean enabled = new AtomicBoolean();
        AtomicInteger edits = new AtomicInteger();
        JList<String> list = list();
        EnabledToggle.install(list, "record", () -> true, "locked",
                index -> Optional.of(row(enabled)), (index, point) -> point.x >= 70, null);
        RowActions.on(list).edit(edits::incrementAndGet).install();

        SwingUtilities.invokeAndWait(() -> {
            list.dispatchEvent(click(list, 1, 20));
            list.dispatchEvent(click(list, 2, 20));
        });

        assertEquals(false, enabled.get());
        assertEquals(1, edits.get());
    }

    @Test
    void lockedListNeverToggles() throws Exception {
        AtomicBoolean enabled = new AtomicBoolean();
        JList<String> list = list();
        EnabledToggle.install(list, "record", () -> false, "locked",
                index -> Optional.of(row(enabled)), (index, point) -> true, null);

        SwingUtilities.invokeAndWait(() -> {
            list.dispatchEvent(click(list, 1));
            list.getActionMap().get("corestra.toggleEnabled").actionPerformed(new java.awt.event.ActionEvent(list, 0, "space"));
        });

        assertEquals(false, enabled.get());
    }

    @Test
    void switchGeometryStaysInsideTheCellAndTheHitAreaCoversItWithASmallMargin() {
        for (int fh : new int[]{12, 16, 20, 32}) { // 100 % … 200 % font scaling
            java.awt.Rectangle cell = new java.awt.Rectangle(0, 0, fh * 20, Math.round(fh * 2.6f));
            java.awt.Rectangle sw = ActorAvatar.switchBounds(cell.width, cell.height, fh);
            assertTrue(cell.contains(sw), "switch inside the cell at fh=" + fh);
            assertTrue(sw.width > sw.height, "pill shape at fh=" + fh);
            assertTrue(ActorAvatar.switchHit(sw, fh, new java.awt.Point(sw.x + sw.width / 2, sw.y + sw.height / 2)));
            assertTrue(ActorAvatar.switchHit(sw, fh, new java.awt.Point(sw.x - 2, sw.y - 2)), "edge slack at fh=" + fh);
            int slack = Math.max(3, fh / 4);
            assertEquals(false, ActorAvatar.switchHit(sw, fh, new java.awt.Point(sw.x - slack - 2, sw.y + sw.height / 2)));
        }
    }

    private static JList<String> list() {
        JList<String> list = new JList<>(new String[]{"One"});
        list.setFixedCellWidth(100);
        list.setFixedCellHeight(30);
        list.setSize(100, 30);
        list.setSelectedIndex(0);
        return list;
    }

    private static EnabledToggle.Row row(AtomicBoolean enabled) {
        return EnabledToggle.row("One", enabled.get(), List::of, enabled::set);
    }

    private static MouseEvent click(JList<?> list, int count) {
        return click(list, count, 85);
    }

    private static MouseEvent click(JList<?> list, int count, int x) {
        return new MouseEvent(list, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                x, 15, count, false, MouseEvent.BUTTON1);
    }
}
