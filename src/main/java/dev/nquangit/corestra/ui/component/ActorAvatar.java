package dev.nquangit.corestra.ui.component;

import javax.swing.Icon;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.util.Arrays;
import java.util.Locale;

/** Theme-aware Java2D avatar shared by actor and session lists. */
public final class ActorAvatar implements Icon {
    private enum Shape { PERSON, ANONYMOUS, GENERAL, STANDALONE, EMPTY }

    // Pastel pairs (fill, initials) for light and dark: strong fills with white text looked loud side by side.
    private static final int[][] COLOURS = {
            {0xDBE4F3, 0x1E3A8A, 0x2C3A55, 0xBCD0F5}, {0xF3DDE6, 0x831843, 0x4A2C39, 0xF3BFD2},
            {0xE4E1F5, 0x3730A3, 0x363253, 0xCFCAF5}, {0xD9EDE9, 0x115E59, 0x24413D, 0xA8DDD3},
            {0xF3E7D6, 0x7C4A03, 0x4A3A24, 0xF0D3A6}, {0xDFEEDD, 0x166534, 0x2C4430, 0xB9E2BF}
    };

    private final Shape shape;
    private final String name;
    private final String colourKey;
    private final int diameter;
    private final float alpha;

    private ActorAvatar(Shape shape, String name, String colourKey, int diameter, float alpha) {
        this.shape = shape;
        this.name = name == null ? "" : name;
        this.colourKey = colourKey == null || colourKey.isBlank() ? this.name : colourKey;
        this.diameter = Math.max(1, diameter);
        this.alpha = alpha;
    }

    /** Creates an initials avatar; {@code colourKey} is normally the role, falling back to the name. */
    public static ActorAvatar person(String name, String colourKey, int diameter) {
        return new ActorAvatar(Shape.PERSON, name, colourKey, diameter, 1f);
    }

    /** Creates the built-in anonymous actor avatar. */
    public static ActorAvatar anonymous(int diameter) {
        return new ActorAvatar(Shape.ANONYMOUS, "", "", diameter, 1f);
    }

    /** Creates the General session avatar. */
    public static ActorAvatar general(int diameter) {
        return new ActorAvatar(Shape.GENERAL, "", "", diameter, 1f);
    }

    /** Creates the standalone-session avatar. */
    public static ActorAvatar standalone(int diameter) {
        return new ActorAvatar(Shape.STANDALONE, "", "", diameter, 1f);
    }

    /** Creates an unfilled dashed avatar slot. */
    public static ActorAvatar empty(int diameter) {
        return new ActorAvatar(Shape.EMPTY, "", "", diameter, 1f);
    }

    /** Returns the same avatar painted at reduced opacity. */
    public ActorAvatar dimmed() {
        return new ActorAvatar(shape, name, colourKey, diameter, 0.45f);
    }

    /** Two-character initials split on whitespace and common account-name separators. */
    public static String initials(String name) {
        String normalized = name == null ? "" : name.strip();
        if (normalized.isEmpty()) return "?";
        String[] parts = Arrays.stream(normalized.split("[\\s._@-]+"))
                .filter(part -> !part.isEmpty()).toArray(String[]::new);
        if (parts.length == 0) return "?";
        if (parts.length > 1) return first(parts[0]).toUpperCase(Locale.ROOT)
                + first(parts[1]).toUpperCase(Locale.ROOT);
        int[] codePoints = parts[0].codePoints().limit(2).toArray();
        String first = new String(codePoints, 0, 1).toUpperCase(Locale.ROOT);
        return codePoints.length == 1 ? first : first + new String(codePoints, 1, 1).toLowerCase(Locale.ROOT);
    }

    private static String first(String value) {
        return new String(Character.toChars(value.codePointAt(0)));
    }

    /** Stable role/name fill colour, one of six soft light/dark pairs. */
    public static Color colour(String key) {
        int[] entry = entry(key);
        return UiTheme.pick(new Color(entry[0]), new Color(entry[2]));
    }

    /** Initials colour matching {@link #colour(String)}. */
    public static Color ink(String key) {
        int[] entry = entry(key);
        return UiTheme.pick(new Color(entry[1]), new Color(entry[3]));
    }

    private static volatile java.util.Map<String, Integer> assigned = java.util.Map.of();

    /**
     * Gives the project's colour keys (roles, else names; in list order) different colours while there are at most
     * six: each keeps its usual colour unless an earlier key already has it, then takes the next free one. Adding a
     * key never changes the colour of an earlier one.
     */
    public static void assignColours(java.util.List<String> keys) {
        java.util.Map<String, Integer> slots = new java.util.HashMap<>();
        boolean[] used = new boolean[COLOURS.length];
        for (String key : keys) {
            String normalized = normalize(key);
            if (normalized.isEmpty() || slots.containsKey(normalized)) continue;
            int slot = Math.floorMod(normalized.hashCode(), COLOURS.length);
            for (int tries = 0; tries < COLOURS.length && used[slot]; tries++) slot = (slot + 1) % COLOURS.length;
            used[slot] = true; // past six keys every slot is taken and colours repeat
            slots.put(normalized, slot);
        }
        assigned = java.util.Map.copyOf(slots);
    }

    private static String normalize(String key) {
        return key == null ? "" : key.strip().toLowerCase(Locale.ROOT);
    }

    private static int[] entry(String key) {
        String normalized = normalize(key);
        Integer slot = assigned.get(normalized);
        return COLOURS[slot != null ? slot : Math.floorMod(normalized.hashCode(), COLOURS.length)];
    }

    /** Returns the standard enabled-switch bounds at the right edge of a list cell. */
    public static Rectangle switchBounds(int cellWidth, int cellHeight, int fontHeight) {
        int height = Math.max(8, Math.round(fontHeight * 0.95f));
        int width = Math.max(height + 4, Math.round(fontHeight * 1.7f));
        int gap = Math.max(3, fontHeight / 3);
        return new Rectangle(Math.max(0, cellWidth - width - gap), Math.max(0, (cellHeight - height) / 2), width, height);
    }

    /**
     * Font height every switch geometry uses, for painting and hit tests alike. Component metrics (not the
     * Graphics', whose transform differs under HiDPI) so both sides compute the same rectangle.
     */
    public static int geometryFontHeight(java.awt.Component component) {
        return component.getFontMetrics(component.getFont()).getHeight();
    }

    /** True when {@code point} hits {@code bounds}, with a small margin: the painted switch is a small target. */
    public static boolean switchHit(Rectangle bounds, int fontHeight, java.awt.Point point) {
        Rectangle target = new Rectangle(bounds);
        int slack = Math.max(3, fontHeight / 4);
        target.grow(slack, slack);
        return target.contains(point);
    }

    /** Paints the compact enabled switch; {@code active} false (list locked) draws it faded. */
    public static void paintSwitch(Graphics2D graphics, boolean enabled, boolean active, Rectangle bounds) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            if (!active) g.setComposite(java.awt.AlphaComposite.getInstance(java.awt.AlphaComposite.SRC_OVER, 0.45f));
            paintSwitch(g, enabled, bounds);
        } finally {
            g.dispose();
        }
    }

    private static void paintSwitch(Graphics2D graphics, boolean enabled, Rectangle bounds) {
        int arc = bounds.height;
        graphics.setColor(enabled ? UiPalette.switchOn() : UiPalette.Tone.MUTED.background());
        graphics.fillRoundRect(bounds.x, bounds.y, bounds.width, bounds.height, arc, arc);
        int inset = Math.max(2, bounds.height / 6);
        int dot = Math.max(2, bounds.height - inset * 2);
        int x = enabled ? bounds.x + bounds.width - inset - dot : bounds.x + inset;
        if (!enabled || UiTheme.isDark()) { // 3:1 on dark panels, selected and hovered rows; the muted track alone vanishes
            graphics.setColor(enabled ? UiPalette.selectionBar() : UiPalette.muted());
            graphics.drawRoundRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1, arc, arc);
        }
        graphics.setColor(enabled ? UiPalette.onAccent() : UiPalette.muted());
        graphics.fillOval(x, bounds.y + inset, dot, dot);
    }

    @Override
    public int getIconWidth() {
        return diameter;
    }

    @Override
    public int getIconHeight() {
        return diameter;
    }

    @Override
    public void paintIcon(Component component, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setComposite(AlphaComposite.SrcOver.derive(alpha));
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            float stroke = Math.max(1f, diameter / 12f);
            g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            if (shape == Shape.EMPTY) {
                g.setColor(UiPalette.muted());
                g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                        10f, new float[]{stroke * 2f, stroke * 2f}, 0f));
                int inset = Math.max(1, Math.round(stroke));
                g.drawOval(x + inset, y + inset, diameter - inset * 2 - 1, diameter - inset * 2 - 1);
                return;
            }
            g.setColor(fill());
            g.fillOval(x, y, diameter, diameter);
            g.setColor(glyph());
            switch (shape) {
                case PERSON -> paintInitials(g, x, y);
                case ANONYMOUS -> paintAnonymous(g, x, y, stroke);
                case GENERAL -> paintGlobe(g, x, y);
                case STANDALONE -> paintPlug(g, x, y);
                case EMPTY -> { }
            }
        } finally {
            g.dispose();
        }
    }

    private Color fill() {
        return switch (shape) {
            case PERSON -> colour(colourKey);
            case ANONYMOUS -> UiPalette.Tone.MUTED.background();
            case GENERAL -> UiTheme.pick(new Color(0xE2E8F0), new Color(0x37414F));
            case STANDALONE -> UiTheme.pick(new Color(0xF6E3D6), new Color(0x4A3426));
            case EMPTY -> UiPalette.panel();
        };
    }

    private Color glyph() {
        return switch (shape) {
            case PERSON -> ink(colourKey);
            case ANONYMOUS -> UiPalette.Tone.MUTED.foreground();
            case GENERAL -> UiTheme.pick(new Color(0x334155), new Color(0xCBD5E1));
            case STANDALONE -> UiTheme.pick(new Color(0x9A3412), new Color(0xF3C4A4));
            case EMPTY -> UiPalette.muted();
        };
    }

    private void paintInitials(Graphics2D g, int x, int y) {
        String text = initials(name);
        Font base = g.getFont();
        Font font = base.deriveFont(Font.BOLD, Math.max(7f, diameter * 0.42f));
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        g.drawString(text, x + (diameter - metrics.stringWidth(text)) / 2,
                y + (diameter - metrics.getHeight()) / 2 + metrics.getAscent());
    }

    private void paintAnonymous(Graphics2D g, int x, int y, float stroke) {
        double left = x + diameter * 0.25;
        double right = x + diameter * 0.75;
        double top = y + diameter * 0.28;
        double bottom = y + diameter * 0.72;
        Path2D body = new Path2D.Double();
        body.moveTo(left, bottom);
        body.lineTo(left, top + diameter * 0.12);
        body.curveTo(left, top - diameter * 0.08, right, top - diameter * 0.08, right, top + diameter * 0.12);
        body.lineTo(right, bottom);
        body.quadTo(x + diameter * 0.67, y + diameter * 0.61, x + diameter * 0.58, bottom);
        body.quadTo(x + diameter * 0.50, y + diameter * 0.61, x + diameter * 0.42, bottom);
        body.quadTo(x + diameter * 0.33, y + diameter * 0.61, left, bottom);
        g.draw(body);
        int eye = Math.max(1, Math.round(stroke));
        g.fillOval(Math.round(x + diameter * 0.37f), Math.round(y + diameter * 0.42f), eye, eye);
        g.fillOval(Math.round(x + diameter * 0.59f), Math.round(y + diameter * 0.42f), eye, eye);
    }

    private void paintGlobe(Graphics2D g, int x, int y) {
        int inset = Math.max(3, diameter / 5);
        int size = diameter - inset * 2;
        g.drawOval(x + inset, y + inset, size, size);
        g.drawOval(x + diameter / 3, y + inset, diameter / 3, size);
        g.drawLine(x + inset, y + diameter / 2, x + diameter - inset, y + diameter / 2);
    }

    private void paintPlug(Graphics2D g, int x, int y) {
        int left = x + diameter / 3;
        int right = x + diameter * 2 / 3;
        int top = y + diameter / 4;
        int middle = y + diameter / 2;
        g.drawLine(left, top, left, middle);
        g.drawLine(right, top, right, middle);
        g.drawLine(left - diameter / 10, middle, right + diameter / 10, middle);
        g.drawArc(left - diameter / 10, middle - diameter / 8, right - left + diameter / 5,
                diameter / 3, 180, 180);
        g.drawLine(x + diameter / 2, middle + diameter / 6, x + diameter / 2, y + diameter * 3 / 4);
    }
}
