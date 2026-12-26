package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/** A lasting message inside a panel: tone, sign, wrapped text and at most one action. */
public final class InlineMessage extends JPanel {
    private final UiPalette.Tone tone;
    private final WrappedText body;

    public InlineMessage(UiPalette.Tone tone, String text, String actionLabel, Runnable action) {
        super(new BorderLayout(8, 0));
        this.tone = tone;
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 6));
        JLabel sign = new JLabel(switch (tone) { case OK -> "✓"; case BAD -> "✕"; case WARN -> "!"; default -> "i"; }) {
            @Override public Color getForeground() { return tone.foreground(); }

            @Override public Font getFont() { return super.getFont() == null ? null : super.getFont().deriveFont(Font.BOLD); }
        };
        add(sign, BorderLayout.WEST);
        body = new WrappedText(text);
        body.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
        add(body, BorderLayout.CENTER);
        if (action != null) {
            StyledButton button = StyledButton.neutral(actionLabel);
            button.addActionListener(event -> action.run());
            JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            east.setOpaque(false);
            east.add(button);
            add(east, BorderLayout.EAST);
        }
    }

    public void setMessage(String text) {
        if (!text.equals(body.getText())) body.setText(text);
    }

    public String message() {
        return body.getText();
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(tone.background());
        g.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
        g.dispose();
    }
}
