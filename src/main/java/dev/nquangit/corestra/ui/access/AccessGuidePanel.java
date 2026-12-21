package dev.nquangit.corestra.ui.access;

import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.Font;

/** Short in-product checklist and auth injection recipes; full examples live on the wiki (jar users have no guides/). */
final class AccessGuidePanel extends JPanel {
    AccessGuidePanel() {
        super(new BorderLayout());
        JTextArea area = new JTextArea("""
                SETUP
                1. Flowise: build login/refresh flows that extract accessToken, refreshToken, sessionId, csrfToken, expiresIn.
                2. Authentication: one Auth Provider (flow order + injection), one Auth Profile per real actor with its own credentials.
                3. Data Profiles: objects owned by each actor.
                4. Templates or Flow Targets, then Matrix rows (or Generate Matrix).
                5. Validate, Dry Run one row per actor, check the rendered Authorization/Cookie belong to that actor, then run live.

                Each Matrix row uses exactly one Auth Profile; its tokens and cookies never leak to another actor,
                and Session Handler rules cannot overwrite it. Extracted expiresAt/expiresIn wins over the fallback TTL.

                INJECTION RECIPES
                Bearer        HEADER  Authorization  Bearer {{auth.accessToken}}
                Cookie        COOKIE  SESSION        {{auth.sessionId}}
                CSRF          HEADER  X-CSRF-Token   {{auth.csrfToken}}
                Manual actor  Fixed headers/cookies in the Auth Profile, provider Manual (no login flows run).

                Add 401/403 failure rules when target auth retry is on; they also drive live re-login.
                Full examples (wiki, also via the command palette: Help):
                https://github.com/nquangit/Corestra/wiki/Access-Testing-Overview
                https://github.com/nquangit/Corestra/wiki/Auth-Recipes
                """.strip());
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        add(new JScrollPane(area), BorderLayout.CENTER);
    }
}
