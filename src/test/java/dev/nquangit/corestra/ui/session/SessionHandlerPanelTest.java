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
            assertTrue(panel.saveChanges());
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
            assertTrue(panel.saveChanges());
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
            assertTrue(panel.saveChanges());
            var scope = repository.loadProfiles().getFirst().scope();
            assertFalse(scope.matches(false, "GET", "api", "/", List.of(), ""));
            assertTrue(scope.matches(false, "GET", "admin", "/", List.of(), ""));
            editor.selectGroup("Rule 2");
            editor.removeRuleAction();
            assertEquals(List.of("Common"), model.ruleNames());
            assertEquals(0, table.getRowCount());
            assertEquals(0, model.getRowCount());
            assertTrue(panel.saveChanges());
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
            assertTrue(panel.saveChanges());
        });
        var sharedOnly = repository.loadProfiles().getFirst().scope();
        assertTrue(sharedOnly.matches(false, "GET", "admin", "/", List.of("X-User: Alice"), ""));
        assertFalse(sharedOnly.matches(false, "GET", "admin", "/", List.of("X-User: Bob"), ""));
        assertFalse(sharedOnly.matches(false, "GET", "admin", "/", List.of(), ""));
        runOnEdt(() -> {
            editor.addRuleAction();
            table.setValueAt("^api$", 0, 2);
            assertTrue(panel.saveChanges());
        });
        var restricted = repository.loadProfiles().getFirst().scope();
        assertTrue(restricted.matches(false, "GET", "api", "/", List.of("X-User: Alice"), ""));
        assertFalse(restricted.matches(false, "GET", "admin", "/", List.of("X-User: Alice"), ""));
        runOnEdt(editor::removeRuleAction);
        save(panel);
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
            assertTrue(panel.saveChanges());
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
    void savingASwitchToLinkedEnablesTheBindSelectorAtOnce() throws Exception {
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
        assertFalse(bind.isEnabled(), "live traffic still uses the saved, standalone version");
        save(panel);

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
    void profileNameIsStoredBySaveOnly() throws Exception {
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

        assertEquals("Owner", repository.profile("p1").orElseThrow().name(), "typing and Enter store nothing");
        save(panel);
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
        save(panel);
        assertEquals(List.of(), repository.profile("p1").orElseThrow().authConfig().liveResend().methods());
        runOnEdt(() -> traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.RESEND));
        save(panel);
        assertEquals(List.of("GET", "DELETE"), repository.profile("p1").orElseThrow().authConfig().liveResend().methods());
        assertTrue(panel.statusText().contains("state-changing"), panel.statusText());

        runOnEdt(() -> traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.OFF));
        save(panel);
        assertEquals(dev.nquangit.corestra.auth.AuthRetryPolicy.NO_RETRY,
                repository.profile("p1").orElseThrow().authConfig().retryPolicy());

        runOnEdt(() -> {
            traffic.setPatterns(List.of(new dev.nquangit.corestra.ui.component.PathPatterns.Row(true, "(",
                    dev.nquangit.corestra.ui.component.PathPatterns.Kind.REGEX)));
            traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.RESEND);
            assertFalse(panel.saveChanges());
        });
        assertTrue(panel.statusText().startsWith("Not saved"), panel.statusText());
        assertEquals("(?i)/bye", repository.profile("p1").orElseThrow().authConfig().liveResend().ignorePathRegex());

        runOnEdt(() -> traffic.resetPatternsButton().doClick());
        save(panel);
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
            assertTrue(panel.saveChanges());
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

        runOnEdt(() -> {
            ttl.setValue(120L);
            panel.setAsk((message, buttons) -> {
                assertTrue(message.contains("Name") && !message.contains("TTL"), message);
                return List.of(buttons).indexOf("Keep mine");
            });
            assertTrue(panel.saveChanges());
        });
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
            source.setSelectedIndex(1 - source.getSelectedIndex());
            assertEquals(1, injection.getRowCount(), "the rows stay in the form until Save");
            panel.setAsk((message, buttons) -> {
                assertTrue(message.contains("2 local rules"), message);
                return 0;
            });
            assertTrue(panel.saveChanges());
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
        save(panel);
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

        runOnEdt(() -> {
            panel.setAsk((message, buttons) -> List.of(buttons).indexOf("Save"));
            list.setSelectedIndex(0);
        });
        assertEquals(0, list.getSelectedIndex());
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

    /** Two standalone profiles after General; Alice (row 1) with a Custom scope and General's two rules is open. */
    private static final class Fixture {
        final SessionProfileRepository repository = new SessionProfileRepository();
        final SessionManager manager;
        final SessionHandlerPanel panel;
        final JList<?> list;
        final JTextField name;
        final JTable criteria, injection, extraction;
        final javax.swing.JTabbedPane tabs;
        final List<String> questions = new java.util.ArrayList<>();
        String answer = "";

        Fixture() throws Exception {
            SessionProfile rules = generalWithRules();
            repository.saveProfile(profile("alice", "Alice", true).withConfig("Alice", host("^api$"), new SessionAuthConfig("", 60L, List.of()),
                    SessionSchedulerConfig.disabled(), rules.injectionRules(), rules.extractionRules()));
            repository.saveProfile(profile("bob", "Bob", true));
            manager = manager(repository);
            panel = SessionHandlerPanelTest.panel(manager);
            list = field(panel, "profileList", JList.class);
            name = field(panel, "nameField", JTextField.class);
            criteria = field(panel, "criteriaTable", JTable.class);
            injection = field(panel, "injectionTable", JTable.class);
            extraction = field(panel, "extractionTable", JTable.class);
            tabs = field(panel, "editorTabs", javax.swing.JTabbedPane.class);
            runOnEdt(() -> {
                panel.setAsk((message, buttons) -> {
                    questions.add(message + " " + List.of(buttons));
                    return List.of(buttons).indexOf(answer);
                });
                list.setSelectedIndex(1);
            });
        }

        SessionProfile stored(String id) {
            return repository.profile(id).orElseThrow();
        }

        JTextField spinnerText(String field) throws Exception {
            return ((JSpinner.DefaultEditor) field(panel, field, JSpinner.class).getEditor()).getTextField();
        }

        static SessionScope host(String pattern) {
            return SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", pattern)));
        }
    }

    private static final String LIVE = " · live traffic still uses the saved version";

    @Test
    void everyPartOfTheFormOnlyChangesTheFormAndTheBarNamesItUntilItIsEqualAgain() throws Exception {
        Fixture f = new Fixture();
        SessionProfile before = f.stored("alice");
        var saves = new java.util.concurrent.atomic.AtomicInteger();
        f.manager.addProfileChangeListener(event -> saves.incrementAndGet());
        assertEquals("Saved", bar(f.panel));
        java.util.Map<String, ThrowingRunnable[]> edits = new java.util.LinkedHashMap<>();
        JComboBox<?> source = field(f.panel, "authSourceCombo", JComboBox.class);
        JComboBox<?> mode = field(f.panel, "scopeModeCombo", JComboBox.class);
        JCheckBox scheduler = field(f.panel, "schedulerEnabledCheck", JCheckBox.class);
        JCheckBox startup = field(f.panel, "schedulerStartupCheck", JCheckBox.class);
        var traffic = field(f.panel, "liveTraffic", dev.nquangit.corestra.ui.component.LiveTrafficPanel.class);
        var failures = field(f.panel, "failureRulesTable", dev.nquangit.corestra.ui.access.AuthOutcomeRulesTable.class);
        var liveMode = traffic.mode();
        edits.put("Name", new ThrowingRunnable[]{() -> f.name.setText("Al"), () -> f.name.setText("Alice")});
        edits.put("Auth source", new ThrowingRunnable[]{() -> source.setSelectedIndex(0), () -> source.setSelectedIndex(1)});
        edits.put("TTL", new ThrowingRunnable[]{() -> f.spinnerText("ttlSpinner").setText("6"), () -> f.spinnerText("ttlSpinner").setText("60")});
        edits.put("Live re-login", new ThrowingRunnable[]{
                () -> traffic.modeControl().setSelected(dev.nquangit.corestra.ui.component.LiveTrafficPanel.Mode.OFF),
                () -> traffic.modeControl().setSelected(liveMode)});
        edits.put("Scope", new ThrowingRunnable[]{() -> mode.setSelectedItem(SessionScopeMode.BURP_TARGET_SCOPE),
                () -> mode.setSelectedItem(SessionScopeMode.CUSTOM)});
        edits.put("Scheduler", new ThrowingRunnable[]{() -> { scheduler.doClick(); startup.doClick(); },
                () -> { scheduler.doClick(); startup.doClick(); }});
        edits.put("Injection", new ThrowingRunnable[]{() -> f.injection.setValueAt("X-Token", 0, 2),
                () -> f.injection.setValueAt("Authorization", 0, 2)});
        edits.put("Extraction", new ThrowingRunnable[]{() -> f.extraction.setValueAt(false, 0, 0),
                () -> f.extraction.setValueAt(true, 0, 0)});
        for (var edit : edits.entrySet()) {
            runOnEdt(edit.getValue()[0]);
            assertEquals("Not saved: " + edit.getKey() + LIVE, bar(f.panel));
            assertTrue(f.panel.hasUnsavedChanges());
            runOnEdt(edit.getValue()[1]);
            assertEquals("Saved", bar(f.panel), edit.getKey());
            assertFalse(f.panel.hasUnsavedChanges(), edit.getKey());
        }
        runOnEdt(() -> failures.setRules(dev.nquangit.corestra.auth.AuthFailureRule.defaultSessionLost()));
        assertTrue(f.panel.hasUnsavedChanges());
        assertEquals(0, saves.get());
        assertEquals(before, f.stored("alice"));
    }

    @Test
    void halfARegexInAnOpenCellIsUnsavedAndAskingLeavesTheEditorOpen() throws Exception {
        Fixture f = new Fixture();
        runOnEdt(() -> {
            assertTrue(f.criteria.editCellAt(0, 2));
            assertFalse(f.panel.hasUnsavedChanges(), "an open editor alone is no edit");
            ((JTextField) f.criteria.getEditorComponent()).setText("^(api");
            assertTrue(f.panel.hasUnsavedChanges());
            assertTrue(f.criteria.isEditing());
        });
        assertEquals("Not saved: Scope" + LIVE, bar(f.panel));
        runOnEdt(() -> assertTrue(f.criteria.getCellEditor().stopCellEditing()));
        runOnEdt(() -> { });
        assertEquals(Fixture.host("^api$"), f.stored("alice").scope(), "live traffic keeps the saved scope");
        assertTrue(f.stored("alice").scope().matches(false, "GET", "api", "/", List.of(), ""));
    }

    @Test
    void typedPathPatternsCountAtEveryKey() throws Exception {
        Fixture f = new Fixture();
        var traffic = field(f.panel, "liveTraffic", dev.nquangit.corestra.ui.component.LiveTrafficPanel.class);
        runOnEdt(() -> text(traffic, "Path pattern").setText("/bye"));
        assertEquals("Not saved: Live re-login" + LIVE, bar(f.panel));
    }

    private static JTextField text(java.awt.Container root, String accessibleName) {
        for (Component child : root.getComponents()) {
            if (child instanceof JTextField field && accessibleName.equals(field.getAccessibleContext().getAccessibleName())) return field;
            if (child instanceof java.awt.Container container && text(container, accessibleName) instanceof JTextField found) return found;
        }
        return null;
    }

    @Test
    void saveMergesOnlyTheEditedPartsOverTheRecordStoredNow() throws Exception {
        Fixture f = new Fixture();
        runOnEdt(() -> {
            f.injection.setValueAt("X-Token", 0, 2);
            f.manager.saveProfile(withScope(f.stored("alice"), "Alice B", Fixture.host("^www$"))); // not caught up with yet
            assertTrue(f.panel.saveChanges(), f.panel.statusText());
        });
        SessionProfile stored = f.stored("alice");
        assertEquals("X-Token", stored.injectionRules().getFirst().targetSelector());
        assertEquals("Alice B", stored.name());
        assertEquals(Fixture.host("^www$"), stored.scope());
        assertEquals("extract-1", stored.extractionRules().getFirst().id());
        assertEquals("Alice B", f.name.getText());
        assertEquals("Saved", bar(f.panel));
        assertEquals(List.of(), f.questions);
    }

    @Test
    void thePartChangedElsewhereToAsksAndEachAnswerIsKept() throws Exception {
        for (String answer : List.of("Keep mine", "Load the stored one", "Keep editing", "")) {
            Fixture f = new Fixture();
            f.answer = answer;
            runOnEdt(() -> {
                f.criteria.setValueAt("^mine$", 0, 2);
                f.name.setText("Ally");
                f.manager.saveProfile(withScope(f.stored("alice"), "Alice", Fixture.host("^theirs$")));
            });
            runOnEdt(() -> { });
            assertTrue(bar(f.panel).endsWith("also changed elsewhere: Scope"), bar(f.panel));
            boolean saved = !answer.equals("Keep editing") && !answer.isEmpty();
            runOnEdt(() -> assertEquals(saved, f.panel.saveChanges()));
            assertEquals(1, f.questions.size());
            assertEquals(Fixture.host(answer.equals("Keep mine") ? "^mine$" : "^theirs$"), f.stored("alice").scope(), answer);
            assertEquals(saved ? "Ally" : "Alice", f.stored("alice").name(), answer);
            assertEquals(answer.equals("Load the stored one") ? "^theirs$" : "^mine$", f.criteria.getValueAt(0, 2), answer);
        }
    }

    @Test
    void saveWithErrorsStoresNothingMarksThemAllAndGoesToTheFirst() throws Exception {
        Fixture f = new Fixture();
        SessionProfile before = f.stored("alice");
        JSpinner interval = field(f.panel, "schedulerIntervalSpinner", JSpinner.class);
        runOnEdt(() -> {
            f.criteria.setValueAt("^(api", 0, 2);
            f.injection.setValueAt("", 0, 2);
            f.extraction.setValueAt("two words", 0, 6);
            f.spinnerText("schedulerIntervalSpinner").setText("abc");
            assertFalse(f.panel.saveChanges());
        });
        assertEquals(before, f.stored("alice"));
        var message = field(f.panel, "errorMessage", dev.nquangit.corestra.ui.component.InlineMessage.class);
        assertTrue(message.getParent().isVisible());
        for (String part : List.of("Scope, shared conditions, condition 1", "Injection rule 1: enter a selector", "Extraction rule 1", "Scheduler")) {
            assertTrue(message.message().contains(part), message.message());
        }
        assertEquals(1, f.tabs.getSelectedIndex(), "the first error is on Scope");
        assertEquals("error", interval.getClientProperty("JComponent.outline"));
        assertTrue(bar(f.panel).startsWith("Not saved: fix the 4 errors above"), bar(f.panel));
        assertEquals("abc", f.spinnerText("schedulerIntervalSpinner").getText());

        runOnEdt(() -> { // the marks follow the typing
            f.criteria.setValueAt("^(api)$", 0, 2);
            f.injection.setValueAt("X-Token", 0, 2);
            f.extraction.setValueAt("token", 0, 6);
            f.spinnerText("schedulerIntervalSpinner").setText("90");
        });
        assertFalse(message.getParent().isVisible());
        assertEquals(null, interval.getClientProperty("JComponent.outline"));
        save(f.panel);
        assertEquals(Fixture.host("^(api)$"), f.stored("alice").scope());
        assertEquals(90L, f.stored("alice").scheduler().intervalSeconds());
    }

    @Test
    void aBlankNameIsRefusedAndTheEditStays() throws Exception {
        Fixture f = new Fixture();
        runOnEdt(() -> f.name.setText("   "));
        runOnEdt(() -> assertFalse(f.panel.saveChanges()));
        assertEquals("Alice", f.stored("alice").name());
        assertTrue(f.panel.hasUnsavedChanges());
        assertEquals("Not saved: Name: enter a name", f.panel.statusText());
    }

    @Test
    void actionsThatWorkAtOnceNeitherStoreNorDropOpenEdits() throws Exception {
        Fixture f = new Fixture();
        JCheckBox enabled = field(f.panel, "enabledCheck", JCheckBox.class);
        dev.nquangit.corestra.ui.component.EnabledToggleAccess.confirm((anchor, message) -> true);
        try {
            runOnEdt(() -> {
                f.name.setText("Ally");
                f.criteria.setValueAt("^half", 0, 2);
                enabled.doClick();
            });
            runOnEdt(() -> { });
            assertFalse(f.stored("alice").enabled(), "the switch acts at once");
            assertUnsavedAlice(f);

            f.manager.applyExtractionRules(f.stored("alice"), context(), requestSnapshot(), responseSnapshot("live"));
            runOnEdt(() -> { });
            assertEquals(1, field(f.panel, "stateTable", JTable.class).getRowCount());
            assertUnsavedAlice(f);

            runOnEdt(() -> f.list.getActionMap().get("corestra.row.Move down").actionPerformed(null));
            runOnEdt(() -> { });
            assertEquals(List.of("General", "Bob", "Alice"), f.manager.listedProfiles().stream().map(SessionProfile::name).toList());
            assertEquals(2, f.list.getSelectedIndex());
            assertUnsavedAlice(f);

            runOnEdt(() -> invoke(f.panel, "duplicateSelectedProfile"));
            runOnEdt(() -> { });
            assertEquals(4, f.list.getModel().getSize());
            assertTrue(f.panel.statusText().contains("saved version"), f.panel.statusText());
            assertUnsavedAlice(f);

            runOnEdt(() -> { // a part that is not edited follows the store
                SessionProfile now = f.stored("alice");
                f.manager.saveProfile(now.withConfig(now.name(), now.scope(), new SessionAuthConfig("", 777L, List.of()), now.scheduler(),
                        now.injectionRules(), now.extractionRules()));
            });
            runOnEdt(() -> { });
            assertEquals(777L, field(f.panel, "ttlSpinner", JSpinner.class).getValue());
            assertUnsavedAlice(f);
            assertEquals(List.of(), f.questions);
        } finally {
            dev.nquangit.corestra.ui.component.EnabledToggleAccess.restoreConfirm();
        }
    }

    @Test
    void anotherRowsSwitchTogglesThatRowWithoutLeavingTheEditedOne() throws Exception {
        Fixture f = new Fixture();
        dev.nquangit.corestra.ui.component.EnabledToggleAccess.confirm((anchor, message) -> true);
        try {
            runOnEdt(() -> {
                f.name.setText("Ally");
                f.criteria.setValueAt("^half", 0, 2);
                f.list.setSize(300, 400);
                java.awt.Rectangle row = f.list.getCellBounds(2, 2);
                int fh = dev.nquangit.corestra.ui.component.ActorAvatar.geometryFontHeight(f.list);
                java.awt.Rectangle toggle = SessionHandlerPanel.ProfileCellRenderer.switchBounds(row.width, 300, row.height, fh);
                int x = row.x + (int) toggle.getCenterX(), y = row.y + (int) toggle.getCenterY();
                for (int id : new int[]{java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.MOUSE_RELEASED,
                        java.awt.event.MouseEvent.MOUSE_CLICKED}) {
                    f.list.dispatchEvent(new java.awt.event.MouseEvent(f.list, id, 0L,
                            java.awt.event.InputEvent.BUTTON1_DOWN_MASK, x, y, 1, false, java.awt.event.MouseEvent.BUTTON1));
                }
            });
            runOnEdt(() -> { });
            assertFalse(f.stored("bob").enabled());
            assertTrue(f.stored("alice").enabled());
            assertEquals(1, f.list.getSelectedIndex());
            assertEquals(List.of(), f.questions);
            assertUnsavedAlice(f);
        } finally {
            dev.nquangit.corestra.ui.component.EnabledToggleAccess.restoreConfirm();
        }
    }

    private static void assertUnsavedAlice(Fixture f) throws Exception {
        assertEquals("Alice", f.stored("alice").name());
        assertEquals(Fixture.host("^api$"), f.stored("alice").scope());
        assertEquals("Ally", f.name.getText());
        assertEquals("^half", f.criteria.getValueAt(0, 2));
        assertTrue(bar(f.panel).startsWith("Not saved: Name, Scope"), bar(f.panel));
    }

    private static void invoke(SessionHandlerPanel panel, String method) throws Exception {
        var found = SessionHandlerPanel.class.getDeclaredMethod(method);
        found.setAccessible(true);
        found.invoke(panel);
    }

    @Test
    void runAuthUsesTheSavedVersionAndSaysSo() throws Exception {
        Fixture f = new Fixture();
        JButton run = field(f.panel, "runAuthButton", JButton.class);
        JLabel note = field(f.panel, "savedVersionNote", JLabel.class);
        assertFalse(note.isVisible());
        runOnEdt(() -> {
            f.name.setText("Ally");
            assertTrue(note.isVisible());
            run.doClick();
        });
        waitForStatus(run, f.panel, "Authentication");
        assertTrue(f.panel.statusText().contains("Used the saved version"), f.panel.statusText());
        assertEquals("Alice", f.stored("alice").name());
        assertEquals("Ally", f.name.getText());
    }

    @Test
    void selectingAnotherProfileAsksSaveDiscardOrKeepEditing() throws Exception {
        for (String answer : List.of("Save", "Discard", "Keep editing", "")) {
            Fixture f = new Fixture();
            f.answer = answer;
            runOnEdt(() -> {
                f.name.setText("Ally");
                f.panel.selectProfile("bob");
            });
            assertEquals(1, f.questions.size());
            assertTrue(f.questions.getFirst().endsWith("[Save, Discard, Keep editing]"), f.questions.getFirst());
            boolean left = answer.equals("Save") || answer.equals("Discard");
            assertEquals(left ? 2 : 1, f.list.getSelectedIndex(), answer);
            assertEquals(left ? "Bob" : "Ally", f.name.getText(), answer);
            assertEquals(answer.equals("Save") ? "Ally" : "Alice", f.stored("alice").name(), answer);
            assertEquals("Bob", f.stored("bob").name());
        }
    }

    @Test
    void aSaveRefusedWhileLeavingStaysOnTheProfile() throws Exception {
        Fixture f = new Fixture();
        f.answer = "Save";
        runOnEdt(() -> {
            f.criteria.setValueAt("(", 0, 2);
            f.panel.selectProfile("bob");
        });
        assertEquals(1, f.list.getSelectedIndex());
        assertEquals("(", f.criteria.getValueAt(0, 2));
        assertEquals(Fixture.host("^api$"), f.stored("alice").scope());
    }

    @Test
    void deletingSaysWhatIsLostAndKeepKeepsIt() throws Exception {
        Fixture f = new Fixture();
        f.answer = "Keep";
        runOnEdt(() -> {
            f.name.setText("Ally");
            invoke(f.panel, "deleteSelectedProfile");
        });
        assertTrue(f.questions.getFirst().contains("(Name) are lost too"), f.questions.getFirst());
        assertEquals("Ally", f.name.getText());
        f.answer = "Delete profile";
        runOnEdt(() -> invoke(f.panel, "deleteSelectedProfile"));
        assertTrue(f.repository.profile("alice").isEmpty());
        assertEquals("General", f.name.getText());
        assertEquals("Saved", bar(f.panel));
    }

    @Test
    void switchingToLinkedAndBackKeepsTheRulesAndSavingNamesWhatItDeletes() throws Exception {
        Fixture f = new Fixture();
        JComboBox<?> source = field(f.panel, "authSourceCombo", JComboBox.class);
        runOnEdt(() -> {
            f.injection.setValueAt("X-Token", 0, 2);
            source.setSelectedIndex(0);
            source.setSelectedIndex(1);
        });
        assertEquals("X-Token", f.injection.getValueAt(0, 2));
        assertEquals(List.of(), f.questions);
        f.answer = "Keep editing";
        runOnEdt(() -> {
            source.setSelectedIndex(0);
            assertFalse(f.panel.saveChanges());
        });
        assertTrue(f.questions.getFirst().contains("2 local rules"), f.questions.getFirst());
        assertFalse(f.stored("alice").linkedMode());
        assertEquals(1, f.stored("alice").injectionRules().size());
        f.answer = "Save and delete";
        runOnEdt(() -> f.spinnerText("ttlSpinner").setText("abc")); // greyed out while Linked: no reason to refuse
        runOnEdt(() -> assertTrue(f.panel.saveChanges()));
        assertTrue(f.stored("alice").linkedMode());
        assertTrue(f.stored("alice").injectionRules().isEmpty());
    }

    @Test
    void importAndCleanAreRefusedAndUnloadIsLoggedWhileUnsaved() throws Exception {
        Fixture f = new Fixture();
        var log = new dev.nquangit.corestra.diagnostics.CorestraLog();
        dev.nquangit.corestra.diagnostics.CorestraLog.install(log);
        try {
            runOnEdt(f.panel::requireSaved);
            f.panel.logUnsavedOnUnload();
            assertEquals(0, log.snapshot().size());
            runOnEdt(() -> f.name.setText("Ally"));
            runOnEdt(() -> {
                String refusal = assertThrows(IllegalStateException.class, f.panel::requireSaved).getMessage();
                assertTrue(refusal.contains("\"Alice\" (Name)"), refusal);
            });
            f.panel.logUnsavedOnUnload();
            assertTrue(log.snapshot().getFirst().message().contains("\"Alice\" (Name)"), log.snapshot().toString());

            runOnEdt(() -> f.manager.deleteProfile("alice")); // elsewhere, while it is edited
            runOnEdt(() -> { });
            assertEquals("General", f.name.getText());
            assertTrue(log.snapshot().getFirst().details().contains("Name: Ally"), log.snapshot().toString());
        } finally {
            dev.nquangit.corestra.diagnostics.CorestraLog.install(null);
        }
    }

    @Test
    void removedRowsComeBackWithUndoAndRevertCoversEverything() throws Exception {
        Fixture f = new Fixture();
        SessionProfile before = f.stored("alice");
        SessionScopeEditorPanel editor = field(f.panel, "scopeEditor", SessionScopeEditorPanel.class);
        SessionScopeTableModel model = field(f.panel, "criteriaModel", SessionScopeTableModel.class);
        runOnEdt(() -> {
            f.injection.setRowSelectionInterval(0, 0);
            f.injection.getActionMap().get("corestra.rowRemove").actionPerformed(null);
            assertEquals(0, f.injection.getRowCount());
        });
        assertEquals("Not saved: Injection" + LIVE, bar(f.panel));
        runOnEdt(() -> f.injection.getActionMap().get("corestra.row.Undo").actionPerformed(null));
        assertEquals("Saved", bar(f.panel));

        runOnEdt(() -> {
            editor.addRuleAction();
            f.criteria.setValueAt("^www$", 0, 2);
            f.criteria.setRowSelectionInterval(0, 0);
            editor.removeConditionAction(); // the emptied rule keeps a "matches nothing" row
            assertEquals("(?!)", model.getValueAt(1, 2));
            f.criteria.getActionMap().get("corestra.row.Undo").actionPerformed(null);
            assertEquals(2, model.getRowCount());
            assertEquals("^www$", model.getValueAt(1, 2));
            f.extraction.setValueAt("X-Other", 0, 3);
            invoke(f.panel, "revert");
        });
        assertEquals("Saved", bar(f.panel));
        assertEquals(1, model.getRowCount());
        assertEquals("X-Token", f.extraction.getValueAt(0, 3));
        assertEquals(before, f.stored("alice"));
    }

    @Test
    void theFilterAppearsFromFifteenProfilesFindsHostsAndStopsReordering() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        for (int i = 1; i <= 13; i++) repository.saveProfile(profile("p" + i, "User " + i, true));
        SessionManager manager = manager(repository);
        SessionHandlerPanel panel = panel(manager);
        var filter = field(panel, "filterField", dev.nquangit.corestra.ui.component.FilterField.class);
        JList<?> list = field(panel, "profileList", JList.class);
        var hint = field(panel, "orderHint", dev.nquangit.corestra.ui.component.WrappedText.class);
        assertFalse(filter.isVisible());
        assertTrue(hint.getText().startsWith("Order = priority"), hint.getText());
        repository.saveProfile(withScope(profile("shop", "Zoe", true), "Zoe", Fixture.host("^api\\.shop\\.test$")));
        runOnEdt(panel::refreshProfiles);
        assertTrue(filter.isVisible());

        runOnEdt(() -> panel.selectProfile("p2"));
        runOnEdt(() -> filter.setText("api.shop"));
        assertEquals("1 of 15", filter.countText());
        assertEquals(2, list.getModel().getSize(), "the open profile stays listed");
        assertTrue(hint.getText().contains("Clear the filter to reorder"), hint.getText());
        runOnEdt(() -> list.getActionMap().get("corestra.row.Move down").actionPerformed(null));
        assertEquals("p2", manager.listedProfiles().get(2).id());
        assertTrue(panel.statusText().contains("clear the filter"), panel.statusText());

        runOnEdt(() -> panel.selectProfile("p9")); // hidden by the filter
        assertEquals("", filter.getText());
        assertEquals("p9", ((SessionProfile) list.getSelectedValue()).id());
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
        runOnEdt(() -> {
            panel.set(new SessionHandlerPanel(manager, List::of));
            panel.get().setAsk((message, buttons) -> { throw new AssertionError("unexpected question: " + message); });
        });
        return panel.get();
    }

    private static void save(SessionHandlerPanel panel) throws Exception {
        runOnEdt(() -> assertTrue(panel.saveChanges(), panel.statusText()));
    }

    private static String bar(SessionHandlerPanel panel) throws Exception {
        return field(panel, "saveBar", dev.nquangit.corestra.ui.component.SaveBar.class).stateText();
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

    @Test
    void aChangeElsewhereWhileTheQuestionWaitsIsKept() throws Exception {
        Fixture f = new Fixture();
        runOnEdt(() -> {
            f.panel.setAsk((message, buttons) -> { // a background job saves while the question is open
                SessionProfile now = f.stored("alice");
                f.manager.saveProfile(withScope(now, "Renamed", now.scope()).withEnabled(false));
                return 0;
            });
            f.criteria.setValueAt("^mine$", 0, 2);
            f.manager.saveProfile(withScope(f.stored("alice"), "Alice", Fixture.host("^theirs$")));
            assertTrue(f.panel.saveChanges());
        });
        assertEquals("Renamed", f.stored("alice").name());
        assertFalse(f.stored("alice").enabled());
    }

    @Test
    void clearAllDeletesOnlyTheProfilesTheFilterShows() throws Exception {
        SessionProfileRepository repository = new SessionProfileRepository();
        for (int i = 1; i <= 20; i++) repository.saveProfile(profile("p" + i, "User " + i, true));
        SessionHandlerPanel panel = panel(manager(repository));
        var filter = field(panel, "filterField", dev.nquangit.corestra.ui.component.FilterField.class);
        runOnEdt(() -> {
            panel.selectProfile(SessionProfile.GENERAL_ID);
            filter.setText("User 1");
            panel.deleteAllProfiles();
        });
        assertEquals(List.of("General", "User 2", "User 3", "User 4", "User 5", "User 6", "User 7", "User 8", "User 9", "User 20"),
                repository.loadProfiles().stream().map(SessionProfile::name).toList());
    }

    @Test
    void aDeletedConditionIsNotOfferedBackAfterItsRuleWasRenamed() throws Exception {
        SessionScopeTableModel model = new SessionScopeTableModel();
        model.load(new SessionScope(SessionScopeMode.CUSTOM, List.of(), List.of(new dev.nquangit.corestra.session.SessionScopeRule("Rule 1",
                List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "^api$"), new SessionScopeCriterion(SessionCriterionType.PATH, "", "^/admin"))))));
        var undo = new dev.nquangit.corestra.ui.component.UndoSlot();
        runOnEdt(() -> {
            SessionScopeEditorPanel editor = new SessionScopeEditorPanel(model, new JTable(model), Runnable::run, undo);
            editor.setCustomEnabled(true);
            undo.offer(editor, "Deleted 1 condition", () -> { });
            editor.addRuleAction(); // rename and move forget it the same way: a rule is known by its name only
        });
        assertFalse(undo.available());
    }
}
