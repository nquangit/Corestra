package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.integration.SessionDecisions;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionDecisionsPanelTest {
    private static SessionDecisions.Decision decision(int id, String profile, String selected) {
        return new SessionDecisions.Decision(0, 0L, id, "Proxy", "GET /a" + id, "example.com", profile, selected,
                "scope: Burp target scope", profile == null ? "sent without session" : "sent with session",
                List.of("Bearer"), List.of("Rule 'CSRF' did not match"), id == 2 ? "session lost, re-login, resent" : null,
                null, null, 0);
    }

    @Test
    void listsNewestFirstAndFiltersBySession() throws Exception {
        SessionDecisions log = new SessionDecisions();
        log.record(decision(1, "Alice", null));
        log.record(decision(2, "Bob", "Alice"));
        log.record(decision(3, null, null));
        SessionDecisionsPanel[] panel = new SessionDecisionsPanel[1];
        SwingUtilities.invokeAndWait(() -> panel[0] = new SessionDecisionsPanel(log, null));

        assertEquals(3, panel[0].rowCount());
        assertEquals("GET /a3", panel[0].cell(0, 2));
        assertEquals("Alice ⇄ Bob", panel[0].cell(1, 3));
        assertEquals("sent with session · 1 not applied · session lost, re-login, resent", panel[0].cell(1, 5));
        assertEquals("2+", SessionDecisionsPanel.skippedCount(java.util.List.of("a", "b", "… and 980 more sent as written")));
        SwingUtilities.invokeAndWait(() -> panel[0].setFilter("Bob"));
        assertEquals(1, panel[0].rowCount());
        SwingUtilities.invokeAndWait(() -> panel[0].setFilter(SessionDecisionsPanel.NONE));
        assertEquals("none", panel[0].cell(0, 3));
        panel[0].close();
    }

    @Test
    void steadyTrafficDoesNotPutTheRefreshOff() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        SessionDecisions log = new SessionDecisions();
        SessionDecisionsPanel[] panel = new SessionDecisionsPanel[1];
        javax.swing.JFrame[] frame = new javax.swing.JFrame[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new SessionDecisionsPanel(log, null);
            frame[0] = new javax.swing.JFrame();
            frame[0].add(panel[0]);
            frame[0].pack();
            frame[0].setVisible(true);
        });
        try {
            int[] rows = new int[1];
            for (int i = 1; i <= 300 && rows[0] == 0; i++) {
                log.record(decision(i, "Alice", null));
                Thread.sleep(10);
                SwingUtilities.invokeAndWait(() -> rows[0] = panel[0].rowCount());
            }
            assertTrue(rows[0] > 0, "refreshed while requests kept coming");
        } finally {
            panel[0].close();
            SwingUtilities.invokeAndWait(frame[0]::dispose);
        }
    }

    @Test
    void whyTextNamesEveryPart() {
        String text = SessionDecisionsPanel.describe(decision(2, "Bob", "Alice"));
        assertTrue(text.contains("Session: Alice ⇄ Bob"), text);
        assertTrue(text.contains("Why: scope: Burp target scope"), text);
        assertTrue(text.contains("Not applied: Rule 'CSRF' did not match"), text);
        assertTrue(text.contains("Response: session lost, re-login, resent"), text);
    }
}
