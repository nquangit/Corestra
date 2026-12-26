package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * A row of joined toggle segments with one selected value (ButtonGroup semantics), replacing combos and radio groups
 * of 2-5 choices. The selected segment gets the selection background and a bar underneath. Left/Right move the
 * selection while a segment has focus; disabled segments are skipped.
 *
 * <pre>
 * SegmentedControl&lt;Mode&gt; mode = new SegmentedControl&lt;Mode&gt;()
 *         .addSegment(Mode.DRY, "Dry run", "Plan only, send nothing")
 *         .addSegment(Mode.LIVE, "Live", null);
 * mode.setSelected(Mode.DRY);
 * mode.addChangeListener(value -&gt; save(value));
 * </pre>
 */
public final class SegmentedControl<T> extends JPanel {
    private static final int ARC = 6;

    private final List<Segment> segments = new ArrayList<>();
    private final List<Consumer<T>> listeners = new ArrayList<>();
    private final ButtonGroup group = new ButtonGroup();
    private T selected;

    public SegmentedControl() {
        setLayout(new BoxLayout(this, BoxLayout.X_AXIS));
        setOpaque(false);
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "corestra.segmentPrevious");
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "corestra.segmentNext");
        getActionMap().put("corestra.segmentPrevious", move(-1));
        getActionMap().put("corestra.segmentNext", move(1));
    }

    /** Appends a segment; the first one added becomes selected. {@code tooltip} may be null. */
    public SegmentedControl<T> addSegment(T value, String label, String tooltip) {
        Segment segment = new Segment(value, Objects.requireNonNull(label, "label"));
        segment.setToolTipText(Tooltips.text(tooltip));
        segments.add(segment);
        group.add(segment);
        add(segment);
        if (segments.size() == 1) {
            selected = value;
            segment.setSelected(true);
        }
        revalidate();
        return this;
    }

    /** The selected value (the first segment's until another is picked). */
    public T getSelected() {
        return selected;
    }

    /** Selects the segment of {@code value} and notifies listeners if it changed; unknown values are ignored. */
    public void setSelected(T value) {
        for (Segment segment : segments) {
            if (Objects.equals(segment.value, value)) {
                segment.setSelected(true);
                select(value);
                return;
            }
        }
    }

    /** Called with the new value whenever the selection changes (by the user or by {@link #setSelected}). */
    public void addChangeListener(Consumer<T> listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Enables or disables one segment; a disabled segment cannot be picked by mouse or keyboard. */
    public void setSegmentEnabled(T value, boolean enabled) {
        for (Segment segment : segments) {
            if (Objects.equals(segment.value, value)) {
                segment.allowed = enabled;
                segment.setEnabled(enabled && isEnabled());
            }
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        for (Segment segment : segments) segment.setEnabled(enabled && segment.allowed);
    }

    /** The values, in order. */
    public List<T> values() {
        return segments.stream().map(segment -> segment.value).toList();
    }

    private void select(T value) {
        if (Objects.equals(selected, value)) return;
        selected = value;
        repaint();
        for (Consumer<T> listener : List.copyOf(listeners)) listener.accept(value);
    }

    private AbstractAction move(int delta) {
        return new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                boolean[] enabled = new boolean[segments.size()];
                int current = -1;
                for (int i = 0; i < segments.size(); i++) {
                    enabled[i] = segments.get(i).isEnabled();
                    if (Objects.equals(segments.get(i).value, selected)) current = i;
                }
                int next = step(enabled, current, delta);
                if (next != current && next >= 0) {
                    Segment segment = segments.get(next);
                    setSelected(segment.value);
                    segment.requestFocusInWindow();
                }
            }
        };
    }

    /** Index of the nearest enabled segment from {@code from} in direction {@code delta}; {@code from} if none (no wrap). */
    static int step(boolean[] enabled, int from, int delta) {
        for (int i = from + delta; i >= 0 && i < enabled.length; i += delta) {
            if (enabled[i]) return i;
        }
        return from;
    }

    /** Clips the segments to a rounded rectangle, then draws the outer border over them. */
    @Override
    protected void paintChildren(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Shape outline = new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, ARC, ARC);
            Graphics2D clipped = (Graphics2D) g2.create();
            clipped.clip(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), ARC, ARC));
            super.paintChildren(clipped);
            clipped.dispose();
            g2.setColor(isEnabled() ? UiPalette.line() : UiPalette.hairline());
            g2.setStroke(new BasicStroke(1f));
            g2.draw(outline);
        } finally {
            g2.dispose();
        }
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    private final class Segment extends JToggleButton {
        private final T value;
        private boolean allowed = true;
        private Font boldSource;
        private Font bold;

        Segment(T value, String label) {
            super(label);
            this.value = value;
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addItemListener(event -> {
                if (isSelected()) select(this.value);
            });
        }

        private Font boldFont() {
            Font font = getFont();
            if (font != boldSource) {
                boldSource = font;
                bold = font.deriveFont(Font.BOLD);
            }
            return bold;
        }

        @Override
        public Dimension getPreferredSize() {
            if (isPreferredSizeSet()) return super.getPreferredSize();
            FontMetrics plain = getFontMetrics(getFont());
            FontMetrics strong = getFontMetrics(boldFont()); // sized for bold so selecting never shifts the row
            int pad = Math.max(8, Math.round(getFont().getSize2D() * 0.8f));
            return new Dimension(strong.stringWidth(getText()) + 2 * pad, StyledButton.heightFor(plain));
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                boolean on = isSelected();
                Color fill = on ? UiPalette.selectionBackground() : UiPalette.surface();
                if (isEnabled() && getModel().isPressed()) fill = UiPalette.shade(fill, 0.12f);
                else if (isEnabled() && getModel().isRollover() && !on) fill = UiPalette.shade(fill, 0.06f);
                g2.setColor(fill);
                g2.fillRect(0, 0, w, h);
                if (on) {
                    g2.setColor(UiPalette.selectionBar());
                    g2.fillRect(0, h - 2, w, 2);
                }
                if (segments.indexOf(this) < segments.size() - 1) {
                    g2.setColor(UiPalette.line());
                    g2.drawLine(w - 1, 0, w - 1, h);
                }
                if (hasFocus()) {
                    g2.setColor(UiPalette.selectionBar());
                    g2.setStroke(new BasicStroke(1.5f));
                    g2.drawRoundRect(2, 2, w - 5, h - 6, ARC, ARC);
                }
                Font font = on ? boldFont() : getFont();
                g2.setFont(font);
                FontMetrics metrics = g2.getFontMetrics();
                g2.setColor(isEnabled() ? UiPalette.text() : UiPalette.disabled());
                int x = (w - metrics.stringWidth(getText())) / 2;
                int y = (h - metrics.getHeight()) / 2 + metrics.getAscent();
                g2.drawString(getText(), x, y);
            } finally {
                g2.dispose();
            }
        }
    }
}
