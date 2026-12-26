package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.*;
import dev.nquangit.corestra.auth.runtime.*;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.integration.SessionTake;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfileRepository;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Container;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class TakeSessionDialogTest {
    @Test
    void offersOnlyUsersASessionCanBeStoredFor() {
        InMemoryAccessRepository access = new InMemoryAccessRepository();
        access.saveAuthProvider(provider("shop", "Shop", true));
        access.saveAuthProvider(provider("off", "Off", false));
        access.saveAuthProfile(profile("a", "Alice", "shop", true));
        access.saveAuthProfile(profile("b", "Bob", "shop", false));
        access.saveAuthProfile(profile("c", "Carol", "off", true));
        access.saveAuthProfile(profile("d", "Dave", "gone", true));
        access.saveAuthProfile(profile("m", "Manual user", AuthProfile.MANUAL_PROVIDER_ID, true));
        access.saveAuthProfile(AuthProfile.anonymous("n", "Anonymous - Shop", "shop"));
        AuthManager auth = new AuthManager(access, (flow, actor, provider, env, purpose, mode) -> null, new AuthRuleEvaluator(), Clock.systemUTC());
        SessionManager sessions = new SessionManager(new SessionProfileRepository(), List::of,
                TestFlowEngineFactory.withHttpClient(request -> null), new ExtractionService(), Clock.systemUTC(), access, auth,
                new AuthInjectionRuleRenderer());
        TakeSessionDialog dialog = new TakeSessionDialog(sessions, auth, access::authProfiles, access::authProvider, List::of, () -> { });

        assertEquals(List.of("Alice  —  Shop", "Bob (off)  —  Shop", "Manual user  —  Manual"),
                dialog.choices().stream().map(TakeSessionDialog.Choice::label).toList());

        TakeSessionDialog.Preview shown = dialog.read("a", "/", List.of("Cookie: sid=1"));
        assertTrue(dialog.read("a", "/", List.of("Cookie: sid=1")).still(shown));
        access.saveAuthProfile(new AuthProfile("a", "Alice", "USER", "shop", Map.of(),
                new AuthState(Map.of("sid", "2"), Map.of(), Map.of(), 0L, 1L), true));
        assertFalse(dialog.read("a", "/", List.of("Cookie: sid=1")).still(shown), "a login while the window was open is shown again");
        assertThrows(IllegalStateException.class, () -> dialog.read("c", "/", List.of()));
        assertTrue(dialog.read("a", "/", List.of("X-Corestra-User: Bob", "Cookie: sid=1")).take().warnings().getFirst().contains("'Bob'"),
                "Repeater shows the captured cookie, Corestra sends Bob's");
    }

    @Test
    void aSessionWhoseJwtEndedIsNotCalledValid() {
        InMemoryAccessRepository access = new InMemoryAccessRepository();
        access.saveAuthProvider(provider("shop", "Shop", true));
        access.saveAuthProfile(profile("a", "Alice", "shop", true));
        AuthManager auth = new AuthManager(access, (flow, actor, provider, env, purpose, mode) -> null, new AuthRuleEvaluator(), Clock.systemUTC());
        SessionManager sessions = new SessionManager(new SessionProfileRepository(), List::of,
                TestFlowEngineFactory.withHttpClient(request -> null), new ExtractionService(), Clock.systemUTC(), access, auth,
                new AuthInjectionRuleRenderer());
        var linked = sessions.createLinkedProfile("a", "Alice", true).orElseThrow();
        for (String sid : List.of("opaque", "eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjUwMH0.s")) { // exp 500
            access.saveAuthProfile(new AuthProfile("a", "Alice", "USER", "shop", Map.of(),
                    new AuthState(Map.of("sid", sid), Map.of(), Map.of(), 0L, 1L), true));
            assertEquals(sid.equals("opaque") ? SessionQuickPanel.NO_EXPIRY : SessionQuickPanel.JWT_ENDED,
                    SessionQuickPanel.status(sessions, linked, System.currentTimeMillis()));
        }

        access.saveAuthProfile(new AuthProfile("a", "Alice", "USER", "shop", Map.of(), new AuthState(Map.of("sid", "eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjUwMH0.s"),
                Map.of(), Map.of(), System.currentTimeMillis() + 3_600_000L, 1L), true));
        assertEquals(SessionQuickPanel.JWT_ENDED, SessionQuickPanel.status(sessions, linked, System.currentTimeMillis()), "another JWT still lives");

        access.saveAuthProvider(provider("shop", "Shop", false));
        assertEquals(SessionQuickPanel.USER_OFF, SessionQuickPanel.status(sessions, linked, System.currentTimeMillis()), "nothing is sent");
        assertTrue(sessions.endedJwtNote(linked).isEmpty());
        access.saveAuthProfile(new AuthProfile("a", "Alice", "USER", "shop", Map.of(), AuthState.empty(), true));
        assertEquals(SessionQuickPanel.USER_OFF, SessionQuickPanel.status(sessions, linked, System.currentTimeMillis()), "a login would not help");

        access.saveAuthProvider(provider("other", "Other", true));
        access.saveAuthProfile(profile("b", "Bob", "other", true));
        var target = sessions.createLinkedProfile("b", "Bob", true).orElseThrow();
        sessions.bind(linked.id(), target.id());
        assertNotEquals(SessionQuickPanel.USER_OFF, SessionQuickPanel.status(sessions, linked, System.currentTimeMillis()), "sent as Bob");
        access.saveAuthProvider(provider("other", "Other", false));
        assertEquals(SessionQuickPanel.USER_OFF, SessionQuickPanel.status(sessions, linked, System.currentTimeMillis()), "Bob is off");
    }

    @Test
    void formShowsRawValuesWhatTheyReplaceAndEveryWarningAndNote() {
        SessionTake take = new SessionTake(List.of(new SessionTake.Value("auth.sid", "new", "old", "cookie sid"),
                new SessionTake.Value("auth.org", "7", "7", "header X-Org")), AuthState.empty(), List.of(),
                List.of("looks like Bob"), List.of("Kept: auth.refreshToken"), 0L, "Expiry not known");
        Container form = TakeSessionDialog.form(take, "Alice", "GET shop.test/me", TakeSessionDialog.useNotes(profile("a", "Alice", "p", true), null));

        JTable table = all(form, JTable.class).getFirst();
        assertEquals(List.of("auth.sid", "new", "old", "cookie sid"), row(table, 0));
        assertEquals("same", table.getValueAt(1, 2));
        String text = all(form, JTextArea.class).stream().map(JTextArea::getText).collect(Collectors.joining("\n"));
        for (String part : List.of("GET shop.test/me", "looks like Bob", "Kept: auth.refreshToken", "Expiry not known", "no Session profile is linked")) {
            assertTrue(text.contains(part), part + " in " + text);
        }
    }

    private static List<Object> row(JTable table, int row) {
        List<Object> cells = new ArrayList<>();
        for (int column = 0; column < table.getColumnCount(); column++) cells.add(table.getValueAt(row, column));
        return cells;
    }

    private static <T> List<T> all(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) found.add(type.cast(child));
            if (child instanceof Container container) found.addAll(all(container, type));
        }
        return found;
    }

    private static AuthProfile profile(String id, String name, String providerId, boolean enabled) {
        return new AuthProfile(id, name, "USER", providerId, Map.of(), AuthState.empty(), enabled);
    }

    private static AuthProvider provider(String id, String name, boolean enabled) {
        return new AuthProvider(id, name, "", enabled, "", "", "", List.of(new AuthInjectionRule("sid", "sid", true,
                AuthInjectionLocation.COOKIE, "sid", "{{auth.sid}}", AuthInjectionMode.OVERRIDE)), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 300L);
    }
}
