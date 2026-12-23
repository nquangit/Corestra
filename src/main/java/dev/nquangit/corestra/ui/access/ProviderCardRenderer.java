package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiTheme;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.ListCellRenderer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Paints one Auth Provider as a compact, fixed-size card in a wrapping list. */
public final class ProviderCardRenderer extends JComponent implements ListCellRenderer<AuthProvider>,
        dev.nquangit.corestra.ui.component.PaintedHints.Source {
    static final String HOVER_KEY = "corestra.providerCard.hover";

    enum Kind { SIGV4, TOKEN, COOKIE, FLOW }

    /** All controller-derived card data, captured outside the paint path. */
    public record CardData(String displayName, AuthProvidersPanel.Health health,
                           String loginFlow, String refreshFlow, String validateFlow, String keepAliveFlow,
                           int injectionRules, int successRules, int failureRules, List<AuthProfile> users) {
        public CardData {
            users = users == null ? List.of() : List.copyOf(users);
        }
    }

    private final Function<AuthProvider, CardData> data;
    private AuthProvider provider;
    private CardData card;
    private boolean selected;
    private boolean hovered;
    private Color listBackground;
    private final dev.nquangit.corestra.ui.component.PaintedHints hints = new dev.nquangit.corestra.ui.component.PaintedHints();

    /** Creates a renderer backed by precomputed data for each provider. */
    public ProviderCardRenderer(Function<AuthProvider, CardData> data) {
        this.data = Objects.requireNonNull(data, "data");
        setOpaque(false);
    }

    @Override
    public Component getListCellRendererComponent(JList<? extends AuthProvider> list, AuthProvider value, int index,
                                                   boolean isSelected, boolean cellHasFocus) {
        provider = value;
        card = value == null ? null : data.apply(value);
        selected = isSelected;
        hovered = Objects.equals(index, list.getClientProperty(HOVER_KEY));
        listBackground = list.getBackground();
        setFont(list.getFont());
        setEnabled(list.isEnabled());
        return this;
    }

    /** Hints only over the parts that hide something: kind icon, flow chips, Health, clipped text, user avatars. */
    @Override
    public String hintAt(java.awt.Point point) {
        return hints.at(this, point, this::paintComponent);
    }

    /** The card's kind glyph on its tinted tile, as an icon (drawer titles). */
    static javax.swing.Icon kindIcon(AuthProvider provider, int size) {
        Kind kind = kind(provider);
        return new javax.swing.Icon() {
            @Override public void paintIcon(Component c, java.awt.Graphics graphics, int x, int y) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(withAlpha(kindColor(kind), UiTheme.isDark() ? 64 : 30));
                    g.fillRoundRect(x, y, size, size, size / 3, size / 3);
                    paintKind(g, kind, kindColor(kind), x, y, size);
                } finally {
                    g.dispose();
                }
            }
            @Override public int getIconWidth() { return size; }
            @Override public int getIconHeight() { return size; }
        };
    }

    static String kindHint(Kind kind) {
        return switch (kind) {
            case SIGV4 -> "Signs requests with AWS SigV4";
            case TOKEN -> "Sends a token in the Authorization header";
            case COOKIE -> "Sends a session cookie";
            case FLOW -> "Logs in with its flows (no Authorization or cookie rule)";
        } + " — read from its injection rules";
    }

    static Kind kind(AuthProvider provider) {
        if (provider.injectionRules().stream().anyMatch(rule -> rule.location() == AuthInjectionLocation.AWS_SIGV4)) {
            return Kind.SIGV4;
        }
        if (provider.injectionRules().stream().anyMatch(rule -> rule.location() == AuthInjectionLocation.HEADER
                && "Authorization".equalsIgnoreCase(rule.target()))) return Kind.TOKEN;
        if (provider.injectionRules().stream().anyMatch(rule -> rule.location() == AuthInjectionLocation.COOKIE)) {
            return Kind.COOKIE;
        }
        return Kind.FLOW;
    }

    static Color kindColor(Kind kind) {
        return switch (kind) {
            case SIGV4 -> UiTheme.pick(new Color(0xB54708), new Color(0xDE8250));
            case TOKEN -> UiTheme.pick(new Color(0x2563BE), new Color(0x79A9E8));
            case COOKIE -> UiTheme.pick(new Color(0x9A5209), new Color(0xD09050));
            case FLOW -> UiTheme.pick(new Color(0x0F766E), new Color(0x69AAA4));
        };
    }

    static Rectangle toggleBounds(int cellWidth, int cellHeight, int fontHeight) {
        int margin = Math.max(3, fontHeight / 4);
        int pad = Math.max(6, fontHeight / 2);
        int innerX = margin + pad;
        int innerRight = cellWidth - margin - pad;
        int top = margin + pad;
        int iconSize = Math.round(fontHeight * 2.2f);
        Rectangle toggle = ActorAvatar.switchBounds(innerRight - innerX, iconSize, fontHeight);
        toggle.translate(innerX, top);
        return toggle;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        if (provider == null || card == null) return;
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Font body = getFont();
            Font bold = body.deriveFont(Font.BOLD);
            Font small = body.deriveFont(Math.max(9f, body.getSize2D() - 1f));
            Font smallBold = small.deriveFont(Font.BOLD);
            int fh = ActorAvatar.geometryFontHeight(this); // same height the hit test uses
            int margin = Math.max(3, fh / 4);
            int pad = Math.max(6, fh / 2);
            int x = margin;
            int y = margin;
            int width = getWidth() - margin * 2;
            int height = getHeight() - margin * 2;
            Color fill = selected ? UiPalette.selectionBackground()
                    : hovered ? UiPalette.shade(UiPalette.surface(), 0.06f) : UiPalette.surface();
            g.setColor(fill == null ? listBackground : fill);
            g.fillRoundRect(x, y, width - 1, height - 1, fh, fh);
            g.setColor(selected ? UiPalette.accent() : UiPalette.line());
            g.setStroke(new BasicStroke(selected ? 2f : 1f));
            g.drawRoundRect(x, y, width - 1, height - 1, fh, fh);

            int innerX = x + pad;
            int innerRight = x + width - pad;
            int top = y + pad;
            int iconSize = Math.round(fh * 2.2f);
            Kind kind = kind(provider);
            Color kindColor = kindColor(kind);
            g.setColor(withAlpha(kindColor, UiTheme.isDark() ? 64 : 30));
            g.fillRoundRect(innerX, top, iconSize, iconSize, fh / 2, fh / 2);
            paintKind(g, kind, kindColor, innerX, top, iconSize);
            hints.add(innerX, top, iconSize, iconSize, kindHint(kind));

            Rectangle toggle = toggleBounds(getWidth(), getHeight(), fh);
            if (!provider.archived()) ActorAvatar.paintSwitch(g, provider.enabled(), isEnabled(), toggle);
            int textX = innerX + iconSize + Math.max(6, fh / 2);
            int textRight = toggle.x - Math.max(5, fh / 3);
            Color text = provider.enabled() && !provider.archived() && isEnabled() ? UiPalette.text() : UiPalette.muted();
            g.setFont(bold);
            g.setColor(text);
            FontMetrics boldMetrics = g.getFontMetrics();
            String title = fit(card.displayName(), boldMetrics, textRight - textX);
            g.drawString(title, textX, top + boldMetrics.getAscent());
            hints.clipped(card.displayName(), title, textX, top + boldMetrics.getAscent(), boldMetrics);
            g.setFont(small);
            g.setColor(UiPalette.muted());
            FontMetrics smallMetrics = g.getFontMetrics();
            String description = provider.description().isBlank() ? "No description" : provider.description();
            String shownDescription = fit(description, smallMetrics, textRight - textX);
            int descriptionBaseline = top + boldMetrics.getHeight() + smallMetrics.getAscent();
            g.drawString(shownDescription, textX, descriptionBaseline);
            hints.clipped(description, shownDescription, textX, descriptionBaseline, smallMetrics);

            int row = top + iconSize + Math.max(4, fh / 3);
            int chipGap = Math.max(3, fh / 4);
            int chipWidth = Math.max(1, (innerRight - innerX - chipGap * 3) / 4);
            String[] flowLabels = {"Login", "Refresh", "Validate", "Keep-alive"};
            String[] flowNames = {card.loginFlow(), card.refreshFlow(), card.validateFlow(), card.keepAliveFlow()};
            for (int i = 0; i < flowLabels.length; i++) {
                boolean present = flowNames[i] != null && !flowNames[i].isBlank();
                int chipX = innerX + i * (chipWidth + chipGap);
                paintFlowChip(g, flowLabels[i], present, chipX, row, chipWidth, fh + 2, smallBold);
                if (present) hints.add(chipX, row, chipWidth, fh + 2, flowLabels[i] + " flow: " + flowNames[i]);
            }

            row += fh + Math.max(5, fh / 2);
            g.setFont(smallBold);
            FontMetrics pillMetrics = g.getFontMetrics();
            int healthWidth = Math.min(Math.round(fh * 7f), pillMetrics.stringWidth(card.health().text()) + fh + 8);
            StatusPill.paint(g, card.health().text(), card.health().tone(), innerX, row, healthWidth, fh + 4, 0f);
            hints.add(innerX, row, healthWidth, fh + 4, card.health().detail());
            int infoX = innerX + healthWidth + Math.max(5, fh / 3);
            g.setFont(small);
            g.setColor(UiPalette.muted());
            String info = ttl(provider.stateTtlSeconds()) + "  ·  Inject " + card.injectionRules()
                    + " · OK " + card.successRules() + " · Fail " + card.failureRules();
            String shownInfo = fit(info, g.getFontMetrics(), innerRight - infoX);
            int infoBaseline = row + (fh + 4 - g.getFontMetrics().getHeight()) / 2 + g.getFontMetrics().getAscent();
            g.drawString(shownInfo, infoX, infoBaseline);
            hints.clipped(info, shownInfo, infoX, infoBaseline, g.getFontMetrics());

            row += fh + Math.max(6, fh / 2);
            g.setFont(small);
            g.setColor(UiPalette.muted());
            if (card.users().isEmpty()) {
                g.drawString("No users yet", innerX, row + g.getFontMetrics().getAscent());
            } else {
                String used = "Used by";
                g.drawString(used, innerX, row + g.getFontMetrics().getAscent());
                int avatar = Math.round(fh * 1.4f);
                int avatarX = innerX + g.getFontMetrics().stringWidth(used) + Math.max(6, fh / 2);
                int count = Math.min(5, card.users().size());
                int advance = avatar + Math.max(2, fh / 6); // side by side: overlapping hid the initials
                for (int i = 0; i < count; i++) {
                    AuthProfile user = card.users().get(i);
                    int ax = avatarX + i * advance;
                    g.setColor(fill);
                    g.fillOval(ax - 1, row - 1, avatar + 2, avatar + 2);
                    ActorAvatar.person(user.name(), user.role().isBlank() ? user.name() : user.role(), avatar)
                            .paintIcon(this, g, ax, row);
                }
                int rest = card.users().size() - count;
                int usersRight = avatarX + count * advance;
                if (rest > 0) {
                    int moreX = avatarX + count * advance + 1;
                    g.setColor(UiPalette.muted());
                    g.drawString("+" + rest, moreX, row + g.getFontMetrics().getAscent());
                    usersRight = moreX + g.getFontMetrics().stringWidth("+" + rest);
                }
                hints.add(avatarX, row, usersRight - avatarX, avatar, card.users().stream().map(AuthProfile::name)
                        .collect(java.util.stream.Collectors.joining("\n"))); // initials alone do not say who
            }
        } finally {
            g.dispose();
        }
    }

    static void paintKind(Graphics2D g, Kind kind, Color color, int x, int y, int size) {
        Graphics2D icon = (Graphics2D) g.create();
        try {
            icon.setColor(color);
            float stroke = Math.max(1.4f, size / 12f);
            icon.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int left = x + size / 4;
            int right = x + size * 3 / 4;
            int top = y + size / 4;
            int bottom = y + size * 3 / 4;
            switch (kind) {
                case SIGV4 -> {
                    int d = size / 3;
                    icon.drawOval(left, y + (size - d) / 2, d, d);
                    int cy = y + size / 2;
                    icon.drawLine(left + d, cy, right, cy);
                    icon.drawLine(right - size / 8, cy, right - size / 8, cy + size / 7);
                    icon.drawLine(right, cy, right, cy + size / 9);
                }
                case TOKEN -> {
                    icon.drawRoundRect(left, y + size * 5 / 12, size / 2, size / 3, size / 9, size / 9);
                    icon.drawArc(x + size * 3 / 8, top, size / 4, size / 3, 0, 180);
                    icon.fillOval(x + size / 2 - 1, y + size * 7 / 12, 3, 3);
                }
                case COOKIE -> {
                    Path2D cookie = new Path2D.Double();
                    cookie.moveTo(x + size * 0.55, top);
                    cookie.curveTo(x + size * 0.48, y + size * 0.38, x + size * 0.62, y + size * 0.48,
                            right, y + size * 0.48);
                    cookie.curveTo(right, bottom, left, bottom, left, y + size * 0.48);
                    cookie.curveTo(left, y + size * 0.32, x + size * 0.40, top, x + size * 0.55, top);
                    icon.draw(cookie);
                    int dot = Math.max(2, size / 12);
                    icon.fillOval(x + size * 2 / 5, y + size / 2, dot, dot);
                    icon.fillOval(x + size * 3 / 5, y + size * 3 / 5, dot, dot);
                }
                case FLOW -> {
                    int node = Math.max(3, size / 7);
                    int ax = left, ay = y + size / 3;
                    int bx = right - node, by = ay;
                    int cx = x + (size - node) / 2, cy = bottom - node;
                    icon.drawLine(ax + node, ay + node / 2, bx, by + node / 2);
                    icon.drawLine(ax + node / 2, ay + node, cx + node / 2, cy);
                    icon.drawLine(bx + node / 2, by + node, cx + node / 2, cy);
                    icon.fillOval(ax, ay, node, node);
                    icon.fillOval(bx, by, node, node);
                    icon.fillOval(cx, cy, node, node);
                }
            }
        } finally {
            icon.dispose();
        }
    }

    // Set flows: filled OK chip with a check mark; unset: dashed outline. A thin green outline was too easy to miss.
    private static void paintFlowChip(Graphics2D g, String text, boolean present, int x, int y, int width, int height,
                                      Font font) {
        int arc = height / 2;
        if (present) {
            g.setColor(UiPalette.Tone.OK.background());
            g.fillRoundRect(x, y, width, height, arc, arc);
        } else {
            g.setColor(UiPalette.line());
            g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f, new float[]{3f, 2f}, 0f));
            g.drawRoundRect(x, y, width - 1, height - 1, arc, arc);
        }
        g.setFont(present ? font : font.deriveFont(Font.PLAIN));
        FontMetrics metrics = g.getFontMetrics();
        int textX = x + Math.max(4, height / 4);
        int baseline = y + (height - metrics.getHeight()) / 2 + metrics.getAscent();
        if (present) {
            g.setColor(UiPalette.Tone.OK.foreground());
            int mark = Math.max(5, metrics.getAscent() * 2 / 3);
            int markY = baseline - mark;
            g.setStroke(new BasicStroke(Math.max(1.4f, height / 10f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawPolyline(new int[]{textX, textX + mark * 2 / 5, textX + mark},
                    new int[]{markY + mark / 2, markY + mark * 9 / 10, markY + mark / 8}, 3);
            textX += mark + Math.max(3, height / 5);
        } else {
            g.setColor(UiPalette.muted());
        }
        g.drawString(fit(text, metrics, x + width - textX - 4), textX, baseline);
    }

    static String fit(String text, FontMetrics metrics, int width) {
        String value = text == null ? "" : text;
        if (width <= 0) return "";
        if (metrics.stringWidth(value) <= width) return value;
        for (int end = value.length() - 1; end > 0; end--) {
            String candidate = value.substring(0, end) + "…";
            if (metrics.stringWidth(candidate) <= width) return candidate;
        }
        return metrics.stringWidth("…") <= width ? "…" : "";
    }

    static String ttl(long seconds) {
        if (seconds <= 0L) return "TTL —";
        if (seconds % 3_600L == 0L) return "TTL " + seconds / 3_600L + "h";
        if (seconds % 60L == 0L) return "TTL " + seconds / 60L + "m";
        return "TTL " + seconds + "s";
    }

    private static Color withAlpha(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha);
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(getFont());
        return new Dimension(metrics.getHeight() * 22, Math.round(metrics.getHeight() * 8.5f));
    }

    // Renderer performance: configuration does not need a component-tree layout pass.
    @Override public void revalidate() { }
    @Override public void repaint() { }
    @Override public void repaint(long tm, int x, int y, int width, int height) { }
}
