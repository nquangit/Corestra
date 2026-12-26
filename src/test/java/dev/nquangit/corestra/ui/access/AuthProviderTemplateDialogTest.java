package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.template.OAuthTemplates;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AuthProviderTemplateDialogTest {
    @Test
    void fieldsGenerateTheSelectedTemplateAndPkceFieldsFollowTheGrant() {
        AuthProviderTemplateDialog dialog = new AuthProviderTemplateDialog(null);
        assertFalse(dialog.discover.isEnabled());
        assertFalse(dialog.redirectUri.isVisible());
        dialog.grant.setSelectedItem(OAuthTemplates.Grant.AUTHORIZATION_CODE_PKCE);
        assertTrue(dialog.redirectUri.isVisible());
        dialog.name.setText("Shop");
        dialog.tokenUrl.setText("https://idp/token");
        dialog.authorizeUrl.setText("https://idp/authorize");
        dialog.redirectUri.setText("https://shop/cb");
        dialog.clientId.setText("shop-web");

        OAuthTemplates.Result result = dialog.generate();

        assertEquals("Shop", result.provider().name());
        assertEquals(2, result.flows().size());
        assertEquals("shop-web", result.flows().get(0).rules().defaultVariables().get("client_id"));
    }

    @Test
    void sessionLostIs401OnlyUnless403IsTicked() {
        AuthProviderTemplateDialog dialog = new AuthProviderTemplateDialog(null);
        dialog.tokenUrl.setText("https://idp/token");
        assertEquals(List.of("401"), dialog.generate().provider().failureRules().stream()
                .map(rule -> rule.expression()).toList());
        dialog.sessionLostOn403.setSelected(true);
        assertEquals(List.of("401", "403"), dialog.generate().provider().failureRules().stream()
                .map(rule -> rule.expression()).toList());
    }

    @Test
    void discoveredEndpointsOnAnotherHostShowAWarning() {
        AuthProviderTemplateDialog dialog = new AuthProviderTemplateDialog(null);
        dialog.applyDiscovered("https://idp.example/.well-known/openid-configuration",
                new dev.nquangit.corestra.auth.template.OidcDiscovery.Endpoints("", "https://idp.example/token", ""));
        assertEquals(" ", dialog.error.getText());
        dialog.applyDiscovered("https://idp.example/.well-known/openid-configuration",
                new dev.nquangit.corestra.auth.template.OidcDiscovery.Endpoints("", "https://evil.test/token",
                        "https://idp.example/auth"));
        assertEquals("https://evil.test/token", dialog.tokenUrl.getText());
        assertTrue(dialog.error.getText().contains("evil.test") && dialog.error.getText().contains("idp.example"));
    }

    @Test
    void saveTemplateAddsFlowsBeforeSavingTheProviderThatReferencesThem() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        AtomicInteger ids = new AtomicInteger();
        AccessIdGenerator idGenerator = prefix -> prefix + "-" + ids.incrementAndGet();
        AccessUiController controller = new AccessUiController(repository, idGenerator,
                new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                new AccessScopedVariableStoreFactory());
        assertFalse(controller.canAddFlows());
        List<FlowDefinition> added = new ArrayList<>();
        controller.setFlowAdder(flows -> {
            assertTrue(controller.authProviders().isEmpty(), "flows come first");
            assertTrue(added.isEmpty(), "one save");
            added.addAll(flows);
        });
        OAuthTemplates.Result result = OAuthTemplates.generate(new OAuthTemplates.Inputs("Api",
                OAuthTemplates.Grant.PASSWORD, "https://idp/token", "app", "", "", "", null, "", "", null),
                () -> "t-" + ids.incrementAndGet());

        AuthProvider saved = AuthProvidersPanel.saveTemplate(controller, result);

        assertEquals(result.flows(), added);
        assertEquals(result.flows().get(0).id(), saved.loginFlowId());
        assertEquals(result.flows().get(1).id(), saved.refreshFlowId());
        assertEquals(List.of(saved), controller.authProviders());
        assertEquals(1, controller.authProfiles().stream().filter(profile -> profile.anonymous()).count());
    }
}
