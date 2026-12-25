package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuthProviderCsrfFormTest {
    @Test
    void theProviderFormKeepsTheCsrfFields() {
        CsrfFields fields = new CsrfFields(true, List.of("tok"));
        AuthProvider provider = new AuthProvider("p", "P", "", true, "", "", "", List.of(), List.of(), List.of(), null, null).withCsrf(fields);
        assertEquals(fields, AuthProviderFormModel.from(provider).withEnabled(false).toAuthProvider("p").csrf());
        var panel = new AuthProvidersPanel.AuthProviderFormPanel(AuthProviderFormModel.from(provider), List.of());
        assertEquals(fields, panel.toModel().toAuthProvider("p").csrf());
    }
}
