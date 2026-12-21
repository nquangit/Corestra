package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.TotpReuse;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Saving an Auth Profile's form must not make a never-acquired state look acquired. */
class AuthProfileSaveStateTest {
    @Test
    void createAndEditSavesKeepANeverAcquiredProfileNotAcquired() {
        AccessUiController controller = controller();
        AuthProfile created = controller.saveAuthProfile("", model("Alice", Map.of("username", "alice"), Map.of(), 0L));
        assertEquals(0L, created.state().lastUpdatedAtEpochMillis());
        assertEquals("Not acquired", AuthProfilesPanel.authState(created, 1_000L).text());

        AuthProfile renamed = controller.saveAuthProfile(created.id(),
                model("Alice 2", Map.of("username", "alice", "password", "x"), Map.of(), 0L));
        assertEquals("Not acquired", AuthProfilesPanel.authState(renamed, 1_000L).text());
    }

    @Test
    void handEnteredStateStillCountsAsAcquiredAndAnExistingStampIsKept() {
        AccessUiController controller = controller();
        AuthProfile typed = controller.saveAuthProfile("", model("Bob", Map.of(), Map.of("accessToken", "t"), 0L));
        assertTrue(typed.state().lastUpdatedAtEpochMillis() > 0L, "typed Auth variables are a state change");
        AuthProfile kept = controller.saveAuthProfile("", model("Carol", Map.of(), Map.of(), 42L));
        assertEquals(42L, kept.state().lastUpdatedAtEpochMillis());
    }

    @Test
    void anEmptyStateStampedByAnOlderSaveReadsNotAcquired() {
        AccessUiController controller = controller();
        AuthProfile stamped = controller.saveAuthProfile("", model("Dave", Map.of("username", "d"), Map.of(), 42L));
        assertEquals("Not acquired", AuthProfilesPanel.authState(stamped, 1_000L).text(), "no values, no expiry: nothing acquired");
        AuthProfile real = controller.saveAuthProfile("", model("Erin", Map.of(), Map.of("accessToken", "t"), 42L));
        assertEquals("Valid · expiry unknown", AuthProfilesPanel.authState(real, 1_000L).text());
    }

    private static AuthProfileFormModel model(String name, Map<String, String> credentials, Map<String, String> variables,
                                              long lastUpdated) {
        return new AuthProfileFormModel(name, "user", "provider-1", true, credentials, variables, Map.of(), Map.of(),
                0L, lastUpdated, TotpReuse.PROJECT_DEFAULT);
    }

    private static AccessUiController controller() {
        AtomicInteger ids = new AtomicInteger();
        return new AccessUiController(new InMemoryAccessRepository(), prefix -> prefix + "-" + ids.incrementAndGet(),
                new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                new AccessScopedVariableStoreFactory());
    }
}
