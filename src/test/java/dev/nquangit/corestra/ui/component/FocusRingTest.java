package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.DefaultKeyboardFocusManager;
import java.awt.Graphics2D;
import java.awt.KeyboardFocusManager;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** UI contract, section 4: one 2 px blue ring with a 1 px gap, on every button-like part, also the orange one. */
class FocusRingTest {
    private static final Color BEHIND = Color.PINK;
    private final KeyboardFocusManager usual = KeyboardFocusManager.getCurrentKeyboardFocusManager();

    @AfterEach void restoreFocusManager() {
        KeyboardFocusManager.setCurrentKeyboardFocusManager(usual);
    }

    @Test
    void theMainButtonHasABlueRingThenAGapThenItsFill() {
        BufferedImage image = focused(StyledButton.primary("Run flow"));
        List<Color> expected = List.of(UiPalette.selectionBar(), UiPalette.selectionBar(), BEHIND, UiPalette.accentFill());
        assertColours(expected, fromLeft(image, 4));
        assertColours(expected, fromTop(image, 4));
        assertColours(expected, fromRight(image, 4));
        assertColours(expected, fromBottom(image, 4));
    }

    @Test
    void theConfirmingButtonAndAToggleChipShowTheSameRing() {
        assertColours(List.of(UiPalette.selectionBar(), UiPalette.selectionBar(), BEHIND, UiPalette.dangerFill()),
                fromLeft(focused(StyledButton.confirmDanger("Delete flow")), 4));
        ChipField methods = ChipField.toggle(List.of("GET", "POST"));
        JComponent chip = (JComponent) methods.getComponent(0);
        assertColours(List.of(UiPalette.selectionBar(), UiPalette.selectionBar(), BEHIND), fromLeft(focused(chip), 3));
    }

    @Test
    void theRingOfASwitchIsNotCutOff() {
        SwitchBox box = new SwitchBox("");
        box.setBorder(null); // the tightest one
        BufferedImage image = focused(box);
        assertColours(List.of(UiPalette.selectionBar(), UiPalette.selectionBar(), BEHIND), fromLeft(image, 3));
        BufferedImage switchOnly = image.getSubimage(0, 0, ActorAvatar.switchBounds(0, 0,
                ActorAvatar.geometryFontHeight(box)).width + 6, image.getHeight());
        assertColours(List.of(UiPalette.selectionBar(), UiPalette.selectionBar(), BEHIND), fromTop(switchOnly, 3));
        assertColours(List.of(UiPalette.selectionBar(), UiPalette.selectionBar(), BEHIND), fromBottom(switchOnly, 3));
    }

    /** Round ends blend their edge pixels a little. */
    private static void assertColours(List<Color> expected, List<Color> actual) {
        for (int i = 0; i < expected.size(); i++) {
            Color want = expected.get(i), got = actual.get(i);
            assertTrue(Math.abs(want.getRed() - got.getRed()) + Math.abs(want.getGreen() - got.getGreen())
                    + Math.abs(want.getBlue() - got.getBlue()) < 90, "pixel " + i + " from the edge: " + want + " but was " + got);
        }
    }

    private static BufferedImage focused(JComponent part) {
        KeyboardFocusManager.setCurrentKeyboardFocusManager(new DefaultKeyboardFocusManager() {
            @Override public Component getFocusOwner() { return part; }
        });
        part.setSize(part.getPreferredSize());
        BufferedImage image = new BufferedImage(part.getWidth(), part.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(BEHIND);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        part.paint(g);
        g.dispose();
        return image;
    }

    private static List<Color> fromLeft(BufferedImage image, int count) { return line(image, count, 0, image.getHeight() / 2, 1, 0); }
    private static List<Color> fromRight(BufferedImage image, int count) { return line(image, count, image.getWidth() - 1, image.getHeight() / 2, -1, 0); }
    private static List<Color> fromTop(BufferedImage image, int count) { return line(image, count, image.getWidth() / 2, 0, 0, 1); }
    private static List<Color> fromBottom(BufferedImage image, int count) { return line(image, count, image.getWidth() / 2, image.getHeight() - 1, 0, -1); }

    private static List<Color> line(BufferedImage image, int count, int x, int y, int dx, int dy) {
        List<Color> colours = new ArrayList<>();
        for (int i = 0; i < count; i++) colours.add(new Color(image.getRGB(x + i * dx, y + i * dy)));
        return colours;
    }
}
