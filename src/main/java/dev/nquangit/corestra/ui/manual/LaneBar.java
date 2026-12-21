package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.manual.ManualLane;
import dev.nquangit.corestra.manual.ManualRunProgress;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Toolbar chips, one per actor lane, always on one line: when they do not fit, chips first drop their session text
 * (still in the tooltip), then the chips that still do not fit move to a "+N ▾" menu; the selected chip always stays
 * visible. Click selects, double-click or Enter edits, × or Delete removes (asks first), right-click for more; ＋ adds a lane.
 */
final class LaneBar extends JPanel {
    /** What the bar asks the workspace to do; the workspace calls {@link #setLanes} back after any change. */
    interface Actions {
        void select(String laneId);
        void edit(String laneId);
        void duplicate(String laneId);
        void reset(String laneId);
        void remove(String laneId);
        void add();
    }

    /** Fixed lane palette (light, dark); avoids the green/red/amber used for run states. */
    private static final int[][] PALETTE = {
            {0x2563EB, 0x60A5FA}, {0xD97706, 0xFBBF24}, {0x7C3AED, 0xA78BFA}, {0x0D9488, 0x2DD4BF},
            {0xDB2777, 0xF472B6}, {0x92400E, 0xD6A06B}, {0x475569, 0x94A3B8}, {0x4D7C0F, 0xA3E635}};
    static final int NAME_WIDTH = 120, SESSION_WIDTH = 80;

    static Color color(int index) {
        int[] c = PALETTE[Math.floorMod(index, PALETTE.length)];
        return UiTheme.pick(new Color(c[0]), new Color(c[1]));
    }

    private final Actions actions;
    private final JButton add = StyledButton.neutral("＋");
    private final JButton overflow = StyledButton.neutral("");
    private final JSeparator separator = new JSeparator(SwingConstants.VERTICAL);
    private final List<Chip> chips = new ArrayList<>();
    private List<ManualLane> rendered = List.of();
    private List<String> renderedText = List.of();
    private boolean editable = true;
    private int count;
    private Map<String, ManualRunProgress> summaries = Map.of();

    /** The ＋ button (anchor of the add menu). */
    JButton addButton() { return add; }

    LaneBar(Actions actions) {
        this.actions = actions;
        setLayout(new OneLine());
        separator.setPreferredSize(new Dimension(2, 20));
        overflow.setName("laneOverflow");
        overflow.setToolTipText("More actors");
        overflow.addActionListener(e -> showOverflow());
        setOpaque(false);
        getAccessibleContext().setAccessibleName("Actors");
        add.setName("laneAdd");
        add.setToolTipText("Add an actor (lane) that runs the same requests with its own profiles and session");
        add.addActionListener(e -> actions.add());
    }

    /**
     * Shows the chips; {@code describe} gives the short session text, {@code tooltip} the long description. Only a
     * selection change keeps the existing chips (so a double-click lands on the chip it started on).
     */
    void setLanes(List<ManualLane> lanes, String selectedId, Function<ManualLane, String> describe, Function<ManualLane, String> tooltip) {
        List<String> text = new ArrayList<>();
        for (ManualLane lane : lanes) { text.add(describe.apply(lane)); text.add(tooltip.apply(lane)); }
        if (lanes.equals(rendered) && text.equals(renderedText)) {
            chips.forEach(chip -> chip.setSelected(chip.lane.id().equals(selectedId)));
            return;
        }
        rendered = List.copyOf(lanes); renderedText = List.copyOf(text);
        removeAll(); chips.clear(); count = lanes.size();
        add(separator);
        for (int i = 0; i < lanes.size(); i++) {
            Chip chip = new Chip(lanes.get(i), color(i), describe.apply(lanes.get(i)), tooltip.apply(lanes.get(i)), lanes.size());
            chip.setSelected(lanes.get(i).id().equals(selectedId));
            chip.setSummary(summaries.get(lanes.get(i).id()));
            chips.add(chip); add(chip);
        }
        add(add);
        add(overflow);
        applyEditable();
        revalidate(); repaint();
    }

    /** Lists the chips that did not fit; picking one selects it, which brings it back onto the bar. */
    private void showOverflow() {
        JPopupMenu popup = new JPopupMenu();
        for (int i = 0; i < chips.size(); i++) {
            Chip chip = chips.get(i);
            if (chip.isVisible()) continue;
            JMenuItem item = new JMenuItem(dev.nquangit.corestra.ui.component.ChooserPopup.clip(chip.lane.name() + " · " + chip.session, 60),
                    new Dot(chip.accent));
            item.setToolTipText(Tooltips.text(chip.getToolTipText()));
            item.setEnabled(editable);
            item.addActionListener(e -> actions.select(chip.lane.id()));
            popup.add(item);
        }
        popup.show(overflow, 0, overflow.getHeight());
    }

    /**
     * Which chips a one-line bar shows. {@code full}/{@code compact} are the chip widths with and without session text;
     * {@code available} is the width left for chips (gaps included per chip), {@code overflowWidth} the "+N" button.
     */
    record Fit(boolean compact, boolean[] visible) {
        int hidden() { int n = 0; for (boolean v : visible) if (!v) n++; return n; }
    }

    static Fit fit(int available, int[] full, int[] compact, int gap, int overflowWidth, int selected) {
        int n = full.length;
        boolean[] all = new boolean[n];
        java.util.Arrays.fill(all, true);
        if (sum(full, gap) <= available) return new Fit(false, all);
        if (sum(compact, gap) <= available) return new Fit(true, all);
        int room = available - overflowWidth - gap, used = 0;
        boolean[] visible = new boolean[n];
        for (int i = 0; i < n && used + compact[i] + gap <= room; i++) { visible[i] = true; used += compact[i] + gap; }
        if (selected >= 0 && selected < n && !visible[selected]) {
            for (int i = n - 1; i >= 0 && used + compact[selected] + gap > room; i--) {
                if (visible[i]) { visible[i] = false; used -= compact[i] + gap; }
            }
            visible[selected] = true; // shown even if it alone is wider than the room
        }
        return new Fit(true, visible);
    }

    private static int sum(int[] widths, int gap) {
        int total = 0;
        for (int w : widths) total += w + gap;
        return total;
    }

    /** Separator, chips, ＋ and the overflow button on one centred line; see {@link #fit}. */
    private final class OneLine implements java.awt.LayoutManager {
        private static final int GAP = 3;

        @Override public void addLayoutComponent(String name, Component comp) { }
        @Override public void removeLayoutComponent(Component comp) { }

        @Override public Dimension preferredLayoutSize(java.awt.Container parent) {
            int width = separator.getPreferredSize().width + add.getPreferredSize().width + 2 * GAP, height = add.getPreferredSize().height;
            for (Chip chip : chips) { width += chip.fullWidth() + GAP; height = Math.max(height, chip.getPreferredSize().height); }
            Insets in = parent.getInsets();
            return new Dimension(width + in.left + in.right, height + 4 + in.top + in.bottom);
        }

        @Override public Dimension minimumLayoutSize(java.awt.Container parent) {
            return new Dimension(0, preferredLayoutSize(parent).height);
        }

        @Override public void layoutContainer(java.awt.Container parent) {
            Insets in = parent.getInsets();
            int height = parent.getHeight() - in.top - in.bottom;
            int[] full = new int[chips.size()], compact = new int[chips.size()];
            int selected = -1;
            for (int i = 0; i < chips.size(); i++) {
                full[i] = chips.get(i).fullWidth(); compact[i] = chips.get(i).compactWidth();
                if (chips.get(i).isSelectedChip()) selected = i;
            }
            int fixed = separator.getPreferredSize().width + add.getPreferredSize().width + 2 * GAP;
            int overflowWidth = overflowWidth("+" + Math.max(1, chips.size()) + " ▾"); // widest label: the fit never depends on it
            Fit fit = fit(parent.getWidth() - in.left - in.right - fixed, full, compact, GAP, overflowWidth, selected);
            int x = in.left;
            x = place(separator, x, in.top, height, separator.getPreferredSize().width);
            for (int i = 0; i < chips.size(); i++) {
                Chip chip = chips.get(i);
                chip.setCompact(fit.compact());
                chip.setVisible(fit.visible()[i]);
                if (fit.visible()[i]) x = place(chip, x, in.top, height, fit.compact() ? compact[i] : full[i]);
            }
            int hidden = fit.hidden();
            overflow.setVisible(hidden > 0);
            if (hidden > 0) {
                String label = "+" + hidden + " ▾";
                if (!label.equals(overflow.getText())) overflow.setText(label); // only on change: setText revalidates
                overflow.setToolTipText(Tooltips.text(hidden + " more actor" + (hidden == 1 ? "" : "s")));
                x = place(overflow, x, in.top, height, overflowWidth(label));
            }
            place(add, x, in.top, height, add.getPreferredSize().width);
        }

        /** The overflow button's width for {@code label}, measured without changing its text. */
        private int overflowWidth(String label) {
            java.awt.FontMetrics fm = overflow.getFontMetrics(overflow.getFont());
            String current = overflow.getText() == null ? "" : overflow.getText();
            return overflow.getPreferredSize().width - fm.stringWidth(current) + fm.stringWidth(label);
        }

        private int place(Component c, int x, int top, int height, int width) {
            int h = Math.min(height, c.getPreferredSize().height);
            c.setBounds(x, top + (height - h) / 2, width, h);
            return x + width + GAP;
        }
    }

    /** Last-run summary per lane id (absent = hidden); updates the chips in place. */
    void setSummaries(Map<String, ManualRunProgress> byLane) {
        summaries = Map.copyOf(byLane);
        chips.forEach(chip -> chip.setSummary(summaries.get(chip.lane.id())));
    }

    /** Locks every chip control during a run. */
    void setEditable(boolean value) { editable = value; applyEditable(); }

    private void applyEditable() {
        chips.forEach(chip -> chip.setEnabledState(editable));
        add.setEnabled(editable && count > 0 && count < ManualLane.MAX_LANES);
    }

    private static JMenuItem item(String label, boolean enabled, Runnable action) {
        JMenuItem item = new JMenuItem(label); item.setEnabled(enabled); item.addActionListener(e -> action.run()); return item;
    }

    /**
     * One actor: colour dot, name (ellipsis), muted session label, last-run summary and ×, in a rounded border tinted by the
     * actor colour. The selected chip keeps the same colours and gets a bold name plus an orange bar along its bottom edge
     * (like a selected Burp tab), the same while focused or locked during a run.
     */
    final class Chip extends JPanel {
        final ManualLane lane;
        final Color accent;
        final String session;
        private boolean compact;
        private final JLabel name, sessionLabel;
        // Rounded, softly tinted badge; never opaque, so it blends with the chip tint.
        final JLabel summary = new JLabel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color c = getForeground();
                g2.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 30));
                g2.fillRoundRect(0, 1, getWidth(), getHeight() - 2, getHeight() - 2, getHeight() - 2);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        /** 16x16 remove button; a red-tinted circle on hover. */
        final JButton close = new JButton("×") {
            @Override public Dimension getPreferredSize() { return new Dimension(16, 16); }
            @Override public Dimension getMinimumSize() { return getPreferredSize(); }
            @Override public Dimension getMaximumSize() { return getPreferredSize(); }
            @Override public Color getForeground() {
                return isEnabled() && getModel().isRollover() ? dev.nquangit.corestra.ui.component.UiPalette.Tone.BAD.foreground() : super.getForeground();
            }
            @Override protected void paintComponent(Graphics g) {
                if (isEnabled() && getModel().isRollover()) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(dev.nquangit.corestra.ui.component.UiPalette.Tone.BAD.background());
                    g2.fillOval(0, 0, getWidth() - 1, getHeight() - 1);
                    g2.dispose();
                }
                super.paintComponent(g);
            }
        };
        final JPopupMenu menu = new JPopupMenu();
        private boolean selected;

        Chip(ManualLane lane, Color accent, String session, String description, int laneCount) {
            this.lane = lane; this.accent = accent; this.session = session;
            setName("laneChip");
            setOpaque(false); setFocusable(true);
            setLayout(new BoxLayout(this, BoxLayout.X_AXIS));
            setBorder(BorderFactory.createEmptyBorder(2, 7, 4, laneCount > 1 ? 3 : 8)); // bottom room for the selection bar
            name = capped(lane.name(), new Dot(accent), NAME_WIDTH);
            name.setIconTextGap(5);
            sessionLabel = capped(" · " + session, null, SESSION_WIDTH);
            dev.nquangit.corestra.ui.component.ThemeChanges.foreground(sessionLabel, dev.nquangit.corestra.ui.component.UiPalette::muted);
            sessionLabel.setFont(sessionLabel.getFont().deriveFont(sessionLabel.getFont().getSize2D() - 1f));
            summary.setName("laneSummary"); summary.setOpaque(false); summary.setVisible(false);
            summary.setFont(summary.getFont().deriveFont(Font.BOLD, summary.getFont().getSize2D() - 1f));
            summary.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
            add(name); add(sessionLabel); add(Box.createHorizontalStrut(4)); add(summary);
            String tip = lane.name() + " — " + description + ". Click to select; double-click or Enter to edit; right-click for more.";
            setToolTipText(Tooltips.text(tip)); name.setToolTipText(Tooltips.text(tip)); sessionLabel.setToolTipText(Tooltips.text(tip));
            getAccessibleContext().setAccessibleName("Actor " + lane.name());
            close.setName("laneRemove");
            close.setOpaque(false); close.setContentAreaFilled(false); close.setBorderPainted(false); close.setFocusPainted(false);
            close.setMargin(new Insets(0, 0, 0, 0)); close.setBorder(BorderFactory.createEmptyBorder()); close.setRolloverEnabled(true);
            close.setHorizontalAlignment(SwingConstants.CENTER); close.setAlignmentY(CENTER_ALIGNMENT);
            close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            close.setToolTipText(Tooltips.text("Remove " + lane.name() + " (asks first)"));
            close.getAccessibleContext().setAccessibleName("Remove actor " + lane.name());
            close.addActionListener(e -> { if (editable) actions.remove(lane.id()); });
            close.setVisible(laneCount > 1);
            if (laneCount > 1) add(Box.createHorizontalStrut(3));
            add(close);

            JMenuItem edit = item("Edit actor…", true, () -> actions.edit(lane.id()));
            edit.setFont(edit.getFont().deriveFont(Font.BOLD));
            menu.add(edit);
            menu.add(item("Duplicate actor", laneCount < ManualLane.MAX_LANES, () -> actions.duplicate(lane.id())));
            menu.add(item("Reset this actor", true, () -> actions.reset(lane.id())));
            menu.addSeparator();
            menu.add(item("Remove actor…", laneCount > 1, () -> actions.remove(lane.id())));
            MouseAdapter mouse = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) { popup(e); }
                @Override public void mouseReleased(MouseEvent e) { popup(e); }
                @Override public void mouseClicked(MouseEvent e) {
                    if (!editable || !SwingUtilities.isLeftMouseButton(e)) return;
                    requestFocusInWindow();
                    if (e.getClickCount() >= 2) actions.edit(lane.id()); else actions.select(lane.id());
                }
                private void popup(MouseEvent e) {
                    if (editable && e.isPopupTrigger()) menu.show(e.getComponent(), e.getX(), e.getY());
                }
            };
            for (Component c : List.of(this, name, sessionLabel, summary)) c.addMouseListener(mouse);
            bind(KeyEvent.VK_ENTER, "laneEdit", () -> actions.edit(lane.id()));
            bind(KeyEvent.VK_DELETE, "laneRemove", () -> { if (count > 1) actions.remove(lane.id()); });
        }

        private void bind(int key, String name, Runnable action) {
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name);
            getActionMap().put(name, new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) { if (editable) action.run(); }
            });
        }

        /** Width with the session text, and without it (compact). */
        int fullWidth() { return getPreferredSize().width + (compact ? sessionLabel.getPreferredSize().width : 0); }
        int compactWidth() { return getPreferredSize().width - (compact ? 0 : sessionLabel.getPreferredSize().width); }

        /** Hides the session text (it stays in the tooltip) when the bar is short of room. */
        void setCompact(boolean value) {
            if (compact == value) return;
            compact = value;
            sessionLabel.setVisible(!value);
        }

        void setSelected(boolean value) {
            selected = value;
            name.setFont(name.getFont().deriveFont(value ? Font.BOLD : Font.PLAIN));
            getAccessibleContext().setAccessibleDescription(value ? "selected" : null);
            revalidate(); repaint();
        }
        boolean isSelectedChip() { return selected; }

        /** "3✓ 1✗" style badge, red when a request failed, green when all done, amber while running; hidden without a run. */
        void setSummary(ManualRunProgress progress) {
            summary.setVisible(progress != null);
            if (progress == null) return;
            var state = progress.overall();
            summary.setText(progress.shortSummary());
            summary.setToolTipText(Tooltips.text(lane.name() + " · last run: " + progress.summary()));
            summary.setForeground(switch (state) {
                case FAILED -> dev.nquangit.corestra.ui.component.UiPalette.Tone.BAD.foreground();
                case COMPLETED -> dev.nquangit.corestra.ui.component.UiPalette.Tone.OK.foreground();
                case RUNNING -> dev.nquangit.corestra.ui.component.UiPalette.Tone.WARN.foreground();
                default -> dev.nquangit.corestra.ui.component.UiPalette.Tone.MUTED.foreground();
            });
            revalidate(); repaint();
        }

        void setEnabledState(boolean value) {
            setEnabled(value); close.setEnabled(value);
            for (Component c : getComponents()) c.setEnabled(value);
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int r = accent.getRed(), gr = accent.getGreen(), b = accent.getBlue();
            g2.setColor(new Color(r, gr, b, 18));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
            g2.setColor(new Color(r, gr, b, 110));
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 10, 10);
            if (selected) { g2.setColor(SELECTED_BAR); g2.fillRoundRect(5, getHeight() - 4, getWidth() - 10, 3, 3, 3); g2.setColor(new Color(r, gr, b, 110)); }
            if (isFocusOwner()) { g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f, new float[]{2f}, 0f)); g2.drawRoundRect(2, 2, getWidth() - 5, getHeight() - 8, 8, 8); }
            g2.dispose();
        }
    }

    /** Burp-style orange selection bar; not red, which means "failed" elsewhere in Manual Testing. */
    static final Color SELECTED_BAR = new Color(0xFF6633);

    /** Caps a label's width; Swing then elides the text with "…". */
    private static JLabel capped(String text, Icon icon, int width) {
        return new JLabel(text, icon, SwingConstants.LEFT) {
            @Override public Dimension getPreferredSize() { Dimension d = super.getPreferredSize(); d.width = Math.min(d.width, width); return d; }
            @Override public Dimension getMaximumSize() { return getPreferredSize(); }
        };
    }

    /** Lane color dot used on chips and the response lane switch. */
    static final class Dot implements Icon {
        private final Color color;
        Dot(Color color) { this.color = color; }
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color); g2.fillOval(x, y, 9, 9); g2.dispose();
        }
        @Override public int getIconWidth() { return 9; }
        @Override public int getIconHeight() { return 9; }
    }
}
