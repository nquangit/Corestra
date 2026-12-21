package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.http.transform.Totp;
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
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Paints Auth Profile group headings (foldable: ▾/▸, folded = a valid/expired summary), two-line actor rows
 * (zebra within a group; the provider's Anonymous profile as a thin line) and, in the card layout
 * ({@link #CARDS} client property on the list), small actor cards.
 */
public final class ProfileRowRenderer extends JComponent implements ListCellRenderer<Object>,
        dev.nquangit.corestra.ui.component.PaintedHints.Source {
    /** List client property: Boolean.TRUE = card layout (HORIZONTAL_WRAP, fixed cell size). */
    static final String CARDS = "corestra.authProfiles.cards";
    private static final DateTimeFormatter UPDATED = DateTimeFormatter.ofPattern("HH:mm")
            .withZone(ZoneId.systemDefault());

    private Object value;
    private boolean selected;
    private boolean cards;
    private boolean zebra;
    private boolean first;
    private Color background;

    /** Creates an Auth Profile row renderer. */
    public ProfileRowRenderer() {
        setOpaque(false);
    }

    @Override
    public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected,
                                                   boolean cellHasFocus) {
        this.value = value;
        selected = isSelected && value instanceof AuthProfile;
        cards = Boolean.TRUE.equals(list.getClientProperty(CARDS));
        zebra = !cards && value instanceof AuthProfile && positionInGroup(list, index) % 2 == 1;
        first = index == 0 || list.getModel().getElementAt(index - 1) instanceof ProfileRows.Header; // no gap under a folded group
        background = list.getBackground();
        setFont(list.getFont());
        setEnabled(list.isEnabled());
        return this;
    }

    private final dev.nquangit.corestra.ui.component.PaintedHints hints = new dev.nquangit.corestra.ui.component.PaintedHints();

    /** Hints only where something is hidden: the exact expiry behind a relative pill, clipped names and text. */
    @Override
    public String hintAt(java.awt.Point point) {
        return hints.at(this, point, this::paintComponent);
    }

    /** Configures this renderer to paint {@code header} outside a list (the card layout's group strips). */
    Component header(ProfileRows.Header header, boolean firstGroup, JComponent host) {
        value = header;
        selected = false;
        cards = false;
        zebra = false;
        first = firstGroup;
        background = host.getBackground();
        setFont(host.getFont());
        setEnabled(host.isEnabled());
        return this;
    }

    private static int positionInGroup(JList<?> list, int index) {
        int position = 0;
        for (int i = index - 1; i >= 0 && !(list.getModel().getElementAt(i) instanceof ProfileRows.Header); i--) position++;
        return position;
    }

    /** Card size for font height {@code fh} (fixed cell size of the card layout). */
    static Dimension cardSize(int fh) {
        return new Dimension(fh * 17, Math.round(fh * 4.7f));
    }

    @Override
    public Dimension getPreferredSize() {
        int fh = getFontMetrics(getFont()).getHeight();
        if (cards) return cardSize(fh);
        if (value instanceof ProfileRows.Header) return new Dimension(1, Math.round(fh * (first ? 1.9f : 3.0f)));
        if (value instanceof AuthProfile profile && profile.anonymous()) return new Dimension(1, Math.round(fh * 1.6f));
        return new Dimension(1, Math.round(fh * 2.6f));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(selected && !cards ? UiPalette.selectionBackground() : background);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (zebra && !selected) {
                g.setColor(UiTheme.pick(new Color(0, 0, 0, 11), new Color(255, 255, 255, 9)));
                g.fillRect(0, 0, getWidth(), getHeight());
            }
            if (value instanceof ProfileRows.Header header) paintHeader(g, header);
            else if (value instanceof AuthProfile profile && cards) paintCard(g, profile);
            else if (value instanceof AuthProfile profile && profile.anonymous()) paintAnonymous(g, profile);
            else if (value instanceof AuthProfile profile) paintProfile(g, profile);
        } finally {
            g.dispose();
        }
    }

    /**
     * Group heading = a tinted band with lines above and below, after an empty gap (none above the first group):
     * the groups read as separate blocks, not as one long list.
     */
    private void paintHeader(Graphics2D g, ProfileRows.Header header) {
        Font font = getFont().deriveFont(Font.BOLD);
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        int fh = metrics.getHeight();
        int pad = Math.max(5, fh / 2);
        int band = Math.round(fh * 1.75f);
        int top = getHeight() - band;
        g.setColor(UiPalette.panel());
        g.fillRect(0, top, getWidth(), band);
        g.setColor(UiPalette.line());
        g.drawLine(0, top, getWidth(), top);
        g.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
        int middle = top + band / 2;
        g.setColor(UiPalette.text());
        int chevron = Math.max(6, fh / 2);
        paintChevron(g, header.collapsed(), pad, middle, chevron);
        int x = pad + chevron + Math.max(5, fh / 3);
        int icon = Math.round(fh * 1.15f);
        if (header.providerOrNull() != null) {
            ProviderCardRenderer.Kind kind = ProviderCardRenderer.kind(header.providerOrNull());
            ProviderCardRenderer.paintKind(g, kind, ProviderCardRenderer.kindColor(kind), x, middle - icon / 2, icon);
            x += icon + Math.max(5, fh / 3);
        }
        int baseline = middle - metrics.getHeight() / 2 + metrics.getAscent();
        g.setColor(UiPalette.text());
        g.setFont(font);
        String title = ProviderCardRenderer.fit(header.title(), metrics, getWidth() - x - pad);
        g.drawString(title, x, baseline);
        hints.clipped(header.title(), title, x, baseline, metrics);
        x += metrics.stringWidth(title) + Math.max(6, fh / 3);
        g.setFont(getFont());
        g.setColor(UiPalette.muted());
        String count = header.count() == 1 ? "1 profile" : header.count() + " profiles";
        if (x + g.getFontMetrics().stringWidth(count) < getWidth() - pad) {
            g.drawString(count, x, baseline);
            x += g.getFontMetrics().stringWidth(count) + Math.max(9, fh / 2);
        }
        if (header.collapsed()) paintSummary(g, header, x, middle, fh);
    }

    private static void paintChevron(Graphics2D g, boolean collapsed, int x, int middle, int size) {
        java.awt.geom.Path2D arrow = new java.awt.geom.Path2D.Float();
        if (collapsed) { // ▸
            arrow.moveTo(x + size * 0.25, middle - size / 2.0);
            arrow.lineTo(x + size * 0.85, middle);
            arrow.lineTo(x + size * 0.25, middle + size / 2.0);
        } else { // ▾
            arrow.moveTo(x, middle - size * 0.3);
            arrow.lineTo(x + size, middle - size * 0.3);
            arrow.lineTo(x + size / 2.0, middle + size * 0.35);
        }
        arrow.closePath();
        g.fill(arrow);
    }

    /** Folded group: "2 valid", "1 expired" pills after the title, while they fit. */
    private int paintSummary(Graphics2D g, ProfileRows.Header header, int x, int middle, int fh) {
        long now = System.currentTimeMillis();
        int valid = 0;
        int expired = 0;
        for (AuthProfile profile : header.profiles()) {
            UiPalette.Tone tone = AuthProfilesPanel.authState(profile, now).tone();
            if (tone == UiPalette.Tone.OK || tone == UiPalette.Tone.INFO) valid++;
            if (tone == UiPalette.Tone.BAD) expired++;
        }
        Font font = getFont().deriveFont(Font.BOLD, Math.max(9f, getFont().getSize2D() - 1f));
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        int height = metrics.getHeight() + 2;
        for (Object[] part : new Object[][]{{valid, " valid", UiPalette.Tone.OK}, {expired, " expired", UiPalette.Tone.BAD}}) {
            if ((int) part[0] == 0) continue;
            String text = part[0] + (String) part[1];
            int width = metrics.stringWidth(text) + metrics.getHeight() + 18; // StatusPill padding + slack
            if (x + width > getWidth() - fh) break;
            StatusPill.paint(g, text, (UiPalette.Tone) part[2], x, middle - height / 2, width, height, 0.5f);
            x += width + Math.max(4, fh / 3);
        }
        return x + Math.max(3, fh / 4);
    }

    private void paintAnonymous(Graphics2D g, AuthProfile profile) {
        Font small = getFont().deriveFont(Math.max(9f, getFont().getSize2D() - 1f));
        int fh = ActorAvatar.geometryFontHeight(this);
        int pad = Math.max(5, fh / 2);
        if (selected) {
            g.setColor(UiPalette.selectionBar());
            g.fillRect(0, 0, Math.max(2, fh / 5), getHeight());
        }
        int avatarSize = Math.round(fh * 1.15f);
        int avatarX = pad + Math.max(2, fh / 4) + Math.round(fh * 0.42f); // centred under the row avatars
        ActorAvatar avatar = ActorAvatar.anonymous(avatarSize);
        if (!profile.enabled() || !isEnabled()) avatar = avatar.dimmed();
        avatar.paintIcon(this, g, avatarX, (getHeight() - avatarSize) / 2);
        Rectangle toggle = ActorAvatar.switchBounds(getWidth(), getHeight(), fh);
        ActorAvatar.paintSwitch(g, profile.enabled(), isEnabled(), toggle);
        g.setFont(small);
        FontMetrics metrics = g.getFontMetrics();
        int textX = pad + Math.max(2, fh / 4) + Math.round(fh * 2f) + Math.max(7, fh / 2);
        g.setColor(UiPalette.muted());
        String line = profile.name() + " · sends no credentials";
        String shown = ProviderCardRenderer.fit(line, metrics, Math.max(0, toggle.x - Math.max(6, fh / 2) - textX));
        int baseline = (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
        g.drawString(shown, textX, baseline);
        hints.clipped(line, shown, textX, baseline, metrics);
    }

    /** Switch of a card cell (top-right of the card); paint and hit test share it. */
    static Rectangle cardToggleBounds(int cellWidth, int cellHeight, int fh) {
        int margin = Math.max(3, fh / 4);
        int pad = Math.max(6, fh / 2);
        int avatar = Math.round(fh * 1.9f);
        Rectangle toggle = ActorAvatar.switchBounds(cellWidth - margin - pad + Math.max(3, fh / 3), avatar, fh);
        toggle.y += margin + pad;
        return toggle;
    }

    private void paintCard(Graphics2D g, AuthProfile profile) {
        Font body = getFont();
        Font bold = body.deriveFont(Font.BOLD);
        Font small = body.deriveFont(Math.max(9f, body.getSize2D() - 1f));
        int fh = ActorAvatar.geometryFontHeight(this);
        int margin = Math.max(3, fh / 4);
        int pad = Math.max(6, fh / 2);
        int arc = Math.max(8, fh / 2);
        int w = getWidth() - margin * 2;
        int h = getHeight() - margin * 2;
        g.setColor(selected ? UiPalette.selectionBackground() : background);
        g.fillRoundRect(margin, margin, w, h, arc, arc);
        g.setColor(selected ? UiPalette.selectionBar() : UiPalette.line());
        g.setStroke(new BasicStroke(selected ? 2f : 1f));
        g.drawRoundRect(margin, margin, w - 1, h - 1, arc, arc);
        g.setStroke(new BasicStroke(1f));

        int avatarSize = Math.round(fh * 1.9f);
        int x = margin + pad;
        int y = margin + pad;
        ActorAvatar avatar = profile.anonymous() ? ActorAvatar.anonymous(avatarSize)
                : ActorAvatar.person(profile.name(), profile.role().isBlank() ? profile.name() : profile.role(), avatarSize);
        if (!profile.enabled() || !isEnabled()) avatar = avatar.dimmed();
        avatar.paintIcon(this, g, x, y);
        Rectangle toggle = cardToggleBounds(getWidth(), getHeight(), fh);
        ActorAvatar.paintSwitch(g, profile.enabled(), isEnabled(), toggle);

        int textX = x + avatarSize + Math.max(6, fh / 3);
        int textRight = toggle.x - Math.max(5, fh / 3);
        g.setFont(bold);
        FontMetrics boldMetrics = g.getFontMetrics();
        int nameBaseline = y + avatarSize / 2 - 1;
        g.setColor(profile.enabled() && isEnabled() ? UiPalette.text() : UiPalette.muted());
        String name = ProviderCardRenderer.fit(profile.name(), boldMetrics, Math.max(0, textRight - textX));
        g.drawString(name, textX, nameBaseline);
        hints.clipped(profile.name(), name, textX, nameBaseline, boldMetrics);
        int chipX = textX + boldMetrics.stringWidth(name) + Math.max(4, fh / 4);
        if (!profile.anonymous() && !profile.role().isBlank() && chipX < textRight) paintChip(g, profile.role(), chipX, nameBaseline, textRight - chipX, small);

        g.setFont(small);
        FontMetrics smallMetrics = g.getFontMetrics();
        g.setColor(UiPalette.muted());
        String credential = credentialSummary(profile);
        String shownCredential = ProviderCardRenderer.fit(credential, smallMetrics, Math.max(0, margin + w - pad - textX));
        g.drawString(shownCredential, textX, nameBaseline + smallMetrics.getHeight());
        hints.clipped(credential, shownCredential, textX, nameBaseline + smallMetrics.getHeight(), smallMetrics);

        long now = System.currentTimeMillis();
        AuthProfilesPanel.AuthStateLabel state = AuthProfilesPanel.authState(profile, now);
        String pill = pillText(profile, state, now);
        g.setFont(small.deriveFont(Font.BOLD));
        FontMetrics pillMetrics = g.getFontMetrics();
        int pillHeight = fh + 2;
        int pillY = margin + h - pad - pillHeight + Math.max(1, fh / 6);
        int pillWidth = Math.min(w - pad * 2, pillMetrics.stringWidth(pill) + pillMetrics.getHeight() + 18);
        StatusPill.paint(g, pill, state.tone(), x, pillY, pillWidth, pillHeight, 0f);
        if (!pill.equals(state.text())) hints.add(x, pillY, pillWidth, pillHeight, state.text());
        boolean totp = !AuthProfilesPanel.splitTotp(profile.credentials()).get(true).isEmpty();
        int totpX = x + pillWidth + Math.max(5, fh / 3);
        if (totp) paintChip(g, "TOTP", totpX, pillY + (pillHeight - smallMetrics.getHeight()) / 2 + smallMetrics.getAscent() + 1,
                margin + w - pad - totpX, small);
    }

    private void paintProfile(Graphics2D g, AuthProfile profile) {
        Font body = getFont();
        Font bold = body.deriveFont(Font.BOLD);
        Font small = body.deriveFont(Math.max(9f, body.getSize2D() - 1f));
        Font smallBold = small.deriveFont(Font.BOLD);
        int fh = ActorAvatar.geometryFontHeight(this); // same height the hit test uses
        int pad = Math.max(5, fh / 2);
        if (selected) {
            g.setColor(UiPalette.selectionBar());
            g.fillRect(0, 0, Math.max(2, fh / 5), getHeight());
        }
        int avatarSize = Math.round(fh * 2f);
        int avatarX = pad + Math.max(2, fh / 4);
        int avatarY = (getHeight() - avatarSize) / 2;
        ActorAvatar avatar = ActorAvatar.person(profile.name(), profile.role().isBlank() ? profile.name() : profile.role(), avatarSize);
        if (!profile.enabled() || !isEnabled()) avatar = avatar.dimmed();
        avatar.paintIcon(this, g, avatarX, avatarY);
        Rectangle toggle = ActorAvatar.switchBounds(getWidth(), getHeight(), fh);
        ActorAvatar.paintSwitch(g, profile.enabled(), isEnabled(), toggle);
        long now = System.currentTimeMillis();
        AuthProfilesPanel.AuthStateLabel state = AuthProfilesPanel.authState(profile, now);
        String pill = pillText(profile, state, now);
        g.setFont(smallBold);
        FontMetrics pillMetrics = g.getFontMetrics();
        int pillWidth = Math.min(Math.round(fh * 10f), pillMetrics.stringWidth(pill) + fh + 8);
        int right = toggle.x - Math.max(5, fh / 3);
        int pillX = Math.max(0, right - pillWidth);
        StatusPill.paint(g, pill, state.tone(), pillX, Math.max(1, fh / 5), pillWidth, fh + 4, 1f);
        if (!pill.equals(state.text())) hints.add(pillX, Math.max(1, fh / 5), pillWidth, fh + 4, state.text());

        int textX = avatarX + avatarSize + Math.max(7, fh / 2);
        int textRight = pillX - Math.max(6, fh / 2);
        int firstBaseline = Math.max(fh, getHeight() / 2 - 1);
        g.setFont(bold);
        g.setColor(profile.enabled() && isEnabled() ? UiPalette.text() : UiPalette.muted());
        FontMetrics boldMetrics = g.getFontMetrics();
        String name = ProviderCardRenderer.fit(profile.name(), boldMetrics, Math.max(0, textRight - textX));
        g.drawString(name, textX, firstBaseline);
        hints.clipped(profile.name(), name, textX, firstBaseline, boldMetrics);
        int chipX = textX + boldMetrics.stringWidth(name) + Math.max(5, fh / 3);
        if (!profile.role().isBlank()) {
            chipX += paintChip(g, profile.role(), chipX, firstBaseline, textRight - chipX, small);
        }
        boolean totp = !AuthProfilesPanel.splitTotp(profile.credentials()).get(true).isEmpty();
        if (totp && chipX < textRight) paintChip(g, "TOTP", chipX + Math.max(3, fh / 4), firstBaseline,
                textRight - chipX, small);

        g.setFont(small);
        g.setColor(UiPalette.muted());
        FontMetrics smallMetrics = g.getFontMetrics();
        int secondBaseline = Math.min(getHeight() - Math.max(2, fh / 5),
                firstBaseline + smallMetrics.getHeight());
        String summary = credentialSummary(profile);
        long updated = profile.state().lastUpdatedAtEpochMillis();
        String updatedText = updated > 0L ? "updated " + UPDATED.format(Instant.ofEpochMilli(updated)) : "";
        int updatedX = updatedText.isEmpty() ? right : Math.max(textX, right - smallMetrics.stringWidth(updatedText));
        int summaryRight = updatedText.isEmpty() ? right : updatedX - Math.max(4, fh / 3);
        String shownSummary = ProviderCardRenderer.fit(summary, smallMetrics, Math.max(0, summaryRight - textX));
        g.drawString(shownSummary, textX, secondBaseline);
        hints.clipped(summary, shownSummary, textX, secondBaseline, smallMetrics);
        if (updated > 0L) {
            g.drawString(ProviderCardRenderer.fit(updatedText, smallMetrics, Math.max(0, right - updatedX)),
                    updatedX, secondBaseline);
        }
    }

    private int paintChip(Graphics2D g, String text, int x, int baseline, int room, Font font) {
        if (room <= 0) return 0;
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        String shown = ProviderCardRenderer.fit(text, metrics, Math.max(0, room - metrics.getHeight()));
        if (shown.isEmpty() || !shown.equals(text) && shown.length() < 4) return 0; // "a…" says nothing
        int pad = Math.max(4, metrics.getHeight() / 3);
        int width = Math.min(room, metrics.stringWidth(shown) + pad * 2);
        int height = metrics.getHeight();
        int y = baseline - metrics.getAscent() - 1;
        g.setColor(UiPalette.line());
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(x, y, width - 1, height - 1, height, height);
        g.setColor(UiPalette.muted());
        g.drawString(shown, x + pad, baseline);
        if (!shown.equals(text)) hints.add(x, y, width, height, text);
        return width;
    }

    static String credentialSummary(AuthProfile profile) {
        if (profile.anonymous()) return "Sends no credentials";
        Map<String, String> credentials = profile.credentials();
        for (String wanted : List.of("username", "user", "email", "login", "client_id")) {
            for (Map.Entry<String, String> entry : credentials.entrySet()) {
                if (wanted.equalsIgnoreCase(entry.getKey()) && !Totp.isUri(entry.getValue())) return entry.getValue();
            }
        }
        return credentials.entrySet().stream().filter(entry -> !Totp.isUri(entry.getValue()))
                .map(entry -> entry.getKey() + ": " + entry.getValue()).findFirst().orElse("No credentials");
    }

    /**
     * Short pill text for a row: relative time ("Valid · 12 min left", "Expired 5 min ago") instead of the full
     * timestamp, which did not fit. The tooltip keeps the absolute time.
     */
    static String pillText(AuthProfile profile, AuthProfilesPanel.AuthStateLabel state, long now) {
        long expiresAt = profile.state().expiresAtEpochMillis();
        if (profile.anonymous() || AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId())
                || profile.state().lastUpdatedAtEpochMillis() == 0L || expiresAt == 0L) return state.text();
        long minutes = Math.abs(expiresAt - now) / 60_000L;
        String span = minutes < 1 ? "< 1 min" : minutes < 120 ? minutes + " min" : (minutes / 60) + " h";
        return expiresAt > now ? "Valid · " + span + " left" : "Expired " + span + " ago";
    }

    // Renderer performance: configuration does not need a component-tree layout pass.
    @Override public void revalidate() { }
    @Override public void repaint() { }
    @Override public void repaint(long tm, int x, int y, int width, int height) { }
}
