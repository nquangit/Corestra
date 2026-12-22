package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class ThemeBorderTest {
    @Test void theSameBorderFollowsAThemeChange() {
        Object background = UIManager.get("Panel.background");
        Object line = UIManager.get("Component.borderColor");
        try {
            ThemeBorder border = ThemeBorder.hairline(0, 0, 1, 0);
            assertEquals(new Insets(0, 0, 1, 0), border.getBorderInsets(new JPanel()));

            UIManager.put("Panel.background", new Color(0xF6F7F8));
            UIManager.put("Component.borderColor", new Color(0xD4D7DC));
            Color light = UiPalette.hairline();
            BufferedImage before = paint(border);
            assertEquals(light.getRGB(), before.getRGB(5, 9));
            assertEquals(0, before.getRGB(5, 8), "only the bottom row is painted");

            UIManager.put("Panel.background", new Color(0x26282B));
            UIManager.put("Component.borderColor", new Color(0x41444A));
            assertNotEquals(light, UiPalette.hairline());
            assertEquals(UiPalette.hairline().getRGB(), paint(border).getRGB(5, 9));
        } finally {
            UIManager.put("Panel.background", background);
            UIManager.put("Component.borderColor", line);
        }
    }

    private static BufferedImage paint(ThemeBorder border) {
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        border.paintBorder(new JPanel(), g, 0, 0, 10, 10);
        g.dispose();
        return image;
    }
}
