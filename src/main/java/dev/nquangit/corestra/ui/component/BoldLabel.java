package dev.nquangit.corestra.ui.component;

import javax.swing.JLabel;
import java.awt.Font;

/** A label that stays bold: derived on read, so Burp resetting fonts on a theme change keeps it bold. */
public class BoldLabel extends JLabel {
    private Font source;
    private Font bold;

    public BoldLabel(String text) {
        super(text);
    }

    @Override
    public Font getFont() {
        Font font = super.getFont();
        if (font == null || font.isBold()) return font;
        if (font != source) {
            source = font;
            bold = font.deriveFont(Font.BOLD);
        }
        return bold;
    }
}
