package dev.nquangit.corestra.ui.component;

import javax.swing.JCheckBox;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/**
 * An on/off check box drawn as the same switch as the painted cards ({@link ActorAvatar#paintSwitch}): still a
 * {@link JCheckBox} for its model, listeners, Space key, focus and accessibility; only the look changes. For a lone
 * on/off control (a drawer header, a quick-switch row), not for forms full of options.
 */
public class SwitchBox extends JCheckBox {
    public SwitchBox() {
        this("", false);
    }

    public SwitchBox(String text) {
        this(text, false);
    }

    public SwitchBox(String text, boolean selected) {
        super(text, selected);
        setOpaque(false);
        setFocusPainted(false);
    }

    private Rectangle track(int fontHeight) {
        Rectangle track = ActorAvatar.switchBounds(0, getHeight(), fontHeight);
        String text = getText();
        track.x = getHorizontalAlignment() == CENTER && (text == null || text.isEmpty())
                ? (getWidth() - track.width) / 2 : Math.max(FocusRing.SPACE, getInsets().left); // centred in table cells
        return track;
    }

    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) return super.getPreferredSize();
        FontMetrics metrics = getFontMetrics(getFont());
        int fh = metrics.getHeight();
        Rectangle track = ActorAvatar.switchBounds(0, 0, fh);
        Insets insets = getInsets();
        String text = getText();
        int textWidth = text == null || text.isEmpty() ? 0 : Math.max(4, fh / 3) + metrics.stringWidth(text);
        return new Dimension(Math.max(FocusRing.SPACE, insets.left) + track.width + textWidth + Math.max(1, insets.right) + 2,
                Math.max(insets.top + Math.max(fh, track.height + 4) + insets.bottom, track.height + 2 * FocusRing.SPACE));
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    /** The check box UI's maximum is its own (narrower) preferred size: BoxLayout rows would cut the label. */
    @Override
    public Dimension getMaximumSize() {
        return isMaximumSizeSet() ? super.getMaximumSize() : getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            if (isOpaque()) { // table cell renderers
                g.setColor(getBackground());
                g.fillRect(0, 0, getWidth(), getHeight());
            }
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int fh = ActorAvatar.geometryFontHeight(this);
            Rectangle track = track(fh);
            ActorAvatar.paintSwitch(g, isSelected(), isEnabled(), track);
            if (isFocusOwner()) { // keyboard users need to see where Space goes
                int out = FocusRing.SPACE;
                FocusRing.paint(g, track.x - out, track.y - out, track.width + 2 * out, track.height + 2 * out, track.height + 2 * out);
            }
            String text = getText();
            if (text != null && !text.isEmpty()) {
                g.setFont(getFont());
                FontMetrics metrics = g.getFontMetrics();
                g.setColor(isEnabled() ? getForeground() : UiPalette.disabled());
                int x = track.x + track.width + Math.max(4, fh / 3);
                g.drawString(text, x, (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
            }
        } finally {
            g.dispose();
        }
    }
}
