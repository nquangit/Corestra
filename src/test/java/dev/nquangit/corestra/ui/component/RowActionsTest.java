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
    void hiddenWhenLeavesTheItemOutWhileTrue() {
        JTable table = table(false);
        table.setRowSelectionInterval(0, 0);
        java.util.concurrent.atomic.AtomicBoolean hide = new java.util.concurrent.atomic.AtomicBoolean(true);
        RowActions actions = RowActions.on(table).item("Duplicate", () -> { }).hiddenWhen(hide::get).item("Edit", () -> { });

        assertEquals(1, labels(actions).size());
        hide.set(false);
        assertEquals(java.util.List.of("Duplicate", "Edit"), labels(actions).stream().sorted().toList());
    }

    private static java.util.List<String> labels(RowActions actions) {
        return java.util.Arrays.stream(actions.menu().getComponents())
                .filter(c -> c instanceof javax.swing.JMenuItem).map(c -> ((javax.swing.JMenuItem) c).getText()).toList();
    }

    @Test
    void clearAllCountsTheRowsAFilterHides() {
        JTable table = table(false);
        var sorter = new javax.swing.table.TableRowSorter<>(table.getModel());
        table.setRowSorter(sorter);
        sorter.setRowFilter(new javax.swing.RowFilter<>() {
            @Override public boolean include(Entry<? extends javax.swing.table.TableModel, ? extends Integer> entry) { return entry.getIdentifier() == 0; }
        });
        java.util.List<String> asked = new java.util.ArrayList<>();
        RowActions actions = RowActions.on(table).clearAll("rules", () -> { });
        actions.confirmClear = question -> { asked.add(actions.clearQuestion(question)); return false; };
        ((JMenuItem) actions.menu().getComponent(0)).doClick();
        assertEquals(java.util.List.of("Remove all 2 rules, also the 1 the filter hides? This cannot be undone."), asked);
    }

    @Test
    void clearAllShowsOnlyWithRowsAndRunsOnlyAfterConfirmation() {
        JTable table = table(false);
        AtomicInteger clears = new AtomicInteger();
        java.util.List<String> asked = new java.util.ArrayList<>();
        RowActions actions = RowActions.on(table).add("Add", () -> { }).clearAll("rules", clears::incrementAndGet);
        actions.confirmClear = question -> { asked.add(question); return asked.size() > 1; };

        JPopupMenu menu = actions.menu();
        JMenuItem clear = (JMenuItem) menu.getComponent(menu.getComponentCount() - 1);
        assertEquals("Clear all…", clear.getText());
        clear.doClick();
        assertEquals(0, clears.get());
        clear.doClick();
        assertEquals(1, clears.get());
        assertEquals("2 rules", asked.getFirst());

        ((DefaultTableModel) table.getModel()).setRowCount(0);
        assertEquals(1, actions.menu().getComponentCount());
    }

    private static void run(JTable table, String action) {
        table.getActionMap().get(action).actionPerformed(new java.awt.event.ActionEvent(table, 0, action));
    }

    @Test
    void copyBindingsReplaceDefaultCopyAndCutAndJoinSelectedRows() {
        JTable table = table(false);
        java.util.List<String> clipboard = new java.util.ArrayList<>();
        RowActions actions = RowActions.on(table).copy("Copy placeholder", row -> "{{" + table.getModel().getValueAt(row, 0) + "}}")
                .copyValue("Copy value", row -> "secret-" + row).clipboard(clipboard::add);
        actions.install();

        run(table, "copy");
        assertTrue(clipboard.isEmpty(), "no selection, nothing copied");

        table.setRowSelectionInterval(1, 1);
        run(table, "copy");
        run(table, "cut");
        assertEquals(java.util.List.of("{{b}}", "{{b}}"), clipboard);
        assertEquals("Copied {{b}}", actions.lastCopyFeedback());

        Object name = table.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(RowActions.COPY_VALUE_KEY);
        table.setRowSelectionInterval(0, 1);
        run(table, (String) name);
        assertEquals("secret-0\nsecret-1", clipboard.getLast());
        assertEquals("Copied 2 values", actions.lastCopyFeedback());

        table.setEnabled(false);
        run(table, "copy");
        assertEquals(3, clipboard.size(), "disabled table copies nothing");
    }

    @Test
    void copyLeavesActiveCellEditorAloneAndMenuShowsShortcuts() {
        JTable table = table(true);
        java.util.List<String> clipboard = new java.util.ArrayList<>();
        RowActions actions = RowActions.on(table).copy("Copy", row -> "x").clipboard(clipboard::add);
        actions.install();
        table.setRowSelectionInterval(0, 0);
        table.editCellAt(0, 0);
        run(table, "copy");
        assertTrue(clipboard.isEmpty());

        table.getCellEditor().stopCellEditing();
        JMenuItem copy = (JMenuItem) actions.menu().getComponent(0);
        assertEquals(RowActions.COPY_KEY, copy.getAccelerator());
        copy.doClick();
        assertEquals(java.util.List.of("x"), clipboard);
    }

    @Test
    void reportedCopyShowsRowFeedbackEvenWhenNothingIsCopied() {
        JTable table = table(false);
        java.util.List<String> clipboard = new java.util.ArrayList<>();
        RowActions actions = RowActions.on(table).clipboard(clipboard::add)
                .copyReported("Copy code", false, row -> new RowActions.Copied(row == 0 ? "123456" : null, row == 0 ? "Copied (5s left)" : "No secret"));
        actions.install();
        table.setRowSelectionInterval(1, 1);
        run(table, "copy");
        assertEquals("No secret", actions.lastCopyFeedback());
        table.setRowSelectionInterval(0, 0);
        run(table, "copy");
        assertEquals("Copied (5s left)", actions.lastCopyFeedback());
        assertEquals(java.util.List.of("123456"), clipboard);
    }

    @Test
    void menuHidesRowActionsWithoutSelection() {
        JTable table = table(false);
        RowActions actions = RowActions.on(table).add("Add", () -> { })
                .edit(() -> { }).remove(() -> { });
        actions.install();

        JPopupMenu empty = actions.menu();
        assertEquals(1, empty.getComponentCount());
        assertEquals("Add", ((JMenuItem) empty.getComponent(0)).getText());

        table.setRowSelectionInterval(0, 0);
        JPopupMenu selected = actions.menu();
        assertEquals(5, selected.getComponentCount());
        assertTrue(((JMenuItem) selected.getComponent(4)).isEnabled());
    }

    @Test
    void menuSortsItemsByGroupWithSeparatorsAndOnlyDeleteIsRed() {
        JTable table = table(false);
        RowActions actions = RowActions.on(table).remove(() -> { }).add("Add", () -> { }).edit(() -> { })
                .item("Duplicate", () -> { }).item("Run", () -> { }).group(MenuGroup.RUN).copy("Copy", row -> "x");
        table.setRowSelectionInterval(0, 0);
        JPopupMenu menu = actions.menu();
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (java.awt.Component c : menu.getComponents()) labels.add(c instanceof JMenuItem item ? item.getText() : "-");
        assertEquals(java.util.List.of("Add", "Duplicate", "-", "Edit", "-", "Copy", "-", "Run", "-", "Remove"), labels);
        JMenuItem remove = (JMenuItem) menu.getComponent(9);
        assertEquals(MenuGroup.DELETE, MenuGroup.of(remove));
        assertEquals(MenuGroup.CREATE, MenuGroup.of((JMenuItem) menu.getComponent(1)));
        assertEquals(UiPalette.Tone.BAD.foreground(), remove.getForeground());
        for (int i : new int[]{0, 1, 3, 5, 7}) assertEquals(new JMenuItem().getForeground(), menu.getComponent(i).getForeground());
    }

    @Test
    void keyedAddWorksWithoutSelectionAndIsNotGlobal() {
        JTable table = table(false);
        AtomicInteger pastes = new AtomicInteger();
        javax.swing.KeyStroke key = RowActions.menuShortcut(java.awt.event.KeyEvent.VK_V, 0);
        RowActions.on(table).add("Paste", key, pastes::incrementAndGet).install();
        Object name = table.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(key);
        assertTrue(name != null);
        assertEquals(null, table.getInputMap(javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW).get(key));
        run(table, (String) name);
        assertEquals(1, pastes.get());
    }
}
