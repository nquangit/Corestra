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
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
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
    /** While a picked row runs: what had the focus before the popup opened (the filter is gone by then), else null. */
    static Component pickedFrom;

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
     * @param path what the level is called where its group heading is not in sight (crumb, search headings) and known by:
     *             unique in its level; absent = the label
     */
    public record Option(String label, String detail, boolean current, boolean action, Runnable onPick,
                         String group, List<Option> children, String path) {
        public Option {
            path = path == null ? label : path;
            detail = detail == null ? "" : detail;
            children = children == null ? List.of() : List.copyOf(children);
        }

        public Option(String label, String detail, boolean current, boolean action, Runnable onPick, String group, List<Option> children) {
            this(label, detail, current, action, onPick, group, children, null);
        }

        /** A plain row. */
        public Option(String label, String detail, boolean current, boolean action, Runnable onPick) {
            this(label, detail, current, action, onPick, null, List.of());
        }

        /** A drill-down row opening {@code children}. */
        public static Option folder(String label, String detail, List<Option> children) {
            return new Option(label, detail, false, false, () -> { }, null, children);
        }

        /** This drill-down row known as {@code path}: two rows of different groups may have one label. */
        public Option known(String path) {
            return new Option(label, detail, current, action, onPick, group, children, path);
        }

        /** This row under the section header {@code name}. */
        public Option inGroup(String name) {
            return new Option(label, detail, current, action, onPick, name, children, path);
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

    /** An {@link Option#onPick()} that tells in the footer what Enter does, and may answer Ctrl+C. */
    public interface Action extends Runnable {
        /** "Enter inserts at the caret · Ctrl+C copies". */
        String says();

        /** Runs on Ctrl+C with the popup closed; null = the key only copies text marked in the filter. */
        default Runnable copy() {
            return null;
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

    /** Rows whose group, label or detail contains every word of {@code query} (no case, no accents); action rows always stay. */
    public static List<Option> filter(List<Option> options, String query) {
        String[] words = words(query);
        return options.stream().filter(o -> {
            String text = plain(Objects.requireNonNullElse(o.group(), "") + "\n" + o.label() + "\n" + o.detail());
            return o.action() || Arrays.stream(words).allMatch(text::contains);
        }).toList();
    }

    private static String[] words(String query) {
        String q = plain(query == null ? "" : query.strip());
        return q.isEmpty() ? new String[0] : q.split("\\s+");
    }

    /** Lower case without accents, đ = d: a Vietnamese keyboard turns "pas" into "pá". */
    private static String plain(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.chars().allMatch(c -> c < 0x80)) return lower; // most rows, on every key press
        return Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").replace('đ', 'd');
    }

    /** The rows for {@code query} over every level, those below {@code path} first. */
    static List<Row> everywhere(List<Option> top, List<String> path, String query) {
        List<Option> first = new ArrayList<>(top);
        if (!path.isEmpty()) first.sort(Comparator.comparing(o -> !(o.folder() && o.path().equals(path.getFirst())))); // stable
        return rows(first, query);
    }

    /** The row to start on: the first whose own name has the words its group does not ("bob pas" → password, not a user named pascal). */
    static int best(List<Row> rows, String query) {
        String[] words = words(query);
        int first = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (!rows.get(i).pickable()) continue;
            if (words.length == 0) return i;
            if (first < 0) first = i;
            Option option = rows.get(i).option();
            String group = plain(Objects.requireNonNullElse(option.group(), "")), label = plain(option.label());
            if (Arrays.stream(words).allMatch(word -> group.contains(word) || label.contains(word))) return i;
        }
        return first;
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
                flat.addAll(flatten(option.children(), parent == null ? option.path() : parent + " / " + option.path()));
            } else {
                flat.add(parent == null ? option : option.inGroup(option.group() == null ? parent : parent + " / " + option.group()));
            }
        }
        return flat;
    }

    /** The options at {@code path} ({@link Option#path} of drill-down rows), or the top level when the path no longer exists. */
    public static List<Option> level(List<Option> top, List<String> path) {
        List<Option> level = top;
        for (String label : validPath(top, path)) {
            level = level.stream().filter(o -> o.folder() && o.path().equals(label)).findFirst().orElseThrow().children();
        }
        return level;
    }

    /** The longest prefix of {@code path} that still names drill-down rows. */
    public static List<String> validPath(List<Option> top, List<String> path) {
        List<String> valid = new ArrayList<>();
        List<Option> level = top;
        for (String label : path) {
            Option next = level.stream().filter(o -> o.folder() && o.path().equals(label)).findFirst().orElse(null);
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
        return show(anchor, title, subtitle, rows, refreshMillis, openPath, false);
    }

    /**
     * Like {@link #show(Component, String, String, Supplier, int, List)}.
     *
     * @param everywhere typing always searches every level (the open one first) and starts on the best match, and the
     *                   popup keeps one height
     */
    public static boolean show(Component anchor, String title, String subtitle, Supplier<List<Option>> rows,
                               int refreshMillis, List<String> openPath, boolean everywhere) {
        List<List<Option>> current = new ArrayList<>(List.of(rows.get()));
        if (anchor == null || !anchor.isShowing() || current.getFirst().isEmpty()) {
            return false;
        }
        EarlyKeys early = EarlyKeys.hold();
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
        list.setCellRenderer((l, row, index, selected, focus) -> render(row, selected, l.getWidth() > 0 ? l.getWidth() : Integer.MAX_VALUE));
        list.setFocusable(false);
        JScrollPane scroll = new JScrollPane(list, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        // One size for every row, so a filter key never measures them; the tallest of a header, a plain and a bold row.
        int rowHeight = Stream.of(new Row(null, "Ag"), new Row(new Option("Ag", "Ag", false, false, null), null),
                        new Row(new Option("Ag", "Ag", true, false, null), null))
                .mapToInt(row -> render(row, false, Integer.MAX_VALUE).getPreferredSize().height).max().orElseThrow();
        list.setFixedCellHeight(rowHeight);
        int widest = Math.max(widest(flatten(current.getFirst(), null)),
                widest(current.getFirst().stream().filter(Option::folder).toList()));
        int width = Math.max(340, Math.min(560, widest + 40));
        list.setFixedCellWidth(Math.min(widest, width - 40)); // never wider than the popup: one long row would push every detail out of view
        int maxHeight = (int) (GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().height * 0.6);

        java.util.function.BiFunction<List<Option>, String, List<Row>> shown = (level, query) ->
                everywhere && !query.isBlank() ? everywhere(current.getFirst(), path, query) : rows(level, query);
        String[] counts = {""};
        Runnable foot = () -> {
            Row row = list.getSelectedValue();
            Option option = row == null ? null : row.option();
            String says = option == null ? "" : option.folder() ? "Enter / → opens · " : option.onPick() instanceof Action action ? action.says() + " · "
                    : option.onPick() == null && !option.detail().isEmpty() ? "Not possible: " + option.detail() + " · " : "";
            footer.setText(counts[0] + says + "Esc closes");
        };
        list.addListSelectionListener(event -> foot.run());
        Runnable refill = () -> {
            List<String> valid = validPath(current.getFirst(), path);
            path.clear();
            path.addAll(valid);
            List<Option> level = level(current.getFirst(), path);
            List<Row> visible = shown.apply(level, search.getText());
            model.clear();
            model.addAll(visible); // one event: row by row, each one moved the selection and measured every row again
            int first = best(visible, search.getText());
            for (int i = 0; i < model.size() && first < 0; i++) if (model.get(i).header() == null) first = i;
            if (first >= 0) { list.setSelectedIndex(first); list.ensureIndexIsVisible(first == 1 ? 0 : first); } // with its header
            crumb.setText(path.isEmpty() ? "" : "‹ " + String.join(" / ", path));
            crumb.setVisible(!path.isEmpty());
            long options = visible.stream().filter(r -> r.header() == null).count();
            long total = search.getText().isBlank() ? options : flatten(everywhere ? current.getFirst() : level, null).size();
            counts[0] = (options == 0 ? "Nothing matches · " : options < total ? options + " of " + total + " · " : "")
                    + (path.isEmpty() ? "" : "← back · ");
            foot.run();
            int height = Math.min(maxHeight, rowHeight * (everywhere ? MAX_VISIBLE_ROWS
                    : Math.max(1, Math.min(model.size(), MAX_VISIBLE_ROWS))) + 4);
            boolean resized = !new Dimension(width, height).equals(scroll.getPreferredSize());
            scroll.setPreferredSize(new Dimension(width, height));
            if (popup.isVisible() && (resized || !everywhere)) {
                popup.pack(); // a size change re-creates the popup window, which drops the filter's focus
                SwingUtilities.invokeLater(search::requestFocusInWindow);
            }
        };
        refill.run();

        Component before = behind(KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner());
        Runnable back = () -> {
            if (path.isEmpty()) return;
            path.removeLast();
            search.setText(""); // fires refill
            refill.run();
        };
        java.util.function.Consumer<Runnable> close = then -> {
            popup.setVisible(false);
            SwingUtilities.invokeLater(() -> {
                pickedFrom = before;
                try {
                    then.run();
                } finally {
                    pickedFrom = null;
                }
            });
        };
        Runnable pick = () -> {
            Row chosen = list.getSelectedValue();
            if (chosen == null || !chosen.pickable()) return;
            if (chosen.option().folder()) {
                path.add(chosen.option().path());
                search.setText("");
                refill.run();
                return;
            }
            close.accept(chosen.option().onPick());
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
        bind(search, KeyStroke.getKeyStroke(KeyEvent.VK_C, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), () -> {
            Row row = list.getSelectedValue();
            Runnable copy = row != null && row.pickable() && row.option().onPick() instanceof Action action ? action.copy() : null;
            if (copy == null) search.copy();
            else close.accept(copy);
        });
        search.addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ALT && popup == keyed) e.consume();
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
                List<Row> visible = shown.apply(level(current.getFirst(), path), search.getText());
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
        Point at = location(anchor, popup.getPreferredSize().height);
        if (anchor instanceof JComponent c && Boolean.TRUE.equals(c.getClientProperty(TOP_CENTER))) {
            Rectangle visible = c.getVisibleRect(); // command-palette style: top centre of the anchor
            at = new Point(visible.x + Math.max(0, (visible.width - popup.getPreferredSize().width) / 2), visible.y + 40);
        }
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) { open = popup; openedFrom = before; }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) { if (open == popup) open = null; }
            @Override public void popupMenuCanceled(PopupMenuEvent e) { }
        });
        early.giveTo(search);
        popup.show(anchor, at.x, at.y);
        SwingUtilities.invokeLater(search::requestFocusInWindow);
        // Another popup that closes for this one gives the focus back to the editor, sometimes after the line above.
        Timer again = new Timer(80, event -> { if (popup.isVisible() && !search.isFocusOwner()) search.requestFocusInWindow(); });
        again.setRepeats(false);
        again.start();
        return true;
    }

    /** The chooser on screen, or null. */
    private static JPopupMenu open;

    /** What had the focus before {@link #open} was shown. */
    private static Component openedFrom;

    /** The chooser that Alt leaves open, see {@link #keyed()}. */
    private static JPopupMenu keyed;

    /**
     * The chooser just opened by a key that closes it again with {@link #close(JPopupMenu)}; null when none opened. Burp's look
     * and feel closes every popup on Alt alone, so the letter of Ctrl+Alt+key would find no list: this one keeps Alt to itself.
     * The others let it close them, which gives the editor back its focus and so Burp its hotkeys.
     */
    public static JPopupMenu keyed() {
        return keyed = open;
    }

    /** For the second press of the key that opened {@code list}: closes it; false when it is not on screen. */
    public static boolean close(JPopupMenu list) {
        if (list == null || list != open) return false;
        list.setVisible(false);
        return true;
    }

    /** {@code focused}, or what the chooser on screen was opened on when {@code focused} is inside it: it is gone once another one opens. */
    public static Component behind(Component focused) {
        return open != null && focused != null && SwingUtilities.isDescendingFrom(focused, open)
                ? openedFrom != null && openedFrom.isShowing() ? openedFrom : open.getInvoker() : focused;
    }

    /** Keeps what is typed from now on for the filter of the chooser about to open. Call when its key is pressed. */
    public static void holdKeys() {
        EarlyKeys.hold();
    }

    /** A row wider than {@code width} loses the end of its detail first, its name last. */
    private static JComponent render(Row entry, boolean selected, int width) {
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
        detail.setHorizontalAlignment(SwingConstants.RIGHT);
        Dimension whole = name.getPreferredSize();
        name.setPreferredSize(new Dimension(Math.min(whole.width, width - row.getInsets().left - row.getInsets().right), whole.height));
        row.add(name, BorderLayout.WEST);
        row.add(detail, BorderLayout.CENTER);
        return row;
    }

    private static int widest(List<Option> options) {
        // Measuring a row costs far more than comparing lengths: only the longest are candidates.
        return options.stream().sorted(Comparator.comparingInt((Option o) -> o.label().length() + Math.min(o.detail().length(), MAX_DETAIL_CHARS)).reversed())
                .limit(20).mapToInt(o -> render(new Row(o, null), false, Integer.MAX_VALUE).getPreferredSize().width).max().orElse(300);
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
        bind(target, KeyStroke.getKeyStroke(key, 0), action);
    }

    private static void bind(JComponent target, KeyStroke key, Runnable action) {
        String name = "chooser." + key;
        target.getInputMap(JComponent.WHEN_FOCUSED).put(key, name);
        target.getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { action.run(); }
        });
    }

    /** Anchor client property: {@code Boolean.TRUE} opens the picker at the anchor's top centre, not at the pointer. */
    public static final String TOP_CENTER = "corestra.chooser.topCenter";

    /**
     * Below the caret of a text component (above it when {@code height} does not fit below), else at the pointer when it is
     * over the anchor's window, else just inside the anchor's visible area.
     */
    private static Point location(Component anchor, int height) {
        if (anchor instanceof JTextComponent text) {
            try {
                java.awt.geom.Rectangle2D line = text.modelToView2D(text.getCaretPosition());
                if (line != null && text.getVisibleRect().intersects(line.getX(), line.getY(), 1, Math.max(1, line.getHeight()))) {
                    Point below = new Point((int) line.getX(), (int) line.getMaxY() + 2);
                    Rectangle screen = text.getGraphicsConfiguration().getBounds();
                    java.awt.Insets taken = Toolkit.getDefaultToolkit().getScreenInsets(text.getGraphicsConfiguration());
                    int bottom = text.getLocationOnScreen().y + below.y + height, top = text.getLocationOnScreen().y + (int) line.getY() - 2 - height;
                    if (bottom > screen.y + screen.height - taken.bottom && top >= screen.y + taken.top) below.y = (int) line.getY() - 2 - height;
                    return below;
                }
            } catch (BadLocationException | RuntimeException noView) { /* the pointer decides */ }
        }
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
