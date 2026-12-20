package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.flow.FlowDefinition;

import java.awt.Component;
import java.util.List;

/** Opens the Auth Provider drawer from outside the Authentication tab. */
public final class AuthProviderEditor {
    private AuthProviderEditor() {
    }

    /** Opens the new-provider drawer with {@code flow} preselected as the login flow (over the tab of {@code parent}). */
    public static void createFromFlow(Component parent, AccessUiController controller, FlowDefinition flow) {
        AuthProvidersPanel.openEditor(parent, controller, null, loginFlowModel(flow), null);
    }

    /** Opens the drawer of the stored provider {@code providerId} (no-op when it no longer exists). */
    public static void open(Component parent, AccessUiController controller, String providerId) {
        controller.authProvider(providerId).ifPresent(provider -> AuthProvidersPanel.openEditor(parent, controller,
                provider, AuthProviderFormModel.from(provider), null));
    }

    static AuthProviderFormModel loginFlowModel(FlowDefinition flow) {
        return new AuthProviderFormModel(flow.name(), "", true, flow.id(), "", "",
                AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, AuthProvider.DEFAULT_STATE_TTL_SECONDS,
                List.of(), List.of(), List.of());
    }
}
