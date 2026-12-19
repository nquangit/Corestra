package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/**
 * One-row strip of record tabs (Flowise flow-tab look): a status dot and the name per record, a "+" tab at the end,
 * horizontal scroll when the tabs do not fit. Index based and stateless about the records: every user action goes to a
 * callback, and the owner answers with {@link #setTabs} / {@link #setSelectedIndex} (so it can refuse a change).
 * Double-click renames inline, drag reorders, right-click offers Rename, Duplicate, Move left/right, Delete, Clear all.
 */
public final class RecordTabs extends JPanel {
    /** One tab: shown name, dot tone (null = no dot) and tooltip (null = none). */
    public record Tab(String name, UiPalette.Tone tone, String tooltip) {
    }

    private final String noun;
    private final JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 3));
    private final List<JPanel> tabComponents = new ArrayList<>();
    private List<Tab> tabs = List.of();
    private int selected = -1;

    private IntConsumer onSelect = index -> { };
    private Runnable onAdd = () -> { };
    private BiConsumer<Integer, String> onRename = (index, name) -> { };
    private IntConsumer onDuplicate = index -> { };
    private BiConsumer<Integer, Integer> onMove = (from, to) -> { };
    private IntConsumer onDelete = index -> { };
    private Runnable onClearAll = () -> { };
    /** Asks before deleting; replaceable in tests. */
    Predicate<String> confirm = this::ask;

    /** @param noun what a record is called in menus and confirmations, e.g. "profile" */
    public RecordTabs(String noun) {
        super(new BorderLayout());
        this.noun = Objects.requireNonNull(noun, "noun");
        row.setOpaque(false);
        JScrollPane scroll = new JScrollPane(row, ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getHorizontalScrollBar().setUnitIncrement(24);
        add(scroll, BorderLayout.CENTER);
        rebuild();
    }

    public RecordTabs onSelect(IntConsumer action) { onSelect = Objects.requireNonNull(action); return this; }
    public RecordTabs onAdd(Runnable action) { onAdd = Objects.requireNonNull(action); return this; }
    public RecordTabs onRename(BiConsumer<Integer, String> action) { onRename = Objects.requireNonNull(action); return this; }
    public RecordTabs onDuplicate(IntConsumer action) { onDuplicate = Objects.requireNonNull(action); return this; }
    /** {@code (from, to)}: the record at {@code from} should end up at index {@code to}. */
    public RecordTabs onMove(BiConsumer<Integer, Integer> action) { onMove = Objects.requireNonNull(action); return this; }
    /** Runs after the user confirmed. */
    public RecordTabs onDelete(IntConsumer action) { onDelete = Objects.requireNonNull(action); return this; }
    /** Runs after the user confirmed. */
    public RecordTabs onClearAll(Runnable action) { onClearAll = Objects.requireNonNull(action); return this; }

    /** Tooltip of the empty part of the strip (for example what the order means). */
    public void setStripToolTip(String text) {
        row.setToolTipText(text == null ? null : Tooltips.text(text));
    }

    /** Shows these tabs; rebuilds only when they changed. */
    public void setTabs(List<Tab> tabs) {
        List<Tab> copy = List.copyOf(tabs);
        if (copy.equals(this.tabs)) return;
        this.tabs = copy;
        if (selected >= copy.size()) selected = -1;
        rebuild();
    }

    public List<Tab> tabs() { return tabs; }

    /** Highlights a tab without calling back; -1 = none. */
    public void setSelectedIndex(int index) {
        selected = index >= 0 && index < tabs.size() ? index : -1;
        row.repaint();
    }

    public int selectedIndex() { return selected; }

    // ── User actions (package-private for tests) ────────────────────────────

    void select(int index) {
        if (index >= 0 && index < tabs.size()) onSelect.accept(index);
    }

    void create() { onAdd.run(); }

    void reorder(int from, int to) {
        if (from != to && from >= 0 && from < tabs.size() && to >= 0 && to < tabs.size()) onMove.accept(from, to);
    }

    void delete(int index) {
        if (index >= 0 && index < tabs.size() && confirm.test("Delete " + noun + " \"" + tabs.get(index).name() + "\"?"))
            onDelete.accept(index);
    }

    void clearAll() {
        if (!tabs.isEmpty() && confirm.test("Delete all " + tabs.size() + " " + noun + (tabs.size() == 1 ? "" : "s")
                + "? This cannot be undone.")) onClearAll.run();
    }

    /** Starts the inline rename of a tab; Enter/focus-out commits through the rename callback, Esc cancels. */
    InlineEditor startRename(int index) {
        if (index < 0 || index >= tabComponents.size()) return null;
        JLabel name = (JLabel) tabComponents.get(index).getComponent(0);
        return InlineEditor.start(name, text -> onRename.accept(index, text));
    }

    JPopupMenu menu(int index) {
        List<MenuGroup.Entry> entries = new ArrayList<>();
        entries.add(new MenuGroup.Entry(MenuGroup.EDIT, item("Rename", () -> startRename(index))));
        entries.add(new MenuGroup.Entry(MenuGroup.CREATE, item("Duplicate", () -> onDuplicate.accept(index))));
        JMenuItem left = item("Move left", () -> reorder(index, index - 1));
        left.setEnabled(index > 0);
        JMenuItem right = item("Move right", () -> reorder(index, index + 1));
        right.setEnabled(index < tabs.size() - 1);
        entries.add(new MenuGroup.Entry(MenuGroup.EDIT, left));
        entries.add(new MenuGroup.Entry(MenuGroup.EDIT, right));
        entries.add(new MenuGroup.Entry(MenuGroup.DELETE, item("Delete…", () -> delete(index))));
        entries.add(new MenuGroup.Entry(MenuGroup.DELETE, item("Clear all…", this::clearAll)));
        return MenuGroup.popup(entries);
    }

    // ── Painting ────────────────────────────────────────────────────────────

    private void rebuild() {
        row.removeAll();
        tabComponents.clear();
        for (int i = 0; i < tabs.size(); i++) {
            JPanel tab = tabComponent(i, tabs.get(i));
            tabComponents.add(tab);
            row.add(tab);
        }
        JLabel plus = new JLabel(" + ");
        Font font = plus.getFont();
        if (font != null) plus.setFont(font.deriveFont(Font.BOLD));
        plus.setName("recordTabsAdd");
        plus.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        plus.setToolTipText("New " + noun);
        plus.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { if (SwingUtilities.isLeftMouseButton(e)) create(); }
        });
        row.add(plus);
        row.revalidate();
        row.repaint();
    }

    private JPanel tabComponent(int index, Tab tab) {
        JLabel name = new JLabel(tab.name(), tab.tone() == null ? null : new Dot(tab.tone()), JLabel.LEADING);
        name.setName("recordTabName");
        name.setIconTextGap(5);
        Font base = UIManager.getFont("Label.font");
        if (base != null) name.setFont(base);
        JPanel panel = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                boolean active = index == selected;
                Color accent = UiPalette.accent();
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), active ? 40 : 14));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), active ? 210 : 90));
                g2.setStroke(new BasicStroke(active ? 1.5f : 1f));
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
                g2.dispose();
            }
        };
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        panel.add(name, BorderLayout.CENTER);
        if (tab.tooltip() != null) {
            name.setToolTipText(Tooltips.text(tab.tooltip()));
            ToolTipManager.sharedInstance().registerComponent(name);
        }
        MouseAdapter mouse = new MouseAdapter() {
            private Point pressed;

            @Override public void mousePressed(MouseEvent e) {
                pressed = SwingUtilities.isLeftMouseButton(e) ? e.getPoint() : null;
                popup(e);
            }

            @Override public void mouseReleased(MouseEvent e) {
                if (popup(e)) return;
                if (pressed != null && pressed.distance(e.getPoint()) > 6) {
                    Point at = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), row);
                    reorder(index, dropIndex(at.x));
                }
                pressed = null;
            }

            @Override public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                select(index);
                if (e.getClickCount() == 2) SwingUtilities.invokeLater(() -> startRename(index));
            }

            private boolean popup(MouseEvent e) {
                if (!e.isPopupTrigger()) return false;
                menu(index).show(e.getComponent(), e.getX(), e.getY());
                return true;
            }
        };
        panel.addMouseListener(mouse);
        name.addMouseListener(mouse);
        return panel;
    }

    /** Tab index under {@code x} (row coordinates); past the last tab = last, before the first = first. */
    private int dropIndex(int x) {
        for (int i = 0; i < tabComponents.size(); i++) {
            Component tab = tabComponents.get(i);
            if (x < tab.getX() + tab.getWidth()) return i;
        }
        return tabComponents.size() - 1;
    }

    private boolean ask(String message) {
        return MessageDialogs.showConfirmDialog(this, message, "Delete", javax.swing.JOptionPane.YES_NO_OPTION)
                == javax.swing.JOptionPane.YES_OPTION;
    }

    private static JMenuItem item(String label, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(event -> action.run());
        return item;
    }

    /** 8 px status dot in a tone's foreground colour, read when painted (follows theme changes). */
    private record Dot(UiPalette.Tone tone) implements Icon {
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(tone.foreground());
            g2.fillOval(x, y, 8, 8);
            g2.dispose();
        }
        @Override public int getIconWidth() { return 8; }
        @Override public int getIconHeight() { return 8; }
    }
}
