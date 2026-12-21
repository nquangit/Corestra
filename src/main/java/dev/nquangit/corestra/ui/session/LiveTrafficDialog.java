package dev.nquangit.corestra.ui.session;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.proxy.ProxyHttpRequestResponse;
import burp.api.montoya.ui.editor.EditorOptions;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.integration.CorestraSessionHttpHandler;
import dev.nquangit.corestra.session.LiveTrafficScope;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionScopeMode;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * "Use for live traffic…" on an Auth Profile: one dialog that enables its linked Session profile with a scope (Burp
 * target scope, the login flow's hosts, or only X-Corestra-User), offers a 401 "session lost" rule when the Auth
 * Provider has none, and can send one request from Proxy history as that user to show what was injected.
 */
public final class LiveTrafficDialog {
    private static final int HISTORY = 300;
    private final SessionManager sessions;
    private final Function<String, Optional<AuthProvider>> providers;
    private final Function<String, AuthProvider> addDefaultFailureRules;
    private final Function<String, List<String>> loginFlowHosts;
    private final CorestraSessionHttpHandler handler;
    private final MontoyaApi api;

    /**
     * @param addDefaultFailureRules provider id → the provider saved with {@code AuthFailureRule.defaultSessionLost()}
     * @param loginFlowHosts         flow id → hosts its steps send to
     */
    public LiveTrafficDialog(SessionManager sessions, Function<String, Optional<AuthProvider>> providers,
                             Function<String, AuthProvider> addDefaultFailureRules,
                             Function<String, List<String>> loginFlowHosts, CorestraSessionHttpHandler handler, MontoyaApi api) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.addDefaultFailureRules = Objects.requireNonNull(addDefaultFailureRules, "addDefaultFailureRules");
        this.loginFlowHosts = Objects.requireNonNull(loginFlowHosts, "loginFlowHosts");
        this.handler = handler;
        this.api = api;
    }

    /** Opens the dialog for Auth Profile {@code authProfileId}. */
    public void open(Component parent, String authProfileId) {
        AuthProfile actor = sessions.linkedAuthProfiles().stream().filter(p -> p.id().equals(authProfileId)).findFirst().orElse(null);
        if (actor == null || actor.anonymous()) {
            MessageDialogs.showMessageDialog(parent, actor == null ? "This Auth Profile no longer exists."
                            : "'" + actor.name() + "' is managed by its Auth Provider and is always available.",
                    "Use for live traffic", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new Window(parent, actor).setVisible(true);
    }

    private final class Window extends JDialog {
        private final AuthProfile actor;
        private final AuthProvider provider;
        private final List<String> hosts;
        private final JRadioButton targetScope = new JRadioButton("Every request in Burp's target scope");
        private final JRadioButton loginHosts;
        private final JRadioButton headerOnly;
        private final JCheckBox failureRules = new JCheckBox("Add a \"session lost\" rule: status 401", true);
        private final JComboBox<Entry> history = new JComboBox<>();
        private final JButton test = StyledButton.neutral("Apply and send test");
        private final WrappedText result = new WrappedText("", 560);
        private final HttpRequestEditor requestEditor;
        private final HttpResponseEditor responseEditor;
        private List<ProxyHttpRequestResponse> recent = List.of();
        private final boolean offerRules;

        Window(Component parent, AuthProfile actor) {
            super(SwingUtilities.getWindowAncestor(parent), "Use " + actor.name() + " for live traffic", ModalityType.APPLICATION_MODAL);
            this.actor = actor;
            this.provider = providers.apply(actor.providerId()).orElse(null);
            this.hosts = provider == null || provider.loginFlowId().isBlank() ? List.of() : loginFlowHosts.apply(provider.loginFlowId());
            loginHosts = new JRadioButton(hosts.isEmpty() ? "Requests to the login flow's hosts (the login flow names none)"
                    : "Requests to the login flow's hosts: " + ChooserPopup.clip(String.join(", ", hosts), 80));
            loginHosts.setEnabled(!hosts.isEmpty());
            headerOnly = new JRadioButton("Only requests with " + SessionManager.ACTOR_HEADER + ": "
                    + SessionManager.actorHeaderValue(sessions.linkedProfileOf(actor.id()).map(SessionProfile::name).orElse(actor.name())));
            ButtonGroup group = new ButtonGroup();
            group.add(targetScope); group.add(loginHosts); group.add(headerOnly);
            SessionProfile linked = sessions.linkedProfileOf(actor.id()).orElse(null);
            boolean onAlready = linked != null && linked.enabled();
            (onAlready && linked.scope().mode() == SessionScopeMode.CUSTOM && linked.scope().criteria().stream()
                    .anyMatch(c -> c.selector().equalsIgnoreCase(SessionManager.ACTOR_HEADER)) ? headerOnly : targetScope).setSelected(true);
            requestEditor = api == null ? null : api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
            responseEditor = api == null ? null : api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);

            JPanel form = new JPanel();
            form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
            form.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
            put(form, new WrappedText("Session Handler will send " + actor.name() + "'s session (logging in when needed) on the"
                    + " live Burp requests chosen below. Its Session profile is " + (linked == null ? "created and " : "")
                    + "enabled; \"Requests from\" stays as it is. Pause everything with Live session handling in the Sessions view."));
            put(form, Box.createVerticalStrut(8));
            put(form, new JLabel("Which requests get this session"));
            put(form, targetScope);
            put(form, loginHosts);
            put(form, headerOnly);
            offerRules = provider != null && provider.failureRules().isEmpty();
            if (offerRules) {
                put(form, Box.createVerticalStrut(8));
                failureRules.setToolTipText("The Auth Provider has no failure rules, so a lost session would go unnoticed:"
                        + " with it, a 401 on live traffic logs in again and resends the request once. 403 is left out (a"
                        + " correct denial would re-login and resend); add it in the Auth Provider only when 403 means expired.");
                put(form, failureRules);
            }
            put(form, Box.createVerticalStrut(10));
            put(form, new JLabel("Test with a request from Proxy history (optional)"));
            JPanel testRow = new JPanel(new BorderLayout(6, 0));
            testRow.add(history, BorderLayout.CENTER);
            testRow.add(test, BorderLayout.EAST);
            put(form, testRow);
            result.setForeground(UiPalette.muted());
            put(form, result);

            JComponent center = form;
            if (requestEditor != null) {
                JTabbedPane messages = new JTabbedPane();
                messages.addTab("Sent", requestEditor.uiComponent());
                messages.addTab("Response", responseEditor.uiComponent());
                JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, form, messages);
                split.setResizeWeight(0.45);
                center = split;
            }
            JButton apply = StyledButton.primary("Apply");
            JButton close = StyledButton.neutral("Close");
            apply.addActionListener(event -> {
                if (applySetup()) dispose();
            });
            close.addActionListener(event -> dispose());
            test.addActionListener(event -> sendTest());
            for (JRadioButton choice : List.of(targetScope, loginHosts, headerOnly)) choice.addActionListener(event -> fillHistory());
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            buttons.add(close);
            buttons.add(apply);
            JPanel content = new JPanel(new BorderLayout());
            content.add(center, BorderLayout.CENTER);
            content.add(buttons, BorderLayout.SOUTH);
            setContentPane(content);
            getRootPane().setDefaultButton(apply);
            setDefaultCloseOperation(DISPOSE_ON_CLOSE);
            Rectangle screen = getGraphicsConfiguration() == null ? new Rectangle(0, 0, 1280, 720) : getGraphicsConfiguration().getBounds();
            setSize(Math.min(820, screen.width - 40), Math.min(requestEditor == null ? 460 : 680, screen.height - 60));
            setLocationRelativeTo(parent);
            loadHistory();
        }

        private void put(JPanel form, JComponent component) {
            component.setAlignmentX(Component.LEFT_ALIGNMENT);
            form.add(component);
        }

        private void put(JPanel form, Component strut) {
            form.add(strut);
        }

        private LiveTrafficScope choice() {
            return loginHosts.isSelected() ? LiveTrafficScope.LOGIN_FLOW_HOSTS
                    : headerOnly.isSelected() ? LiveTrafficScope.ACTOR_HEADER : LiveTrafficScope.BURP_TARGET_SCOPE;
        }

        /** Saves the setup; false (with a message) when it could not be saved. */
        private boolean applySetup() {
            try {
                if (offerRules && failureRules.isSelected()) {
                    addDefaultFailureRules.apply(provider.id());
                }
                sessions.useForLiveTraffic(actor.id(), choice(), hosts);
                return true;
            } catch (IllegalArgumentException | IllegalStateException failure) {
                MessageDialogs.showMessageDialog(this, failure.getMessage(), "Use for live traffic", JOptionPane.ERROR_MESSAGE);
                return false;
            }
        }

        private void loadHistory() {
            if (api == null) {
                history.setEnabled(false);
                test.setEnabled(false);
                return;
            }
            history.setEnabled(false);
            new SwingWorker<List<ProxyHttpRequestResponse>, Void>() {
                @Override
                protected List<ProxyHttpRequestResponse> doInBackground() {
                    List<ProxyHttpRequestResponse> all = api.proxy().history();
                    List<ProxyHttpRequestResponse> newest = new ArrayList<>(all.subList(Math.max(0, all.size() - HISTORY), all.size()));
                    java.util.Collections.reverse(newest);
                    return newest;
                }

                @Override
                protected void done() {
                    try {
                        recent = get();
                    } catch (Exception failure) {
                        recent = List.of();
                    }
                    history.setEnabled(true);
                    fillHistory();
                }
            }.execute();
        }

        /** Recent Proxy history requests the chosen scope would give this session. */
        private void fillHistory() {
            history.removeAllItems();
            for (ProxyHttpRequestResponse item : recent) {
                HttpRequest request = item.finalRequest();
                if (request == null || request.httpService() == null || !covered(request)) continue;
                history.addItem(new Entry(request));
            }
            test.setEnabled(history.getItemCount() > 0);
            result.setText(history.getItemCount() == 0 ? "No recent Proxy history request matches this choice." : "");
        }

        private boolean covered(HttpRequest request) {
            return switch (choice()) {
                case BURP_TARGET_SCOPE -> api.scope().isInScope(request.url());
                case LOGIN_FLOW_HOSTS -> hosts.stream().anyMatch(host -> host.equalsIgnoreCase(request.httpService().host()));
                case ACTOR_HEADER -> true; // any captured request: the test sends it as this user
            };
        }

        private void sendTest() {
            Entry picked = (Entry) history.getSelectedItem();
            if (picked == null || handler == null || !applySetup()) return;
            String profileId = sessions.linkedProfileOf(actor.id()).map(SessionProfile::id).orElse(null);
            if (profileId == null) return;
            test.setEnabled(false);
            result.setText("Sending as " + actor.name() + "…");
            new SwingWorker<CorestraSessionHttpHandler.Probe, Void>() {
                @Override
                protected CorestraSessionHttpHandler.Probe doInBackground() {
                    return handler.probe(profileId, picked.request());
                }

                @Override
                protected void done() {
                    test.setEnabled(true);
                    try {
                        show(get());
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } catch (java.util.concurrent.ExecutionException failure) {
                        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                        result.setText("Test send failed: " + cause.getMessage());
                    }
                }
            }.execute();
        }

        private void show(CorestraSessionHttpHandler.Probe probe) {
            result.setText(describe(probe));
            if (requestEditor != null && probe.sent() != null) requestEditor.setRequest(probe.sent());
            if (responseEditor != null && probe.response() != null) responseEditor.setResponse(probe.response());
        }
    }

    /** The result line of a test send. */
    static String describe(CorestraSessionHttpHandler.Probe probe) {
        if (!probe.notReady().isBlank()) return "Not sent: session '" + probe.profile() + "' is not ready (" + probe.notReady() + ")";
        List<String> lines = new ArrayList<>();
        lines.add("Sent as '" + probe.profile() + "': " + (probe.response() == null ? "no response" : "HTTP " + probe.response().statusCode()));
        lines.add(probe.rules().isEmpty() ? "Injected: nothing (the session has no injection rules)"
                : "Injected: " + String.join(", ", probe.rules()));
        probe.skipped().forEach(problem -> lines.add("Not applied: " + problem));
        return String.join("\n", lines);
    }

    /** A Proxy history request in the picker. */
    private record Entry(HttpRequest request) {
        @Override
        public String toString() {
            return ChooserPopup.clip(request.method() + " " + request.httpService().host() + request.path(), 110);
        }
    }
}
