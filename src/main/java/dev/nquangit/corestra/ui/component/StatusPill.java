package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.ui.component.UiPalette.Tone;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.ListCellRenderer;
import javax.swing.UIManager;
import javax.swing.plaf.UIResource;
import javax.swing.table.TableCellRenderer;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Objects;
import java.util.function.Function;

/**
 * A small rounded status tag (OK, DENIED, RUNNING…) coloured by a {@link Tone}. Use it as a label, or as a table/list
 * renderer through {@link #renderer}:
 *
 * <pre>column.setCellRenderer(StatusPill.renderer(value -&gt; value == Level.ERROR ? Tone.BAD : Tone.MUTED, String::valueOf));</pre>
 */
public class StatusPill extends JComponent {
    private String text;
    private Tone tone;

    /** A pill showing {@code text} in {@code tone}. */
    public StatusPill(String text, Tone tone) {
        this.text = text == null ? "" : text;
        this.tone = Objects.requireNonNull(tone, "tone");
        setOpaque(false);
        Font font = UIManager.getFont("Label.font");
        if (font != null) setFont(font);
    }

    public String getText() { return text; }

    public void setText(String text) {
        this.text = text == null ? "" : text;
        revalidate();
        repaint();
    }

    /** Screen readers read the pill text. */
    @Override
    public javax.accessibility.AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) {
            accessibleContext = new AccessibleJComponent() {
                @Override public String getAccessibleName() { return text; }
                @Override public javax.accessibility.AccessibleRole getAccessibleRole() { return javax.accessibility.AccessibleRole.LABEL; }
            };
        }
        return accessibleContext;
    }

    public Tone getTone() { return tone; }

    public void setTone(Tone tone) {
        this.tone = Objects.requireNonNull(tone, "tone");
        repaint();
    }

    /** Plain (its colour already stands out) and one point smaller than the component font. */
    private Font pillFont() {
        Font font = getFont();
        if (font == null) font = UIManager.getFont("Label.font");
        return font == null ? null : font.deriveFont(Font.PLAIN, Math.max(9f, font.getSize2D() - 1f));
    }

    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) return super.getPreferredSize();
        Font font = pillFont();
        if (font == null) return new Dimension(40, 18);
        FontMetrics metrics = getFontMetrics(font);
        return new Dimension(metrics.stringWidth(text) + 2 * padding(metrics) + 4, metrics.getHeight() + 6);
    }

    /** Never wider than its text: in box layouts a stretched pill would drift away from what it labels. */
    @Override
    public Dimension getMaximumSize() {
        return isMaximumSizeSet() ? super.getMaximumSize() : getPreferredSize();
    }

    private static int padding(FontMetrics metrics) {
        return Math.max(6, metrics.getHeight() / 2 - 1);
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (isOpaque()) {
            g.setColor(getBackground());
            g.fillRect(0, 0, getWidth(), getHeight());
        }
        if (text.isEmpty()) return;
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setFont(pillFont());
            paint(g2, text, tone, 0, 0, getWidth(), getHeight(), alignment);
        } finally {
            g2.dispose();
        }
    }

    private float alignment = 0.5f;

    /** Horizontal position of the pill in a wider component: 0 = left, 0.5 = centre (default), 1 = right. */
    public void setAlignment(float alignment) {
        this.alignment = Math.max(0f, Math.min(1f, alignment));
        repaint();
    }

    /**
     * Paints a pill with {@code g}'s current font inside the box ({@code x}, {@code y}, {@code width}, {@code height}),
     * vertically centred and placed horizontally by {@code alignment}; text that does not fit is clipped with "…".
     */
    public static void paint(Graphics2D g, String text, Tone tone, int x, int y, int width, int height, float alignment) {
        FontMetrics metrics = g.getFontMetrics();
        int pad = padding(metrics);
        String shown = fit(text, metrics, Math.max(0, width - 2 * pad - 4));
        int pillWidth = Math.min(width - 2, metrics.stringWidth(shown) + 2 * pad);
        int pillHeight = Math.min(height - 2, metrics.getHeight() + 2);
        int px = x + 1 + Math.round((width - 2 - pillWidth) * alignment);
        int py = y + (height - pillHeight) / 2;
        g.setColor(tone.background());
        g.fillRoundRect(px, py, pillWidth, pillHeight, pillHeight, pillHeight);
        g.setColor(tone.foreground());
        g.drawString(shown, px + (pillWidth - metrics.stringWidth(shown)) / 2,
                py + (pillHeight - metrics.getHeight()) / 2 + metrics.getAscent());
    }

    static String fit(String text, FontMetrics metrics, int width) {
        if (metrics.stringWidth(text) <= width) return text;
        for (int end = text.length() - 1; end > 0; end--) {
            String candidate = text.substring(0, end) + "…";
            if (metrics.stringWidth(candidate) <= width) return candidate;
        }
        return "…";
    }

    /**
     * A table and list renderer that draws {@code text(value)} as a pill in {@code tone(value)} on the row background
     * (selection colours when selected). Null values draw nothing.
     */
    public static Renderer renderer(Function<Object, Tone> tone, Function<Object, String> text) {
        return new Renderer(tone, text);
    }

    /** See {@link #renderer}. */
    public static final class Renderer extends StatusPill implements TableCellRenderer, ListCellRenderer<Object> {
        private final Function<Object, Tone> tone;
        private final Function<Object, String> text;

        private Renderer(Function<Object, Tone> tone, Function<Object, String> text) {
            super("", Tone.MUTED);
            this.tone = Objects.requireNonNull(tone, "tone");
            this.text = Objects.requireNonNull(text, "text");
            setOpaque(true);
            setAlignment(0f); // below its header, which starts at the left too
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                       int row, int column) {
            configure(value, table.getFont(), rowBackground(table, row, selected));
            setToolTipText(null);
            return this;
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            configure(value, list.getFont(), selected ? list.getSelectionBackground() : list.getBackground());
            return this;
        }

        /** The colour the look and feel gives this row's text cells, so that no column breaks the striped rows. */
        static Color rowBackground(JTable table, int row, boolean selected) {
            if (selected) return table.getSelectionBackground();
            Color striped = UIManager.getColor("Table.alternateRowColor");
            return striped != null && row % 2 != 0 && table.getBackground() instanceof UIResource ? striped : table.getBackground();
        }

        private void configure(Object value, Font font, Color background) {
            setFont(font);
            setBackground(background);
            setText(value == null ? "" : text.apply(value));
            setTone(value == null ? Tone.MUTED : Objects.requireNonNullElse(tone.apply(value), Tone.MUTED));
        }

        // Renderer performance: skip the repaint/revalidate requests a configured cell does not need.
        @Override public void revalidate() { }
        @Override public void repaint() { }
        @Override public void repaint(long tm, int x, int y, int width, int height) { }
    }
}
