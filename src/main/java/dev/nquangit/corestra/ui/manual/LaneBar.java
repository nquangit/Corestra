package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.manual.ManualLane;
import dev.nquangit.corestra.manual.ManualRunProgress;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.WrapLayout;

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
 * Toolbar chips, one per actor lane, wrapping onto a second line when they do not fit: click selects, double-click or
 * Enter edits, × or Delete removes (asks first), right-click for more; ＋ adds a lane.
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
    private final List<Chip> chips = new ArrayList<>();
    private List<ManualLane> rendered = List.of();
    private List<String> renderedText = List.of();
    private boolean editable = true;
    private int count;
    private Map<String, ManualRunProgress> summaries = Map.of();

    LaneBar(Actions actions) {
        super(new WrapLayout(FlowLayout.LEFT, 3, 2));
        this.actions = actions;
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
        JSeparator separator = new JSeparator(SwingConstants.VERTICAL);
        separator.setPreferredSize(new Dimension(2, 20));
        add(separator);
        for (int i = 0; i < lanes.size(); i++) {
            Chip chip = new Chip(lanes.get(i), color(i), describe.apply(lanes.get(i)), tooltip.apply(lanes.get(i)), lanes.size());
            chip.setSelected(lanes.get(i).id().equals(selectedId));
            chip.setSummary(summaries.get(lanes.get(i).id()));
            chips.add(chip); add(chip);
        }
        add(add);
        applyEditable();
        revalidate(); repaint();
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
     * actor colour. The selected chip is filled with the actor colour (contrasting text) so the active actor stands out.
     */
    final class Chip extends JPanel {
        final ManualLane lane;
        private final Color accent;
        private final JLabel name, sessionLabel;
        final JLabel summary = new JLabel();
        final JButton close = new JButton("×");
        final JPopupMenu menu = new JPopupMenu();
        private boolean selected;

        Chip(ManualLane lane, Color accent, String session, String description, int laneCount) {
            this.lane = lane; this.accent = accent;
            setName("laneChip");
            setOpaque(false); setFocusable(true);
            setLayout(new BoxLayout(this, BoxLayout.X_AXIS));
            setBorder(BorderFactory.createEmptyBorder(2, 7, 2, laneCount > 1 ? 3 : 8));
            name = capped(lane.name(), new Dot(accent), NAME_WIDTH);
            name.setIconTextGap(5);
            sessionLabel = capped(" · " + session, null, SESSION_WIDTH);
            sessionLabel.setForeground(UiTheme.pick(new Color(0x6B6B6B), new Color(0x9AA3AD)));
            sessionLabel.setFont(sessionLabel.getFont().deriveFont(sessionLabel.getFont().getSize2D() - 1f));
            summary.setName("laneSummary"); summary.setOpaque(true); summary.setVisible(false);
            summary.setFont(summary.getFont().deriveFont(Font.BOLD, summary.getFont().getSize2D() - 1f));
            summary.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
            add(name); add(sessionLabel); add(Box.createHorizontalStrut(4)); add(summary);
            String tip = lane.name() + " — " + description + ". Click to select; double-click or Enter to edit; right-click for more.";
            setToolTipText(tip); name.setToolTipText(tip); sessionLabel.setToolTipText(tip);
            getAccessibleContext().setAccessibleName("Actor " + lane.name());
            close.setName("laneRemove");
            close.setOpaque(false); close.setContentAreaFilled(false); close.setBorderPainted(false); close.setFocusPainted(false);
            close.setMargin(new Insets(0, 4, 0, 0));
            close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            close.setToolTipText("Remove " + lane.name() + " (asks first)");
            close.getAccessibleContext().setAccessibleName("Remove actor " + lane.name());
            close.addActionListener(e -> { if (editable) actions.remove(lane.id()); });
            close.setVisible(laneCount > 1);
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

        void setSelected(boolean value) {
            selected = value;
            name.setFont(name.getFont().deriveFont(value ? Font.BOLD : Font.PLAIN));
            Color ink = value ? contrast(accent) : UIManager.getColor("Label.foreground");
            name.setForeground(ink); close.setForeground(ink);
            name.setIcon(new Dot(value ? ink : accent));
            sessionLabel.setForeground(value ? ink : UiTheme.pick(new Color(0x6B6B6B), new Color(0x9AA3AD)));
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
            summary.setToolTipText(lane.name() + " · last run: " + progress.summary());
            summary.setForeground(switch (state) {
                case FAILED -> UiTheme.pick(new Color(0xB32639), new Color(0xFFADB6));
                case COMPLETED -> UiTheme.pick(new Color(0x13733A), new Color(0x7BE0A6));
                case RUNNING -> UiTheme.pick(new Color(0x8A6100), new Color(0xF5CE68));
                default -> UiTheme.pick(new Color(0x5B6778), new Color(0xA6B0BD));
            });
            summary.setBackground(switch (state) {
                case FAILED -> UiTheme.pick(new Color(0xFDE7EA), new Color(0x3D2028));
                case COMPLETED -> UiTheme.pick(new Color(0xE3F5EA), new Color(0x103321));
                case RUNNING -> UiTheme.pick(new Color(0xFFF4D6), new Color(0x3F340F));
                default -> UiTheme.pick(new Color(0xEEF0F3), new Color(0x2B3648));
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
            // Selected: solid actor colour; others: a faint tint, so the active actor is obvious at a glance.
            g2.setColor(selected ? accent : new Color(r, gr, b, 14));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
            g2.setColor(selected ? accent.darker() : new Color(r, gr, b, 110));
            g2.setStroke(new BasicStroke(selected ? 2f : 1f));
            g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 10, 10);
            if (selected) g2.setColor(contrast(accent));
            if (isFocusOwner()) { g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f, new float[]{2f}, 0f)); g2.drawRoundRect(2, 2, getWidth() - 5, getHeight() - 5, 8, 8); }
            g2.dispose();
        }
    }

    /** Black or white, whichever reads better on {@code background}. */
    static Color contrast(Color background) {
        double luminance = (0.299 * background.getRed() + 0.587 * background.getGreen() + 0.114 * background.getBlue()) / 255;
        return luminance > 0.6 ? new Color(0x111827) : Color.WHITE;
    }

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
