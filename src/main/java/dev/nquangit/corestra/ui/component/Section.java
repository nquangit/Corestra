package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.GridBagConstraints;
import java.awt.Insets;

/**
 * Burp Settings-style section headers replacing TitledBorders: bold title, optional muted description, hairline
 * underneath. Labels stay plain components, so {@code SettingsSidebar} search finds titles and descriptions.
 *
 * <pre>
 * page.add(Section.stack(
 *         Section.of("HTTP send mode", "How Flowise and Manual Testing send requests.", sendModeControls),
 *         Section.of("Organizer evidence", null, organizerControls)));
 * </pre>
 */
public final class Section {
    private Section() {
    }

    /** A header: bold {@code title}, then {@code description} (null or blank = none) in muted wrapped text, then a hairline. */
    public static JComponent header(String title, String description) {
        JPanel header = new JPanel(new BorderLayout(0, 2)) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                g.setColor(UiPalette.hairline());
                g.fillRect(0, getHeight() - 1, getWidth(), 1);
            }
        };
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0)); // top spacing; the hairline sits in the bottom inset
        header.add(new BoldLabel(title), BorderLayout.NORTH);
        if (description != null && !description.isBlank()) {
            header.add(new WrappedText(description, 420) {
                @Override public Color getForeground() { return UiPalette.muted(); }
            }, BorderLayout.CENTER);
        }
        return header;
    }

    /** {@link #header} followed by {@code content}, with a small gap between them. */
    public static JComponent of(String title, String description, JComponent content) {
        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setOpaque(false);
        section.add(header(title, description), BorderLayout.NORTH);
        if (content != null) section.add(content, BorderLayout.CENTER);
        return section;
    }

    /** Stacks components top to bottom at full width; extra height stays below the last one. */
    public static JComponent stack(JComponent... parts) {
        JPanel stack = new JPanel(new ShrinkingGridBagLayout()); // narrow: keep heights, never drop to minimum sizes
        stack.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(0, 0, 4, 0);
        for (JComponent part : parts) stack.add(part, c);
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        JPanel filler = new JPanel();
        filler.setOpaque(false);
        stack.add(filler, c);
        return stack;
    }

}
