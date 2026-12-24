package dev.nquangit.corestra.ui.watch;

import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;
import dev.nquangit.corestra.ui.component.WrapLayout;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.Scrollable;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Watch Board: one row per enabled watch (header cell + one painted tile per observation, wrapping). Clicking a row
 * header expands the shared detail component (Console · History) under it. Never sends anything by itself: Check now
 * and auto refresh go through {@link Actions}.
 */
final class WatchBoard extends JPanel implements Scrollable {
    /** What the board asks its owner to do (EDT). */
    interface Actions {
        /** Makes {@code watchId} the watch the detail shows; false when the user kept another one (unsaved edits). */
        boolean focus(String watchId);

        /** Runs the console's Check now for the focused watch. */
        void checkNow(String watchId);

        /** Polls the watch every {@code millis} (0 = off); only one watch polls at a time. */
        void autoRefresh(String watchId, long millis);

        /** Current polling interval of the watch, 0 when it does not poll. */
        long autoRefresh(String watchId);
    }

    static final int TILE_WIDTH = 156;
    static final int TILE_HEIGHT_BASE = 58;
    static final int LINE_HEIGHT = 16;
    /** Width of the small per-account sparkline on a line of a multi-account tile. */
    static final int MINI_SPARK = 40;
    /** Widest a tile grows to fit its values; longer text is clipped with … and shown in the tooltip. */
    static final int MAX_TILE_WIDTH = 420;
    static final int FLASH_MILLIS = 1_000;
    private static final long[] REFRESH = {0, 5_000, 30_000, 60_000};

    private final JComponent detail;
    private final Actions actions;
    private final Map<String, Long> seenSeq = new HashMap<>();
    private final Map<String, JPanel> views = new HashMap<>();
    private List<WatchBoardModel.Row> rows = List.of();
    private String expanded;

    private static final String DETAIL_LAF = "corestra.watch.detailLookAndFeel";

    /**
     * The detail is off screen (no parent) until a row opens, so a Burp theme switch in between never reached it
     * (seen in dark mode: a light Console under a dark board). Rebuild its delegates once before it is shown again.
     */
    void refreshDetailLook() {
        Object laf = javax.swing.UIManager.getLookAndFeel();
        if (detail.getClientProperty(DETAIL_LAF) == laf) return;
        detail.putClientProperty(DETAIL_LAF, laf);
        javax.swing.SwingUtilities.updateComponentTreeUI(detail);
    }

    WatchBoard(JComponent detail, Actions actions) {
        this.detail = Objects.requireNonNull(detail);
        detail.putClientProperty(DETAIL_LAF, javax.swing.UIManager.getLookAndFeel());
        this.actions = Objects.requireNonNull(actions);
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
    }

    /**
     * Shows these rows; {@code expandedId} = the row whose detail is open (null = none). Row containers are kept while
     * the order is unchanged, so a live result does not take the focus away from the open detail.
     */
    void setRows(List<WatchBoardModel.Row> rows, String expandedId) {
        boolean sameOrder = rows.stream().map(WatchBoardModel.Row::watchId).toList()
                .equals(this.rows.stream().map(WatchBoardModel.Row::watchId).toList()) && views.size() == rows.size();
        this.rows = List.copyOf(rows);
        this.expanded = expandedId;
        if (rows.isEmpty()) { // watches exist (else the view shows its empty card) but none is enabled
            removeAll();
            views.clear();
            add(muted("No enabled watch: switch Enabled on in Configure › General and Save."));
            revalidate();
            repaint();
            return;
        }
        if (!sameOrder || getComponentCount() != views.size() * 2) {
            removeAll();
            views.clear();
        }
        for (WatchBoardModel.Row row : this.rows) {
            Long seen = seenSeq.put(row.watchId(), row.seq());
            boolean fresh = seen != null && row.seq() != seen;
            JPanel view = views.computeIfAbsent(row.watchId(), id -> {
                JPanel created = rowContainer(id);
                add(created);
                add(Box.createVerticalStrut(4));
                return created;
            });
            fill(view, row, fresh);
        }
        revalidate();
        repaint();
    }

    List<WatchBoardModel.Row> rows() { return rows; }

    String expanded() { return expanded; }

    private JPanel rowContainer(String watchId) {
        JPanel view = new JPanel(new BorderLayout(6, 4)) {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(UiPalette.surface());
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setColor(UiPalette.hairline());
                g.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
            }

            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        view.setName("watchBoardRow");
        view.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        return view;
    }

    private void fill(JPanel view, WatchBoardModel.Row row, boolean fresh) {
        java.awt.Component old = ((BorderLayout) view.getLayout()).getLayoutComponent(BorderLayout.CENTER);
        if (old != null) view.remove(old);
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setOpaque(false);
        top.add(header(row), BorderLayout.WEST);
        JPanel tiles = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 6));
        tiles.setOpaque(false);
        for (WatchBoardModel.Tile tile : row.tiles()) tiles.add(new TileView(tile, fresh && tile.changed()));
        if (row.tiles().isEmpty()) tiles.add(muted("No observations: add one in Configure › Observations."));
        JPanel body = new JPanel(new BorderLayout(0, 2));
        body.setOpaque(false);
        JComponent request = requestStrip(row);
        if (request != null) body.add(request, BorderLayout.NORTH);
        body.add(tiles, BorderLayout.CENTER);
        top.add(body, BorderLayout.CENTER);
        view.add(top, BorderLayout.CENTER);
        boolean open = row.watchId().equals(expanded);
        if (open && detail.getParent() != view) {
            refreshDetailLook();
            view.add(detail, BorderLayout.SOUTH);
        }
        else if (!open && detail.getParent() == view) view.remove(detail);
        MouseAdapter toggle = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1) toggle(row.watchId());
            }
        };
        top.addMouseListener(toggle);
        tiles.addMouseListener(toggle);
        if (request != null) request.addMouseListener(toggle);
        for (java.awt.Component tile : tiles.getComponents()) tile.addMouseListener(toggle);
        top.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        view.revalidate();
    }

    /** The shown request's parameters as chips, and a note when a later read came after it; null when neither. */
    private static JComponent requestStrip(WatchBoardModel.Row row) {
        if (row.params().isEmpty() && row.note().isEmpty()) return null;
        JPanel strip = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 0));
        strip.setName("watchBoardRequest");
        strip.setOpaque(false);
        for (String param : row.params()) {
            StatusPill chip = new StatusPill(param, UiPalette.Tone.INFO);
            chip.setToolTipText(Tooltips.text("Request parameter as sent: " + param));
            strip.add(chip);
        }
        if (!row.note().isEmpty()) {
            JLabel note = muted("· " + row.note() + ": values and changes are from the request");
            strip.add(note);
        }
        return strip;
    }

    void toggle(String watchId) {
        if (watchId.equals(expanded)) {
            setRows(rows, null);
            return;
        }
        if (!actions.focus(watchId)) return;
        setRows(rows, watchId);
    }

    private JComponent header(WatchBoardModel.Row row) {
        JPanel header = new JPanel();
        header.setOpaque(false);
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        JLabel name = new JLabel((row.watchId().equals(expanded) ? "▾ " : "▸ ") + row.name());
        Font font = UIManager.getFont("Label.font");
        if (font != null) name.setFont(font.deriveFont(Font.BOLD));
        name.setAlignmentX(LEFT_ALIGNMENT);
        header.add(name);
        StatusPill pill = new StatusPill(row.status(), row.statusTone());
        pill.setAlignmentX(LEFT_ALIGNMENT);
        pill.setMaximumSize(pill.getPreferredSize());
        header.add(Box.createVerticalStrut(3));
        header.add(pill);
        if (!row.lastRun().isEmpty()) {
            header.add(Box.createVerticalStrut(3));
            header.add(muted(row.lastRun()));
            JLabel trigger = muted(row.trigger());
            trigger.setToolTipText(Tooltips.text(row.trigger()));
            header.add(trigger);
        }
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        buttons.setOpaque(false);
        buttons.setAlignmentX(LEFT_ALIGNMENT);
        StyledButton check = StyledButton.icon("▶", "Check now: probe this watch once and compare with its baseline");
        check.addActionListener(e -> {
            if (actions.focus(row.watchId())) actions.checkNow(row.watchId());
        });
        long every = actions.autoRefresh(row.watchId());
        StyledButton refresh = StyledButton.icon(every == 0 ? "⟳" : "⟳ " + label(every),
                "Auto refresh: probe this watch on a timer (off by default; one watch at a time)");
        refresh.setName("watchBoardRefresh");
        refresh.addActionListener(e -> refreshMenu(row.watchId()).show(refresh, 0, refresh.getHeight()));
        buttons.add(check);
        buttons.add(refresh);
        header.add(Box.createVerticalStrut(3));
        header.add(buttons);
        header.setPreferredSize(new Dimension(170, header.getPreferredSize().height));
        return header;
    }

    JPopupMenu refreshMenu(String watchId) {
        JPopupMenu menu = new JPopupMenu();
        long current = actions.autoRefresh(watchId);
        for (long millis : REFRESH) {
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(millis == 0 ? "Off" : "Every " + label(millis), millis == current);
            item.addActionListener(e -> {
                if (millis == 0 || actions.focus(watchId)) actions.autoRefresh(watchId, millis);
                setRows(rows, expanded);
            });
            menu.add(item);
        }
        return menu;
    }

    private static String label(long millis) {
        return millis >= 60_000 ? millis / 60_000 + " min" : millis / 1000 + " s";
    }

    private static JLabel muted(String text) {
        JLabel label = new JLabel(text) {
            @Override public Color getForeground() { return UiPalette.muted(); }
        };
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }

    // ── Scrollable: rows follow the viewport width so the tiles wrap ──────────

    @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
    @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 24; }
    @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(24, r.height - 24); }
    @Override public boolean getScrollableTracksViewportWidth() { return true; }
    @Override public boolean getScrollableTracksViewportHeight() { return false; }

    /** One observation: name, a line per account, sparkline; border by expectations; WARN flash when it changed. */
    static final class TileView extends JComponent {
        private final WatchBoardModel.Tile tile;
        private boolean flashing;

        TileView(WatchBoardModel.Tile tile, boolean flash) {
            this.tile = tile;
            setName("watchBoardTile");
            Font font = UIManager.getFont("Label.font");
            if (font != null) setFont(font);
            StringBuilder tip = new StringBuilder(tile.name());
            for (WatchBoardModel.Line line : tile.lines()) {
                tip.append('\n').append(line.account().isEmpty() ? "" : line.account() + (line.triggering() ? " (triggering)" : "") + ": ")
                        .append(line.value()).append(line.change().isEmpty() ? "" : "  " + line.change())
                        .append(line.now().isEmpty() ? "" : "  (now " + line.now() + ")");
            }
            setToolTipText(Tooltips.text(tip.toString()));
            if (flash) {
                flashing = true;
                Timer timer = new Timer(FLASH_MILLIS, e -> {
                    flashing = false;
                    repaint();
                });
                timer.setRepeats(false);
                timer.start();
            }
        }

        boolean flashing() { return flashing; }

        @Override public Dimension getPreferredSize() {
            int lines = tile.lines().size();
            int spark = lines > 1 ? MINI_SPARK : 0; // per-line sparklines replace the bottom one
            // Wide enough for the longest line: values are never clipped (6-decimal balances, long names).
            FontMetrics fm = getFontMetrics(getFont());
            int content = fm.stringWidth(tile.name()) + 16;
            for (WatchBoardModel.Line line : tile.lines()) {
                content = Math.max(content, fm.stringWidth(left(line)) + fm.stringWidth(line.change()) + 6 + spark + 22);
            }
            int width = Math.min(MAX_TILE_WIDTH, Math.max(TILE_WIDTH + spark, content));
            return new Dimension(width, lines > 1 ? TILE_HEIGHT_BASE - 14 + LINE_HEIGHT * (lines - 1) : TILE_HEIGHT_BASE);
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g2.setColor(flashing ? Tone.WARN.background() : UiPalette.panel());
            g2.fillRoundRect(0, 0, w - 1, h - 1, 8, 8);
            g2.setColor(UiPalette.line());
            g2.drawRoundRect(0, 0, w - 1, h - 1, 8, 8);
            if (tile.verdict() != null) {
                g2.setColor(tile.verdict().foreground());
                g2.fillRoundRect(0, 0, 4, h - 1, 4, 4);
            }
            FontMetrics fm = g2.getFontMetrics();
            int x = 10, y = 4 + fm.getAscent();
            g2.setFont(getFont().deriveFont(Font.BOLD));
            g2.setColor(UiPalette.text());
            g2.drawString(clip(tile.name(), g2.getFontMetrics(), w - 16), x, y);
            g2.setFont(getFont());
            fm = g2.getFontMetrics();
            boolean perLine = tile.lines().size() > 1; // one account's trend each, never one line standing for all
            for (int i = 0; i < tile.lines().size(); i++) {
                WatchBoardModel.Line line = tile.lines().get(i);
                y += LINE_HEIGHT;
                String change = line.change();
                int changeWidth = change.isEmpty() ? 0 : fm.stringWidth(change) + 6;
                if (perLine) {
                    paintSpark(g2, spark(i), w - 6 - changeWidth - MINI_SPARK, y - fm.getAscent() + 3, MINI_SPARK - 6, fm.getAscent() - 3);
                    changeWidth += MINI_SPARK;
                }
                String left = left(line);
                g2.setColor(UiPalette.text());
                g2.drawString(clip(left, fm, w - 16 - changeWidth), x, y);
                if (!change.isEmpty()) {
                    g2.setColor(line.tone().foreground());
                    g2.drawString(change, w - 6 - fm.stringWidth(change), y);
                }
            }
            if (!perLine) paintSpark(g2, spark(0), x, h - 18, w - 16, 12);
            g2.dispose();
        }

        private static String left(WatchBoardModel.Line line) {
            return (line.triggering() ? "➜ " : "") + (line.account().isEmpty() ? "" : line.account() + " ") + line.value()
                    + (line.now().isEmpty() ? "" : " · now " + line.now());
        }

        private List<BigDecimal> spark(int line) {
            return line < tile.sparks().size() ? tile.sparks().get(line) : List.of();
        }

        private static void paintSpark(Graphics2D g2, List<BigDecimal> points, int x, int y, int width, int height) {
            if (points.size() < 2) return;
            BigDecimal min = points.stream().min(BigDecimal::compareTo).orElseThrow();
            BigDecimal max = points.stream().max(BigDecimal::compareTo).orElseThrow();
            double range = max.subtract(min).doubleValue();
            g2.setColor(UiPalette.accent());
            g2.setStroke(new BasicStroke(1.3f));
            int prevX = 0, prevY = 0;
            for (int i = 0; i < points.size(); i++) {
                int px = x + (int) Math.round((double) i * width / (points.size() - 1));
                double ratio = range == 0 ? 0.5 : points.get(i).subtract(min).divide(max.subtract(min), MathContext.DECIMAL64).doubleValue();
                int py = y + height - (int) Math.round(ratio * height);
                if (i > 0) g2.drawLine(prevX, prevY, px, py);
                prevX = px;
                prevY = py;
            }
        }

        private static String clip(String text, FontMetrics fm, int width) {
            if (fm.stringWidth(text) <= width) return text;
            String dots = "…";
            int end = text.length();
            while (end > 0 && fm.stringWidth(text.substring(0, end) + dots) > width) end--;
            return text.substring(0, end) + dots;
        }
    }
}
