package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;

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

/** Paints Auth Profile group headings and two-line actor rows. */
public final class ProfileRowRenderer extends JComponent implements ListCellRenderer<Object> {
    private static final DateTimeFormatter UPDATED = DateTimeFormatter.ofPattern("HH:mm")
            .withZone(ZoneId.systemDefault());

    private Object value;
    private boolean selected;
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
        background = list.getBackground();
        setFont(list.getFont());
        setEnabled(list.isEnabled());
        return this;
    }

    @Override
    public Dimension getPreferredSize() {
        int fh = getFontMetrics(getFont()).getHeight();
        return new Dimension(1, value instanceof ProfileRows.Header ? Math.round(fh * 1.7f) : Math.round(fh * 2.6f));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(selected ? UiPalette.selectionBackground() : background);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (value instanceof ProfileRows.Header header) paintHeader(g, header);
            else if (value instanceof AuthProfile profile) paintProfile(g, profile);
        } finally {
            g.dispose();
        }
    }

    private void paintHeader(Graphics2D g, ProfileRows.Header header) {
        Font font = getFont().deriveFont(Font.BOLD, Math.max(9f, getFont().getSize2D() - 1f));
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        int fh = metrics.getHeight();
        int pad = Math.max(5, fh / 2);
        int icon = Math.round(fh * 1.15f);
        int iconY = (getHeight() - icon) / 2;
        if (header.providerOrNull() != null) {
            ProviderCardRenderer.Kind kind = ProviderCardRenderer.kind(header.providerOrNull());
            ProviderCardRenderer.paintKind(g, kind, ProviderCardRenderer.kindColor(kind), pad, iconY, icon);
        }
        int textX = pad + icon + Math.max(5, fh / 3);
        int baseline = (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
        g.setColor(UiPalette.muted());
        String title = ProviderCardRenderer.fit(header.title(), metrics, getWidth() - textX - pad);
        g.drawString(title, textX, baseline);
        int lineX = textX + metrics.stringWidth(title) + Math.max(7, fh / 2);
        if (lineX < getWidth() - pad) {
            g.setColor(UiPalette.hairline());
            g.drawLine(lineX, getHeight() / 2, getWidth() - pad, getHeight() / 2);
        }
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
        ActorAvatar avatar = profile.anonymous()
                ? ActorAvatar.anonymous(avatarSize)
                : ActorAvatar.person(profile.name(), profile.role().isBlank() ? profile.name() : profile.role(), avatarSize);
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

        int textX = avatarX + avatarSize + Math.max(7, fh / 2);
        int textRight = pillX - Math.max(6, fh / 2);
        int firstBaseline = Math.max(fh, getHeight() / 2 - 1);
        g.setFont(bold);
        g.setColor(profile.enabled() && isEnabled() ? UiPalette.text() : UiPalette.muted());
        FontMetrics boldMetrics = g.getFontMetrics();
        String name = ProviderCardRenderer.fit(profile.name(), boldMetrics, Math.max(0, textRight - textX));
        g.drawString(name, textX, firstBaseline);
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
        g.drawString(ProviderCardRenderer.fit(summary, smallMetrics, Math.max(0, summaryRight - textX)), textX, secondBaseline);
        if (updated > 0L) {
            g.drawString(ProviderCardRenderer.fit(updatedText, smallMetrics, Math.max(0, right - updatedX)),
                    updatedX, secondBaseline);
        }
    }

    private static int paintChip(Graphics2D g, String text, int x, int baseline, int room, Font font) {
        if (room <= 0) return 0;
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        String shown = ProviderCardRenderer.fit(text, metrics, Math.max(0, room - metrics.getHeight()));
        if (shown.isEmpty()) return 0;
        int pad = Math.max(4, metrics.getHeight() / 3);
        int width = Math.min(room, metrics.stringWidth(shown) + pad * 2);
        int height = metrics.getHeight();
        int y = baseline - metrics.getAscent() - 1;
        g.setColor(UiPalette.line());
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(x, y, width - 1, height - 1, height, height);
        g.setColor(UiPalette.muted());
        g.drawString(shown, x + pad, baseline);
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
