package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Pick several of many: a three-state "all" that acts on the rows shown and says so, a filter from 15 items, Space or a
 * click to tick, Ctrl+A for every row shown. Ticks on rows the filter hides are kept and counted.
 */
public final class CheckList<T> extends JPanel {
    private final List<T> items;
    private final Function<T, String> label;
    private final Consumer<List<T>> changed;
    private final Set<T> ticked = new LinkedHashSet<>();
    private final DefaultListModel<T> shown = new DefaultListModel<>();
    private final JList<T> list = new JList<>(shown) {
        @Override public boolean getScrollableTracksViewportWidth() { return true; } // a long name is cut, never scrolled to

        @Override public String getToolTipText(MouseEvent event) {
            int row = locationToIndex(event.getPoint());
            if (row < 0) return null;
            String text = label.apply(shown.get(row));
            return getFontMetrics(getFont()).stringWidth(text) + 40 > getWidth() ? Tooltips.text(text) : null;
        }
    };
    private final JCheckBox all = new JCheckBox();
    private final JLabel count = new JLabel() {
        @Override public Color getForeground() { return UiPalette.muted(); }
    };
    private FilterField filter;

    public CheckList(List<T> items, Collection<T> ticked, Function<T, String> label, Consumer<List<T>> changed) {
        super(new BorderLayout());
        this.items = List.copyOf(items);
        this.label = label;
        this.changed = changed;
        this.ticked.addAll(ticked);
        JPanel head = new JPanel(new BorderLayout(8, 4));
        head.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 8));
        if (items.size() >= FilterField.FROM) {
            filter = new FilterField("Filter", this, this::show);
            head.add(filter, BorderLayout.NORTH);
        }
        head.add(all, BorderLayout.WEST);
        head.add(count, BorderLayout.EAST);
        JCheckBox cell = new JCheckBox();
        cell.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
        list.setCellRenderer((l, value, index, selected, focus) -> {
            cell.setText(label.apply(value));
            cell.setSelected(this.ticked.contains(value));
            cell.setFont(l.getFont());
            cell.setBackground(selected && l.isFocusOwner() ? UiPalette.selectionBackground() : l.getBackground());
            cell.setForeground(l.getForeground());
            return cell;
        });
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setFixedCellHeight(Math.max(24, list.getFontMetrics(list.getFont()).getHeight() + 8));
        list.setVisibleRowCount(Math.min(8, items.size()));
        list.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                int row = list.locationToIndex(e.getPoint());
                if (row >= 0 && list.getCellBounds(row, row).contains(e.getPoint())) toggle(List.of(shown.get(row)));
            }
        });
        list.setToolTipText("");
        list.getAccessibleContext().setAccessibleName("Items");
        bind(KeyStroke.getKeyStroke("SPACE"), "corestra.tick", () -> toggle(list.getSelectedValuesList()));
        bind(RowActions.menuShortcut(java.awt.event.KeyEvent.VK_A, 0), "corestra.tickAll", () -> tick(shownItems(), true));
        all.addActionListener(e -> tick(shownItems(), !this.ticked.containsAll(shownItems())));
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(ThemeBorder.hairline(1, 0, 0, 0));
        add(head, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        show("");
    }

    /** The ticked items, in list order. */
    public List<T> ticked() {
        return items.stream().filter(ticked::contains).toList();
    }

    public FilterField filter() {
        return filter;
    }

    private void show(String text) {
        shown.clear();
        shown.addAll(items.stream().filter(item -> label.apply(item).toLowerCase(java.util.Locale.ROOT).contains(text)).toList());
        refresh();
    }

    private void toggle(List<T> rows) {
        if (!rows.isEmpty()) tick(rows, !ticked.containsAll(rows));
    }

    private void tick(List<T> rows, boolean on) {
        if (on) ticked.addAll(rows); else rows.forEach(ticked::remove);
        refresh();
        changed.accept(ticked());
    }

    private List<T> shownItems() {
        return java.util.Collections.list(shown.elements());
    }

    private void refresh() {
        long on = shownItems().stream().filter(ticked::contains).count();
        int hidden = ticked.size() - (int) on;
        boolean every = on == shown.size() && on > 0;
        all.setSelected(every);
        all.putClientProperty("JButton.selectedState", on > 0 && !every ? "indeterminate" : null);
        all.setText((every ? "Clear " : "Select ") + (shown.size() == items.size() ? "all " + items.size() : shown.size() + " shown"));
        all.setEnabled(!shown.isEmpty());
        count.setText(ticked.size() + " selected" + (hidden > 0 ? ", " + hidden + " hidden" : ""));
        if (filter != null) filter.setCount(shown.size(), items.size());
        list.repaint();
    }

    private void bind(KeyStroke key, String name, Runnable action) {
        list.getInputMap().put(key, name);
        list.getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { action.run(); }
        });
    }
}
