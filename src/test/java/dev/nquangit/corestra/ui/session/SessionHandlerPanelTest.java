package dev.nquangit.corestra.ui.session;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionCriterionType;
import dev.nquangit.corestra.session.SessionExtractionRule;
import dev.nquangit.corestra.session.SessionInjectionRule;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionScopeCriterion;
import dev.nquangit.corestra.session.SessionScopeMode;
import dev.nquangit.corestra.session.SessionState;
import dev.nquangit.corestra.session.SessionTrafficContext;
import dev.nquangit.corestra.session.SessionAuthSource;
import org.junit.jupiter.api.Test;

import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionHandlerPanelTest {

    @Test
    void profileListDisplaysProfileNames() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("p1", "Owner", false));
        SessionHandlerPanel panel = panel(repository);
        @SuppressWarnings("rawtypes")
        JList list = field(panel, "profileList", JList.class);

        @SuppressWarnings("unchecked")
        String general = cellText(list, 0);
        @SuppressWarnings("unchecked")
        String owner = cellText(list, 1);

        assertEquals("General  no user", general); // a new project's General is an idle linked slot
        assertEquals("[off] Owner", owner);
        assertFalse(owner.contains("@"));
    }

    @Test
    void enumBackedColumnsUseComboEditorsAndToolsUseCustomEditor() throws Exception {
        SessionHandlerPanel panel = panel(new SessionProfileRepository());
        JTable criteria = field(panel, "criteriaTable", JTable.class);
        JTable injection = field(panel, "injectionTable", JTable.class);
        JTable extraction = field(panel, "extractionTable", JTable.class);

        assertInstanceOf(DefaultCellEditor.class, criteria.getColumnModel().getColumn(0).getCellEditor());
        assertInstanceOf(DefaultCellEditor.class, injection.getColumnModel().getColumn(1).getCellEditor());
        assertInstanceOf(DefaultCellEditor.class, injection.getColumnModel().getColumn(4).getCellEditor());
        assertEquals("SessionVariableTemplateCellEditor",
                injection.getColumnModel().getColumn(3).getCellEditor().getClass().getSimpleName());
        assertInstanceOf(DefaultCellEditor.class, extraction.getColumnModel().getColumn(1).getCellEditor());
        assertInstanceOf(DefaultCellEditor.class, extraction.getColumnModel().getColumn(2).getCellEditor());
        assertInstanceOf(DefaultCellEditor.class, extraction.getColumnModel().getColumn(4).getCellEditor());
        assertEquals("ToolSourceCellEditor",
                injection.getColumnModel().getColumn(6).getCellEditor().getClass().getSimpleName());
        assertEquals("ToolSourceCellEditor",
                extraction.getColumnModel().getColumn(8).getCellEditor().getClass().getSimpleName());
    }

    @Test
    void sigV4RowsDoNotUseSelectorsWriteStrategiesOrTransforms() {
        var model = SessionHandlerPanel.injectionTableModel();
        model.addRow(new Object[]{true, InjectRule.Target.REQUEST_AWS_SIGV4, "", "", "", "", ""});

        assertFalse(SessionHandlerPanel.injectionCellUsed(model, 0, 2));
        assertFalse(SessionHandlerPanel.injectionCellUsed(model, 0, 4));
        assertFalse(SessionHandlerPanel.injectionCellUsed(model, 0, 5));
        assertTrue(SessionHandlerPanel.injectionCellUsed(model, 0, 3));
    }

    @Test
    void sigV4ValueRendererDisplaysTheCompleteStoredConfiguration() throws Exception {
        SessionHandlerPanel panel = panel(new SessionProfileRepository());
        JTable table = field(panel, "injectionTable", JTable.class);
        javax.swing.table.DefaultTableModel model = field(panel, "injectionModel",
                javax.swing.table.DefaultTableModel.class);
        runOnEdt(() -> model.addRow(new Object[]{true, InjectRule.Target.REQUEST_AWS_SIGV4, "",
                "accessKey=AKIA\nsecretKey=never-display\nregion=us-east-1\nservice=s3",
                InjectRule.WriteStrategy.OVERWRITE, "", ""}));

        AtomicReference<Component> rendered = new AtomicReference<>();
        runOnEdt(() -> rendered.set(table.getCellRenderer(0, 3).getTableCellRendererComponent(
                table, table.getValueAt(0, 3), false, false, 0, 3)));

        assertEquals("accessKey=AKIA\nsecretKey=never-display\nregion=us-east-1\nservice=s3",
                ((javax.swing.JTextArea) rendered.get()).getText());
        assertTrue(((javax.swing.JTextArea) rendered.get()).getLineWrap());
    }

    @Test
    void burpTargetScopeDisablesCriteriaEditingAndCustomScopeEnablesIt() throws Exception {
        SessionHandlerPanel panel = panel(new SessionProfileRepository());
        JTable criteria = field(panel, "criteriaTable", JTable.class);
        SessionScopeTableModel model = field(panel, "criteriaModel", SessionScopeTableModel.class);
        SessionScopeEditorPanel editor = field(panel, "scopeEditor", SessionScopeEditorPanel.class);
        JComboBox<?> scopeMode = field(panel, "scopeModeCombo", JComboBox.class);

        assertFalse(criteria.isEnabled());
        runOnEdt(editor::addConditionAction);
        assertEquals(0, model.getRowCount());

        runOnEdt(() -> scopeMode.setSelectedItem(SessionScopeMode.CUSTOM));

        assertTrue(criteria.isEnabled());
        runOnEdt(editor::addConditionAction);
        assertEquals(1, model.getRowCount());
    }

    @Test
    void addScopeRuleAndCriterionPersistTheSelectedAlternativeWithoutBroadeningTheScope() throws Exception {
        var repository = new SessionProfileRepository();
        var panel = panel(repository);
        var mode = field(panel, "scopeModeCombo", JComboBox.class);
        var table = field(panel, "criteriaTable", JTable.class);
        var model = field(panel, "criteriaModel", SessionScopeTableModel.class);
        var editor = field(panel, "scopeEditor", SessionScopeEditorPanel.class);

        runOnEdt(() -> {
            mode.setSelectedItem(SessionScopeMode.CUSTOM);
            editor.addRuleAction();
        });
        var scope = repository.loadProfiles().getFirst().scope();
        assertFalse(scope.matches(false, "GET", "api.example", "/", List.of(), ""));
        assertEquals("Rule 1", editor.selectedGroup());
        assertEquals(3, table.getColumnCount());
        assertEquals("Rule 1", model.ruleAt(table.convertRowIndexToModel(0)));
        runOnEdt(() -> {
            table.setValueAt("^api\\.example$", 0, 2);
            editor.addConditionAction();
            table.setValueAt(SessionCriterionType.HEADER, 1, 0);
            table.setValueAt("X-User", 1, 1);
            table.setValueAt("^Alice$", 1, 2);
            editor.addRuleAction();
            assertEquals("Rule 2", editor.selectedGroup());
            assertEquals(1, table.getRowCount());
            table.setValueAt("^admin\\.example$", 0, 2);
        });
        scope = repository.loadProfiles().getFirst().scope();
        assertEquals(2, scope.rules().size());
        assertTrue(scope.matches(false, "GET", "api.example", "/", List.of("X-User: Alice"), ""));
        assertFalse(scope.matches(false, "GET", "api.example", "/", List.of("X-User: Bob"), ""));
        assertTrue(scope.matches(false, "GET", "admin.example", "/", List.of(), ""));
    }

    @Test
    void removingScopeRulesUpdatesTheUiAndRuntimeWithoutInventingAReplacement() throws Exception {
        var repository = new SessionProfileRepository();
        var panel = panel(repository);
        var mode = field(panel, "scopeModeCombo", JComboBox.class);
        var table = field(panel, "criteriaTable", JTable.class);
        var model = field(panel, "criteriaModel", SessionScopeTableModel.class);
        var editor = field(panel, "scopeEditor", SessionScopeEditorPanel.class);
        runOnEdt(() -> {
            mode.setSelectedItem(SessionScopeMode.CUSTOM);
            editor.addRuleAction();
            table.setValueAt("^api$", 0, 2);
            editor.addRuleAction();
            table.setValueAt("^admin$", 0, 2);
            editor.selectGroup("Rule 1");
            editor.removeRuleAction();
            assertEquals(List.of("Common", "Rule 2"), model.ruleNames());
            var scope = repository.loadProfiles().getFirst().scope();
            assertFalse(scope.matches(false, "GET", "api", "/", List.of(), ""));
            assertTrue(scope.matches(false, "GET", "admin", "/", List.of(), ""));
            editor.selectGroup("Rule 2");
            editor.removeRuleAction();
            assertEquals(List.of("Common"), model.ruleNames());
            assertEquals(0, table.getRowCount());
            assertEquals(0, model.getRowCount());
        });
        var scope = repository.loadProfiles().getFirst().scope();
        assertTrue(scope.rules().isEmpty());
        assertTrue(scope.matches(false, "GET", "admin", "/", List.of(), ""));
        runOnEdt(panel::refreshProfiles);
        assertEquals(List.of("Common"), model.ruleNames());
        assertEquals(0, table.getRowCount());
        runOnEdt(() -> {
            mode.setSelectedItem(SessionScopeMode.BURP_TARGET_SCOPE);
            mode.setSelectedItem(SessionScopeMode.CUSTOM);
        });
        assertTrue(repository.loadProfiles().getFirst().scope().rules().isEmpty());
        assertTrue(repository.loadProfiles().getFirst().scope().matches(false, "GET", "admin", "/", List.of(), ""));
    }

    @Test
    void sharedOnlyScopeWorksBeforeAndAfterAddingDeletingAndReloadingAnAlternative() throws Exception {
        var repository = new SessionProfileRepository();
        var panel = panel(repository);
        var mode = field(panel, "scopeModeCombo", JComboBox.class);
        var table = field(panel, "criteriaTable", JTable.class);
        var editor = field(panel, "scopeEditor", SessionScopeEditorPanel.class);
        runOnEdt(() -> {
            mode.setSelectedItem(SessionScopeMode.CUSTOM);
            editor.selectGroup("Common");
            editor.addConditionAction();
            table.setValueAt(SessionCriterionType.HEADER, 0, 0);
            table.setValueAt("X-User", 0, 1);
            table.setValueAt("^Alice$", 0, 2);
        });
        var sharedOnly = repository.loadProfiles().getFirst().scope();
        assertTrue(sharedOnly.matches(false, "GET", "admin", "/", List.of("X-User: Alice"), ""));
        assertFalse(sharedOnly.matches(false, "GET", "admin", "/", List.of("X-User: Bob"), ""));
        assertFalse(sharedOnly.matches(false, "GET", "admin", "/", List.of(), ""));
        runOnEdt(() -> {
            editor.addRuleAction();
            table.setValueAt("^api$", 0, 2);
        });
        var restricted = repository.loadProfiles().getFirst().scope();
        assertTrue(restricted.matches(false, "GET", "api", "/", List.of("X-User: Alice"), ""));
        assertFalse(restricted.matches(false, "GET", "admin", "/", List.of("X-User: Alice"), ""));
        runOnEdt(editor::removeRuleAction);
        assertEquals(sharedOnly, repository.loadProfiles().getFirst().scope());
        runOnEdt(panel::refreshProfiles);
        runOnEdt(() -> {
            mode.setSelectedItem(SessionScopeMode.BURP_TARGET_SCOPE);
            mode.setSelectedItem(SessionScopeMode.CUSTOM);
        });
        assertEquals(sharedOnly, repository.loadProfiles().getFirst().scope());
        assertEquals(1, table.getRowCount());
        assertEquals("X-User", table.getValueAt(0, 1));
    }

    @Test
    void switchingGroupsCommitsTheCellAndRemovingUsesTheFilteredRow() throws Exception {
        var repository = new SessionProfileRepository();
        var panel = panel(repository);
        var mode = field(panel, "scopeModeCombo", JComboBox.class);
        var table = field(panel, "criteriaTable", JTable.class);
        var editor = field(panel, "scopeEditor", SessionScopeEditorPanel.class);
        runOnEdt(() -> {
            mode.setSelectedItem(SessionScopeMode.CUSTOM);
            editor.addRuleAction();
            table.setValueAt("^api$", 0, 2);
            editor.addRuleAction();
            assertTrue(table.editCellAt(0, 2));
            ((JTextField) table.getEditorComponent()).setText("^admin$");
            editor.selectGroup("Rule 1");
            assertFalse(table.isEditing());
            assertEquals("^api$", table.getValueAt(0, 2));
            editor.selectGroup("Rule 2");
            assertEquals("^admin$", table.getValueAt(0, 2));
            editor.addConditionAction();
            table.setValueAt(SessionCriterionType.HEADER, 1, 0);
            table.setValueAt("X-User", 1, 1);
            table.setValueAt("^Alice$", 1, 2);
            table.setRowSelectionInterval(1, 1);
            editor.removeConditionAction();
            editor.selectGroup("Rule 1");
            assertEquals(1, table.getRowCount());
            assertEquals("^api$", table.getValueAt(0, 2));
        });
        var scope = repository.loadProfiles().getFirst().scope();
        assertTrue(scope.matches(false, "GET", "api", "/", List.of(), ""));
        assertTrue(scope.matches(false, "GET", "admin", "/", List.of(), ""));
        assertEquals(1, scope.rules().get(1).criteria().size());
    }

    @Test
    void authFlowChoicesShowNamesOnlyAndDisambiguateDuplicates() throws Exception {
        List<dev.nquangit.corestra.flow.FlowDefinition> flows = List.of(
                new dev.nquangit.corestra.flow.FlowDefinition("0b6e-uuid-1", "Login", "", true, List.of(), null, null, null),
                new dev.nquangit.corestra.flow.FlowDefinition("0b6e-uuid-2", "Login", "", true, List.of(), null, null, null));
        AtomicReference<SessionHandlerPanel> holder = new AtomicReference<>();
        runOnEdt(() -> holder.set(new SessionHandlerPanel(manager(new SessionProfileRepository()), () -> flows)));
        JComboBox<?> combo = field(holder.get(), "authFlowCombo", JComboBox.class);

        assertEquals(List.of("(none)", "Login #1", "Login #2"),
                java.util.stream.IntStream.range(0, combo.getItemCount())
                        .mapToObj(i -> combo.getItemAt(i).toString()).toList());
    }

    @Test
    void ruleTablesUseContextMenuAndKeyboardInsteadOfButtons() throws Exception {
        SessionHandlerPanel panel = panel(new SessionProfileRepository());
        JTable injection = field(panel, "injectionTable", JTable.class);
        JList<?> profiles = field(panel, "profileList", JList.class);

        assertTrue(injection.getActionMap().get("corestra.rowRemove") != null);
        assertTrue(profiles.getActionMap().get("corestra.rowEdit") != null);
        assertTrue(profiles.getActionMap().get("corestra.rowRemove") != null);
        assertEquals(Boolean.TRUE, injection.getClientProperty("terminateEditOnFocusLost"));
    }

    @Test
    void toolSourceHelpersPreserveAllToolsAndExplicitSelections() {
        assertEquals("All tools", SessionHandlerPanel.displayTools(""));
        assertEquals(List.of(), SessionHandlerPanel.splitTools(""));
        assertEquals(List.of("PROXY", "REPEATER"), SessionHandlerPanel.splitTools("PROXY, REPEATER,PROXY"));
        assertEquals("PROXY,REPEATER", SessionHandlerPanel.formatTools(List.of("PROXY", "REPEATER")));
    }

    @Test
    void sessionInjectionVariableChoicesComeFromEnabledExtractors() {
        javax.swing.table.DefaultTableModel extractionModel = new javax.swing.table.DefaultTableModel(
                new Object[][]{
                        {true, "RESPONSE", "HEADER", "X-Token", "BODY", 0, "accessToken", "", ""},
                        {true, "RESPONSE", "HEADER", "X-Csrf", "BODY", 0, "session.csrf", "", ""},
                        {false, "RESPONSE", "HEADER", "X-Old", "BODY", 0, "oldToken", "", ""}
                },
                new Object[]{"Enabled", "Source", "Extractor", "Selector", "Regex Input", "Group",
                        "Target Key", "Transforms", "Tools"});

        assertEquals(
                List.of("{{session.accessToken}}", "{{session.csrf}}"),
                SessionHandlerPanel.availableSessionVariableTemplates(extractionModel));
    }

    @Test
    void linkedSessionInjectionChoicesUseAuthNamespaceAndIncludeProfileSuggestions() {
        javax.swing.table.DefaultTableModel extractionModel = new javax.swing.table.DefaultTableModel(
                new Object[][]{
                        {true, "RESPONSE", "HEADER", "X-Token", "BODY", 0, "accessToken", "", ""},
                        {false, "RESPONSE", "HEADER", "X-Old", "BODY", 0, "oldToken", "", ""}
                },
                new Object[]{"Enabled", "Source", "Extractor", "Selector", "Regex Input", "Group",
                        "Target Key", "Transforms", "Tools"});

        assertEquals(
                List.of("{{auth.csrfToken}}", "{{auth.accessToken}}"),
                SessionHandlerPanel.availableSessionVariableTemplates(
                        extractionModel, List.of("{{auth.csrfToken}}"), "auth"));
    }

    @Test
    void linkedProfilesHideRuleTabsAndNeverKeepLocalRules() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile withRules = generalWithRules();
        repository.saveProfile(new SessionProfile("linked-rules", "Legacy", false, false, SessionScope.burpTargetScope(),
                "auth-1", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                withRules.injectionRules(), withRules.extractionRules()));
        assertTrue(repository.profile("linked-rules").orElseThrow().injectionRules().isEmpty());
        assertTrue(repository.profile("linked-rules").orElseThrow().extractionRules().isEmpty());
        SessionHandlerPanel panel = panel(repository);
        JList<?> profileList = field(panel, "profileList", JList.class);
        javax.swing.JTabbedPane tabs = field(panel, "editorTabs", javax.swing.JTabbedPane.class);

        assertEquals(6, tabs.getTabCount());
        runOnEdt(() -> profileList.setSelectedIndex(1));
        assertEquals(List.of("General", "Scope", "Injection", "Extraction", "Scheduler", "State"), tabTitles(tabs),
                "linked profiles keep the rule tabs (stable order) with a pointer to the Auth Provider");
        javax.swing.JPanel cards = field(panel, "injectionCards", javax.swing.JPanel.class);
        assertTrue(cards.getComponent(1).isVisible(), "linked card shown");

        runOnEdt(() -> profileList.setSelectedIndex(0));
        assertEquals(List.of("General", "Scope", "Injection", "Extraction", "Scheduler", "State"), tabTitles(tabs));
    }

    @Test
    void profileListShowsBindNotesAndTheStripBindsAndResets() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(new SessionProfile(SessionProfile.GENERAL_ID, "General", true, true,
                SessionScope.burpTargetScope(), SessionAuthSource.LINKED, "", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        repository.saveProfile(new SessionProfile("alice", "Alice", false, false, SessionScope.burpTargetScope(),
                "auth-alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                List.of(), List.of()));
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        JList<SessionProfile> profileList = field(panel, "profileList", JList.class);
        JComboBox<?> bind = field(panel, "bindCombo", JComboBox.class);

        assertEquals("General  no user", cellText(profileList, 0));
        assertEquals("None — no user", bind.getItemAt(0).toString());
        runOnEdt(() -> bind.setSelectedIndex(1));
        assertEquals("alice", manager.boundTarget(SessionProfile.GENERAL_ID).orElseThrow().id());
        runOnEdt(() -> { });
        assertEquals("General  → Alice", cellText(profileList, 0));
        assertEquals("Alice", cellText(profileList, 1)); // off, but on through the bind: no chip, no [off]

        JButton reset = field(panel, "resetBindButton", JButton.class);
        runOnEdt(reset::doClick);
        runOnEdt(() -> { }); // let the queued BINDING_CHANGED refresh finish
        assertTrue(manager.bindings().isEmpty());
        assertEquals(0, bind.getSelectedIndex());
    }

    @Test
    void boundProfileRowPaintsItsBindNoteEvenWhenNarrow() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(new SessionProfile(SessionProfile.GENERAL_ID, "General", true, true,
                SessionScope.burpTargetScope(), SessionAuthSource.LINKED, "", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        repository.saveProfile(new SessionProfile("alice", "Alice", false, false, SessionScope.burpTargetScope(),
                "auth-alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                List.of(), List.of()));
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        JList<SessionProfile> profileList = field(panel, "profileList", JList.class);
        manager.bind(SessionProfile.GENERAL_ID, "alice");
        runOnEdt(() -> { });
        StringBuilder out = new StringBuilder();
        runOnEdt(() -> {
            // 156: the narrowest list the split pane allows, less its border. 2000: in Burp the cell can be far wider than the viewport; only the first 200 px are checked.
            for (int width : new int[]{270, 156, 2000}) for (boolean selected : new boolean[]{false, true}) {
                java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, 28,
                        java.awt.image.BufferedImage.TYPE_INT_RGB);
                java.awt.Component cell = profileList.getCellRenderer().getListCellRendererComponent(
                        profileList, profileList.getModel().getElementAt(0), 0, selected, false);
                cell.setSize(width, 28);
                java.awt.Graphics2D g = image.createGraphics();
                cell.paint(g);
                g.dispose();
                int accent = 0;
                for (int x = 0; x < Math.min(width, 200); x++) for (int y = 0; y < 28; y++) {
                    if (image.getRGB(x, y) == dev.nquangit.corestra.ui.component.UiPalette.Tone.WARN.background().getRGB()) accent++;
                }
                if (accent == 0) out.append(" width=").append(width).append(" selected=").append(selected);
            }
        });
        assertEquals("", out.toString(), "bind note not painted for");
    }

    @Test
    void switchingToLinkedEnablesTheBindSelectorAtOnce() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(new SessionProfile(SessionProfile.GENERAL_ID, "General", true, true,
                SessionScope.burpTargetScope(), SessionAuthSource.STANDALONE, "", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        repository.saveProfile(new SessionProfile("alice", "Alice", false, false, SessionScope.burpTargetScope(),
                "auth-alice", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                List.of(), List.of()));
        SessionHandlerPanel panel = panel(manager(repository));
        JComboBox<?> bind = field(panel, "bindCombo", JComboBox.class);
        JComboBox<?> authSource = field(panel, "authSourceCombo", JComboBox.class);
        assertFalse(bind.isEnabled());

        runOnEdt(() -> authSource.setSelectedIndex(0)); // Linked Auth Profile

        assertTrue(bind.isEnabled());
        assertEquals(2, bind.getItemCount());
    }

    private static String cellText(JList<SessionProfile> list, int index) throws Exception {
        AtomicReference<String> text = new AtomicReference<>();
        runOnEdt(() -> {
            java.awt.Component cell = list.getCellRenderer()
                    .getListCellRendererComponent(list, list.getModel().getElementAt(index), index, false, false);
            text.set(((SessionHandlerPanel.ProfileCellRenderer) cell).text());
        });
        return text.get();
    }

    private static List<String> tabTitles(javax.swing.JTabbedPane tabs) {
        List<String> titles = new java.util.ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) titles.add(tabs.getTitleAt(i));
        return titles;
    }

    @Test
    void profileNameAutoSavesWithoutSaveButton() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("p1", "Owner", true));
        SessionHandlerPanel panel = panel(repository);
        JList<?> profileList = field(panel, "profileList", JList.class);
        JTextField nameField = field(panel, "nameField", JTextField.class);

        runOnEdt(() -> profileList.setSelectedIndex(1));
        runOnEdt(() -> {
            nameField.setText("Renamed Owner");
            nameField.postActionEvent();
        });

        assertEquals("Renamed Owner", repository.profile("p1").orElseThrow().name());
    }

    @Test
    void standaloneLiveTrafficLoadsSavesWarnsAndRejectsInvalidPatterns() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        var custom = new dev.nquangit.corestra.auth.LiveResendPolicy(List.of("GET", "DELETE"), "(?i)/bye");
        SessionProfile standalone = profile("p1", "Owner", true);
        repository.saveProfile(standalone.withConfig(standalone.name(), standalone.scope(),
                standalone.authConfig().withLiveResend(custom), standalone.scheduler(), List.of(), List.of()));
        SessionHandlerPanel panel = panel(repository);
        JList<?> profileList = field(panel, "profileList", JList.class);
        var traffic = field(panel, "liveTraffic", dev.nquangit.corestra.ui.component.LiveTrafficPanel.class);

        runOnEdt(() -> profileList.setSelectedIndex(1));
        assertEquals(List.of("GET", "DELETE"), traffic.methodsField().getValues());
        assertEquals(custom, traffic.policy());
        assertEquals(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.RESEND, traffic.mode());

        runOnEdt(() -> traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.RELOGIN));
        assertEquals(List.of(), repository.profile("p1").orElseThrow().authConfig().liveResend().methods());
        runOnEdt(() -> traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.RESEND));
        assertEquals(List.of("GET", "DELETE"), repository.profile("p1").orElseThrow().authConfig().liveResend().methods());
        assertTrue(panel.statusText().contains("state-changing"), panel.statusText());

        runOnEdt(() -> traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.OFF));
        assertEquals(dev.nquangit.corestra.auth.AuthRetryPolicy.NO_RETRY,
                repository.profile("p1").orElseThrow().authConfig().retryPolicy());

        runOnEdt(() -> {
            traffic.setPatterns(List.of(new dev.nquangit.corestra.ui.component.PathPatterns.Row(true, "(",
                    dev.nquangit.corestra.ui.component.PathPatterns.Kind.REGEX)));
            traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.RESEND);
        });
        assertTrue(panel.statusText().startsWith("Not saved"), panel.statusText());
        assertEquals("(?i)/bye", repository.profile("p1").orElseThrow().authConfig().liveResend().ignorePathRegex());

        runOnEdt(() -> traffic.resetPatternsButton().doClick());
        assertEquals(dev.nquangit.corestra.auth.LiveResendPolicy.DEFAULT_IGNORE_PATH_REGEX,
                repository.profile("p1").orElseThrow().authConfig().liveResend().ignorePathRegex());
    }

    @Test
    void externalExtractionRefreshesSelectedStateTableFromBackgroundThread() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(generalWithRules());
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);

        Thread worker = new Thread(() -> manager.applyExtractionRules(
                repository.profile(SessionProfile.GENERAL_ID).orElseThrow(),
                context(),
                requestSnapshot(),
                responseSnapshot("live-token")));
        worker.start();
        worker.join();
        runOnEdt(() -> {
        });

        JTable stateTable = field(panel, "stateTable", JTable.class);
        assertEquals(1, stateTable.getRowCount());
        assertEquals("accessToken", stateTable.getValueAt(0, 0));
        assertEquals("live-token", stateTable.getValueAt(0, 1));
        assertTrue(stateTable.getValueAt(0, 2).toString()
                .matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} .+"));
        assertFalse(stateTable.getValueAt(0, 2).toString().matches("\\d+"));

        assertThrows(NoSuchFieldException.class, () -> field(panel, "revealStateCheck", JCheckBox.class));
    }

    @Test
    void stateUpdatedTimestampFormatsAsDateTimeString() {
        assertEquals("", SessionHandlerPanel.formatStateUpdatedAt(0L));
        String formatted = SessionHandlerPanel.formatStateUpdatedAt(1000L);

        assertTrue(formatted.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} .+"));
        assertFalse(formatted.matches("\\d+"));
    }

    @Test
    void runAuthNowKeepsVisibleResultAfterBackgroundRefresh() throws Exception {
        SessionHandlerPanel panel = panel(new SessionProfileRepository());
        JButton runAuthButton = field(panel, "runAuthButton", JButton.class);


        runOnEdt(runAuthButton::doClick);
        waitForStatus(runAuthButton, panel, "Authentication not run:");

        assertTrue(runAuthButton.isEnabled());
        assertTrue(panel.statusText().contains("No linked Auth Profile"));
    }

    @Test
    void externalStateRefreshDoesNotReloadEditableConfigurationFields() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(generalWithRules());
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        javax.swing.JSpinner ttlField = field(panel, "ttlSpinner", javax.swing.JSpinner.class);
        JTable injectionTable = field(panel, "injectionTable", JTable.class);

        runOnEdt(() -> ttlField.setValue(999L));

        manager.applyExtractionRules(
                repository.profile(SessionProfile.GENERAL_ID).orElseThrow(),
                context(),
                requestSnapshot(),
                responseSnapshot("live-token"));
        runOnEdt(() -> {
        });

        JTable stateTable = field(panel, "stateTable", JTable.class);
        assertEquals(999L, ((Number) ttlField.getValue()).longValue());
        assertEquals(1, injectionTable.getRowCount());
        assertEquals(1, stateTable.getRowCount());
    }

    @Test
    void selectingAnotherProfileWritesNothingWhenTheFormWasNotEdited() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(generalWithRules());
        // Values the form cannot show as they are: a flow that no longer exists, a legacy trigger, an invalid pattern.
        SessionProfile owner = profile("p1", "Owner", true).withConfig("Owner",
                SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "("))),
                new SessionAuthConfig("gone-flow", 60L,
                        List.of(new SessionScopeCriterion(SessionCriterionType.PATH, "", "/login"))),
                SessionSchedulerConfig.disabled(), List.of(), List.of());
        repository.saveProfile(owner);
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        JList<?> list = field(panel, "profileList", JList.class);
        JTextField name = field(panel, "nameField", JTextField.class);
        var saves = new java.util.concurrent.atomic.AtomicInteger();
        manager.addProfileChangeListener(event -> saves.incrementAndGet());

        for (int row : new int[] {1, 0, 1}) {
            runOnEdt(() -> list.setSelectedIndex(row));
            runOnEdt(() -> name.postActionEvent());
        }

        assertEquals(0, saves.get());
        SessionProfile stored = repository.profile("p1").orElseThrow();
        assertEquals(owner.scope(), stored.scope());
        assertEquals(owner.authConfig(), stored.authConfig());
        assertEquals("inject-1", repository.profile(SessionProfile.GENERAL_ID).orElseThrow().injectionRules().get(0).id());

        runOnEdt(() -> { // one edited field: everything else keeps its stored value
            name.setText("Admin");
            name.postActionEvent();
        });
        stored = repository.profile("p1").orElseThrow();
        assertEquals("Admin", stored.name());
        assertEquals(owner.scope(), stored.scope());
        assertEquals(owner.authConfig(), stored.authConfig());
    }

    @Test
    void scopeSetElsewhereIsShownAndSurvivesLaterEditsAndSelections() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("p1", "Owner", true));
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        JList<?> list = field(panel, "profileList", JList.class);
        JTextField name = field(panel, "nameField", JTextField.class);
        JSpinner ttl = field(panel, "ttlSpinner", JSpinner.class);
        runOnEdt(() -> list.setSelectedIndex(1));
        SessionScope scope = SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "^api$")));

        runOnEdt(() -> {
            name.setText("Typing"); // not committed yet
            manager.saveProfile(withScope(repository.profile("p1").orElseThrow(), "Renamed elsewhere", scope));
        });
        runOnEdt(() -> { });

        assertEquals("Typing", name.getText());
        assertEquals(SessionScopeMode.CUSTOM, field(panel, "scopeModeCombo", JComboBox.class).getSelectedItem());
        assertEquals("^api$", field(panel, "criteriaModel", SessionScopeTableModel.class).getValueAt(0, 2));
        assertTrue(field(panel, "criteriaTable", JTable.class).isEnabled());

        runOnEdt(() -> ttl.setValue(120L));
        SessionProfile stored = repository.profile("p1").orElseThrow();
        assertEquals("Typing", stored.name());
        assertEquals("Saved over a newer value set elsewhere", panel.statusText());
        assertEquals(120L, stored.authConfig().ttlSeconds());
        assertEquals(scope, stored.scope());

        // The save and the selection in one EDT event: the form has not caught up yet when it is left.
        SessionScope newer = SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "^www$")));
        runOnEdt(() -> {
            manager.saveProfile(withScope(stored, "Bob", newer));
            list.setSelectedIndex(0);
        });
        assertEquals(newer, repository.profile("p1").orElseThrow().scope());
        assertEquals("Bob", repository.profile("p1").orElseThrow().name());
    }

    @Test
    void rulesRestoredAfterASwitchToLinkedAreShownAndKept() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile rules = generalWithRules();
        SessionProfile before = profile("p1", "Owner", true).withConfig("Owner", SessionScope.burpTargetScope(),
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), rules.injectionRules(), rules.extractionRules());
        repository.saveProfile(before);
        SessionHandlerPanel panel = panel(repository);
        JList<?> list = field(panel, "profileList", JList.class);
        JComboBox<?> source = field(panel, "authSourceCombo", JComboBox.class);
        JTable injection = field(panel, "injectionTable", JTable.class);
        JTextField name = field(panel, "nameField", JTextField.class);
        runOnEdt(() -> list.setSelectedIndex(1));
        runOnEdt(() -> {
            field(panel, "injectionModel", javax.swing.table.DefaultTableModel.class).setRowCount(0); // what the confirmed switch does
            field(panel, "extractionModel", javax.swing.table.DefaultTableModel.class).setRowCount(0);
            source.setSelectedIndex(1 - source.getSelectedIndex());
        });
        assertTrue(repository.profile("p1").orElseThrow().linkedMode());

        runOnEdt(() -> {
            repository.saveProfile(before); // undo import
            panel.refreshProfiles();
        });
        assertEquals(before.injectionRules().size(), injection.getRowCount());
        runOnEdt(name::postActionEvent);
        assertEquals(before.injectionRules(), repository.profile("p1").orElseThrow().injectionRules());
        assertEquals(before.extractionRules(), repository.profile("p1").orElseThrow().extractionRules());
    }

    @Test
    void aDeletedLoginFlowIsNamedMissingAndCanBeCleared() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("p1", "Owner", true).withConfig("Owner", SessionScope.burpTargetScope(),
                new SessionAuthConfig("gone", 60L, List.of()), SessionSchedulerConfig.disabled(), List.of(), List.of()));
        SessionHandlerPanel panel = panel(repository);
        JList<?> list = field(panel, "profileList", JList.class);
        JComboBox<?> flow = field(panel, "authFlowCombo", JComboBox.class);
        runOnEdt(() -> list.setSelectedIndex(1));

        assertEquals("Missing flow (deleted)", String.valueOf(flow.getSelectedItem()));
        runOnEdt(() -> flow.setSelectedIndex(0));
        assertEquals("", repository.profile("p1").orElseThrow().authConfig().mainAuthFlowId());
    }

    @Test
    void aFinishedLoginLeavesTheProfileBeingEditedAlone() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("p1", "Alice", true));
        repository.saveProfile(profile("p2", "Bob", true));
        SessionHandlerPanel panel = panel(repository);
        JList<?> list = field(panel, "profileList", JList.class);
        JTextField name = field(panel, "nameField", JTextField.class);
        JButton run = field(panel, "runAuthButton", JButton.class);
        runOnEdt(() -> {
            list.setSelectedIndex(1);
            run.doClick();
            list.setSelectedIndex(2);
            name.setText("Bobby"); // being typed when the login ends
        });
        waitForStatus(run, panel, "Alice: Authentication");
        assertEquals(2, list.getSelectedIndex());
        assertEquals("Bobby", name.getText());
    }

    @Test
    void refreshKeepsWhatIsBeingTypedAndACancelledCellCatchesUp() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionScope scope = SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "^a$")));
        repository.saveProfile(withScope(profile("p1", "Owner", true), "Owner", scope));
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        JList<?> list = field(panel, "profileList", JList.class);
        JTextField name = field(panel, "nameField", JTextField.class);
        JTable criteria = field(panel, "criteriaTable", JTable.class);
        JSpinner ttl = field(panel, "ttlSpinner", JSpinner.class);
        var ttlText = ((JSpinner.DefaultEditor) ttl.getEditor()).getTextField();
        runOnEdt(() -> list.setSelectedIndex(1));

        runOnEdt(() -> {
            name.setText("Typ");
            ttlText.setText("45");
            assertTrue(criteria.editCellAt(0, 2));
            manager.saveProfile(withScope(repository.profile("p1").orElseThrow(), "Owner",
                    SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "^b$")))));
            panel.refreshProfiles();
        });
        runOnEdt(() -> { });
        assertEquals("Typ", name.getText());
        assertEquals("45", ttlText.getText());
        assertTrue(criteria.isEditing());

        runOnEdt(() -> criteria.getCellEditor().cancelCellEditing());
        runOnEdt(() -> { });
        assertEquals("^b$", criteria.getValueAt(0, 2));

        runOnEdt(() -> list.setSelectedIndex(0)); // leaving the profile saves both typed values
        SessionProfile stored = repository.profile("p1").orElseThrow();
        assertEquals("Typ", stored.name());
        assertEquals(45L, stored.authConfig().ttlSeconds());
        assertEquals("^b$", stored.scope().criteria().get(0).pattern());
    }

    @Test
    void profileDeletedElsewhereIsNotWrittenBackAndLeavesTheList() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("p1", "Owner", true));
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        JList<?> list = field(panel, "profileList", JList.class);
        JTextField name = field(panel, "nameField", JTextField.class);
        runOnEdt(() -> list.setSelectedIndex(1));

        runOnEdt(() -> {
            name.setText("Edited");
            manager.deleteProfile("p1");
            name.postActionEvent();
        });
        runOnEdt(() -> { });

        assertTrue(repository.profile("p1").isEmpty());
        assertEquals(1, list.getModel().getSize());
        assertEquals("General", name.getText());
    }

    private static SessionProfile withScope(SessionProfile profile, String name, SessionScope scope) {
        return profile.withConfig(name, scope, profile.authConfig(), profile.scheduler(), profile.injectionRules(),
                profile.extractionRules());
    }

    private static SessionHandlerPanel panel(SessionProfileRepository repository) throws Exception {
        return panel(manager(repository));
    }

    private static SessionHandlerPanel panel(SessionManager manager) throws Exception {
        AtomicReference<SessionHandlerPanel> panel = new AtomicReference<>();
        runOnEdt(() -> panel.set(new SessionHandlerPanel(manager, List::of)));
        return panel.get();
    }

    private static SessionManager manager(SessionProfileRepository repository) {
        ExtractionService extractionService = new ExtractionService();
        InjectionService injectionService = new InjectionService();
        return new SessionManager(
                repository,
                List::of,
                new FlowEngine(extractionService, injectionService, new NoopHttpClient()),
                extractionService,
                Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));
    }

    private static SessionProfile profile(String id, String name, boolean enabled) {
        return new SessionProfile(
                id,
                name,
                enabled,
                false,
                SessionScope.burpTargetScope(),
                SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(),
                SessionState.empty(),
                List.of(),
                List.of());
    }

    private static SessionProfile generalWithRules() {
        return SessionProfile.general().withConfig(
                "General",
                SessionScope.burpTargetScope(),
                SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(),
                List.of(new SessionInjectionRule(
                        "inject-1",
                        true,
                        InjectRule.Target.REQUEST_HEADER,
                        "Authorization",
                        "Bearer {{session.accessToken}}",
                        InjectRule.WriteStrategy.OVERWRITE,
                        List.of())),
                List.of(new SessionExtractionRule(
                        "extract-1",
                        true,
                        ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER,
                        "X-Token",
                        "accessToken",
                        List.of("PROXY"))));
    }

    @Test
    void transformColumnsRoundTripWithoutDroppingIntentionalTrailingSpaces() {
        List<String> transforms = List.of("trim", "stripPrefix:Bearer", "prefix:Token ");

        String displayed = SessionHandlerPanel.formatTransforms(transforms);

        assertEquals(transforms, SessionHandlerPanel.splitTransforms(displayed));
    }

    private static SessionTrafficContext context() {
        return new SessionTrafficContext("PROXY", true, "GET", "api.example", "/api", List.of(), "");
    }

    private static HttpMessageSnapshot requestSnapshot() {
        return new HttpMessageSnapshot("GET /api HTTP/1.1", List.of("Host: api.example"), "");
    }

    private static HttpMessageSnapshot responseSnapshot(String token) {
        return new HttpMessageSnapshot("HTTP/1.1 200", List.of("X-Token: " + token), "");
    }

    private static void runOnEdt(ThrowingRunnable runnable) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            runnable.run();
            return;
        }
        AtomicReference<Exception> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                runnable.run();
            } catch (Exception exception) {
                error.set(exception);
            }
        });
        if (error.get() != null) {
            throw error.get();
        }
    }

    private static void waitForStatus(JButton button, SessionHandlerPanel panel, String expectedPrefix) throws Exception {
        long deadline = System.currentTimeMillis() + 3_000L;
        while (System.currentTimeMillis() < deadline) {
            runOnEdt(() -> {
            });
            if (button.isEnabled() && panel.statusText().startsWith(expectedPrefix)) {
                return;
            }
            Thread.sleep(10L);
        }
        throw new AssertionError("Timed out waiting for auth result; current status: " + panel.statusText());
    }

    private static <T> T field(Object target, String fieldName, Class<T> type) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return type.cast(field.get(target));
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class NoopHttpClient implements HttpClient {
        @Override
        public HttpResponse send(HttpRequest request) {
            return (HttpResponse) Proxy.newProxyInstance(
                    HttpResponse.class.getClassLoader(),
                    new Class<?>[]{HttpResponse.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "statusCode" -> (short) 200;
                        case "bodyToString" -> "";
                        case "toString" -> "NoopResponse";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
