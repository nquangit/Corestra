package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.UIManager;
import javax.swing.plaf.basic.BasicButtonUI;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiPolishTest {
    @Test
    void appliesReadableDefaultsAcrossNestedWorkspaceComponents() {
        JTable table = new JTable(new Object[][]{{"value"}}, new Object[]{"Column"});
        JScrollPane scrollPane = new JScrollPane(table);
        JTextField field = new JTextField();
        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, scrollPane, field);
        splitPane.setDividerSize(4);
        JTabbedPane tabs = new JTabbedPane();
        for (int index = 0; index < 5; index++) {
            tabs.addTab("Tab " + index, new JLabel("Content"));
        }
        JPanel root = new JPanel(new BorderLayout());
        root.add(splitPane, BorderLayout.CENTER);
        root.add(tabs, BorderLayout.SOUTH);

        UiPolish.apply(root);

        assertTrue(table.getRowHeight() >= 26);
        assertFalse(table.getShowVerticalLines());
        assertTrue(table.getShowHorizontalLines());
        assertFalse(table.getTableHeader().getReorderingAllowed());
        assertEquals(Boolean.TRUE, table.getClientProperty("terminateEditOnFocusLost"));
        assertEquals(JTabbedPane.SCROLL_TAB_LAYOUT, tabs.getTabLayoutPolicy());
        assertTrue(splitPane.isContinuousLayout());
        assertTrue(splitPane.getDividerSize() >= 7);
        assertTrue(field.getMargin().left >= 6);
        assertTrue(scrollPane.getVerticalScrollBar().getUnitIncrement() >= 16);
    }

    @Test
    void styledButtonsKeepAComfortableClickTarget() {
        assertTrue(StyledButton.primary("Add").getPreferredSize().height >= 24);
        assertTrue(StyledButton.neutral("Edit").getPreferredSize().height >= 24);
        assertTrue(StyledButton.danger("Delete").getPreferredSize().height >= 24);
        assertTrue(StyledButton.icon("+", "Add").getPreferredSize().height >= 24);
    }

    @Test
    void textOnEveryFillAndToneIsReadableInBothThemes() {
        Object panel = UIManager.get("Panel.background");
        try {
            for (Color background : new Color[]{new Color(0xF6F7F8), new Color(0x26282B)}) {
                UIManager.put("Panel.background", background);
                readable(UiPalette.onAccent(), UiPalette.accentFill(), "main button");
                readable(UiPalette.onAccent(), UiPalette.accentHover(), "main button, hovered");
                readable(UiPalette.onAccent(), UiPalette.dangerFill(), "confirming button");
                readable(UiPalette.muted(), background, "secondary text");
                for (UiPalette.Tone tone : UiPalette.Tone.values()) {
                    readable(tone.foreground(), tone.background(), tone + " pill");
                    readable(tone.foreground(), background, tone + " text");
                }
            }
        } finally {
            UIManager.put("Panel.background", panel);
        }
    }

    @Test
    void onlyTheMainButtonIsBold() {
        assertTrue(StyledButton.primary("Run").getFont().isBold());
        StyledButton neutral = StyledButton.neutral("Edit");
        neutral.setFont(neutral.getFont().deriveFont(Font.BOLD)); // Burp's button font
        assertFalse(neutral.getFont().isBold());
    }

    @Test
    void hoveredMainButtonKeepsItsWhiteText() {
        StyledButton run = StyledButton.primary("Run");
        run.setUI(new BasicButtonUI() { // Burp's look and feel has its own text colour for a hovered button
            @Override protected void paintText(Graphics g, AbstractButton button, Rectangle area, String text) {
                g.setColor(Color.BLACK);
                g.fillRect(area.x, area.y, area.width, area.height);
            }
        });
        run.setSize(run.getPreferredSize());
        run.getModel().setRollover(true);
        BufferedImage image = new BufferedImage(run.getWidth(), run.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        run.paint(g);
        g.dispose();
        Set<Integer> colours = new HashSet<>();
        for (int x = 4; x < image.getWidth() - 4; x++)
            for (int y = 4; y < image.getHeight() - 4; y++) colours.add(image.getRGB(x, y));
        assertTrue(colours.contains(UiPalette.onAccent().getRGB()), "white text");
        assertFalse(colours.contains(Color.BLACK.getRGB()), "the look and feel's text colour");
    }

    private static void readable(Color text, Color fill, String what) {
        double a = luminance(text) + 0.05, b = luminance(fill) + 0.05, ratio = Math.max(a, b) / Math.min(a, b);
        assertTrue(ratio >= 4.5, what + ": " + ratio);
    }

    private static double luminance(Color c) {
        double[] weight = {0.2126, 0.7152, 0.0722};
        int[] rgb = {c.getRed(), c.getGreen(), c.getBlue()};
        double sum = 0;
        for (int i = 0; i < 3; i++) {
            double v = rgb[i] / 255.0;
            sum += weight[i] * (v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4));
        }
        return sum;
    }
}
