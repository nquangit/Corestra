package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.TotpReuse;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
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
        assertEquals("Not acquired", AuthProfilesPanel.authState(created, null, 1_000L).text());

        AuthProfile renamed = controller.saveAuthProfile(created.id(),
                model("Alice 2", Map.of("username", "alice", "password", "x"), Map.of(), 0L));
        assertEquals("Not acquired", AuthProfilesPanel.authState(renamed, null, 1_000L).text());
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
        assertEquals("Not acquired", AuthProfilesPanel.authState(stamped, null, 1_000L).text(), "no values, no expiry: nothing acquired");
        AuthProfile real = controller.saveAuthProfile("", model("Erin", Map.of(), Map.of("accessToken", "t"), 42L));
        assertEquals("Valid · expiry unknown", AuthProfilesPanel.authState(real, null, 1_000L).text());
        AuthProfile ended = controller.saveAuthProfile("", model("Finn", Map.of(), Map.of("sid", "s", "accessToken", "eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjUwMH0.s"), 42L)); // exp 500
        AuthProvider sends = provider("", "{{auth.accessToken}}");
        assertEquals("Valid · expiry unknown", AuthProfilesPanel.authState(ended, sends, 499_000L).text());
        assertEquals("JWT ended", AuthProfilesPanel.authState(ended, sends, 501_000L).text(), "known to have ended: never called valid");
        assertEquals("Valid · expiry unknown", AuthProfilesPanel.authState(ended, provider("", "{{auth.sid}}"), 501_000L).text(),
                "a JWT no request carries says nothing");
        assertEquals("Valid · expiry unknown", AuthProfilesPanel.authState(ended, provider("login", "{{auth.accessToken}}"), 501_000L).text(),
                "a login brings a new one");

        AuthProfile mixed = new AuthProfile(ended.id(), "Finn", "", "shop", Map.of(),
                new AuthState(ended.state().variables(), Map.of(), Map.of(), 900_000L, 42L), true); // a refresh token lives on
        AuthProfilesPanel.AuthStateLabel label = AuthProfilesPanel.authState(mixed, sends, 501_000L);
        assertEquals("JWT ended", ProfileRowRenderer.pillText(mixed, label, 501_000L));
        assertTrue(AuthProfilesPanel.authState(mixed, sends, 901_000L).text().startsWith("Expired"));
    }

    private static AuthProvider provider(String loginFlow, String template) {
        return new AuthProvider("shop", "Shop", "", true, loginFlow, "", "", List.of(new AuthInjectionRule("r", "R", true,
                AuthInjectionLocation.HEADER, "X", template, AuthInjectionMode.OVERRIDE)), List.of(), List.of(),
                AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY);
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
                    Map.of(), Map.of(), Map.of("Authorization", "Bearer " + jwt), Map.of(), 0L, 0L, TotpReuse.PROJECT_DEFAULT, ""));
            assertEquals(exp * 1_000 - 30_000, created.state().expiresAtEpochMillis());
        } finally {
            dev.nquangit.corestra.http.transform.JwtExpiry.reset();
        }
    }

    private static AuthProfileFormModel withExpiry(Map<String, String> variables, long expiresAt) {
        return new AuthProfileFormModel("Alice", "user", AuthProfile.MANUAL_PROVIDER_ID, true, Map.of(), variables, Map.of(), Map.of(),
                expiresAt, 42L, TotpReuse.PROJECT_DEFAULT, "");
    }

    private static AuthProfileFormModel model(String name, Map<String, String> credentials, Map<String, String> variables,
                                              long lastUpdated) {
        return new AuthProfileFormModel(name, "user", "provider-1", true, credentials, variables, Map.of(), Map.of(),
                0L, lastUpdated, TotpReuse.PROJECT_DEFAULT, "");
    }

    private static AccessUiController controller() {
        AtomicInteger ids = new AtomicInteger();
        return new AccessUiController(new InMemoryAccessRepository(), prefix -> prefix + "-" + ids.incrementAndGet(),
                new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                new AccessScopedVariableStoreFactory());
    }

    @Test
    void aGroupIsSetRenamedAndJoinedWithoutTouchingAnythingElse() {
        AccessUiController controller = controller();
        String maker = controller.saveAuthProfile("", model("maker", Map.of("password", "pw"), Map.of("token", "t"), 5L)).id();
        String other = controller.saveAuthProfile("", model("checker", Map.of(), Map.of(), 5L)).id();
        AuthProfile before = controller.authProfile(maker).orElseThrow();
        controller.setAuthProfileGroup(List.of(maker), " ACME  Corp ");
        controller.setAuthProfileGroup(List.of(other), "acme corp");
        assertEquals(before.withGroup("ACME Corp"), controller.authProfile(maker).orElseThrow());
        assertEquals(List.of("ACME Corp"), controller.authProfileGroups(), "one spelling");
        controller.setAuthProfileGroup(List.of(other), "GLOBEX");
        controller.renameAuthProfileGroup("globex", "Acme Corp");
        assertEquals(List.of("ACME Corp"), controller.authProfileGroups(), "joined");
        controller.renameAuthProfileGroup("ACME Corp", "ACME JSC");
        assertEquals("ACME JSC", controller.authProfile(other).orElseThrow().group());
        controller.setAuthProfileGroup(List.of(maker), "GLOBEX");
        try {
            javax.swing.SwingUtilities.invokeAndWait(() -> new AuthProfilesPanel(controller).applyGroup("", "New Co",
                    List.of(controller.authProfile(maker).orElseThrow()), List.of(controller.authProfile(other).orElseThrow())));
        } catch (Exception failure) { throw new AssertionError(failure); }
        assertEquals(List.of("GLOBEX", "New Co"), controller.authProfileGroups(), "a new group takes nobody else out of theirs");
        controller.setAuthProfileGroup(List.of(maker, other), "");
        assertEquals(List.of(), controller.authProfileGroups());
    }
}
