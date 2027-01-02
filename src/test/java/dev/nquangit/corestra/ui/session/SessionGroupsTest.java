package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.event.MouseEvent;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Company headings in Session Handler and Sessions: the matching order never changes unless the user says so. */
class SessionGroupsTest {
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final Map<String, String> prefs = new HashMap<>();
    private SessionManager manager;

    @BeforeEach void setUp() {
        access.saveAuthProvider(new AuthProvider("p", "Login", "", true, "", "", "", List.of(), List.of(), List.of(), null, null));
        AuthManager auth = new AuthManager(access, (flow, actor, p, env, purpose, mode) -> { throw new AssertionError("a login"); },
                new AuthRuleEvaluator(), Clock.systemUTC());
        manager = new SessionManager(new SessionProfileRepository(), List::of,
                dev.nquangit.corestra.flow.execution.TestFlowEngineFactory.withHttpClient(r -> { throw new AssertionError("a request"); }),
                new ExtractionService(), Clock.systemUTC(), access, auth, new AuthInjectionRuleRenderer());
        user("am", "maker", "ACME");
        user("gm", "maker", "GLOBEX");
        user("ac", "checker", "ACME");
        user("me", "me", "");
    }

    private void user(String id, String name, String group) {
        access.saveAuthProfile(new AuthProfile(id, name, "", "p", Map.of(), AuthState.empty(), true).withGroup(group));
        manager.createLinkedProfile(id, name, true).orElseThrow();
    }

    private List<String> order() { return manager.profiles().stream().map(SessionProfile::name).toList(); }

    private String id(String name) { return manager.profiles().stream().filter(p -> p.name().equals(name)).findFirst().orElseThrow().id(); }

    @Test void aTakenNameGetsTheGroupAndBringTogetherMovesOnlyThatGroup() {
        assertEquals(List.of("General", "maker", "maker GLOBEX", "checker", "me"), order());
        assertTrue(manager.bringGroupTogether("acme"));
        assertEquals(List.of("General", "maker", "checker", "maker GLOBEX", "me"), order());
        assertFalse(manager.bringGroupTogether("ACME"), "nothing to move");
        assertFalse(manager.bringGroupTogether(""));
    }

    @Test void headingsStandOverNeighboursAndFoldingKeepsTheOpenProfile() {
        SessionGroups groups = new SessionGroups("k");
        List<SessionProfile> profiles = manager.profiles();
        assertEquals(List.of("General", "[ACME 1 split]", "maker", "[GLOBEX 1]", "maker GLOBEX", "[ACME 1 split]", "checker", "[No group 1]", "me"),
                text(groups.rows(profiles, manager::groupOf, "", false)));
        groups.fold("ACME", true);
        List<Object> folded = groups.rows(profiles, manager::groupOf, id("checker"), false);
        assertEquals(List.of("General", "[ACME 1 split]", "[GLOBEX 1]", "maker GLOBEX", "[ACME 1 split]", "checker", "[No group 1]", "me"), text(folded));
        assertEquals(1, SessionGroups.position(folded, 1), "above the folded group");
        assertEquals(2, SessionGroups.position(folded, 2), "below all of it");
        assertEquals(5, SessionGroups.position(folded, folded.size()));
        assertEquals(9, groups.rows(profiles, manager::groupOf, "", true).size(), "a filter shows every match");
    }

    @Test void withoutGroupsTheListIsAsBefore() {
        access.authProfiles().forEach(profile -> access.saveAuthProfile(profile.withGroup("")));
        assertEquals(manager.profiles(), new SessionGroups("k").rows(manager.profiles(), manager::groupOf, "", false));
    }

    @Test void theSessionHandlerListFoldsOpensAndMovesByPriority() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SessionHandlerPanel panel = new SessionHandlerPanel(manager, List::of, new ProjectSettingsRepository());
            panel.usePreferences(prefs::get, prefs::put);
            JList<?> list = list(panel);
            list.setSize(300, 2000);
            assertEquals(9, list.getModel().getSize());
            int selected = list.getSelectedIndex();
            press(list, 1);
            assertEquals("acme", prefs.get("corestra.sessionHandler.collapsed"));
            assertEquals(7, list.getModel().getSize());
            assertEquals(selected, list.getSelectedIndex(), "folding selects nothing else");

            panel.selectProfile(id("checker")); // opens its group
            assertEquals("checker", ((SessionProfile) list.getSelectedValue()).name());
            assertEquals(9, list.getModel().getSize());

            list.getActionMap().get(list.getInputMap().get(javax.swing.KeyStroke.getKeyStroke("LEFT"))).actionPerformed(null);
            assertEquals("checker", ((SessionProfile) list.getSelectedValue()).name(), "the open profile stays in sight");
            assertEquals(8, list.getModel().getSize());
            panel.selectProfile(id("maker GLOBEX"));
            assertEquals("maker GLOBEX", ((SessionProfile) list.getSelectedValue()).name());
            assertEquals(7, list.getModel().getSize(), "then it goes back into its folded group");

            var up = new Mover(panel);
            up.move(-1);
            assertEquals(List.of("General", "maker GLOBEX", "maker", "checker", "me"), order(), "one priority place, also past a folded group");
            assertEquals("maker GLOBEX", ((SessionProfile) list.getSelectedValue()).name());
        });
    }

    /** The press folds two runs, so another row's switch comes under the pointer: release and click must not reach it. */
    @Test void aClickOnAHeadingNeverReachesTheRowThatMovesUnderThePointer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            access.saveAuthProfile(new AuthProfile("as", "signer", "", "p", Map.of(), AuthState.empty(), true).withGroup("ACME"));
            manager.createLinkedProfile("as", "signer", true).orElseThrow();
            manager.moveProfile(id("signer"), 2);
            List<String> disabled = List.of("maker GLOBEX", "checker", "me");
            manager.profiles().stream().filter(p -> disabled.contains(p.name())).forEach(p -> manager.saveProfile(p.withEnabled(false)));
            SessionHandlerPanel panel = new SessionHandlerPanel(manager, List::of, new ProjectSettingsRepository());
            JList<?> list = list(panel);
            list.setSize(300, 2000);
            panel.selectProfile(id("General"));
            var cell = list.getCellBounds(6, 6);
            assertInstanceOf(SessionGroups.Heading.class, list.getModel().getElementAt(6));
            for (int x = cell.x + 4; x < cell.width; x += 6) for (int y = cell.y + 2; y < cell.y + cell.height; y += 4) {
                for (int type : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED}) {
                    list.dispatchEvent(new MouseEvent(list, type, 0, type == MouseEvent.MOUSE_PRESSED ? MouseEvent.BUTTON1_DOWN_MASK : 0,
                            x, y, 1, false, MouseEvent.BUTTON1));
                }
                assertEquals("General", ((SessionProfile) list.getSelectedValue()).name());
                assertEquals(3, manager.profiles().stream().filter(p -> disabled.contains(p.name()) && !p.enabled()).count(), "at " + x + ", " + y);
                panel.usePreferences(key -> null, (key, value) -> { }); // every group open again
            }
        });
    }

    @Test void theListFollowsAChangeOfOrderOrOfAProfileMadeElsewhere() throws Exception {
        SessionHandlerPanel[] panel = new SessionHandlerPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new SessionHandlerPanel(manager, List::of, new ProjectSettingsRepository());
            panel[0].selectProfile(id("checker"));
        });
        manager.saveProfile(manager.profiles().stream().filter(p -> p.name().equals("checker")).findFirst().orElseThrow().withEnabled(false));
        SwingUtilities.invokeAndWait(() -> {
            JList<?> list = list(panel[0]);
            list.getActionMap().get(list.getInputMap().get(javax.swing.KeyStroke.getKeyStroke("LEFT"))).actionPerformed(null);
            assertEquals(8, list.getModel().getSize(), "the key still finds the group of a profile that was saved");
            panel[0].usePreferences(key -> null, (key, value) -> { });
        });
        assertTrue(manager.bringGroupTogether("ACME"));
        SwingUtilities.invokeAndWait(() -> {
            var model = list(panel[0]).getModel();
            assertEquals(order(), IntStream.range(0, model.getSize()).mapToObj(model::getElementAt).filter(SessionProfile.class::isInstance)
                    .map(row -> ((SessionProfile) row).name()).toList());
        });
    }

    @Test void noGroupStaysFoldedAndEndReachesTheLastSession() {
        SessionGroups groups = new SessionGroups("k");
        groups.usePreferences(prefs::get, prefs::put);
        groups.fold("", true);
        SessionGroups again = new SessionGroups("k");
        again.usePreferences(prefs::get, prefs::put);
        assertTrue(again.folded(""));
        var model = new javax.swing.DefaultListModel<Object>();
        model.addAll(again.rows(manager.profiles(), manager::groupOf, "", false));
        var selection = new SessionGroups.Selection(model);
        selection.setSelectionInterval(0, 0);
        selection.setSelectionInterval(model.size() - 1, model.size() - 1);
        assertEquals(model.size() - 2, selection.getMinSelectionIndex());
        assertEquals("", model.lastElement().toString(), "typing a letter never stops at a heading");
    }

    @Test void aGeneratedNameIsStillKnownAfterItsGroupWasRenamed() {
        access.saveAuthProfile(access.authProfile("gm").orElseThrow().withGroup("GLOBEX Ltd"));
        assertTrue(manager.renameLinkedProfile("gm", "maker", "GLOBEX Ltd", "approver"));
        assertEquals(List.of("General", "maker", "approver", "checker", "me"), order());
        manager.saveProfile(renamed("approver", "approver spare"));
        assertFalse(manager.renameLinkedProfile("gm", "approver", "", "boss") && order().contains("boss"), "a name typed by hand stays");
    }

    private SessionProfile renamed(String name, String to) {
        SessionProfile p = manager.profiles().stream().filter(each -> each.name().equals(name)).findFirst().orElseThrow();
        return p.withConfig(to, p.scope(), p.authConfig(), p.scheduler(), p.injectionRules(), p.extractionRules());
    }

    @Test void theSessionsViewFoldsAndFindsByGroup() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SessionQuickPanel panel = new SessionQuickPanel(manager, new ProjectSettingsRepository(), id -> { });
            panel.usePreferences(prefs::get, prefs::put);
            assertEquals(order(), panel.rowNames());
            prefs.put("corestra.sessions.collapsed", "acme");
            panel.usePreferences(prefs::get, prefs::put);
            assertEquals(List.of("General", "maker GLOBEX", "me"), panel.rowNames());
            panel.filter.setText("acme");
            panel.refresh();
            assertEquals(List.of("maker", "checker"), panel.rowNames());
        });
    }

    @Test void theBindChoicesNameTheGroup() {
        assertEquals(List.of("None — own session", "maker · ACME", "maker GLOBEX", "checker · ACME"),
                SessionBinds.choices(manager, manager.profiles().getLast()).stream().map(SessionBinds.Choice::label).toList());
    }

    private record Mover(SessionHandlerPanel panel) {
        void move(int delta) {
            try {
                var method = SessionHandlerPanel.class.getDeclaredMethod("moveSelectedProfile", int.class);
                method.setAccessible(true);
                method.invoke(panel, delta);
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
    }

    private static JList<?> list(SessionHandlerPanel panel) {
        try {
            var field = SessionHandlerPanel.class.getDeclaredField("profileList");
            field.setAccessible(true);
            return (JList<?>) field.get(panel);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void press(JList<?> list, int row) {
        var cell = list.getCellBounds(row, row);
        list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_PRESSED, 0, MouseEvent.BUTTON1_DOWN_MASK, cell.x + 8, cell.y + 4, 1, false, MouseEvent.BUTTON1));
        list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_RELEASED, 0, 0, cell.x + 8, cell.y + 4, 1, false, MouseEvent.BUTTON1));
    }

    private static List<String> text(List<Object> rows) {
        return IntStream.range(0, rows.size()).mapToObj(rows::get).map(row -> row instanceof SessionGroups.Heading h
                ? "[" + h.title() + " " + h.members().size() + (h.split() ? " split]" : "]") : ((SessionProfile) row).name()).toList();
    }
}
