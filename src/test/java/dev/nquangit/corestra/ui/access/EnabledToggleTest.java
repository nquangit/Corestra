package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.EnabledToggleAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnabledToggleTest {
    private final List<String> asked = new ArrayList<>();

    @AfterEach
    void restoreConfirm() {
        EnabledToggleAccess.restoreConfirm();
    }

    @Test
    void namesStopAtFiveThenCountTheRest() {
        assertEquals("a, b", EnabledToggle.names(List.of("a", "b")));
        assertEquals("a, b, c, d, e +2 more", EnabledToggle.names(List.of("a", "b", "c", "d", "e", "f", "g")));
        assertEquals("Disable Auth Profile \"Alice\"?\n\n• one\n• two",
                EnabledToggle.disableMessage("Auth Profile", "Alice", List.of("one", "two")));
        assertEquals("Disable flow target \"F\"?", EnabledToggle.disableMessage("flow target", "F", List.of()));
    }

    @Test
    void providerConsequencesListItsUsersAndTheirLinkedSessions() {
        List<AuthProfile> profiles = List.of(profile("a1", "Alice", "p1"), profile("a2", "Bob", "p1"),
                profile("a3", "Carol", "other"));
        List<String> lines = DisableConsequences.provider("p1", profiles,
                id -> id.equals("a1") ? List.of("Alice session") : List.of());
        assertEquals(List.of(
                "2 Auth Profiles use it and can no longer log in or refresh: Alice, Bob",
                "Linked Session Handler profile stops injecting: Alice session. Live requests in scope are stopped (503) unless the profile's live policy says otherwise",
                "Access Testing runs as these actors fail authentication"), lines);
        assertEquals(List.of(), DisableConsequences.provider("unused", profiles, id -> List.of()));
    }

    @Test
    void profileConsequencesNameSessionsAndOwnedData() {
        AuthProfile alice = profile("a1", "Alice", "p1");
        List<String> lines = DisableConsequences.profile(alice,
                List.of(new DataProfile("d1", "Alice data", "a1", Map.of("id", "1"), true),
                        new DataProfile("d2", "Bob data", "a2", Map.of("id", "2"), true)),
                List.of(), id -> List.of("S1", "S2"));
        assertEquals(List.of(
                "Linked Session Handler profiles stop injecting: S1, S2. Live requests in scope are stopped (503) unless the profile's live policy says otherwise",
                "Access Testing Matrix generation skips this actor",
                "1 Data Profile it owns has no enabled owner for Matrix generation: Alice data"), lines);
    }

    @Test
    void enablingSavesWithoutAskingAndDisablingAsksFirst() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveAuthProvider(provider("p1", false, ""));
        repository.saveAuthProfile(profile("a1", "Alice", "p1"));
        AccessUiController controller = new AccessUiController(repository);
        AtomicInteger refreshed = new AtomicInteger();
        JPanel anchor = new JPanel();

        EnabledToggleAccess.confirm((c, message) -> { asked.add(message); return false; });
        assertTrue(EnabledToggle.toggle(anchor, "Auth Provider", row(controller, "p1"), refreshed::incrementAndGet));
        assertTrue(controller.authProvider("p1").orElseThrow().enabled());
        assertEquals(List.of(), asked, "turning on never asks");

        assertFalse(EnabledToggle.toggle(anchor, "Auth Provider", row(controller, "p1"), refreshed::incrementAndGet));
        assertTrue(controller.authProvider("p1").orElseThrow().enabled(), "Cancel keeps it enabled");
        assertTrue(asked.getFirst().contains("1 Auth Profile uses it"), asked.getFirst());

        EnabledToggleAccess.confirm((c, message) -> true);
        assertTrue(EnabledToggle.toggle(anchor, "Auth Provider", row(controller, "p1"), refreshed::incrementAndGet));
        AuthProvider saved = controller.authProvider("p1").orElseThrow();
        assertFalse(saved.enabled());
        assertEquals(provider("p1", false, ""), saved, "only Enabled changes");
        assertEquals(2, refreshed.get(), "Cancel changes nothing, so it does not refresh");
    }

    @Test
    void refusedSaveLeavesTheStoredValueAndRefreshes() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveAuthProvider(provider("p1", false, "missing-flow")); // Flow Contract error: enabling is refused
        AccessUiController controller = new AccessUiController(repository);
        AtomicInteger refreshed = new AtomicInteger();
        assertFalse(EnabledToggle.toggle(new JPanel(), "Auth Provider", row(controller, "p1"), refreshed::incrementAndGet));
        assertFalse(controller.authProvider("p1").orElseThrow().enabled());
        assertEquals(1, refreshed.get());
    }

    private static EnabledToggle.Row row(AccessUiController controller, String providerId) {
        AuthProvider provider = controller.authProvider(providerId).orElseThrow();
        return EnabledToggle.row(provider.name(), provider.enabled(),
                () -> AuthProvidersPanel.disableConsequences(controller, providerId),
                enabled -> AuthProvidersPanel.saveEnabled(controller, provider, enabled));
    }

    private static AuthProvider provider(String id, boolean enabled, String loginFlowId) {
        return new AuthProvider(id, "Provider", "", enabled, loginFlowId, "", "", List.of(), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 180L, AuthKeepAliveConfig.disabled());
    }

    private static AuthProfile profile(String id, String name, String providerId) {
        return new AuthProfile(id, name, "", providerId, Map.of(), AuthState.empty(), true);
    }
}
