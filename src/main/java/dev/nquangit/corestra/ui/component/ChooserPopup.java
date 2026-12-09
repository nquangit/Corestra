package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Compact keyboard-first picker shown at the pointer: a title, a filter field (type to narrow), and
 * rows with a name, a muted detail and an optional "current" marker. Up/Down move, Enter picks,
 * Esc closes, click picks. Action rows (e.g. "New flow…") stay visible whatever the filter.
 */
public final class ChooserPopup {
    /**
     * One row.
     *
     * @param label main text
     * @param detail muted right-hand text (may be empty)
     * @param current marks the current/active item
     * @param action an action row (accent colour, never filtered out)
     * @param onPick runs when picked; null shows the row muted and not pickable (the detail says why)
     */
    public record Option(String label, String detail, boolean current, boolean action, Runnable onPick) {
        public Option {
            detail = detail == null ? "" : detail;
        }
    }

    private ChooserPopup() {
    }

    /** Longest detail shown in a row; the filter still searches the full text. */
    public static final int MAX_DETAIL_CHARS = 120;

    /** {@code text} cut to {@code max} characters plus "…" when longer; null becomes empty. */
    public static String clip(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /** Rows whose label or detail contains every word of {@code query} (case-insensitive); action rows always stay. */
    public static List<Option> filter(List<Option> options, String query) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        String[] words = q.isEmpty() ? new String[0] : q.split("\\s+");
        return options.stream().filter(o -> {
            String text = (o.label() + "\n" + o.detail()).toLowerCase(Locale.ROOT);
            return o.action() || java.util.Arrays.stream(words).allMatch(text::contains);
        }).toList();
    }

    /**
     * Shows the picker near the pointer (inside {@code anchor}'s window) or at the anchor's visible area.
     *
     * @return false when it cannot be shown (no visible anchor), so the caller can fall back to a dialog
     */
    public static boolean show(Component anchor, String title, String subtitle, List<Option> options) {
        return show(anchor, title, subtitle, () -> options, 0);
    }

    /**
     * Like {@link #show(Component, String, String, List)}, but re-reads the rows every {@code refreshMillis}
     * while the popup is open (e.g. live TOTP codes), keeping the filter and the selected row.
     *
     * @param refreshMillis refresh period; 0 or less never refreshes
     */
    public static boolean show(Component anchor, String title, String subtitle, Supplier<List<Option>> rows,
                               int refreshMillis) {
        List<List<Option>> current = new ArrayList<>(List.of(rows.get()));
        List<Option> options = current.getFirst();
        if (anchor == null || !anchor.isShowing() || options.isEmpty()) {
            return false;
        }
        JPopupMenu popup = new JPopupMenu();
        popup.setLayout(new BorderLayout());
        popup.setBorder(BorderFactory.createLineBorder(UiTheme.pick(new Color(0xC8C8C8), new Color(0x555555))));

        JLabel heading = new JLabel(title);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        WrappedText sub = new WrappedText(subtitle == null ? "" : subtitle, 480);
        sub.setFont(sub.getFont().deriveFont(sub.getFont().getSize2D() - 1f));
        sub.setForeground(muted());
        JTextField search = new JTextField();
        search.putClientProperty("JTextField.placeholderText", "Type to filter…");
        search.setToolTipText("Type to filter · ↑↓ move · Enter pick · Esc close");
        JPanel header = new JPanel(new BorderLayout(0, 2));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(8, 10, 6, 10));
        JPanel titles = new JPanel(new BorderLayout());
        titles.setOpaque(false);
        titles.add(heading, BorderLayout.NORTH);
        if (!sub.getText().isEmpty()) titles.add(sub, BorderLayout.SOUTH);
        header.add(titles, BorderLayout.NORTH);
        header.add(search, BorderLayout.SOUTH);

        DefaultListModel<Option> model = new DefaultListModel<>();
        JList<Option> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((l, option, index, selected, focus) -> row(option, selected));
        list.setFocusable(false);
        Runnable refill = () -> {
            model.clear();
            filter(current.getFirst(), search.getText()).forEach(model::addElement);
            for (int i = 0; i < model.size(); i++) {
                if (model.get(i).onPick() != null) { list.setSelectedIndex(i); break; }
            }
            if (list.getSelectedIndex() < 0 && !model.isEmpty()) list.setSelectedIndex(0);
        };
        refill.run();
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        int rowHeight = row(options.getFirst(), false).getPreferredSize().height;
        scroll.setPreferredSize(new Dimension(Math.max(340, Math.min(520, widest(options) + 40)),
                rowHeight * Math.min(options.size(), 8) + 4));

        Runnable pick = () -> {
            Option chosen = list.getSelectedValue();
            if (chosen != null && chosen.onPick() == null) return;
            popup.setVisible(false);
            if (chosen != null) SwingUtilities.invokeLater(chosen.onPick());
        };
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refill.run(); }
            @Override public void removeUpdate(DocumentEvent e) { refill.run(); }
            @Override public void changedUpdate(DocumentEvent e) { refill.run(); }
        });
        bind(search, KeyEvent.VK_DOWN, () -> move(list, 1));
        bind(search, KeyEvent.VK_UP, () -> move(list, -1));
        bind(search, KeyEvent.VK_ENTER, pick);
        bind(search, KeyEvent.VK_ESCAPE, () -> popup.setVisible(false));
        list.addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (index >= 0) list.setSelectedIndex(index);
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { pick.run(); }
        });

        if (refreshMillis > 0) {
            Timer timer = new Timer(refreshMillis, event -> {
                int selected = list.getSelectedIndex();
                current.set(0, rows.get());
                List<Option> visible = filter(current.getFirst(), search.getText());
                if (visible.size() != model.size()) {
                    refill.run();
                    return;
                }
                for (int i = 0; i < visible.size(); i++) model.set(i, visible.get(i));
                if (selected >= 0 && selected < model.size()) list.setSelectedIndex(selected);
            });
            popup.addPopupMenuListener(new PopupMenuListener() {
                @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) { timer.start(); }
                @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) { timer.stop(); }
                @Override public void popupMenuCanceled(PopupMenuEvent e) { timer.stop(); }
            });
        }
        popup.add(header, BorderLayout.NORTH);
        popup.add(scroll, BorderLayout.CENTER);
        Point at = location(anchor);
        popup.show(anchor, at.x, at.y);
        SwingUtilities.invokeLater(search::requestFocusInWindow);
        return true;
    }

    private static JComponent row(Option option, boolean selected) {
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
        row.setOpaque(true);
        row.setBackground(selected ? UIManager.getColor("List.selectionBackground") : UIManager.getColor("List.background"));
        Color fg = selected ? UIManager.getColor("List.selectionForeground") : UIManager.getColor("List.foreground");
        JLabel name = new JLabel((option.action() ? "+  " : option.current() ? "●  " : "    ") + option.label());
        name.setForeground(option.onPick() == null ? muted() : option.action() && !selected ? accent() : fg);
        if (option.current() || option.action()) name.setFont(name.getFont().deriveFont(Font.BOLD));
        WrappedText detail = new WrappedText(clip(option.detail(), MAX_DETAIL_CHARS), 260);
        detail.setForeground(option.onPick() == null ? UiTheme.pick(new Color(0xB00020), new Color(0xFF8A80))
                : selected ? fg : muted());
        detail.setFont(detail.getFont().deriveFont(detail.getFont().getSize2D() - 1f));
        row.add(name, BorderLayout.CENTER);
        row.add(detail, BorderLayout.EAST);
        return row;
    }

    private static int widest(List<Option> options) {
        return options.stream().mapToInt(o -> row(o, false).getPreferredSize().width).max().orElse(300);
    }

    private static void move(JList<?> list, int delta) {
        int size = list.getModel().getSize();
        if (size == 0) return;
        int next = Math.floorMod(Math.max(list.getSelectedIndex(), 0) + delta, size);
        list.setSelectedIndex(next);
        list.ensureIndexIsVisible(next);
    }

    private static void bind(JComponent target, int key, Runnable action) {
        String name = "chooser." + key;
        target.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name);
        target.getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { action.run(); }
        });
    }

    /** The pointer position when it is over the anchor's window, else just inside the anchor's visible area. */
    private static Point location(Component anchor) {
        PointerInfo pointer = MouseInfo.getPointerInfo();
        java.awt.Window window = SwingUtilities.getWindowAncestor(anchor);
        if (pointer != null && window != null && window.getBounds().contains(pointer.getLocation())) {
            Point p = new Point(pointer.getLocation());
            SwingUtilities.convertPointFromScreen(p, anchor);
            return new Point(p.x + 4, p.y + 4);
        }
        Rectangle visible = anchor instanceof JComponent c ? c.getVisibleRect() : new Rectangle();
        return new Point(visible.x + 24, visible.y + 24);
    }

    private static Color muted() {
        return UiTheme.pick(new Color(0x6B6B6B), new Color(0xA0A0A0));
    }

    private static Color accent() {
        return UiTheme.pick(new Color(0x1F6FD1), new Color(0x6CB4FF));
    }
}
