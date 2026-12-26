package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.AuthChangeCause;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionAuthSource;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionState;
import dev.nquangit.corestra.session.StateEntry;
import dev.nquangit.corestra.session.StateSnapshot;
import dev.nquangit.corestra.ui.component.UiPalette;
import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SessionQuickPanelTest {

    @Test
    void listsProfilesInOrderAndBindsThroughTheCombo() throws Exception {
        SessionManager manager = manager(repository());
        SessionQuickPanel panel = panel(manager, new ProjectSettingsRepository(), new ArrayList<>());

        assertEquals(List.of("General", "Alice"), panel.rowNames());
        JComboBox<SessionBinds.Choice> bind = panel.bindCombo(SessionProfile.GENERAL_ID);
        assertEquals("None — no user", bind.getItemAt(0).toString());
        onEdt(() -> bind.setSelectedIndex(1));
        assertEquals("alice", manager.boundTarget(SessionProfile.GENERAL_ID).orElseThrow().id());

        onEdt(() -> panel.bindCombo(SessionProfile.GENERAL_ID).setSelectedIndex(0));
        assertTrue(manager.bindings().isEmpty());
    }

    @Test
    void enablingSavesTheProfileAndOpenPassesTheId() throws Exception {
        SessionProfileRepository repository = repository();
        List<String> opened = new ArrayList<>();
        SessionQuickPanel panel = panel(manager(repository), new ProjectSettingsRepository(), opened);

        onEdt(() -> panel.enabledBox("alice").doClick()); // off → on saves without asking
        assertTrue(repository.profile("alice").orElseThrow().enabled());
        assertTrue(panel.enabledBox("alice").isSelected());
    }

    @Test
    void pauseSwitchPersistsAndTellsTheRail() throws Exception {
        ProjectSettingsRepository settings = new ProjectSettingsRepository();
        SessionQuickPanel panel = panel(manager(repository()), settings, new ArrayList<>());
        List<String> notes = new ArrayList<>();
        onEdt(() -> panel.setAlertListener(notes::add));
        assertTrue(panel.liveSwitch().isSelected());

        onEdt(() -> panel.liveSwitch().doClick());
        assertFalse(settings.load().liveSessions());
        assertEquals("live session handling paused", notes.getLast());

        onEdt(() -> panel.liveSwitch().doClick());
        assertTrue(settings.load().liveSessions());
        assertNull(notes.getLast());
    }

    @Test
    void proxyVariableSwitchSavesAndTheNoticeTurnsItOn() throws Exception {
        ProjectSettingsRepository settings = new ProjectSettingsRepository();
        SessionQuickPanel panel = panel(manager(repository()), settings, new ArrayList<>());
        var fill = new dev.nquangit.corestra.integration.ProfileVariableFill(() -> settings.load().profileVariables());
        onEdt(() -> panel.setProfileVariables(fill, () -> { }, () -> { }));
        assertFalse(panel.variableSwitch.isSelected());
        assertEquals("off", panel.variableNote.getText());
        assertFalse(panel.unfilledBar.isVisible());

        onEdt(() -> panel.unfilledOn.doClick());
        assertTrue(settings.load().profileVariables().proxy());
        assertTrue(panel.variableSwitch.isSelected());
        assertEquals("on for Burp target scope", panel.variableNote.getText());

        onEdt(() -> panel.variableSwitch.doClick());
        assertFalse(settings.load().profileVariables().proxy());
    }

    @Test
    void theBarsLeaveNoGapAboveTheRows() throws Exception {
        SessionQuickPanel panel = panel(manager(repository()), new ProjectSettingsRepository(), new ArrayList<>());
        onEdt(() -> panel.addDecisionsView(new javax.swing.JPanel()));
        for (int width : new int[] {420, 970, 600, 1400}) {
            for (int pass = 0; pass < 3; pass++) onEdt(() -> { panel.setSize(width, 500); layoutTree(panel); });
            onEdt(() -> {
                java.awt.Component line = panel.variableSwitch.getParent(), bar = line.getParent(), bars = bar.getParent();
                assertEquals(line.getHeight() + 1, bar.getHeight(), "variables bar at " + width);
                assertEquals(bars.getHeight(), bar.getY() + bar.getHeight(), "bars at " + width);
            });
        }
    }

    @Test
    void theFilterAppearsWithALongListAndSaysHowManyMatch() throws Exception {
        SessionProfileRepository repository = repository();
        SessionManager manager = manager(repository);
        SessionQuickPanel panel = panel(manager, new ProjectSettingsRepository(), new ArrayList<>());
        assertFalse(panel.filter.getParent().isVisible(), "a short list needs none");
        for (int i = 0; i < 15; i++) repository.saveProfile(new SessionProfile("p" + i, "Tenant " + i, false, false,
                SessionScope.burpTargetScope(), "", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                List.of(), List.of()));
        onEdt(() -> {
            panel.refresh();
            assertTrue(panel.filter.getParent().isVisible());
            panel.filter.setText("tenant 14");
        });
        assertEquals(List.of("Tenant 14"), panel.rowNames());
        assertEquals("1 of " + manager.listedProfiles().size(), panel.filter.countText());
    }

    @Test
    void longTextsNeverPushTheControlsOutOfAnyWidth() throws Exception {
        SessionProfileRepository repository = repository();
        repository.saveProfile(repository.profile("alice").orElseThrow().withEnabled(true).withConfig(
                "Alice with a really long profile name used on the production tenant",
                SessionScope.burpTargetScope(), SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), List.of(), List.of()));
        SessionQuickPanel panel = panel(manager(repository), new ProjectSettingsRepository(), new ArrayList<>());
        onEdt(() -> panel.setLiveTrafficAction((component, id) -> { }));
        for (int width : new int[] {420, 600, 970, 1400}) {
            onEdt(() -> {
                panel.setSize(width, 500);
                layoutTree(panel);
                layoutTree(panel); // the resize may move the actions below the text
            });
            onEdt(() -> {
                panel.detailLabel("alice").setText("Login ".repeat(60));
                layoutTree(panel);
                for (javax.swing.JComponent part : List.of(panel.enabledBox("alice"), panel.bindCombo("alice"),
                        panel.pill("alice"), panel.detailLabel("alice"))) {
                    var bounds = SwingUtilities.convertRectangle(part.getParent(), part.getBounds(), panel);
                    assertTrue(bounds.width > 0 && bounds.x >= 0 && bounds.x + bounds.width <= width,
                            width + ": " + part.getClass().getSimpleName() + " at " + bounds);
                    assertEquals(new java.awt.Rectangle(part.getSize()), part.getVisibleRect(), width + ": cut off " + bounds);
                }
                assertEquals(panel.enabledBox("alice").getPreferredSize().width, panel.enabledBox("alice").getWidth());
            });
        }
    }

    private static void layoutTree(java.awt.Container container) {
        invalidateTree(container);
        doLayoutTree(container);
    }

    private static void invalidateTree(java.awt.Component component) {
        if (component instanceof java.awt.Container nested) {
            for (java.awt.Component child : nested.getComponents()) invalidateTree(child);
        }
        component.invalidate();
    }

    private static void doLayoutTree(java.awt.Container container) {
        container.doLayout();
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof java.awt.Container nested) doLayoutTree(nested);
        }
    }

    @Test
    void statusPillReadsTheState() {
        SessionProfile alice = repository().profile("alice").orElseThrow();
        long now = 1_000_000L;
        StateSnapshot filled = new StateSnapshot(List.of(new StateEntry(StateEntry.Bucket.VARIABLE, "t", "x")), 0L, 5L);
        assertEquals("disabled", SessionQuickPanel.status(alice, false, Optional.of(filled), now).text());
        assertEquals("not authenticated", SessionQuickPanel.status(alice, true, Optional.empty(), now).text());
        assertEquals("valid · no expiry", SessionQuickPanel.status(alice, true, Optional.of(filled), now).text());
        var expired = SessionQuickPanel.status(alice, true, Optional.of(new StateSnapshot(filled.entries(), now - 1, 5L)), now);
        assertEquals(new SessionQuickPanel.Status("expired", UiPalette.Tone.BAD), expired);
        assertEquals("12 min left", SessionQuickPanel.status(alice, true,
                Optional.of(new StateSnapshot(filled.entries(), now + 12 * 60_000L + 5, 5L)), now).text());
        SessionProfile idle = repository().profile(SessionProfile.GENERAL_ID).orElseThrow();
        assertEquals("no user", SessionQuickPanel.status(idle, true, Optional.of(filled), now).text());
    }

    @Test
    void failingLoginsShowInThePillAndTheRailNote() {
        var waiting = new dev.nquangit.corestra.session.SessionHealth.Status(2, 1_027_000L, false, "bad credentials");
        assertEquals(new SessionQuickPanel.Status("Login failing · retry in 27 s", UiPalette.Tone.WARN),
                SessionQuickPanel.healthStatus(waiting, 1_000_000L));
        assertEquals("Login failing · retries on next request", SessionQuickPanel.healthStatus(waiting, 1_027_000L).text());
        var paused = new dev.nquangit.corestra.session.SessionHealth.Status(5, 0L, true, "bad credentials");
        assertEquals(new SessionQuickPanel.Status("Paused after 5 failed logins", UiPalette.Tone.BAD),
                SessionQuickPanel.healthStatus(paused, 1_000_000L));

        assertNull(SessionQuickPanel.alertNote(true, 0, 0));
        assertEquals("live session handling paused", SessionQuickPanel.alertNote(false, 2, 1));
        assertEquals("1 session paused after failed logins", SessionQuickPanel.alertNote(true, 2, 1));
        assertEquals("2 sessions failing to log in", SessionQuickPanel.alertNote(true, 2, 0));
    }

    @Test
    void requestNamingADisabledProfileOffersToEnableIt() throws Exception {
        SessionProfileRepository repository = repository();
        SessionManager manager = manager(repository);
        repository.saveProfile(repository.profile("alice").orElseThrow().withConfig("Alice",
                dev.nquangit.corestra.session.SessionScope.custom(List.of(new dev.nquangit.corestra.session.SessionScopeCriterion(
                        dev.nquangit.corestra.session.SessionCriterionType.HEADER, SessionManager.ACTOR_HEADER, "^Alice$"))),
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), List.of(), List.of()));
        var context = new dev.nquangit.corestra.session.SessionTrafficContext("REPEATER", true, "GET", "example.com", "/",
                List.of(SessionManager.ACTOR_HEADER + ": Alice"), "");
        assertTrue(manager.unmatchedActorProblem(context).orElseThrow().contains("'Alice' is off"));
        SessionQuickPanel panel = panel(manager, new ProjectSettingsRepository(), new ArrayList<>());

        assertNotNull(panel.enableOfferButton("alice"));
        onEdt(() -> panel.enableOfferButton("alice").doClick());

        assertTrue(repository.profile("alice").orElseThrow().enabled());
        assertNull(panel.enableOfferButton("alice"));
    }

    @Test
    void hiddenViewKeepsTheRowsAndSteadyEventsStillUpdateTheRailNote() throws Exception {
        SessionManager manager = manager(repository());
        SessionQuickPanel panel = panel(manager, new ProjectSettingsRepository(), new ArrayList<>());
        List<String> notes = java.util.Collections.synchronizedList(new ArrayList<>());
        onEdt(() -> panel.setAlertListener(notes::add));
        var row = panel.enabledBox("alice");
        int before = notes.size();

        // Events closer together than the 250 ms wait: each one used to put the refresh off.
        for (int i = 0; i < 300 && notes.size() == before; i++) {
            manager.saveProfile(manager.profiles().get(0));
            Thread.sleep(10);
        }

        assertTrue(notes.size() > before, "refreshed while the events kept coming");
        onEdt(() -> assertSame(row, panel.enabledBox("alice"), "rows of a hidden view are not rebuilt"));
        panel.close();
    }

    @Test
    void detailNamesTheSourceAndTheLastChange() {
        assertEquals("Standalone", SessionQuickPanel.detail("", false, Optional.empty()));
        assertEquals("Okta", SessionQuickPanel.detail("Okta", true, Optional.empty()));
        assertEquals("Linked", SessionQuickPanel.detail("", true, Optional.empty()), "no user picked: the pill says so");
        String text = SessionQuickPanel.detail("Okta", true, Optional.of(new AuthChangeCause("live re-login", "L-7", 0L)));
        assertTrue(text.startsWith("Okta · ") && text.endsWith(" live re-login (L-7)"), text);
    }

    private static SessionProfileRepository repository() {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(new SessionProfile(SessionProfile.GENERAL_ID, "General", true, true,
                SessionScope.burpTargetScope(), SessionAuthSource.LINKED, "", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        repository.saveProfile(new SessionProfile("alice", "Alice", false, false, SessionScope.burpTargetScope(),
                "auth-alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                List.of(), List.of()));
        return repository;
    }

    private static SessionManager manager(SessionProfileRepository repository) {
        ExtractionService extraction = new ExtractionService();
        InjectionService injection = new InjectionService();
        return new SessionManager(repository, List::of,
                new FlowEngine(extraction, injection, request -> { throw new UnsupportedOperationException(); }),
                extraction, Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));
    }

    private static SessionQuickPanel panel(SessionManager manager, ProjectSettingsRepository settings, List<String> opened)
            throws Exception {
        AtomicReference<SessionQuickPanel> panel = new AtomicReference<>();
        onEdt(() -> panel.set(new SessionQuickPanel(manager, settings, opened::add)));
        return panel.get();
    }

    private static void onEdt(Runnable runnable) throws Exception {
        SwingUtilities.invokeAndWait(runnable);
    }
}
