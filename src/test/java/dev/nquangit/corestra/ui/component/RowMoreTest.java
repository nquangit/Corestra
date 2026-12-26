package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RowMoreTest {
    private final JTable table = new JTable(new DefaultTableModel(new Object[][]{{"a", 1}, {"b", 2}, {"c", 3}}, new Object[]{"Name", "N"}));

    @Test
    void theButtonSitsOnTheHoveredRowElseOnTheOnlySelectedOne() throws Exception {
        onEdt(() -> {
            table.setSize(300, 200);
            RowActions.on(table).item("Edit", () -> { }).install();
            StyledButton more = button(table);
            assertFalse(more.isVisible());

            table.setRowSelectionInterval(0, 0);
            assertRow(more, 0);
            move(table, 5, table.getRowHeight() * 2 + 3);
            assertRow(more, 2);
            assertTrue(RowMore.covers(table, 2));
            leave(table);
            assertRow(more, 0);

            table.setRowSelectionInterval(0, 1);
            assertFalse(more.isVisible(), "two rows: the header's menu acts on both");
            table.setRowSelectionInterval(1, 1);
            table.setEnabled(false);
            assertFalse(more.isVisible(), "read-only");
        });
    }

    @Test
    void movingOntoTheButtonKeepsTheRow() throws Exception {
        onEdt(() -> {
            table.setSize(300, 200);
            RowActions.on(table).item("Edit", () -> { }).install();
            StyledButton more = button(table);
            move(table, 5, table.getRowHeight() + 3);
            table.dispatchEvent(new MouseEvent(table, MouseEvent.MOUSE_EXITED, 0, 0, more.getX() + 2, more.getY() + 2, 0, false));
            assertRow(more, 1);
        });
    }

    @Test
    void aTableWithoutRowActionsHasNoButton() throws Exception {
        onEdt(() -> {
            RowActions.on(table).add("Add", () -> { }).install();
            assertTrue(java.util.Arrays.stream(table.getComponents()).noneMatch(StyledButton.class::isInstance));
        });
    }

    @Test
    void itFollowsRemovedRows() throws Exception {
        onEdt(() -> {
            table.setSize(300, 200);
            RowActions.on(table).item("Edit", () -> { }).install();
            move(table, 5, table.getRowHeight() * 2 + 3);
            ((DefaultTableModel) table.getModel()).setRowCount(1);
        });
        onEdt(() -> assertFalse(button(table).isVisible()));
    }

    @Test
    void inAListItStaysOffTheSwitch() throws Exception {
        onEdt(() -> {
            DefaultListModel<String> model = new DefaultListModel<>();
            model.addAll(List.of("a", "b"));
            for (int height : new int[]{60, 40}) {
                JList<String> list = new JList<>(model);
                list.setFixedCellHeight(height);
                list.setSize(300, 200);
                Rectangle toggle = new Rectangle(260, 10, 32, 18);
                list.putClientProperty(EnabledToggle.LIST_HIT_KEY, (BiPredicate<Integer, Point>) (row, at) -> toggle.contains(at));
                RowActions.on(list).item("Edit", () -> { }).install();
                list.setSelectedIndex(1);
                Rectangle at = button(list).getBounds();
                assertTrue(button(list).isVisible());
                assertTrue(list.getCellBounds(1, 1).contains(at), at + " in the row");
                assertFalse(at.intersects(new Rectangle(260, height + 10, 32, 18)), at + " beside the switch");
            }
        });
    }

    @Test
    void undoIsOfferedInTheMenuUntilItRan() {
        UndoSlot slot = new UndoSlot();
        AtomicInteger undone = new AtomicInteger();
        RowActions actions = RowActions.on(table).undo(slot);
        assertEquals(List.of(), labels(actions));
        slot.offer(table, "Deleted 3 rules", undone::incrementAndGet);
        assertEquals(List.of("Undo: Deleted 3 rules"), labels(actions));
        slot.run();
        slot.run();
        assertEquals(1, undone.get());
        assertEquals(List.of(), labels(actions));
    }

    @Test
    void aRefusedUndoStaysAvailable() {
        UndoSlot slot = new UndoSlot();
        slot.offer(table, "Deleted a rule", () -> { throw new IllegalStateException("not saved"); });
        try { slot.run(); } catch (IllegalStateException expected) { /* shown by the caller */ }
        assertTrue(slot.available());
    }

    @Test
    void theHeaderCountsSelectedRowsFromTwo() throws Exception {
        onEdt(() -> {
            TableHeaderBar bar = RowActions.on(table).item("Edit", () -> { }).install().headerBar("Rows");
            table.setRowSelectionInterval(0, 0);
            assertFalse(texts(bar).contains("1 selected"));
            table.setRowSelectionInterval(0, 2);
            assertTrue(texts(bar).contains("3 selected"));
        });
    }

    private static List<String> texts(Container root) {
        List<String> texts = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (child instanceof javax.swing.JLabel label && label.isVisible()) texts.add(label.getText());
            if (child instanceof Container container) texts.addAll(texts(container));
        }
        return texts;
    }

    private static List<String> labels(RowActions actions) {
        return java.util.Arrays.stream(actions.menu().getComponents()).filter(javax.swing.JMenuItem.class::isInstance)
                .map(item -> ((javax.swing.JMenuItem) item).getText()).toList();
    }

    private static StyledButton button(Container owner) {
        return (StyledButton) java.util.Arrays.stream(owner.getComponents()).filter(StyledButton.class::isInstance).findFirst().orElseThrow();
    }

    private void assertRow(StyledButton more, int row) {
        assertTrue(more.isVisible());
        assertEquals(row, table.rowAtPoint(new Point(more.getX(), more.getY() + more.getHeight() / 2)));
        assertTrue(more.getX() > table.getWidth() - 40);
    }

    private static void move(Component target, int x, int y) {
        target.dispatchEvent(new MouseEvent(target, MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false));
    }

    private static void leave(Component target) {
        target.dispatchEvent(new MouseEvent(target, MouseEvent.MOUSE_EXITED, 0, 0, -5, -5, 0, false));
    }

    private static void onEdt(Runnable run) throws Exception {
        try {
            SwingUtilities.invokeAndWait(run);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof AssertionError error) throw error;
            throw failure;
        }
    }
}
