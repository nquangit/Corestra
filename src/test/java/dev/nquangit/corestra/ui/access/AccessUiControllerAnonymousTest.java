package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceDocument;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Every Auth Provider owns one read-only Anonymous Auth Profile. */
class AccessUiControllerAnonymousTest {
    private final InMemoryAccessRepository repository =
            new InMemoryAccessRepository(AccessWorkspaceDocument.empty(), document -> { });
    private final AccessUiController controller = controller(repository);
    private final List<String> created = new ArrayList<>();
    private final List<String> renamed = new ArrayList<>();
    private final List<String> deleted = new ArrayList<>();

    {
        controller.setAuthProfileCreatedListener(profile -> created.add(profile.name()));
        controller.setAuthProfileRenamedListener((before, after) -> renamed.add(before.name() + " → " + after.name()));
        controller.setAuthProfileDeletedListener(deleted::add);
    }

    private AuthProvider saveProvider(String existingId, String name) {
        return controller.saveAuthProvider(existingId, new AuthProviderFormModel(name, "", true, "", "", "",
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 0L, List.of(), List.of(), List.of(),
                AuthKeepAliveConfig.disabled()));
    }

    private AuthProfile anonymousOf(AuthProvider provider) {
        return controller.authProfiles().stream().filter(p -> p.anonymousOf().equals(provider.id())).findFirst().orElseThrow();
    }

    @Test
    void savingAProviderCreatesItsEnabledAnonymousProfileOnceAndRenamesItWithTheProvider() {
        AuthProvider shop = saveProvider("", "Shop API");
        AuthProfile anon = anonymousOf(shop);
        assertEquals("Anonymous - Shop API", anon.name());
        assertTrue(anon.enabled());
        assertTrue(anon.manualAuth());
        assertEquals(List.of("Anonymous - Shop API"), created);

        saveProvider(shop.id(), "Shop API");
        assertEquals(1, controller.authProfiles().size(), "idempotent");
        saveProvider(shop.id(), "Store");
        assertEquals("Anonymous - Store", anonymousOf(shop).name());
        assertEquals(List.of("Anonymous - Shop API → Anonymous - Store"), renamed);
        assertEquals(0, controller.ensureAnonymousProfiles());
    }

    @Test
    void existingProvidersAreBackfilledAndDuplicatesGetTheirOwn() {
        repository.saveAuthProvider(new AuthProvider("old", "Legacy", "", true, "", "", "", List.of(), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 0L));
        repository.saveAuthProfile(AuthProfile.manual("taken", "Anonymous - Legacy", ""));
        assertEquals(1, controller.ensureAnonymousProfiles());
        AuthProfile anon = controller.authProfiles().stream().filter(AuthProfile::anonymous).findFirst().orElseThrow();
        assertEquals("Anonymous - Legacy (2)", anon.name(), "a taken name gets a suffix");

        AuthProvider copy = controller.duplicateAuthProvider("old");
        assertEquals("Anonymous - Legacy (copy)", anonymousOf(copy).name());
    }

    @Test
    void anonymousProfileIsReadOnlyAlwaysOnAndGoesAwayWithItsProvider() {
        AuthProvider shop = saveProvider("", "Shop API");
        AuthProfile anon = anonymousOf(shop);

        assertThrows(IllegalArgumentException.class,
                () -> controller.saveAuthProfile(anon.id(), AuthProfileFormModel.from(anon).withEnabled(false)));
        assertTrue(new AuthProfile(anon.id(), anon.name(), anon.role(), anon.providerId(), anon.credentials(), anon.state(),
                false).enabled(), "one stored off comes back on");
        assertThrows(IllegalArgumentException.class, () -> controller.deleteAuthProfile(anon.id()));
        assertThrows(IllegalArgumentException.class, () -> controller.duplicateAuthProfile(anon.id(), false));
        assertThrows(IllegalArgumentException.class, () -> controller.saveCredentialValue(anon.id(), "", "", "", "credentials.a", "x"));

        assertTrue(controller.deleteAuthProvider(shop.id()));
        assertTrue(controller.authProfiles().isEmpty());
        assertEquals(List.of(anon.id()), deleted, "its Session profile is removed through the delete listener");
    }

    private static AccessUiController controller(InMemoryAccessRepository repository) {
        AtomicInteger ids = new AtomicInteger();
        AccessIdGenerator idGenerator = prefix -> prefix + "-" + ids.incrementAndGet();
        return new AccessUiController(repository, idGenerator,
                new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                new AccessScopedVariableStoreFactory());
    }
}
