package dev.nquangit.corestra.ui.component;

import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/**
 * Flat buttons in Burp's style; colours come from {@link UiPalette} at paint time so theme switches apply at once.
 *
 * <ul>
 *   <li>{@link #primary(String)}: filled Burp orange, white bold text. The one main action of a screen.</li>
 *   <li>{@link #neutral(String)}: hairline border on the field background. Text is plain: only the main action is bold.</li>
 *   <li>{@link #danger(String)}: like neutral with red text (border too on hover); only for loss of data.</li>
 *   <li>{@link #confirmDanger(String)}: filled red, the button of a question that goes ahead with the loss.</li>
 *   <li>{@link #ghost(String)}: no border until hovered (toolbar and inline actions).</li>
 *   <li>{@link #icon(String, String)}: square button showing one glyph, no border until hovered; the tooltip is its accessible name.</li>
 *   <li>{@link #chip(String)}: a setting that is not at its default, said next to the action it changes; a click opens its choice.</li>
 * </ul>
 * Height follows the font (about 24 px at Burp's default font).
 */
public final class StyledButton extends JButton {
    private enum Kind { PRIMARY, CONFIRM_DANGER, NEUTRAL, DANGER, GHOST, ICON, CHIP }

    private static final int ARC = 8; // diameter: radius 4 px

    private final Kind baseKind;
    private Kind kind;
    private Font styledSource;
    private Font styled;

    private StyledButton(String text, Kind kind) {
        super(text);
        this.baseKind = kind;
        this.kind = kind;
        setOpaque(false);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setRolloverEnabled(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setMargin(kind == Kind.ICON ? new Insets(0, 0, 0, 0) : new Insets(2, 10, 2, 10));
        putClientProperty("JComponent.minimumWidth", 0);
    }

    /** Neutral while a run is active (Run becomes Stop, which loses no data), then the original look again. */
    public void setRunning(boolean running) {
        show(running ? Kind.NEUTRAL : baseKind);
    }

    /** Red text while the button names a failure (e.g. the last run's status), then the original look again. */
    public void setDanger(boolean danger) {
        show(danger ? Kind.DANGER : baseKind);
    }

    private void show(Kind next) {
        if (next == kind) return;
        kind = next;
        repaint();
    }

    /** Filled orange: the one main action of a screen (Run flow, Save, Start). */
    public static StyledButton primary(String text) { return new StyledButton(text, Kind.PRIMARY); }

    /** Red text, red border on hover: destructive actions such as Delete. */
    public static StyledButton danger(String text)  { return new StyledButton(text, Kind.DANGER); }

    /** Filled red: goes ahead with a loss of data in {@link MessageDialogs#confirm}. */
    static StyledButton confirmDanger(String text) { return new StyledButton(text, Kind.CONFIRM_DANGER); }

    /** Bordered: every other action. */
    public static StyledButton neutral(String text) { return new StyledButton(text, Kind.NEUTRAL); }

    /** Borderless until hovered: low-emphasis actions in toolbars and headers. */
    public static StyledButton ghost(String text) { return new StyledButton(text, Kind.GHOST); }

    /** Blue pill: an active setting beside the action it changes. */
    public static StyledButton chip(String text) { return new StyledButton(text, Kind.CHIP); }

    /** Square button showing {@code glyph} (e.g. "+", "⋯", "⚙"); {@code tooltip} is also its accessible name. */
    public static StyledButton icon(String glyph, String tooltip) {
        StyledButton button = new StyledButton(glyph, Kind.ICON);
        button.setToolTipText(Tooltips.text(tooltip));
        button.getAccessibleContext().setAccessibleName(tooltip);
        return button;
    }

    // ── Rendering ─────────────────────────────────────────────────────────────

    /** Theme-correct text colour, read by the look and feel when it paints the text. */
    @Override
    public Color getForeground() {
        if (kind == null) return super.getForeground(); // called from super() before the field is set
        if (!isEnabled()) return filled() ? UiPalette.onAccent() : UiPalette.disabled();
        return switch (kind) {
            case PRIMARY, CONFIRM_DANGER -> UiPalette.onAccent();
            case DANGER -> UiPalette.Tone.BAD.foreground();
            default -> UiPalette.text();
        };
    }

    /** Only text on a filled button is bold (Burp's button font is bold); derived on read so a font reset on a theme change keeps it. */
    @Override
    public Font getFont() {
        Font font = super.getFont();
        if (font == null || font.isBold() == filled()) return font;
        int style = filled() ? font.getStyle() | Font.BOLD : font.getStyle() & ~Font.BOLD;
        if (font != styledSource || styled.getStyle() != style) {
            styledSource = font;
            styled = font.deriveFont(style);
        }
        return styled;
    }

    private boolean filled() {
        return kind == Kind.PRIMARY || kind == Kind.CONFIRM_DANGER;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            int arc = kind == Kind.CHIP ? h : ARC;
            boolean enabled = isEnabled();
            boolean pressed = enabled && getModel().isArmed() && getModel().isPressed();
            boolean hover = enabled && getModel().isRollover();

            Color fill = fill(pressed, hover);
            if (isOpaque()) { // over a cell's text ({@link RowMore})
                g2.setColor(getBackground());
                g2.fillRect(0, 0, w, h);
            }
            int in = 0;
            if (hasFocus() && enabled) {
                FocusRing.paint(g2, 0, 0, w, h, arc);
                in = FocusRing.SPACE;
                arc = Math.max(0, arc - 2 * in);
            }
            if (fill != null) {
                g2.setColor(fill);
                g2.fillRoundRect(in, in, w - 2 * in, h - 2 * in, arc, arc);
            }
            Color border = border(hover, enabled);
            if (border != null) {
                g2.setColor(border);
                g2.setStroke(new BasicStroke(1f));
                g2.drawRoundRect(in, in, w - 1 - 2 * in, h - 1 - 2 * in, arc, arc);
            }
            paintLabel(g2);
        } finally {
            g2.dispose();
        }
    }

    /** Icon and text in {@link #getForeground()}: the look and feel would use its own hover and pressed text colours (dark on orange). */
    private void paintLabel(Graphics2D g2) {
        if (kind == Kind.ICON && ("⋯".equals(getText()) || "+".equals(getText()))) { // the fonts draw these two thin and off centre
            g2.setColor(getForeground());
            double x = getWidth() / 2.0, y = getHeight() / 2.0;
            if ("+".equals(getText())) {
                g2.fill(new java.awt.geom.Rectangle2D.Double(x - 5.5, y - 0.75, 11, 1.5));
                g2.fill(new java.awt.geom.Rectangle2D.Double(x - 0.75, y - 5.5, 1.5, 11));
            } else for (int i = -1; i <= 1; i++) g2.fill(new java.awt.geom.Ellipse2D.Double(x + i * 5 - 1.25, y - 1.25, 2.5, 2.5));
            return;
        }
        g2.setFont(getFont());
        FontMetrics metrics = g2.getFontMetrics();
        Rectangle icon = new Rectangle();
        Rectangle text = new Rectangle();
        String label = SwingUtilities.layoutCompoundLabel(this, metrics, getText(), getIcon(), getVerticalAlignment(),
                getHorizontalAlignment(), getVerticalTextPosition(), getHorizontalTextPosition(),
                SwingUtilities.calculateInnerArea(this, null), icon, text, getText() == null ? 0 : getIconTextGap());
        Icon image = isEnabled() || getDisabledIcon() == null ? getIcon() : getDisabledIcon();
        if (image != null) image.paintIcon(this, g2, icon.x, icon.y);
        g2.setColor(getForeground());
        BasicGraphicsUtils.drawString(this, g2, label, text.x, text.y + metrics.getAscent());
    }

    private Color fill(boolean pressed, boolean hover) {
        if (filled()) {
            boolean danger = kind == Kind.CONFIRM_DANGER;
            Color solid = danger ? UiPalette.dangerFill() : UiPalette.accentFill();
            Color darker = danger ? UiPalette.dangerHover() : UiPalette.accentHover();
            if (!isEnabled()) return UiTheme.blend(solid, UiPalette.panel(), 0.5f);
            return pressed ? darker.darker() : hover ? darker : solid;
        }
        boolean bare = baseKind == Kind.GHOST || kind == Kind.ICON;
        Color base = kind == Kind.CHIP ? UiPalette.selectionBackground() : bare ? UiPalette.panel() : UiPalette.surface();
        if (pressed) return UiPalette.shade(base, 0.14f);
        if (hover) return UiPalette.shade(base, 0.07f);
        return bare ? null : base;
    }

    private Color border(boolean hover, boolean enabled) {
        return switch (kind) {
            case PRIMARY, CONFIRM_DANGER -> null;
            case GHOST, ICON -> hover ? UiPalette.line() : null;
            case CHIP -> UiPalette.selectionBar();
            case DANGER -> hover ? UiPalette.Tone.BAD.foreground() : baseKind == Kind.GHOST ? null : UiPalette.line();
            default -> enabled ? UiPalette.line() : UiPalette.hairline();
        };
    }

    /** Height of a button at {@code metrics}: twice the font size (24 px at 12 pt, 26 px at 13 pt), never tighter than the text. */
    static int heightFor(FontMetrics metrics) {
        return Math.max(metrics.getHeight() + 6, Math.round(metrics.getFont().getSize2D() * 2f));
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        if (isPreferredSizeSet()) return d;
        FontMetrics metrics = getFontMetrics(getFont());
        int iconHeight = getIcon() == null ? 0 : getIcon().getIconHeight() + 8;
        int height = Math.max(heightFor(metrics), iconHeight);
        if (kind == Kind.ICON) {
            return new Dimension(Math.max(height, metrics.stringWidth(getText()) + 10), height);
        }
        return new Dimension(d.width, height);
    }
}
