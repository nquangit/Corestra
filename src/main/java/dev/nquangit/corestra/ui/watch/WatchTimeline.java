package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import java.awt.BasicStroke;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;

/**
 * Painted Watch console timeline: one dot per observation, coloured by {@link WatchCompare#state}, oldest left.
 * Click selects; Ctrl+click (or Space on the selected dot) toggles a pick for "pick 2"; Left/Right move the
 * selection. When the dots do not fit, the newest ones are shown and the rest summarised as "+N earlier".
 */
final class WatchTimeline extends JComponent {
    private static final int GAP = 18;
    private static final int RADIUS = 5;
    private static final int PAD = 14;

    private List<WatchResultHistory.Entry> points = List.of();
    private List<WatchResultHistory.Entry> picks = List.of();
    private long selectedSeq = -1;
    private Consumer<WatchResultHistory.Entry> onSelect = e -> { };
    private Consumer<WatchResultHistory.Entry> onPick = e -> { };

    WatchTimeline() {
        setFocusable(true);
        setOpaque(false);
        setToolTipText("");
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                requestFocusInWindow();
                WatchResultHistory.Entry hit = at(event.getX());
                if (hit == null) return;
                if (event.isControlDown() || event.isMetaDown()) onPick.accept(hit);
                else select(hit);
            }
        });
        addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent e) { repaint(); }
            @Override public void focusLost(FocusEvent e) { repaint(); }
        });
        bindKey("LEFT", "watchTimelinePrev", () -> step(-1));
        bindKey("RIGHT", "watchTimelineNext", () -> step(1));
        bindKey("SPACE", "watchTimelinePick", () -> {
            WatchResultHistory.Entry selected = selected();
            if (selected != null) onPick.accept(selected);
        });
    }

    @Override
    public javax.accessibility.AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) {
            accessibleContext = new AccessibleJComponent() {
                @Override public String getAccessibleName() { return "Watch observation timeline"; }
                @Override public String getAccessibleDescription() {
                    WatchResultHistory.Entry selected = selected();
                    return points.size() + " observations" + (selected == null ? "" : ", selected " + describe(selected));
                }
                @Override public javax.accessibility.AccessibleRole getAccessibleRole() { return javax.accessibility.AccessibleRole.LIST; }
            };
        }
        return accessibleContext;
    }

    void setOnSelect(Consumer<WatchResultHistory.Entry> listener) { onSelect = listener; }

    void setOnPick(Consumer<WatchResultHistory.Entry> listener) { onPick = listener; }

    /** Replaces the points (oldest first), the picks and the selected point (-1 = none). */
    void setPoints(List<WatchResultHistory.Entry> points, List<WatchResultHistory.Entry> picks, long selectedSeq) {
        this.points = List.copyOf(points);
        this.picks = picks.stream().sorted(java.util.Comparator.comparingLong(WatchResultHistory.Entry::seq)).toList(); // A = older
        this.selectedSeq = selectedSeq;
        repaint();
    }

    WatchResultHistory.Entry selected() {
        int index = WatchCompare.indexOf(points, selectedSeq);
        return index < 0 ? null : points.get(index);
    }

    private void select(WatchResultHistory.Entry entry) {
        selectedSeq = entry.seq();
        repaint();
        onSelect.accept(entry);
    }

    private void step(int delta) {
        if (points.isEmpty()) return;
        int index = WatchCompare.indexOf(points, selectedSeq);
        int next = index < 0 ? points.size() - 1 : Math.max(0, Math.min(points.size() - 1, index + delta));
        select(points.get(next));
    }

    private void bindKey(String key, String name, Runnable action) {
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key), name);
        getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { action.run(); }
        });
    }

    /** Index of the first visible point (older ones are summarised). */
    private int firstVisible() {
        int fit = Math.max(1, (getWidth() - 2 * PAD - 70) / GAP + 1);
        return Math.max(0, points.size() - fit);
    }

    private int x(int index, int first) {
        int shown = points.size() - first;
        int offset = first > 0 ? 70 : 0;
        int span = getWidth() - 2 * PAD - offset;
        int gap = shown <= 1 ? 0 : Math.min(GAP * 3, span / (shown - 1));
        return PAD + offset + (index - first) * gap;
    }

    private WatchResultHistory.Entry at(int mouseX) {
        int first = firstVisible();
        for (int i = first; i < points.size(); i++) if (Math.abs(x(i, first) - mouseX) <= RADIUS + 3) return points.get(i);
        return null;
    }

    @Override
    public String getToolTipText(MouseEvent event) {
        WatchResultHistory.Entry hit = at(event.getX());
        return hit == null ? null : describe(hit);
    }

    private static String describe(WatchResultHistory.Entry point) {
        return WatchResultHistory.time(point.receivedAtMillis()) + " · " + point.source() + " · "
                + WatchCompare.state(point).name().toLowerCase(java.util.Locale.ROOT);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(320, 40);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int y = getHeight() / 2;
            g.setColor(UiPalette.line());
            g.fillRect(PAD, y, Math.max(0, getWidth() - 2 * PAD), 1);
            if (points.isEmpty()) {
                g.setColor(UiPalette.muted());
                g.drawString("No observations yet", PAD + 6, y - 6);
                return;
            }
            int first = firstVisible();
            if (first > 0) {
                g.setColor(UiPalette.muted());
                g.drawString("+" + first + " earlier", PAD, y - 6);
            }
            for (int i = first; i < points.size(); i++) {
                WatchResultHistory.Entry point = points.get(i);
                int cx = x(i, first);
                g.setColor(color(WatchCompare.state(point)));
                g.fillOval(cx - RADIUS, y - RADIUS, RADIUS * 2, RADIUS * 2);
                int pick = WatchCompare.indexOf(picks, point.seq());
                if (point.seq() == selectedSeq || pick >= 0) {
                    g.setStroke(new BasicStroke(point.seq() == selectedSeq ? 2f : 1.4f));
                    g.setColor(point.seq() == selectedSeq ? UiPalette.accent() : UiPalette.text());
                    g.drawOval(cx - RADIUS - 3, y - RADIUS - 3, RADIUS * 2 + 6, RADIUS * 2 + 6);
                }
                if (pick >= 0) {
                    g.setColor(UiPalette.text());
                    g.drawString(pick == 0 ? "A" : "B", cx - 3, y - RADIUS - 6);
                }
            }
            if (isFocusOwner()) dev.nquangit.corestra.ui.component.FocusRing.paint(g, 0, 0, getWidth(), getHeight(), 0);
        } finally {
            g.dispose();
        }
    }

    static java.awt.Color color(WatchCompare.State state) {
        return switch (state) {
            case BASELINE -> UiPalette.Tone.INFO.foreground();
            case CHANGED -> UiPalette.Tone.WARN.foreground();
            case SAME -> UiPalette.Tone.MUTED.foreground();
            case FAILED -> UiPalette.Tone.BAD.foreground();
        };
    }
}
