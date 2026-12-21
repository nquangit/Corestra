package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuthProfilesStateRefreshTest {
    @Test
    void aLoginElsewhereReachesTheCardWithoutLeavingTheTab() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveAuthProfile(alice(1_000L));
        SwingUtilities.invokeAndWait(() -> {
            AuthProfilesPanel panel = new AuthProfilesPanel(new AccessUiController(repository, prefix -> prefix + "-1",
                    new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                    new AccessScopedVariableStoreFactory()));
            assertEquals(1_000L, shownExpiry(panel));

            repository.saveAuthProfile(alice(9_000L)); // Session Handler's live login, through AuthManager
            panel.reloadIfChanged();
            assertEquals(9_000L, shownExpiry(panel), "the card shows the stored state, not the one it was built with");
        });
    }

    private static AuthProfile alice(long expiresAt) {
        return new AuthProfile("alice", "alice", "user", AuthProfile.MANUAL_PROVIDER_ID, Map.of(),
                new AuthState(Map.of("token", "t" + expiresAt), Map.of(), Map.of(), expiresAt, expiresAt), true);
    }

    private static long shownExpiry(AuthProfilesPanel panel) {
        return panel.shownProfiles().stream().filter(p -> p.id().equals("alice")).findFirst().orElseThrow()
                .state().expiresAtEpochMillis();
    }
}
