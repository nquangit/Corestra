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
import javax.swing.ScrollPaneConstants;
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
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Compact keyboard-first picker shown at the pointer: a title, a filter field (type to narrow), and
 * single-line rows with a name, a muted detail and an optional "current" marker. Up/Down/PgUp/PgDn move,
 * Enter picks, Esc closes, click picks. Action rows (e.g. "New flow…") stay visible whatever the filter.
 * Rows may carry a group (shown as a bold header) or children (a drill-down level: Enter or → opens it,
 * ← or Backspace on an empty filter goes back; typing at a level also searches every level below it).
 */
public final class ChooserPopup {
    /** Longest detail shown in a row; the filter still searches the full text. */
    public static final int MAX_DETAIL_CHARS = 60;
    private static final int MAX_VISIBLE_ROWS = 10;

    /**
     * One row.
     *
     * @param label main text
     * @param detail muted right-hand text (may be empty)
     * @param current marks the current/active item
     * @param action an action row (accent colour, never filtered out)
     * @param onPick runs when picked; null shows the row muted and not pickable (the detail says why)
     * @param group optional section header shown above consecutive rows of the same group
     * @param children non-empty for a drill-down row: picking it opens this level
     */
    public record Option(String label, String detail, boolean current, boolean action, Runnable onPick,
                         String group, List<Option> children) {
        public Option {
            detail = detail == null ? "" : detail;
            children = children == null ? List.of() : List.copyOf(children);
        }

        /** A plain row. */
        public Option(String label, String detail, boolean current, boolean action, Runnable onPick) {
            this(label, detail, current, action, onPick, null, List.of());
        }

        /** A drill-down row opening {@code children}. */
        public static Option folder(String label, String detail, List<Option> children) {
            return new Option(label, detail, false, false, () -> { }, null, children);
        }

        /** This row under the section header {@code name}. */
        public Option inGroup(String name) {
            return new Option(label, detail, current, action, onPick, name, children);
        }

        /** Whether picking this row opens a level instead of running {@code onPick}. */
        public boolean folder() {
            return !children.isEmpty();
        }
    }

    /** A displayed list entry: a section header (non-null {@code header}) or an option. */
    public record Row(Option option, String header) {
        boolean pickable() {
            return header == null && option.onPick() != null;
        }
    }

    /** {@code people}, then the Anonymous profiles: behind one "Anonymous" row when several providers have one. */
    public static List<Option> withAnonymous(List<Option> people, List<Option> anonymous) {
        List<Option> all = new ArrayList<>(people);
        if (anonymous.size() < 2) all.addAll(anonymous);
        else all.add(Option.folder("Anonymous", "no credentials · choose the Auth Provider", anonymous));
        return all;
    }

    private ChooserPopup() {
    }

    /** {@code text} cut to {@code max} characters plus "…" when longer; null becomes empty. */
    public static String clip(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /** Rows whose group, label or detail contains every word of {@code query} (case-insensitive); action rows always stay. */
    public static List<Option> filter(List<Option> options, String query) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        String[] words = q.isEmpty() ? new String[0] : q.split("\\s+");
        return options.stream().filter(o -> {
            String text = (Objects.requireNonNullElse(o.group(), "") + "\n" + o.label() + "\n" + o.detail())
                    .toLowerCase(Locale.ROOT);
            return o.action() || Arrays.stream(words).allMatch(text::contains);
        }).toList();
    }

    /**
     * The rows shown for one level: with an empty query the level itself, otherwise every matching row of the
     * level and of the levels below it (a child row is grouped under its parent's label); a header is inserted
     * whenever the group changes.
     */
    public static List<Row> rows(List<Option> level, String query) {
        boolean searching = query != null && !query.isBlank();
        List<Option> candidates = searching ? flatten(level, null) : level;
        List<Row> rows = new ArrayList<>();
        String group = null;
        for (Option option : searching ? filter(candidates, query) : candidates) {
            if (option.group() != null && !option.group().equals(group)) rows.add(new Row(null, option.group()));
            group = option.group();
            rows.add(new Row(option, null));
        }
        return rows;
    }

    private static List<Option> flatten(List<Option> level, String parent) {
        List<Option> flat = new ArrayList<>();
        for (Option option : level) {
            if (option.folder()) {
                flat.addAll(flatten(option.children(), parent == null ? option.label() : parent + " / " + option.label()));
            } else {
                flat.add(parent == null ? option : option.inGroup(parent));
            }
        }
        return flat;
    }

    /** The options at {@code path} (labels of drill-down rows), or the top level when the path no longer exists. */
    public static List<Option> level(List<Option> top, List<String> path) {
        List<Option> level = top;
        for (String label : validPath(top, path)) {
            level = level.stream().filter(o -> o.folder() && o.label().equals(label)).findFirst().orElseThrow().children();
        }
        return level;
    }

    /** The longest prefix of {@code path} that still names drill-down rows. */
    public static List<String> validPath(List<Option> top, List<String> path) {
        List<String> valid = new ArrayList<>();
        List<Option> level = top;
        for (String label : path) {
            Option next = level.stream().filter(o -> o.folder() && o.label().equals(label)).findFirst().orElse(null);
            if (next == null) break;
            valid.add(label);
            level = next.children();
        }
        return valid;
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
        return show(anchor, title, subtitle, rows, refreshMillis, List.of());
    }

    /**
     * Like {@link #show(Component, String, String, Supplier, int)}, opened at the drill-down level
     * {@code openPath} (labels of folder rows; ignored when they no longer exist).
     */
    public static boolean show(Component anchor, String title, String subtitle, Supplier<List<Option>> rows,
                               int refreshMillis, List<String> openPath) {
        List<List<Option>> current = new ArrayList<>(List.of(rows.get()));
        if (anchor == null || !anchor.isShowing() || current.getFirst().isEmpty()) {
            return false;
        }
        List<String> path = new ArrayList<>(validPath(current.getFirst(), openPath == null ? List.of() : openPath));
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
        search.setToolTipText("Type to filter · ↑↓ PgUp PgDn move · Enter pick · → open · ← back · Esc close");
        JLabel crumb = new JLabel();
        crumb.setForeground(accent());
        crumb.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        crumb.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        JPanel header = new JPanel(new BorderLayout(0, 2));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(8, 10, 6, 10));
        JPanel titles = new JPanel(new BorderLayout());
        titles.setOpaque(false);
        titles.add(heading, BorderLayout.NORTH);
        if (!sub.getText().isEmpty()) titles.add(sub, BorderLayout.SOUTH);
        JPanel searchBox = new JPanel(new BorderLayout());
        searchBox.setOpaque(false);
        searchBox.add(search, BorderLayout.NORTH);
        searchBox.add(crumb, BorderLayout.SOUTH);
        header.add(titles, BorderLayout.NORTH);
        header.add(searchBox, BorderLayout.SOUTH);
        JLabel footer = new JLabel();
        footer.setForeground(muted());
        footer.setFont(footer.getFont().deriveFont(footer.getFont().getSize2D() - 1f));
        footer.setBorder(BorderFactory.createEmptyBorder(3, 10, 4, 10));

        DefaultListModel<Row> model = new DefaultListModel<>();
        JList<Row> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((l, row, index, selected, focus) -> render(row, selected));
        list.setFocusable(false);
        JScrollPane scroll = new JScrollPane(list, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        // One size for every row, so a filter key never measures them; the tallest of a header, a plain and a bold row.
        int rowHeight = Stream.of(new Row(null, "Ag"), new Row(new Option("Ag", "Ag", false, false, null), null),
                        new Row(new Option("Ag", "Ag", true, false, null), null))
                .mapToInt(row -> render(row, false).getPreferredSize().height).max().orElseThrow();
        list.setFixedCellHeight(rowHeight);
        int widest = Math.max(widest(flatten(current.getFirst(), null)),
                widest(current.getFirst().stream().filter(Option::folder).toList()));
        list.setFixedCellWidth(widest); // a row wider than the popup loses the end of its detail, never its name
        int width = Math.max(340, Math.min(560, widest + 40));
        int maxHeight = (int) (GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().height * 0.6);

        Runnable refill = () -> {
            List<String> valid = validPath(current.getFirst(), path);
            path.clear();
            path.addAll(valid);
            List<Option> level = level(current.getFirst(), path);
            List<Row> visible = rows(level, search.getText());
            model.clear();
            model.addAll(visible); // one event: row by row, each one moved the selection and measured every row again
            int first = -1;
            for (int i = 0; i < model.size() && first < 0; i++) if (model.get(i).pickable()) first = i;
            for (int i = 0; i < model.size() && first < 0; i++) if (model.get(i).header() == null) first = i;
            if (first >= 0) { list.setSelectedIndex(first); list.ensureIndexIsVisible(first); }
            crumb.setText(path.isEmpty() ? "" : "‹ " + String.join(" / ", path));
            crumb.setVisible(!path.isEmpty());
            long options = visible.stream().filter(r -> r.header() == null).count();
            long total = search.getText().isBlank() ? options : flatten(level, null).size();
            boolean folders = level.stream().anyMatch(Option::folder);
            footer.setText((options < total ? options + " of " + total + " · " : "")
                    + (folders ? "Enter / → opens · " : "") + (path.isEmpty() ? "" : "← back · ") + "Esc closes");
            int height = Math.min(maxHeight, rowHeight * Math.max(1, Math.min(model.size(), MAX_VISIBLE_ROWS)) + 4);
            scroll.setPreferredSize(new Dimension(width, height));
            if (popup.isVisible()) {
                popup.pack(); // a size change re-creates the popup window, which drops the filter's focus
                SwingUtilities.invokeLater(search::requestFocusInWindow);
            }
        };
        refill.run();

        Runnable back = () -> {
            if (path.isEmpty()) return;
            path.removeLast();
            search.setText(""); // fires refill
            refill.run();
        };
        Runnable pick = () -> {
            Row chosen = list.getSelectedValue();
            if (chosen == null || !chosen.pickable()) return;
            if (chosen.option().folder()) {
                path.add(chosen.option().label());
                search.setText("");
                refill.run();
                return;
            }
            popup.setVisible(false);
            SwingUtilities.invokeLater(chosen.option().onPick());
        };
        crumb.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { back.run(); }
        });
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refill.run(); }
            @Override public void removeUpdate(DocumentEvent e) { refill.run(); }
            @Override public void changedUpdate(DocumentEvent e) { refill.run(); }
        });
        int page = MAX_VISIBLE_ROWS - 1;
        bind(search, KeyEvent.VK_DOWN, () -> move(list, 1, true));
        bind(search, KeyEvent.VK_UP, () -> move(list, -1, true));
        bind(search, KeyEvent.VK_PAGE_DOWN, () -> move(list, page, false));
        bind(search, KeyEvent.VK_PAGE_UP, () -> move(list, -page, false));
        bind(search, KeyEvent.VK_ENTER, pick);
        bind(search, KeyEvent.VK_ESCAPE, () -> popup.setVisible(false));
        search.addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                if (!search.getText().isEmpty()) return; // arrows and Backspace edit the filter text
                Row selected = list.getSelectedValue();
                if (e.getKeyCode() == KeyEvent.VK_RIGHT && selected != null && selected.header() == null
                        && selected.option().folder()) {
                    pick.run();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_LEFT || e.getKeyCode() == KeyEvent.VK_BACK_SPACE) {
                    back.run();
                    e.consume();
                }
            }
        });
        list.addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (index >= 0 && model.get(index).header() == null) list.setSelectedIndex(index);
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { pick.run(); }
        });

        if (refreshMillis > 0) {
            Timer timer = new Timer(refreshMillis, event -> {
                int selected = list.getSelectedIndex();
                current.set(0, rows.get());
                List<Row> visible = rows(level(current.getFirst(), path), search.getText());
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
        popup.add(footer, BorderLayout.SOUTH);
        Point at = location(anchor);
        if (anchor instanceof JComponent c && Boolean.TRUE.equals(c.getClientProperty(TOP_CENTER))) {
            Rectangle visible = c.getVisibleRect(); // command-palette style: top centre of the anchor
            at = new Point(visible.x + Math.max(0, (visible.width - popup.getPreferredSize().width) / 2), visible.y + 40);
        }
        popup.show(anchor, at.x, at.y);
        SwingUtilities.invokeLater(search::requestFocusInWindow);
        return true;
    }

    private static JComponent render(Row entry, boolean selected) {
        if (entry.header() != null) {
            JLabel header = new JLabel(entry.header());
            header.setFont(header.getFont().deriveFont(Font.BOLD));
            header.setOpaque(true);
            header.setBackground(UiTheme.pick(new Color(0xF2F3F5), new Color(0x3A3D41)));
            header.setBorder(BorderFactory.createEmptyBorder(5, 10, 3, 10));
            return header;
        }
        Option option = entry.option();
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setBorder(BorderFactory.createEmptyBorder(4, option.group() != null ? 22 : 10, 4, 10));
        row.setOpaque(true);
        row.setBackground(selected ? UIManager.getColor("List.selectionBackground") : UIManager.getColor("List.background"));
        Color fg = selected ? UIManager.getColor("List.selectionForeground") : UIManager.getColor("List.foreground");
        JLabel name = new JLabel((option.action() ? "+  " : option.current() ? "●  " : "") + option.label());
        name.setForeground(option.onPick() == null ? muted() : option.action() && !selected ? accent() : fg);
        if (option.current() || option.action() || option.folder()) name.setFont(name.getFont().deriveFont(Font.BOLD));
        String text = clip(option.detail().replaceAll("\\s*\\R\\s*", " "), MAX_DETAIL_CHARS)
                + (option.folder() ? "  ›" : "");
        JLabel detail = new JLabel(text);
        detail.setForeground(option.onPick() == null ? UiTheme.pick(new Color(0xB00020), new Color(0xFF8A80))
                : selected ? fg : muted());
        detail.setFont(detail.getFont().deriveFont(detail.getFont().getSize2D() - 1f));
        row.add(name, BorderLayout.CENTER);
        row.add(detail, BorderLayout.EAST);
        return row;
    }

    private static int widest(List<Option> options) {
        return options.stream().mapToInt(o -> render(new Row(o, null), false).getPreferredSize().width).max().orElse(300);
    }

    /** Moves the selection by {@code delta}, skipping headers; {@code wrap} wraps around at the ends. */
    private static void move(JList<Row> list, int delta, boolean wrap) {
        int size = list.getModel().getSize();
        if (size == 0) return;
        int step = Integer.signum(delta);
        int index = Math.max(list.getSelectedIndex(), 0);
        int next = wrap ? Math.floorMod(index + delta, size) : Math.max(0, Math.min(size - 1, index + delta));
        for (int i = 0; i < size && list.getModel().getElementAt(next).header() != null; i++) {
            int candidate = next + step;
            next = wrap ? Math.floorMod(candidate, size) : Math.max(0, Math.min(size - 1, candidate));
            if (!wrap && (candidate < 0 || candidate >= size)) step = -step;
        }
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
    /** Anchor client property: {@code Boolean.TRUE} opens the picker at the anchor's top centre, not at the pointer. */
    public static final String TOP_CENTER = "corestra.chooser.topCenter";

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
