package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchiveUiTest {
    private final InMemoryAccessRepository repository = new InMemoryAccessRepository();
    private final AtomicInteger ids = new AtomicInteger();
    private final AccessUiController controller = new AccessUiController(repository, prefix -> prefix + "-" + ids.incrementAndGet(),
            new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
            new AccessScopedVariableStoreFactory());

    ArchiveUiTest() {
        for (String id : List.of("web", "api")) {
            repository.saveAuthProvider(new AuthProvider(id, id.toUpperCase(), "", true, "", "", "", List.of(), List.of(), List.of(),
                    AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY));
        }
        repository.saveAuthProfile(profile("alice", "web"));
        repository.saveAuthProfile(profile("bob", "web"));
        repository.saveAuthProfile(profile("carol", "api"));
        repository.saveAuthProfile(AuthProfile.anonymous("anon", "Anonymous - WEB", "web"));
    }

    private static AuthProfile profile(String id, String provider) {
        return new AuthProfile(id, id, "user", provider, Map.of(), AuthState.empty(), true);
    }

    private List<String> rows(Set<String> folded) {
        return ProfileRows.rows(controller.authProviders(), controller.authProfiles(), folded).stream()
                .map(row -> row instanceof AuthProfile p ? p.name() : ((ProfileRows.Header) row).title()
                        + " · " + ((ProfileRows.Header) row).count()).toList();
    }

    @Test
    void archivedProfilesMoveToOneFoldedGroupAtTheEnd() {
        controller.setAuthProviderArchived("web", true);
        controller.setAuthProfileArchived("carol", true);

        assertEquals(List.of("Archived · 3"), rows(Set.of()));
        assertEquals(List.of("Archived · 3", "alice", "bob", "carol"), rows(Set.of(ProfileRows.ARCHIVED_KEY)));
        Map<String, String> notes = ProfileRows.archivedNotes(controller.authProviders(), controller.authProfiles());
        assertEquals("with provider WEB", notes.get("alice"));
        assertEquals("archived", notes.get("carol"));
    }

    @Test
    void pickersLeaveArchivedOutUnlessAlreadySelected() {
        controller.setAuthProviderArchived("web", true);
        assertEquals(List.of("carol"), controller.activeAuthProfiles().stream().map(AuthProfile::id).toList());
        assertEquals(List.of("alice", "carol"), controller.activeAuthProfiles("alice").stream().map(AuthProfile::id).toList());
        assertEquals("alice (archived)", controller.label(controller.authProfile("alice").orElseThrow()));
        assertFalse(controller.authProviderOptions("").stream().anyMatch(option -> option.id().equals("web")));
        assertTrue(controller.authProviderOptions("web").stream().anyMatch(option -> option.id().equals("web")));
    }

    @Test
    void clearAllKeepsWhatWasSetAside() throws Exception {
        controller.setAuthProviderArchived("web", true);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            new AuthProfilesPanel(controller).deleteAllProfiles();
            new AuthProvidersPanel(controller).deleteAllProviders();
        });
        assertEquals(List.of("web"), controller.authProviders().stream().map(AuthProvider::id).toList());
        assertEquals(List.of("alice", "bob"), controller.authProfiles().stream().filter(p -> !p.anonymous()).map(AuthProfile::id).toList());
    }

    @Test
    void savingAFormKeepsTheArchivedFlagAndEveryChangeIsAnnounced() {
        AtomicInteger changes = new AtomicInteger();
        controller.setArchiveListener(changes::incrementAndGet);
        controller.setAuthProfileArchived("alice", true);
        controller.setAuthProviderArchived("web", true);

        AuthProfile saved = controller.saveAuthProfile("alice", AuthProfileFormModel.from(controller.authProfile("alice").orElseThrow()));
        AuthProvider provider = controller.saveAuthProvider("web", AuthProviderFormModel.from(repository.authProvider("web").orElseThrow()));
        assertTrue(saved.archived());
        assertTrue(provider.archived());
        assertEquals(2, changes.get());
        assertThrows(IllegalArgumentException.class, () -> controller.setAuthProfileArchived("anon", true));
    }
}
