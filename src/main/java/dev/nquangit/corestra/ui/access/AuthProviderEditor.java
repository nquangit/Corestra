package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.access.auth.AuthProvider;
import dev.nquangit.corestra.access.auth.AuthRetryPolicy;
import dev.nquangit.corestra.flow.FlowDefinition;

import java.awt.Component;
import java.util.List;

/** Opens the Auth Provider editor from outside the Access Testing tab. */
public final class AuthProviderEditor {
    private AuthProviderEditor() {
    }

    /**
     * Opens the Add Auth Provider dialog with {@code flow} preselected as the login flow.
     *
     * @return true when the provider was saved
     */
    public static boolean createFromFlow(Component parent, AccessUiController controller, FlowDefinition flow) {
        return AuthProvidersPanel.showEditor(parent, controller, null, loginFlowModel(flow));
    }

    static AuthProviderFormModel loginFlowModel(FlowDefinition flow) {
        return new AuthProviderFormModel(flow.name(), "", true, flow.id(), "", "",
                AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, AuthProvider.DEFAULT_STATE_TTL_SECONDS,
                List.of(), List.of(), List.of());
    }
}
