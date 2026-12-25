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
        AuthProfile ended = controller.saveAuthProfile("", model("Finn", Map.of(), Map.of("accessToken", "eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjUwMH0.s"), 42L)); // exp 500
        assertEquals("Valid · expiry unknown", AuthProfilesPanel.authState(ended, 499_000L).text());
        assertEquals("JWT ended", AuthProfilesPanel.authState(ended, 501_000L).text(), "known to have ended: never called valid");
    }

    @Test
    void aPastedValueDoesNotKeepTheOldValuesExpiry() {
        AccessUiController controller = controller();
        AuthProfile old = controller.saveAuthProfile("", withExpiry(Map.of("accessToken", "old"), 1_000L));
        assertEquals(1_000L, controller.saveAuthProfile(old.id(), withExpiry(Map.of("accessToken", "old"), 1_000L)).state().expiresAtEpochMillis());
        AuthProfile pasted = controller.saveAuthProfile(old.id(), withExpiry(Map.of("accessToken", "new"), 1_000L));
        assertEquals(0L, pasted.state().expiresAtEpochMillis(), "the expiry belonged to the old value");
        AuthProfile stale = controller.saveAuthProfile(old.id(), withExpiry(Map.of("accessToken", "newer"), 1_000L));
        assertEquals(0L, stale.state().expiresAtEpochMillis(), "the drawer's expiry is not the user's: a session was taken while it was open");
    }

    @Test
    void onlyANewNameOrOtherValuesAreReportedAsAnEdit() {
        AccessUiController controller = controller();
        AtomicInteger edits = new AtomicInteger();
        controller.setAuthProfileEditedListener((before, after) -> edits.incrementAndGet());
        AuthProfile old = controller.saveAuthProfile("", withExpiry(Map.of("accessToken", "old"), 0L));
        controller.saveAuthProfile(old.id(), withExpiry(Map.of("accessToken", "old"), 0L));
        assertEquals(0, edits.get());
        controller.saveAuthProfile(old.id(), withExpiry(Map.of("accessToken", "new"), 0L));
        assertEquals(1, edits.get());
    }

    @Test
    void aNewProfileGetsItsJwtsExpiry() {
        dev.nquangit.corestra.http.transform.JwtExpiry.setEnabled(true);
        try {
            long exp = System.currentTimeMillis() / 1_000 + 3_600;
            var url = java.util.Base64.getUrlEncoder().withoutPadding();
            String jwt = url.encodeToString("{\"alg\":\"HS256\"}".getBytes()) + "." + url.encodeToString(("{\"exp\":" + exp + "}").getBytes()) + ".s";
            AuthProfile created = controller().saveAuthProfile("", new AuthProfileFormModel("Alice", "user", AuthProfile.MANUAL_PROVIDER_ID, true,
                    Map.of(), Map.of(), Map.of("Authorization", "Bearer " + jwt), Map.of(), 0L, 0L, TotpReuse.PROJECT_DEFAULT));
            assertEquals(exp * 1_000 - 30_000, created.state().expiresAtEpochMillis());
        } finally {
            dev.nquangit.corestra.http.transform.JwtExpiry.reset();
        }
    }

    private static AuthProfileFormModel withExpiry(Map<String, String> variables, long expiresAt) {
        return new AuthProfileFormModel("Alice", "user", AuthProfile.MANUAL_PROVIDER_ID, true, Map.of(), variables, Map.of(), Map.of(),
                expiresAt, 42L, TotpReuse.PROJECT_DEFAULT);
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
