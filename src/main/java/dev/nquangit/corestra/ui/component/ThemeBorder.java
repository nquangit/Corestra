package dev.nquangit.corestra.ui.component;

import javax.swing.border.MatteBorder;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.util.function.Supplier;

/**
 * A matte border that asks for its colour on every paint, so it follows Burp's light/dark switch.
 * {@code BorderFactory.createMatteBorder/createLineBorder} keep the colour they were built with.
 */
public final class ThemeBorder extends MatteBorder {
    private final transient Supplier<Color> source;

    public ThemeBorder(int top, int left, int bottom, int right, Supplier<Color> source) {
        super(top, left, bottom, right, source.get());
        this.source = source;
    }

    /** Divider lines ({@link UiPalette#hairline()}) of the given widths. */
    public static ThemeBorder hairline(int top, int left, int bottom, int right) {
        return new ThemeBorder(top, left, bottom, right, UiPalette::hairline);
    }

    @Override
    public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
        color = source.get();
        super.paintBorder(c, g, x, y, width, height);
    }
}
