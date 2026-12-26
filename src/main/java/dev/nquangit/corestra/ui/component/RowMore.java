package dev.nquangit.corestra.ui.component;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.BiPredicate;
import java.util.function.IntConsumer;

/**
 * The visible way into a row's menu: one "⋯" button that sits on the hovered row, else on the selected one. It is a
 * child of the table or list, so scrolling moves it and no renderer changes. {@link RowActions} installs it.
 */
public final class RowMore {
    /** Room the button takes at the right edge of its row. */
    public static final int ROOM = 26;
    private static final String KEY = "corestra.rowMore";
    private static final int SIZE = 20;

    private final JComponent owner;
    private final StyledButton button = StyledButton.icon("⋯", "Row actions (Shift+F10)");
    private int hovered = -1;
    private int row = -1;

    private RowMore(JComponent owner, IntConsumer open) {
        this.owner = owner;
        button.setFocusable(false); // Shift+F10 is the keyboard's way in
        button.setVisible(false);
        button.addActionListener(event -> { if (row >= 0) open.accept(row); });
        MouseAdapter mouse = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent event) { hover(event); }
            @Override public void mouseEntered(MouseEvent event) { hover(event); }
            @Override public void mouseExited(MouseEvent event) { hover(event); }
        };
        for (JComponent part : new JComponent[]{owner, button}) {
            part.addMouseListener(mouse);
            part.addMouseMotionListener(mouse);
        }
        owner.addComponentListener(new ComponentAdapter() { // also the first layout
            @Override public void componentResized(ComponentEvent event) { place(); }
        });
        owner.addPropertyChangeListener("enabled", event -> place());
        owner.add(button);
        owner.putClientProperty(KEY, this);
    }

    /** {@code open} gets the view row whose menu to show below {@link #button}. */
    static StyledButton install(JComponent target, IntConsumer open) {
        RowMore more = new RowMore(target, open);
        Runnable later = () -> SwingUtilities.invokeLater(more::place); // after the component's own update
        if (target instanceof JTable table) {
            table.getSelectionModel().addListSelectionListener(event -> more.place());
            table.getModel().addTableModelListener(event -> later.run());
            table.addPropertyChangeListener("tableCellEditor", event -> more.place());
        } else if (target instanceof JList<?> list) {
            list.addListSelectionListener(event -> more.place());
            ListDataListener data = new ListDataListener() {
                @Override public void intervalAdded(ListDataEvent event) { later.run(); }
                @Override public void intervalRemoved(ListDataEvent event) { later.run(); }
                @Override public void contentsChanged(ListDataEvent event) { later.run(); }
            };
            list.getModel().addListDataListener(data);
        }
        return more.button;
    }

    /** True when the button covers the right edge of {@code viewRow}: a renderer moves a fact it paints there by {@link #ROOM}. */
    public static boolean covers(JComponent target, int viewRow) {
        return target != null && target.getClientProperty(KEY) instanceof RowMore more && more.button.isVisible() && more.row == viewRow;
    }

    private void hover(MouseEvent event) {
        Point at = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), owner);
        int now = event.getID() == MouseEvent.MOUSE_EXITED && !owner.getVisibleRect().contains(at) ? -1 : rowAt(at);
        if (now == hovered) return;
        hovered = now;
        place();
    }

    private int rowAt(Point at) {
        if (owner instanceof JTable table) return table.rowAtPoint(at);
        JList<?> list = (JList<?>) owner;
        int index = list.locationToIndex(at);
        Rectangle cell = index < 0 ? null : list.getCellBounds(index, index);
        return cell != null && cell.contains(at) ? index : -1;
    }

    private int selected() {
        if (owner instanceof JTable table) return table.getSelectedRowCount() == 1 ? table.getSelectedRow() : -1;
        JList<?> list = (JList<?>) owner;
        return list.getMinSelectionIndex() == list.getMaxSelectionIndex() ? list.getMinSelectionIndex() : -1;
    }

    private void place() {
        int rows = owner instanceof JTable table ? table.getRowCount() : ((JList<?>) owner).getModel().getSize();
        int next = hovered >= 0 && hovered < rows ? hovered : selected();
        boolean editing = owner instanceof JTable table && table.isEditing();
        Rectangle bounds = next < 0 || next >= rows || editing || !owner.isEnabled() ? null : bounds(next);
        int before = row;
        row = bounds == null ? -1 : next;
        button.setVisible(bounds != null);
        if (bounds != null) button.setBounds(bounds);
        if (bounds != null && owner instanceof JTable table) { // the text of a full last cell must not shine through
            int column = Math.max(0, table.columnAtPoint(new Point(bounds.x, bounds.y)));
            button.setBackground(table.prepareRenderer(table.getCellRenderer(next, column), next, column).getBackground());
            button.setOpaque(true);
        }
        if (before != row) { // renderers that make room (covers) paint both rows again
            repaintRow(before, rows);
            repaintRow(row, rows);
        }
    }

    private void repaintRow(int index, int rows) {
        if (index >= 0 && index < rows) owner.repaint(cell(index));
    }

    private Rectangle cell(int index) {
        if (owner instanceof JList<?> list) return list.getCellBounds(index, index);
        JTable table = (JTable) owner;
        Rectangle cell = table.getCellRect(index, 0, true);
        return new Rectangle(0, cell.y, table.getWidth(), cell.height);
    }

    private Rectangle bounds(int index) {
        if (owner instanceof JList<?> list && list.getSelectionModel() instanceof Headings headings && headings.heading(index)) return null;
        Rectangle cell = cell(index);
        return cell == null ? null : right(cell);
    }

    /** Implemented by the selection model of a grouped list: heading rows cannot be selected and have no menu. */
    public interface Headings {
        boolean heading(int index);
    }

    private Rectangle right(Rectangle cell) {
        Rectangle seen = owner.getVisibleRect();
        int right = seen.width > 0 ? Math.min(cell.x + cell.width, seen.x + seen.width) : cell.x + cell.width;
        int size = Math.min(SIZE, cell.height - 2);
        Rectangle at = new Rectangle(right - size - 3, cell.y + (cell.height - size) / 2, size, size);
        Rectangle toggle = toggle(cell);
        if (toggle == null) return at;
        if (cell.y + cell.height - (toggle.y + toggle.height) >= size) { // under the switch
            at.x = toggle.x + toggle.width - size;
            at.y = toggle.y + toggle.height + (cell.y + cell.height - toggle.y - toggle.height - size) / 2;
        } else {
            at.x = toggle.x - size - 4;
        }
        return at;
    }

    /** Where a list paints its on/off switch, found with the list's own hit test; null when it has none. */
    private Rectangle toggle(Rectangle cell) {
        if (!(owner.getClientProperty(EnabledToggle.LIST_HIT_KEY) instanceof BiPredicate<?, ?> raw)) return null;
        @SuppressWarnings("unchecked") BiPredicate<Integer, Point> hit = (BiPredicate<Integer, Point>) raw;
        int index = ((JList<?>) owner).locationToIndex(cell.getLocation());
        Rectangle found = null;
        for (int y = 2; y < cell.height; y += 4) {
            for (int x = Math.max(0, cell.width - 80); x < cell.width; x += 4) {
                if (!hit.test(index, new Point(x, y))) continue;
                Rectangle spot = new Rectangle(cell.x + x, cell.y + y, 4, 4);
                found = found == null ? spot : found.union(spot);
            }
        }
        return found;
    }
}
