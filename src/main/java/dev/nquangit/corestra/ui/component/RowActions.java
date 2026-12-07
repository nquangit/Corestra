package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.IntPredicate;

/**
 * Row-level actions for tables and lists, replacing Add/Edit/Remove button bars:
 * right-click opens a context menu (rows are selected first), double-click or Enter runs Edit,
 * Delete runs Remove. Right-clicking empty space still offers actions that need no selection.
 *
 * <pre>RowActions.on(table).add("Add provider", this::add).edit(this::edit).remove(this::remove).install();</pre>
 */
public final class RowActions {
    private record Item(String label, Runnable action, boolean needsSelection, boolean needsRows) {
        Item(String label, Runnable action, boolean needsSelection) { this(label, action, needsSelection, false); }
    }

    private final JComponent target;
    private final Function<Point, Integer> rowAt;
    private final IntPredicate isSelected;
    private final IntConsumer select;
    private final BooleanSupplier hasSelection;
    private final IntSupplier rowCount;
    private final List<Item> items = new ArrayList<>();
    private Runnable edit;
    private Runnable remove;

    private RowActions(JComponent target, Function<Point, Integer> rowAt, IntPredicate isSelected,
                       IntConsumer select, BooleanSupplier hasSelection, IntSupplier rowCount) {
        this.target = target;
        this.rowAt = rowAt;
        this.isSelected = isSelected;
        this.select = select;
        this.hasSelection = hasSelection;
        this.rowCount = rowCount;
    }

    /** Starts actions for a table; the table is made to fill its viewport so empty space is clickable. */
    public static RowActions on(JTable table) {
        table.setFillsViewportHeight(true);
        return new RowActions(table, table::rowAtPoint, table::isRowSelected,
                row -> table.setRowSelectionInterval(row, row), () -> table.getSelectedRow() >= 0, table::getRowCount);
    }

    /** Starts actions for a list. */
    public static RowActions on(JList<?> list) {
        return new RowActions(list, point -> {
            int row = list.locationToIndex(point);
            return row >= 0 && list.getCellBounds(row, row).contains(point) ? row : -1;
        }, list::isSelectedIndex, list::setSelectedIndex, () -> list.getSelectedIndex() >= 0, () -> list.getModel().getSize());
    }

    /** Adds an action that needs no selection (for example "Add provider"). */
    public RowActions add(String label, Runnable action) {
        items.add(new Item(label, action, false));
        return this;
    }

    /** Adds "Edit"; also bound to double-click and Enter. */
    public RowActions edit(Runnable action) {
        return edit("Edit", action);
    }

    /** Adds a labelled edit action; also bound to double-click and Enter. */
    public RowActions edit(String label, Runnable action) {
        edit = action;
        items.add(new Item(label, action, true));
        return this;
    }

    /** Adds an action that applies to the selected row(s). */
    public RowActions item(String label, Runnable action) {
        items.add(new Item(label, action, true));
        return this;
    }

    /** Adds a menu separator. */
    public RowActions separator() {
        items.add(null);
        return this;
    }

    /** Adds "Remove"; also bound to the Delete key. */
    public RowActions remove(Runnable action) {
        return remove("Remove", action);
    }

    /** Adds a labelled remove action; also bound to the Delete key. */
    public RowActions remove(String label, Runnable action) {
        remove = action;
        items.add(new Item(label, action, true));
        return this;
    }

    /**
     * Adds "Clear all…", shown only while there are rows; it asks for confirmation first.
     *
     * @param what plural noun for the confirmation, e.g. "rules"
     */
    public RowActions clearAll(String what, Runnable action) {
        items.add(null);
        items.add(new Item("Clear all…", () -> {
            int count = rowCount.getAsInt();
            if (count > 0 && confirmClear.test(count + " " + what)) action.run();
        }, false, true));
        return this;
    }

    /** Asks before clearing; replaceable in tests. */
    java.util.function.Predicate<String> confirmClear = this::askClear;

    private boolean askClear(String items) {
        return JOptionPane.showConfirmDialog(target, "Remove all " + items + "? This cannot be undone.", "Clear all",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
    }

    /** Installs mouse and keyboard bindings on the component. */
    public void install() {
        target.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { maybePopup(event); }
            @Override public void mouseReleased(MouseEvent event) { maybePopup(event); }

            @Override
            public void mouseClicked(MouseEvent event) {
                if (edit == null || !target.isEnabled() || event.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(event)) return;
                int row = rowAt.apply(event.getPoint());
                if (row < 0 || inlineEditable(event.getPoint())) return;
                select.accept(row);
                edit.run();
            }
        });
        if (edit != null) bindKey(KeyEvent.VK_ENTER, "corestra.rowEdit", edit);
        if (remove != null) bindKey(KeyEvent.VK_DELETE, "corestra.rowRemove", remove);
    }

    /** Builds the context menu as it would appear with the current selection. */
    public JPopupMenu menu() {
        JPopupMenu menu = new JPopupMenu();
        boolean selected = hasSelection.getAsBoolean();
        boolean pendingSeparator = false;
        for (Item item : items) {
            if (item == null) {
                pendingSeparator = menu.getComponentCount() > 0;
                continue;
            }
            if (item.needsSelection() && !selected || item.needsRows() && rowCount.getAsInt() == 0) continue; // hidden, not greyed: users read greyed items as available
            if (pendingSeparator) menu.addSeparator();
            pendingSeparator = false;
            JMenuItem menuItem = new JMenuItem(item.label());
            menuItem.addActionListener(event -> item.action().run());
            menu.add(menuItem);
        }
        return menu;
    }

    private void maybePopup(MouseEvent event) {
        if (!event.isPopupTrigger() || items.isEmpty() || !target.isEnabled()) return; // disabled = read-only
        int row = rowAt.apply(event.getPoint());
        if (row >= 0 && !isSelected.test(row)) select.accept(row);
        if (row < 0 && target instanceof JTable table) table.clearSelection();
        if (row < 0 && target instanceof JList<?> list) list.clearSelection();
        JPopupMenu menu = menu();
        if (menu.getComponentCount() > 0) menu.show(target, event.getX(), event.getY());
    }

    private boolean inlineEditable(Point point) {
        if (!(target instanceof JTable table)) return false;
        int row = table.rowAtPoint(point);
        int column = table.columnAtPoint(point);
        return row >= 0 && column >= 0 && table.isCellEditable(row, column);
    }

    private void bindKey(int key, String name, Runnable action) {
        target.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name);
        target.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (target.isEnabled() && hasSelection.getAsBoolean()) action.run();
            }
        });
    }
}
