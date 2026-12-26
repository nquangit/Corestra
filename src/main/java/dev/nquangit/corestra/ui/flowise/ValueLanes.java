package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.flowise.ValueGraph.Edge;
import dev.nquangit.corestra.ui.flowise.ValueGraph.Origin;
import dev.nquangit.corestra.ui.flowise.highlight.HighlightPalette;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * The gutter left of the step rows: one line per value of the selected step, from the step that gives it and to the steps
 * that read it. Solid = a rule, dashed = a match without a rule, amber ring = nothing in the flow sets it. It repeats what
 * the rule rows say in words, so it takes no focus; a click goes to the other step.
 */
final class ValueLanes extends JComponent {
    /** More readers than this get their number instead of lines. */
    static final int MAX_READERS = 4;
    private static final int WIDTH = 44, NEAR = 5;
    private static final BasicStroke SOLID = new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final BasicStroke DASHED = new BasicStroke(1.8f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[] {5, 4}, 0);

    private record Hit(Rectangle area, Edge edge, String text) { }

    private final Container rows;
    private final IntFunction<String> stepName;
    private final List<Hit> hits = new ArrayList<>();
    private List<Edge> in = List.of(), out = List.of();
    private Map<String, Integer> colours = Map.of();
    private int selected = -1;
    private boolean any;

    /**
     * @param rows the step rows, component index == step index; a hidden row is one the filter left out
     * @param stepName "step 3 · Exchange code"
     * @param go selects a step
     */
    ValueLanes(Container rows, IntFunction<String> stepName, IntConsumer go) {
        this.rows = rows;
        this.stepName = stepName;
        MouseAdapter mouse = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                if (!SwingUtilities.isLeftMouseButton(event)) return;
                Hit hit = at(event.getPoint());
                int other = hit == null ? -1 : other(hit.edge());
                if (other >= 0) go.accept(other);
            }

            @Override public void mouseMoved(MouseEvent event) {
                Hit hit = at(event.getPoint());
                setCursor(Cursor.getPredefinedCursor(hit == null || other(hit.edge()) < 0 ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        setToolTipText(""); // on: the text comes from the line under the pointer
    }

    /**
     * Shows the links of step {@code selected}.
     *
     * @param any whether any step of the flow has a link: without one the gutter takes no room
     * @param in links into the step, matches without a rule included
     * @param out links from the step
     */
    void show(boolean any, int selected, List<Edge> in, List<Edge> out, Map<String, Integer> colours) {
        if (this.any != any) revalidate();
        this.any = any;
        this.selected = selected;
        // Nearest producer = innermost lane and highest port, so no two lines cross.
        this.in = in.stream().sorted(Comparator.comparingInt(Edge::from).reversed()).toList();
        this.out = out;
        this.colours = apart(colours, java.util.stream.Stream.concat(in.stream().filter(edge -> edge.origin() == Origin.STEP), out.stream())
                .map(Edge::variable).distinct().toList());
        repaint();
    }

    /** The colour of a value's line, for its name on the rows it links. */
    Color colour(String variable) { return HighlightPalette.strong(HighlightPalette.index(colours, variable)); }

    static Color amber() { return UiPalette.Tone.WARN.foreground(); }

    /** Colours for the values on screen: no two alike while one is free, a value keeps its usual one when it can. */
    static Map<String, Integer> apart(Map<String, Integer> usual, List<String> shown) {
        List<Integer> free = new ArrayList<>(List.of(1, 3, 4, 0, 6, 2, 5, 7)); // hues close to a state colour come last
        Map<String, Integer> slots = new LinkedHashMap<>(usual);
        for (String variable : shown) {
            Integer own = usual.get(variable);
            Integer slot = own != null && free.contains(own) && free.indexOf(own) < free.size() - 4 ? own : free.isEmpty() ? own : free.getFirst();
            if (slot == null) continue;
            free.remove(slot);
            slots.put(variable, slot);
        }
        return slots;
    }

    @Override public Dimension getPreferredSize() { return new Dimension(any ? WIDTH : 0, rows.getPreferredSize().height); }

    @Override public String getToolTipText(MouseEvent event) {
        Hit hit = at(event.getPoint());
        return hit == null ? null : Tooltips.text(hit.text());
    }

    private Hit at(Point point) { return hits.stream().filter(hit -> hit.area().contains(point)).findFirst().orElse(null); }

    private int other(Edge edge) { return edge.from() == selected ? edge.to() : edge.from(); }

    /** The row's middle, or null when the filter hides it. */
    private Double centre(int step) {
        if (step < 0 || step >= rows.getComponentCount() || !rows.getComponent(step).isVisible()) return null;
        return rows.getComponent(step).getBounds().getCenterY();
    }

    @Override protected void paintComponent(Graphics graphics) {
        graphics.setColor(rows.getBackground());
        graphics.fillRect(0, 0, getWidth(), getHeight());
        hits.clear();
        Double middle = centre(selected);
        if (middle == null) return;
        Component own = rows.getComponent(selected);
        Rectangle view = getVisibleRect();
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        // Values that arrive use the upper half of the row, values that leave the lower half.
        double top = own.getY() + 6, half = (own.getHeight() - 12) / (out.isEmpty() ? 1.0 : 2.0);
        for (int i = 0; i < in.size(); i++) paintIn(g, in.get(i), laneX(i, in.size()), top + half * (i + 0.5) / in.size(), view);
        Map<String, List<Edge>> byVariable = new LinkedHashMap<>();
        out.forEach(edge -> byVariable.computeIfAbsent(edge.variable(), key -> new ArrayList<>()).add(edge));
        double bottom = own.getY() + own.getHeight() - 6;
        half = in.isEmpty() ? own.getHeight() - 12 : half;
        int lane = 0;
        for (List<Edge> readers : byVariable.values()) {
            paintOut(g, readers, laneX(lane, byVariable.size()), bottom - half * (lane + 0.5) / byVariable.size(), view);
            lane++;
        }
        g.dispose();
    }

    private static double laneX(int lane, int lanes) { return WIDTH - 14 - lane * Math.min(9.0, 26.0 / Math.max(1, lanes - 1)); }

    private void paintIn(Graphics2D g, Edge edge, double x, double port, Rectangle view) {
        g.setStroke(SOLID);
        if (edge.origin() != Origin.STEP) {
            g.setColor(edge.origin() == Origin.NOWHERE ? amber() : UiPalette.muted());
            g.draw(new Line2D.Double(WIDTH - 12, port, WIDTH - 6, port));
            arrow(g, WIDTH - 1, port, 1, 0);
            Ellipse2D end = new Ellipse2D.Double(WIDTH - 19, port - 3.5, 7, 7);
            if (edge.origin() == Origin.NOWHERE) g.draw(end); else g.fill(end);
            hit(new Rectangle(WIDTH - 22, (int) port - NEAR, 22, 2 * NEAR), edge);
            return;
        }
        Double from = centre(edge.from());
        boolean cut = from == null || from < view.y;
        double start = from == null ? port - 16 : cut ? view.y + 8 : from;
        if (start > port - 8) start = port - 8;
        g.setColor(colour(edge.variable()));
        Path2D path = new Path2D.Double();
        if (cut) path.moveTo(x, start);
        else {
            path.moveTo(WIDTH, start);
            path.lineTo(x + 4, start);
            path.quadTo(x, start, x, start + 4);
        }
        path.lineTo(x, port - 4);
        path.quadTo(x, port, x + 4, port);
        path.lineTo(WIDTH - 6, port);
        if (edge.guess()) g.setStroke(DASHED);
        g.draw(path);
        g.setStroke(SOLID);
        arrow(g, WIDTH - 1, port, 1, 0);
        if (cut) arrow(g, x, start - 6, 0, -1); else g.fill(new Ellipse2D.Double(WIDTH - 8, start - 3, 6, 6));
        hit(new Rectangle((int) x - NEAR, (int) start - NEAR, 2 * NEAR, (int) (port - start) + 2 * NEAR), edge);
        hit(new Rectangle((int) x, (int) port - 3, WIDTH - (int) x, 6), edge);
    }

    private void paintOut(Graphics2D g, List<Edge> readers, double x, double port, Rectangle view) {
        Edge first = readers.getFirst();
        g.setColor(colour(first.variable()));
        g.setStroke(SOLID);
        g.fill(new Ellipse2D.Double(WIDTH - 8, port - 3, 6, 6));
        if (readers.size() > MAX_READERS) {
            g.setFont(getFont().deriveFont(11f));
            FontMetrics metrics = g.getFontMetrics();
            String count = "→" + readers.size();
            int width = metrics.stringWidth(count);
            g.drawString(count, WIDTH - 11 - width, (float) port + (metrics.getAscent() - metrics.getDescent()) / 2f);
            hits.add(new Hit(new Rectangle(WIDTH - 12 - width, (int) port - 8, width + 12, 16), first, first.variable() + ": used by "
                    + readers.size() + " steps, the first is " + stepName.apply(first.to())));
            return;
        }
        double end = port;
        // Readers the filter hides are left out; with no other, an arrow says that there are some.
        List<Edge> shown = readers.stream().filter(reader -> centre(reader.to()) != null).toList();
        for (Edge reader : shown.isEmpty() ? readers.subList(0, 1) : shown) {
            Double at = centre(reader.to());
            boolean cut = at == null || at > view.y + view.height;
            double to = at == null ? end + 14 : cut ? view.y + view.height - 8 : at;
            if (to < port + 8) to = port + 8;
            if (cut) arrow(g, x, to + 6, 0, 1);
            else {
                g.draw(new Line2D.Double(x, to, WIDTH - 6, to));
                arrow(g, WIDTH - 1, to, 1, 0);
            }
            hit(new Rectangle((int) x - NEAR, (int) end, 2 * NEAR, (int) (to - end) + NEAR), reader);
            if (!cut) hit(new Rectangle((int) x, (int) to - NEAR, WIDTH - (int) x, 2 * NEAR), reader);
            end = Math.max(end, to);
            if (cut) break; // the rest is below too
        }
        g.draw(new Line2D.Double(WIDTH - 6, port, x, port));
        g.draw(new Line2D.Double(x, port, x, end));
    }

    private void hit(Rectangle area, Edge edge) {
        String text = switch (edge.origin()) {
            case STEP -> edge.variable() + ": from " + stepName.apply(edge.from()) + ", to " + edge.where() + " of " + stepName.apply(edge.to())
                    + (edge.guess() ? "\nNo rule yet: " + (edge.confidence() == dev.nquangit.corestra.intel.SuggestionConfidence.HIGH ? "strong" : "likely")
                    + " match of the saved messages. Suggest adds the rule." : "");
            case DEFAULT -> edge.variable() + ": default variable of this flow";
            case OUTSIDE -> edge.variable() + ": from the session or the run";
            case NOWHERE -> edge.variable() + ": not set in this flow";
        };
        hits.add(new Hit(area, edge, text));
    }

    private static void arrow(Graphics2D g, double x, double y, int dx, int dy) {
        Path2D head = new Path2D.Double();
        head.moveTo(x, y);
        head.lineTo(x - dx * 6 - dy * 3.5, y - dy * 6 - dx * 3.5);
        head.lineTo(x - dx * 6 + dy * 3.5, y - dy * 6 + dx * 3.5);
        head.closePath();
        g.fill(head);
    }
}
