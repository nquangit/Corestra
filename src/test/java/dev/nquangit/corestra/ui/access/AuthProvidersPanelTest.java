package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.LiveTrafficPanel;
import dev.nquangit.corestra.ui.component.PathPatterns;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import javax.swing.JComboBox;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellEditor;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthSuccessRule;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthProvidersPanelTest {
    @Test
    void editingProviderPreservesKeepAliveFlowAndIndependentRules() throws Exception {
        AuthKeepAliveConfig config = new AuthKeepAliveConfig("keep", List.of(new AuthSuccessRule(
                "alive", "Success 200", true, AuthRuleType.STATUS_CODE, "200", "")), List.of());
        AuthProvider p = new AuthProvider("provider", "Provider", "", true, "login", "", "",
                List.of(), List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, 180L, config);
        assertEquals(p, AuthProviderFormModel.from(p).toAuthProvider(p.id()));
        JPanel form = constructForm(AuthProviderFormModel.from(p), List.of(loginFlow(),
                new FlowDefinition("keep", "Keep alive", "", true, loginFlow().steps(), null, null, null)));
        var method = form.getClass().getDeclaredMethod("toModel");
        method.setAccessible(true);
        AtomicReference<AuthProviderFormModel> restored = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try { restored.set((AuthProviderFormModel) method.invoke(form)); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        assertEquals(config, restored.get().keepAlive());
    }

    @Test
    void editingProviderKeepsLiveResendPolicyAndInvalidInputIsRejectedNotSaved() throws Exception {
        LiveResendPolicy custom = new LiveResendPolicy(List.of("GET", "DELETE"), "(?i)/bye");
        AuthProvider p = new AuthProvider("provider", "Provider", "", true, "login-flow", "", "",
                List.of(), List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE,
                180L, AuthKeepAliveConfig.disabled(), List.of(), custom);
        assertEquals(p, AuthProviderFormModel.from(p).toAuthProvider(p.id()));
        JPanel form = constructForm(AuthProviderFormModel.from(p), List.of(loginFlow()));
        var toModel = form.getClass().getDeclaredMethod("toModel");
        toModel.setAccessible(true);
        LiveTrafficPanel fields = descendants(form, LiveTrafficPanel.class).getFirst();
        JTextArea contract = descendants(form, JTextArea.class).stream()
                .filter(area -> area.getText().contains("Produced Auth State")).findFirst().orElseThrow();
        AtomicReference<AuthProviderFormModel> restored = new AtomicReference<>();
        AtomicReference<Throwable> invalid = new AtomicReference<>();
        AtomicReference<AuthProviderFormModel> afterReset = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                restored.set((AuthProviderFormModel) toModel.invoke(form));
                assertTrue(contract.getText().contains("state-changing"), contract.getText());
                fields.setPatterns(List.of(new PathPatterns.Row(true, "(", PathPatterns.Kind.REGEX)));
                try { toModel.invoke(form); } catch (java.lang.reflect.InvocationTargetException e) { invalid.set(e.getCause()); }
                fields.modeControl().setSelected(LiveTrafficPanel.Mode.RELOGIN);
                assertTrue(contract.getText().startsWith("ERROR"), contract.getText());
                fields.resetPatternsButton().doClick();
                fields.modeControl().setSelected(LiveTrafficPanel.Mode.RESEND);
                afterReset.set((AuthProviderFormModel) toModel.invoke(form));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        assertEquals(custom, restored.get().liveResend());
        assertInstanceOf(IllegalArgumentException.class, invalid.get());
        assertEquals(new LiveResendPolicy(List.of("GET", "DELETE"), LiveResendPolicy.DEFAULT_IGNORE_PATH_REGEX),
                afterReset.get().liveResend());
    }

    @Test
    void providerFormShowsFlowContractAndGeneratesSuggestedBearerRule() throws Exception {
        FlowDefinition login = loginFlow();
        AuthProviderFormModel model = new AuthProviderFormModel(
                "Provider", "", true, login.id(), "", "", AuthFallbackPolicy.LOGIN_ONLY,
                AuthRetryPolicy.NO_RETRY, AuthProvider.DEFAULT_STATE_TTL_SECONDS,
                List.of(), List.of(), List.of());
        JPanel form = constructForm(model, List.of(login));

        JTextArea contract = descendants(form, JTextArea.class).stream()
                .filter(area -> area.getText().contains("Produced Auth State"))
                .findFirst()
                .orElseThrow();
        assertTrue(contract.getText().contains("accessToken → {{auth.accessToken}}"));

        JButton generate = descendants(form, JButton.class).stream()
                .filter(button -> "Generate from flow".equals(button.getText()))
                .findFirst()
                .orElseThrow();
        JTable injectionTable = descendants(form, JTable.class).stream()
                .filter(table -> table.getModel().getColumnCount() == 6)
                .findFirst()
                .orElseThrow();

        SwingUtilities.invokeAndWait(generate::doClick);

        assertEquals(1, injectionTable.getModel().getRowCount());
        assertEquals("Authorization", injectionTable.getModel().getValueAt(0, 2));
        assertEquals("Bearer {{auth.accessToken}}", injectionTable.getModel().getValueAt(0, 3));
    }

    @Test
    void injectionCellBeingEditedIsSavedAndAnalysisNeverSwapsTheActiveEditor() throws Exception {
        FlowDefinition login = loginFlow();
        AuthProviderFormModel model = new AuthProviderFormModel(
                "Provider", "", true, login.id(), "", "", AuthFallbackPolicy.LOGIN_ONLY,
                AuthRetryPolicy.NO_RETRY, AuthProvider.DEFAULT_STATE_TTL_SECONDS,
                List.of(new AuthInjectionRule("rule-1", "Injection", true, AuthInjectionLocation.HEADER,
                        "Authorization", "Bearer {{auth.accessToken}}", AuthInjectionMode.OVERRIDE)),
                List.of(), List.of());
        JPanel form = constructForm(model, List.of(login));
        JTable injection = descendants(form, JTable.class).stream()
                .filter(table -> table.getModel().getColumnCount() == 6)
                .findFirst()
                .orElseThrow();
        var toModel = form.getClass().getDeclaredMethod("toModel");
        toModel.setAccessible(true);
        AtomicReference<AuthProviderFormModel> whileEditing = new AtomicReference<>();
        AtomicReference<AuthProviderFormModel> afterCommit = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                TableCellEditor valueEditor = injection.getColumnModel().getColumn(3).getCellEditor();
                assertTrue(injection.editCellAt(0, 3));
                JComboBox<?> combo = (JComboBox<?>) injection.getEditorComponent();
                combo.getEditor().setItem("Token {{auth.accessToken}}");
                // A model change while editing re-runs analysis; it must keep the same, still-active editor.
                ((DefaultTableModel) injection.getModel()).setValueAt("X-Auth", 0, 2);
                assertTrue(injection.isEditing());
                assertSame(valueEditor, injection.getColumnModel().getColumn(3).getCellEditor());
                assertSame(valueEditor, injection.getCellEditor());
                whileEditing.set((AuthProviderFormModel) toModel.invoke(form));
                assertTrue(injection.isEditing(), "reading the form must not end the edit");
                FormDialogs.commitEdits(form);
                assertFalse(injection.isEditing());
                afterCommit.set((AuthProviderFormModel) toModel.invoke(form));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        assertEquals("Token {{auth.accessToken}}", whileEditing.get().injectionRules().getFirst().valueTemplate());
        assertEquals("X-Auth", whileEditing.get().injectionRules().getFirst().target());
        assertEquals("Token {{auth.accessToken}}", afterCommit.get().injectionRules().getFirst().valueTemplate());
        assertEquals("Token {{auth.accessToken}}", injection.getModel().getValueAt(0, 3));
        assertEquals(Boolean.TRUE, injection.getClientProperty("terminateEditOnFocusLost"));
    }

    @Test
    void flowChoicesShowNamesNotIds() throws Exception {
        FlowDefinition first = loginFlow();
        FlowDefinition second = new FlowDefinition("other-id", "Login", "", true, first.steps(), null, null, null);
        assertEquals(java.util.Map.of("login-flow", "Login #1", "other-id", "Login #2"),
                AuthProvidersPanel.flowLabels(List.of(first, second)));
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock("FlowGroups")
    void groupedFlowsShowTheGroupNameAndNumberOnlyFullDuplicates() {
        FlowDefinition login = loginFlow();
        FlowDefinition devLogin = new FlowDefinition("g-dev-login", "Login", "", true, login.steps(), null, null, null);
        FlowDefinition devRefresh = new FlowDefinition("g-dev-refresh", "Refresh", "", true, login.steps(), null, null, null);
        FlowDefinition copyLogin = new FlowDefinition("g-dev-login-2", "Login", "", true, login.steps(), null, null, null);
        dev.nquangit.corestra.flow.FlowGroups.install(() -> List.of(
                new dev.nquangit.corestra.flow.FlowGroup("g1", "dev auth", 0, false, List.of("g-dev-login", "g-dev-refresh")),
                new dev.nquangit.corestra.flow.FlowGroup("g2", "dev auth", 0, false, List.of("g-dev-login-2"))));
        try {
            assertEquals(java.util.Map.of("login-flow", "Login", "g-dev-login", "dev auth → Login #1",
                            "g-dev-refresh", "dev auth → Refresh", "g-dev-login-2", "dev auth → Login #2"),
                    AuthProvidersPanel.flowLabels(List.of(login, devLogin, devRefresh, copyLogin)));
        } finally {
            dev.nquangit.corestra.flow.FlowGroups.install(List::of);
        }
    }

    @Test
    void drawerHasOneEnabledCheckboxInTheHeader() throws Exception {
        AuthProviderFormModel model = new AuthProviderFormModel("Provider", "", false, "", "", "",
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, List.of(), List.of(), List.of());
        AuthProvidersPanel.AuthProviderFormPanel form = (AuthProvidersPanel.AuthProviderFormPanel) constructForm(model, List.of());
        List<javax.swing.JCheckBox> enabled = descendants(form, javax.swing.JCheckBox.class).stream()
                .filter(box -> "Enabled".equals(box.getText())).toList();
        assertEquals(List.of(form.enabled), enabled);
        assertTrue(descendants(form.header(), javax.swing.JCheckBox.class).contains(form.enabled));
    }

    private static JPanel constructForm(AuthProviderFormModel model, List<FlowDefinition> flows) throws Exception {
        Class<?> formClass = Class.forName(
                "dev.nquangit.corestra.ui.access.AuthProvidersPanel$AuthProviderFormPanel");
        Constructor<?> constructor = formClass.getDeclaredConstructor(AuthProviderFormModel.class, List.class);
        constructor.setAccessible(true);
        AtomicReference<JPanel> form = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                AuthProvidersPanel.AuthProviderFormPanel built = (AuthProvidersPanel.AuthProviderFormPanel) constructor.newInstance(model, flows);
                // The drawer shows the pages; here they are re-parented into the form so tests can search them.
                built.setLayout(new javax.swing.BoxLayout(built, javax.swing.BoxLayout.Y_AXIS));
                built.add(built.header());
                built.pages().forEach(built::add);
                form.set(built);
            } catch (Throwable throwable) {
                failure.set(throwable);
            }
        });
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        assertNotNull(form.get());
        return form.get();
    }

    private static <T extends Component> List<T> descendants(Container root, Class<T> type) {
        ArrayList<T> matches = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                matches.add(type.cast(child));
            }
            if (child instanceof Container container) {
                matches.addAll(descendants(container, type));
            }
        }
        return matches;
    }

    private static FlowDefinition loginFlow() {
        ExtractRule accessToken = new ExtractRule(
                "extract-token", "Access token", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH, "$.access_token", "accessToken", List.of());
        FlowStep step = new FlowStep(
                "login-step", "Login", true, "",
                new StoredRequestTemplate("POST", "https", "example.test", 443, "/login", List.of(), ""),
                List.of(accessToken), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        return new FlowDefinition(
                "login-flow", "Login", "", true, List.of(step), FlowRuleSet.empty(),
                AggregationPlan.disabled(), FlowTriggerConfig.none());
    }
}
