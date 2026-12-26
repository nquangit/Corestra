package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import javax.swing.border.AbstractBorder;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * Visual editor for "rows with a group number": rows sharing a group are AND-ed (one card per group), groups are
 * OR-ed ("OR" between cards). Each card has a ⋯ menu (duplicate, move up/down, delete) and "+ AND condition";
 * "+ OR group" and optional "Presets ▾" sit at the bottom. Group numbers are renumbered densely 1..n on every
 * change ({@link ConditionGrouping}). Row edits do not rebuild anything; structural changes rebuild the cards.
 *
 * <pre>{@code
 * ConditionGroups<RetryCondition> editor = new ConditionGroups<>(
 *         RetryCondition::group, RetryCondition::withGroup,
 *         (row, edited) -> new RetryConditionRow(row, edited),   // calls edited.accept(newRow) on every edit
 *         RetryCondition::defaultCondition)
 *     .caption("Retry when any group matches · all conditions in a group must match")
 *     .maxGroups(RetryCondition.MAX_GROUP);
 * editor.setRows(rule.conditions());
 * editor.addChangeListener(rows -> save(rule.withConditions(rows)));
 * }</pre>
 *
 * @param <R> immutable row type
 */
public final class ConditionGroups<R> extends JPanel implements Scrollable {
    /** Builds the editor for one row; it calls {@code edited} with the new row on every change. */
    @FunctionalInterface
    public interface RowEditorFactory<R> {
        JComponent create(R row, Consumer<R> edited);
    }

    /** A named set of rows added as new group(s) from "Presets ▾" (rows keep their relative grouping). */
    public record Preset<R>(String name, Supplier<List<R>> rows) {
        public Preset {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(rows, "rows");
        }
    }

    private final ToIntFunction<R> group;
    private final BiFunction<R, Integer, R> setGroup;
    private final RowEditorFactory<R> editors;
    private final Supplier<R> blank;
    private final List<Consumer<List<R>>> listeners = new ArrayList<>();
    private List<List<R>> groups = List.of();
    private int loneGroup = ConditionGrouping.NO_LONE_GROUP;
    private int maxGroups = Integer.MAX_VALUE;
    private String caption;
    private List<Preset<R>> presets = List.of();

    public ConditionGroups(ToIntFunction<R> group, BiFunction<R, Integer, R> setGroup, RowEditorFactory<R> editors,
            Supplier<R> blank) {
        this.group = Objects.requireNonNull(group, "group");
        this.setGroup = Objects.requireNonNull(setGroup, "setGroup");
        this.editors = Objects.requireNonNull(editors, "editors");
        this.blank = Objects.requireNonNull(blank, "blank");
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setOpaque(false);
        rebuild();
    }

    /** Group number meaning "matches on its own" (Auth rules: 0); single-row groups are written with it. */
    public ConditionGroups<R> loneGroup(int number) {
        this.loneGroup = number;
        groups = ConditionGrouping.parse(getRows(), group, loneGroup);
        rebuild();
        return this;
    }

    /** Highest group number the model accepts; changes that would need more are refused. */
    public ConditionGroups<R> maxGroups(int max) {
        this.maxGroups = max;
        rebuild();
        return this;
    }

    /** One muted line above the cards explaining the logic. */
    public ConditionGroups<R> caption(String caption) {
        this.caption = caption;
        rebuild();
        return this;
    }

    /** Entries of the "Presets ▾" menu (hidden when empty). */
    public ConditionGroups<R> presets(List<Preset<R>> presets) {
        this.presets = List.copyOf(presets);
        rebuild();
        return this;
    }

    /** Replaces the rows without notifying listeners. */
    public void setRows(List<R> rows) {
        groups = ConditionGrouping.parse(rows == null ? List.of() : rows, group, loneGroup);
        rebuild();
    }

    /** The rows, ordered group by group, with dense group numbers. */
    public List<R> getRows() {
        return ConditionGrouping.flatten(groups, setGroup, loneGroup);
    }

    /** Called with all rows after every user change. */
    public void addChangeListener(Consumer<List<R>> listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    private void apply(List<List<R>> next, boolean structural) {
        if (ConditionGrouping.numberedGroups(next, loneGroup) > maxGroups) {
            UIManager.getLookAndFeel().provideErrorFeedback(this);
            return;
        }
        groups = next;
        if (structural) rebuild();
        List<R> rows = getRows();
        for (Consumer<List<R>> l : List.copyOf(listeners)) l.accept(rows);
    }

    private void rebuild() {
        removeAll();
        if (caption != null && !caption.isBlank()) {
            JLabel c = new JLabel(caption);
            ThemeChanges.foreground(c, KitColors::muted);
            c.setBorder(BorderFactory.createEmptyBorder(0, 2, 4, 0));
            add(left(c));
        }
        for (int gi = 0; gi < groups.size(); gi++) {
            if (gi > 0) add(orSeparator());
            add(card(gi));
        }
        JPanel bottom = row(new FlowLayout(FlowLayout.LEFT, 4, 4));
        Flat addGroup = Flat.link("+ OR group");
        boolean full = ConditionGrouping.numberedGroups(
                ConditionGrouping.addGroup(groups, List.of(blank.get())), loneGroup) > maxGroups;
        addGroup.setEnabled(!full);
        addGroup.setToolTipText(Tooltips.text(full ? "At most " + maxGroups + " groups" : "Add a group that matches on its own (OR)"));
        addGroup.addActionListener(e -> apply(ConditionGrouping.addGroup(groups, List.of(blank.get())), true));
        bottom.add(addGroup);
        if (!presets.isEmpty()) {
            Flat presetButton = Flat.link("Presets ▾");
            presetButton.addActionListener(e -> {
                List<MenuGroup.Entry> items = new ArrayList<>();
                for (Preset<R> p : presets) {
                    JMenuItem item = new JMenuItem(ChooserPopup.clip(p.name(), 80));
                    item.setToolTipText(Tooltips.text(p.name()));
                    item.addActionListener(a -> addPreset(p));
                    items.add(new MenuGroup.Entry(MenuGroup.CREATE, item));
                }
                MenuGroup.popup(items).show(presetButton, 0, presetButton.getHeight());
            });
            bottom.add(presetButton);
        }
        add(bottom);
        revalidate();
        repaint();
    }

    private void addPreset(Preset<R> preset) {
        List<List<R>> next = groups;
        for (List<R> g : ConditionGrouping.parse(preset.rows().get(), group, loneGroup)) {
            next = ConditionGrouping.addGroup(next, g);
        }
        apply(next, true);
    }

    private JComponent card(int gi) {
        List<R> rows = groups.get(gi);
        JPanel card = row(null);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(BorderFactory.createCompoundBorder(new CardBorder(), BorderFactory.createEmptyBorder(4, 8, 4, 6)));

        JPanel header = row(new BorderLayout());
        JLabel title = new JLabel("Group " + (gi + 1));
        ThemeChanges.foreground(title, KitColors::muted);
        Font f = UIManager.getFont("Label.font");
        if (f != null) title.setFont(f.deriveFont(Math.max(10f, f.getSize2D() - 1f)));
        header.add(title, BorderLayout.WEST);
        Flat more = Flat.icon("⋯", "Group actions");
        more.addActionListener(e -> groupMenu(gi).show(more, 0, more.getHeight()));
        header.add(more, BorderLayout.EAST);
        card.add(header);

        for (int ri = 0; ri < rows.size(); ri++) {
            final int rowIndex = ri;
            JPanel line = row(new BorderLayout(6, 0));
            line.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
            JLabel and = new JLabel(ri == 0 ? "" : "AND", SwingConstants.LEFT);
            ThemeChanges.foreground(and, KitColors::muted);
            if (f != null) and.setFont(f.deriveFont(Font.BOLD, Math.max(9f, f.getSize2D() - 2f)));
            and.setPreferredSize(new Dimension(34, and.getPreferredSize().height));
            line.add(and, BorderLayout.WEST);
            line.add(editors.create(rows.get(ri), edited ->
                    apply(ConditionGrouping.replaceRow(groups, gi, rowIndex, edited), false)), BorderLayout.CENTER);
            Flat remove = Flat.icon("✕", "Remove this condition");
            remove.addActionListener(e -> apply(ConditionGrouping.removeRow(groups, gi, rowIndex), true));
            line.add(remove, BorderLayout.EAST);
            card.add(line);
        }

        Flat addRow = Flat.link("+ AND condition");
        addRow.setToolTipText("Add a condition that must also match in this group");
        addRow.addActionListener(e -> apply(ConditionGrouping.addRow(groups, gi, blank.get()), true));
        JPanel addLine = row(new FlowLayout(FlowLayout.LEFT, 34, 0));
        addLine.add(addRow);
        card.add(addLine);
        return card;
    }

    private JPopupMenu groupMenu(int gi) {
        List<MenuGroup.Entry> items = new ArrayList<>();
        items.add(entry(MenuGroup.CREATE, "Duplicate group", gi >= 0,
                () -> apply(ConditionGrouping.duplicateGroup(groups, gi), true)));
        items.add(entry(MenuGroup.EDIT, "Move up", gi > 0, () -> apply(ConditionGrouping.moveGroup(groups, gi, -1), true)));
        items.add(entry(MenuGroup.EDIT, "Move down", gi < groups.size() - 1,
                () -> apply(ConditionGrouping.moveGroup(groups, gi, 1), true)));
        items.add(entry(MenuGroup.DELETE, "Delete group", true, () -> apply(ConditionGrouping.removeGroup(groups, gi), true)));
        return MenuGroup.popup(items);
    }

    private static MenuGroup.Entry entry(MenuGroup menuGroup, String label, boolean enabled, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.setEnabled(enabled);
        item.addActionListener(e -> action.run());
        return new MenuGroup.Entry(menuGroup, item);
    }

    private JComponent orSeparator() {
        JLabel or = new JLabel("OR", SwingConstants.CENTER);
        ThemeChanges.foreground(or, KitColors::muted);
        Font f = UIManager.getFont("Label.font");
        if (f != null) or.setFont(f.deriveFont(Font.BOLD, Math.max(9f, f.getSize2D() - 2f)));
        or.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));
        or.setAlignmentX(LEFT_ALIGNMENT);
        or.setMaximumSize(new Dimension(Integer.MAX_VALUE, or.getPreferredSize().height));
        return or;
    }

    private static <C extends JComponent> C left(C c) {
        c.setAlignmentX(LEFT_ALIGNMENT);
        c.setMaximumSize(new Dimension(Integer.MAX_VALUE, c.getPreferredSize().height));
        return c;
    }

    /** A transparent full-width line whose height follows its content (editors may wrap and grow). */
    private static JPanel row(LayoutManager layout) {
        JPanel p = new JPanel(layout) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        p.setOpaque(false);
        p.setAlignmentX(LEFT_ALIGNMENT);
        return p;
    }

    // ── Scrollable: fill the viewport width, scroll vertically ──────────────

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
        return 16;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
        return Math.max(16, visibleRect.height - 32);
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return false;
    }

    /** Rounded theme-coloured card outline with the window background. */
    private static final class CardBorder extends AbstractBorder {
        @Override
        public Insets getBorderInsets(Component c, Insets insets) {
            insets.set(2, 2, 2, 2);
            return insets;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(KitColors.window());
            g2.fillRoundRect(x, y, w - 1, h - 1, 10, 10);
            g2.setColor(KitColors.line());
            g2.drawRoundRect(x, y, w - 1, h - 1, 10, 10);
            g2.dispose();
        }
    }

    /** Flat 24 px icon/link button painted here (hover fill, focus ring) so Burp theming cannot restyle it. */
    static final class Flat extends JButton {
        private final boolean link;

        private Flat(String text, boolean link) {
            super(text);
            this.link = link;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setOpaque(false);
            setMargin(link ? new Insets(2, 6, 2, 6) : new Insets(0, 0, 0, 0));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        static Flat icon(String glyph, String tooltip) {
            Flat b = new Flat(glyph, false);
            b.setToolTipText(Tooltips.text(tooltip));
            b.getAccessibleContext().setAccessibleName(tooltip);
            return b;
        }

        static Flat link(String text) {
            return new Flat(text, true);
        }

        @Override
        public Color getForeground() {
            if (!isEnabled()) return KitColors.muted();
            return link ? KitColors.selectionBar() : KitColors.text();
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            return link ? new Dimension(d.width, Math.max(24, d.height)) : new Dimension(Math.max(24, d.width), 24);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (isEnabled() && (getModel().isRollover() || getModel().isPressed())) {
                g2.setColor(getModel().isPressed() ? KitColors.selection() : KitColors.bar());
                g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 6, 6);
            }
            if (hasFocus()) {
                g2.setColor(KitColors.focus());
                g2.setStroke(new BasicStroke(1.5f));
                g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 6, 6);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }
}
