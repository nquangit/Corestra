package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JLayer;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import javax.swing.event.TableModelListener;
import javax.swing.plaf.LayerUI;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.ListModel;
import javax.swing.table.TableModel;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Tables and lists that show one short hint (e.g. "Right-click to add a rule") while they are empty, optionally with
 * up to {@link #MAX_ACTIONS} small buttons under it so a new user sees where to start:
 *
 * <pre>add(EmptyHint.wrap(table, "No injection rules yet.", EmptyHint.action("+ Add rule", this::addRule)));</pre>
 */
public final class EmptyHint {
    /** Most buttons an empty state shows. */
    public static final int MAX_ACTIONS = 3;

    /** Client property set on tables/lists whose own painted hint is replaced by an action empty state. */
    private static final String SUPPRESSED = "corestra.emptyHint.suppressed";

    private EmptyHint() {
    }

    /** An action for {@link #wrap(JTable, String, Action...)}: a button labelled {@code label} that runs {@code run}. */
    public static Action action(String label, Runnable run) {
        Objects.requireNonNull(run, "run");
        return new AbstractAction(Objects.requireNonNull(label, "label")) {
            @Override public void actionPerformed(ActionEvent event) { run.run(); }
        };
    }

    /** Creates a table that shows {@code hint} while it has no rows. */
    public static JTable table(TableModel model, String hint) {
        return table(model, () -> hint);
    }

    /** Like {@link #table(TableModel, String)} with a hint that depends on why the table is empty. */
    public static JTable table(TableModel model, java.util.function.Supplier<String> hint) {
        return new JTable(model) {
            /** Fills the view; once the columns' minimum widths do not fit, it scrolls instead of cutting them. */
            @Override
            public boolean getScrollableTracksViewportWidth() {
                return super.getScrollableTracksViewportWidth()
                        && (getParent() == null || getMinimumSize().width <= getParent().getWidth());
            }

            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (getRowCount() == 0 && getClientProperty(SUPPRESSED) == null) paintHint(this, graphics, hint.get());
            }
        };
    }

    /** Creates a list that shows {@code hint} while it has no items. */
    public static <T> JList<T> list(ListModel<T> model, String hint) {
        return new JList<>(model) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (getModel().getSize() == 0 && getClientProperty(SUPPRESSED) == null) paintHint(this, graphics, hint);
            }
        };
    }

    /** Wraps an existing table in a scroll pane that paints {@code hint} below the header while the table is empty. */
    public static JComponent wrap(JTable table, String hint) {
        return wrap(table, () -> hint);
    }

    /** Like {@link #wrap(JTable, String)} with a hint that depends on why the table is empty. */
    public static JComponent wrap(JTable table, java.util.function.Supplier<String> hint) {
        table.setFillsViewportHeight(true);
        JLayer<JScrollPane> layer = new JLayer<>(new JScrollPane(table), new LayerUI<>() {
            @Override
            public void paint(Graphics graphics, JComponent component) {
                super.paint(graphics, component);
                if (table.getRowCount() > 0) return;
                int header = table.getTableHeader() == null ? 0 : table.getTableHeader().getHeight();
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.translate(0, header);
                    paintHint(table, g, hint.get(), new Rectangle(0, 0, component.getWidth(), component.getHeight()));
                } finally {
                    g.dispose();
                }
            }
        });
        table.getModel().addTableModelListener(event -> layer.repaint());
        return layer;
    }

    /**
     * Wraps {@code table} in a scroll pane that, while the table is empty, shows {@code hint} and one small button per
     * action (at most {@link #MAX_ACTIONS}). Clicks outside the buttons still reach the table (right-click menu).
     */
    public static JComponent wrap(JTable table, String hint, Action... actions) {
        if (actions.length == 0) return wrap(table, hint);
        table.setFillsViewportHeight(true);
        table.putClientProperty(SUPPRESSED, Boolean.TRUE);
        JLayer<JScrollPane> layer = withActions(new JScrollPane(table), () -> table.getModel().getRowCount() == 0, hint, actions,
                () -> table.getTableHeader() == null ? 0 : table.getTableHeader().getPreferredSize().height);
        // The model's count: a sorter still has the old one here, and a filter that hides everything is not "empty".
        TableModelListener update = event -> refresh(layer, table.getModel().getRowCount() == 0);
        table.getModel().addTableModelListener(update);
        table.addPropertyChangeListener("model", event -> {
            if (event.getOldValue() instanceof TableModel old) old.removeTableModelListener(update);
            table.getModel().addTableModelListener(update);
            refresh(layer, table.getModel().getRowCount() == 0);
        });
        return layer;
    }

    /** Like {@link #wrap(JTable, String, Action...)} for a list. */
    public static JComponent wrap(JList<?> list, String hint, Action... actions) {
        list.putClientProperty(SUPPRESSED, Boolean.TRUE);
        JLayer<JScrollPane> layer = withActions(new JScrollPane(list), () -> list.getModel().getSize() == 0, hint, actions, () -> 0);
        ListDataListener update = new ListDataListener() {
            @Override public void intervalAdded(ListDataEvent e) { refresh(layer, list.getModel().getSize() == 0); }
            @Override public void intervalRemoved(ListDataEvent e) { refresh(layer, list.getModel().getSize() == 0); }
            @Override public void contentsChanged(ListDataEvent e) { refresh(layer, list.getModel().getSize() == 0); }
        };
        list.getModel().addListDataListener(update);
        list.addPropertyChangeListener("model", event -> {
            if (event.getOldValue() instanceof ListModel<?> old) old.removeListDataListener(update);
            list.getModel().addListDataListener(update);
            refresh(layer, list.getModel().getSize() == 0);
        });
        return layer;
    }

    private static JLayer<JScrollPane> withActions(JScrollPane scroll, BooleanSupplier empty, String hint, Action[] actions,
                                                   java.util.function.IntSupplier headerHeight) {
        if (actions.length > MAX_ACTIONS) throw new IllegalArgumentException("At most " + MAX_ACTIONS + " actions");
        JLayer<JScrollPane> layer = new JLayer<>(scroll, new LayerUI<>());
        JPanel content = new JPanel();
        content.setOpaque(false);
        content.setLayout(new javax.swing.BoxLayout(content, javax.swing.BoxLayout.Y_AXIS));
        JLabel label = new JLabel(hint) {
            @Override public Color getForeground() { return hintColor(); }
        };
        label.setAlignmentX(0.5f);
        content.add(label);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 6));
        buttons.setOpaque(false);
        for (Action action : actions) {
            StyledButton button = StyledButton.neutral("");
            button.setAction(Objects.requireNonNull(action, "action"));
            buttons.add(button);
        }
        buttons.setAlignmentX(0.5f);
        content.add(buttons);
        // The glass pane only takes clicks on its visible children, so empty space still reaches the table.
        // Placed just below the header (like the plain hint) so a short table never draws it over the column titles.
        JPanel glass = layer.getGlassPane();
        glass.setLayout(new java.awt.BorderLayout() {
            @Override public void layoutContainer(java.awt.Container parent) {
                java.awt.Dimension size = content.getPreferredSize();
                int width = Math.min(size.width, parent.getWidth());
                content.setBounds(Math.max(0, (parent.getWidth() - width) / 2), headerHeight.getAsInt() + 6, width, size.height);
            }
        });
        glass.add(content);
        refresh(layer, empty.getAsBoolean());
        return layer;
    }

    /** Muted text lifted toward the normal text colour: Burp's dark "disabled" grey is too faint for a hint. */
    private static Color hintColor() {
        return UiTheme.blend(UiPalette.muted(), UiPalette.text(), 0.3f);
    }

    private static void refresh(JLayer<?> layer, boolean empty) {
        layer.getGlassPane().setVisible(empty);
        layer.repaint();
    }

    private static void paintHint(JComponent component, Graphics graphics, String hint) {
        paintHint(component, graphics, hint, component.getVisibleRect());
    }

    private static void paintHint(JComponent component, Graphics graphics, String hint, Rectangle visible) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(hintColor());
            g.setFont(component.getFont());
            java.awt.FontMetrics metrics = g.getFontMetrics();
            int y = visible.y + 12 + metrics.getAscent();
            for (String line : lines(hint, metrics::stringWidth, visible.width - 16)) { // wraps in narrow columns
                g.drawString(line, visible.x + Math.max(8, (visible.width - metrics.stringWidth(line)) / 2), y);
                y += metrics.getHeight();
            }
        } finally {
            g.dispose();
        }
    }

    /** {@code hint} split at spaces into lines no wider than {@code width} (a single long word keeps its own line). */
    static java.util.List<String> lines(String hint, java.util.function.ToIntFunction<String> widthOf, int width) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : hint.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && widthOf.applyAsInt(candidate) > width) {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(candidate);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }
}
