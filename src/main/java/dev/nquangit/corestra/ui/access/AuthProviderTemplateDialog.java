package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.template.OAuthTemplates;
import dev.nquangit.corestra.auth.template.OAuthTemplates.ClientAuth;
import dev.nquangit.corestra.auth.template.OAuthTemplates.CodeMode;
import dev.nquangit.corestra.auth.template.OAuthTemplates.Grant;
import dev.nquangit.corestra.auth.template.OidcDiscovery;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** "New provider from template…": asks for the OAuth inputs and generates the provider and its flows. */
final class AuthProviderTemplateDialog {
    final JComboBox<Grant> grant = EnumLabels.combo(Grant.values());
    final JTextField name = new JTextField("OAuth API", 28);
    final JTextField issuer = new JTextField(28);
    final JButton discover = StyledButton.neutral("Discover");
    final JTextField tokenUrl = new JTextField(28);
    final JTextField authorizeUrl = new JTextField(28);
    final JTextField redirectUri = new JTextField(28);
    final JComboBox<CodeMode> codeMode = EnumLabels.combo(CodeMode.values());
    final JTextField clientId = new JTextField(28);
    final JTextField clientSecret = new JTextField(28);
    final JTextField scope = new JTextField(28);
    final JTextField audience = new JTextField(28);
    final JComboBox<ClientAuth> clientAuth = EnumLabels.combo(ClientAuth.values());
    final javax.swing.JCheckBox sessionLostOn403 = new javax.swing.JCheckBox("401, and also 403 (only if 403 means an expired token)");
    final WrappedText hint = new WrappedText("", 520);
    final JLabel error = new JLabel(" ");
    final JPanel form = new JPanel(new BorderLayout(0, 8));
    private final List<JComponent> pkceOnly = new ArrayList<>();

    AuthProviderTemplateDialog(Function<String, String> fetcher) {
        JPanel fields = new JPanel(new GridBagLayout());
        row(fields, "Template", grant, false);
        row(fields, "Name", name, false);
        JPanel issuerRow = new JPanel(new BorderLayout(6, 0));
        issuerRow.add(issuer, BorderLayout.CENTER);
        issuerRow.add(discover, BorderLayout.EAST);
        issuer.setToolTipText("OIDC issuer, e.g. https://idp/realms/app; Discover reads its /.well-known/openid-configuration");
        row(fields, "Issuer (optional)", issuerRow, false);
        row(fields, "Token endpoint", tokenUrl, false);
        row(fields, "Authorization endpoint", authorizeUrl, true);
        row(fields, "Redirect URI", redirectUri, true);
        row(fields, "Authorization code", codeMode, true);
        row(fields, "Client id", clientId, false);
        row(fields, "Client secret", clientSecret, false);
        row(fields, "Scope", scope, false);
        row(fields, "Audience", audience, false);
        row(fields, "Client authentication", clientAuth, false);
        row(fields, "Session lost on", sessionLostOn403, false);
        sessionLostOn403.setToolTipText(dev.nquangit.corestra.ui.component.Tooltips.text("401 always counts as a lost "
                + "session. Tick only when this API answers 403 for an expired token: a 403 that is a correct denial would "
                + "then log in again, resend, and mark Access DENY rows \"Actor session invalid\"."));
        clientSecret.setToolTipText("Empty for a public client (the client id is sent in the body)");
        audience.setToolTipText("Optional audience parameter (Auth0, some gateways)");
        form.add(fields, BorderLayout.NORTH);
        form.add(hint, BorderLayout.CENTER);
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(error, () -> UiPalette.Tone.BAD.foreground());
        form.add(error, BorderLayout.SOUTH);
        grant.addActionListener(event -> updateFields());
        codeMode.addActionListener(event -> updateFields());
        if (fetcher == null) {
            discover.setEnabled(false);
            discover.setToolTipText("Not available here");
        } else {
            discover.setToolTipText("Sends one GET to the issuer's /.well-known/openid-configuration");
            discover.addActionListener(event -> discover(fetcher));
        }
        updateFields();
    }

    /** Shows the dialog until the inputs generate a provider; empty when cancelled. */
    static Optional<OAuthTemplates.Result> show(Component parent, Function<String, String> fetcher) {
        AuthProviderTemplateDialog dialog = new AuthProviderTemplateDialog(fetcher);
        while (FormDialogs.showForm(parent, dialog.form, "New Auth Provider from template", "access.authProviderTemplate")) {
            try {
                return Optional.of(dialog.generate());
            } catch (IllegalArgumentException invalid) {
                dialog.error.setText(invalid.getMessage());
            }
        }
        return Optional.empty();
    }

    OAuthTemplates.Result generate() {
        return OAuthTemplates.generate(new OAuthTemplates.Inputs(name.getText(), selected(grant), tokenUrl.getText(),
                clientId.getText(), clientSecret.getText(), scope.getText(), audience.getText(), selected(clientAuth),
                authorizeUrl.getText(), redirectUri.getText(), selected(codeMode), sessionLostOn403.isSelected()),
                () -> UUID.randomUUID().toString());
    }

    private void updateFields() {
        boolean pkce = selected(grant) == Grant.AUTHORIZATION_CODE_PKCE;
        pkceOnly.forEach(component -> component.setVisible(pkce));
        hint.setText(switch (selected(grant)) {
            case CLIENT_CREDENTIALS -> "Generates a login flow that asks the token endpoint for a token. An Auth Profile "
                    + "may set the credentials client_id and client_secret to log in as another client; otherwise the "
                    + "values above are used.";
            case PASSWORD -> "Generates login (password grant) and refresh flows. Auth Profiles fill the credentials "
                    + "username and password; each refresh keeps the newest refresh token.";
            case REFRESH_TOKEN -> "Generates a login flow that exchanges a refresh token. Auth Profiles fill the "
                    + "credential refreshToken with the first token; every login stores the newest one in Auth State "
                    + "and uses it next time (rotation).";
            case AUTHORIZATION_CODE_PKCE -> selected(codeMode) == CodeMode.COOKIE
                    ? "Generates a login flow that sends the authorize request with the IdP session cookie (credential "
                    + "idpCookie, e.g. SESSION=…), reads the code from the redirect and exchanges it with the PKCE "
                    + "verifier, plus a refresh flow. The IdP must redirect straight back (session and consent exist)."
                    : "Generates a login flow that asks you, at each login, to open the authorize URL in a browser and "
                    + "paste the address you are redirected to; the code is exchanged with the PKCE verifier. Plus a "
                    + "refresh flow, so you are asked again only when refreshing fails.";
        } + " Everything stays editable: flows in Flowise, rules in the provider.");
    }

    /** Fills the endpoints read from {@code url}; warns (and logs) when one is on another host than the issuer's. */
    void applyDiscovered(String url, OidcDiscovery.Endpoints endpoints) {
        tokenUrl.setText(endpoints.tokenEndpoint());
        if (!endpoints.authorizationEndpoint().isBlank()) authorizeUrl.setText(endpoints.authorizationEndpoint());
        Optional<String> warning = OidcDiscovery.crossHostWarning(url, endpoints);
        error.setText(warning.orElse(" "));
        String details = CorestraLog.details("Token endpoint", endpoints.tokenEndpoint(),
                "Authorization endpoint", endpoints.authorizationEndpoint());
        if (warning.isPresent()) {
            CorestraLog.warn(CorestraLog.Area.AUTH, "Auth Providers", warning.get(), details);
        } else {
            CorestraLog.info(CorestraLog.Area.AUTH, "Auth Providers", "Read the OpenID configuration of " + url, details);
        }
    }

    private void discover(Function<String, String> fetcher) {
        String url;
        try {
            url = OidcDiscovery.url(issuer.getText());
        } catch (IllegalArgumentException invalid) {
            error.setText(invalid.getMessage());
            return;
        }
        discover.setEnabled(false);
        error.setText("Reading " + url + " …");
        new SwingWorker<OidcDiscovery.Endpoints, Void>() {
            @Override protected OidcDiscovery.Endpoints doInBackground() {
                return OidcDiscovery.parse(fetcher.apply(url));
            }

            @Override protected void done() {
                discover.setEnabled(true);
                try {
                    applyDiscovered(url, get());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    error.setText("Discovery failed: " + cause.getMessage());
                    CorestraLog.warn(CorestraLog.Area.AUTH, "Auth Providers", "OpenID discovery failed for " + url,
                            CorestraLog.describe(cause));
                }
            }
        }.execute();
    }

    private void row(JPanel panel, String label, JComponent field, boolean pkce) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = panel.getComponentCount() / 2;
        c.insets = new Insets(2, 0, 2, 8);
        c.anchor = GridBagConstraints.WEST;
        JLabel text = new JLabel(label);
        panel.add(text, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(2, 0, 2, 0);
        panel.add(field, c);
        if (pkce) {
            pkceOnly.add(text);
            pkceOnly.add(field);
        }
    }

    private static <E> E selected(JComboBox<E> combo) {
        return combo.getItemAt(combo.getSelectedIndex());
    }
}
