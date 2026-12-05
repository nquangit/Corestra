package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RowActionsTest {
    private static JTable table(boolean editable) {
        DefaultTableModel model = new DefaultTableModel(new Object[][]{{"a"}, {"b"}}, new Object[]{"Name"}) {
            @Override public boolean isCellEditable(int row, int column) { return editable; }
        };
        JTable table = new JTable(model);
        table.setSize(200, 200);
        return table;
    }

    private static void doubleClick(JTable table, int y) {
        table.dispatchEvent(new MouseEvent(table, MouseEvent.MOUSE_CLICKED, 0, 0, 5, y, 2, false, MouseEvent.BUTTON1));
    }

    @Test
    void doubleClickSelectsRowAndRunsEdit() {
        JTable table = table(false);
        AtomicInteger edits = new AtomicInteger();
        RowActions.on(table).edit(edits::incrementAndGet).install();

        doubleClick(table, table.getRowHeight() + 2);

        assertEquals(1, edits.get());
        assertEquals(1, table.getSelectedRow());
    }

    @Test
    void doubleClickOnInlineEditableCellLeavesCellEditingAlone() {
        JTable table = table(true);
        AtomicInteger edits = new AtomicInteger();
        RowActions.on(table).edit(edits::incrementAndGet).install();

        doubleClick(table, 2);

        assertEquals(0, edits.get());
    }

    @Test
    void menuHidesRowActionsWithoutSelection() {
        JTable table = table(false);
        RowActions actions = RowActions.on(table).add("Add", () -> { }).separator()
                .edit(() -> { }).remove(() -> { });
        actions.install();

        JPopupMenu empty = actions.menu();
        assertEquals(1, empty.getComponentCount());
        assertEquals("Add", ((JMenuItem) empty.getComponent(0)).getText());

        table.setRowSelectionInterval(0, 0);
        JPopupMenu selected = actions.menu();
        assertEquals(4, selected.getComponentCount());
        assertTrue(((JMenuItem) selected.getComponent(3)).isEnabled());
    }
}
