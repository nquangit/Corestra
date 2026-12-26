package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.persistence.*;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.component.TableReviewPanel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
@ResourceLock("CorestraPromptDialogs")
class TriggerPanelTest {
    @Test void clearAllMatchRulesCommitsAnEmptyCriteriaListToTheFlow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
            var controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(), new FlowSerializer(), new PersistenceMigrationService()));
            var original = FlowisePerformanceTest.flow("clear");
            var step = original.steps().getFirst().withTriggerRule(StepTriggerRule.fromTemplate(original.steps().getFirst().requestTemplate()));
            var flow = new FlowDefinition(original.id(), original.name(), "", true, List.of(step), null, null, null);
            controller.addFlow(flow); controller.setActiveFlow(flow); controller.setSelectedStep(step);
            assertEquals(3, step.triggerRule().criteria().size());
            var panel = new TriggerPanel(controller);
            panel.clearAllCriteria();
            assertTrue(controller.selectedStep().triggerRule().criteria().isEmpty());
            assertTrue(new FlowSerializer().deserialize(new FlowSerializer().serialize(controller.flows())).getFirst()
                    .steps().getFirst().triggerRule().criteria().isEmpty());
        });
    }

    @Test void extensionsAreExplicitAndClearingEveryToolDoesNotTurnAllToolsBackOn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
            var controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(), new FlowSerializer(), new PersistenceMigrationService()));
            var flow = FlowisePerformanceTest.flow("tools");
            controller.addFlow(flow); controller.setActiveFlow(flow); controller.setSelectedStep(flow.steps().getFirst());
            var panel = new TriggerPanel(controller);
            assertFalse(panel.toolChips.getValues().contains("Extensions"));
            assertEquals(List.of("Proxy", "Repeater", "Scanner", "Intruder", "Target", "Logger"), panel.toolChips.getValues());
            findCheckbox(panel, "Enable auto-trigger for this step").doClick();
            assertTrue(controller.selectedStep().triggerRule().allowedToolTypes().isEmpty(),
                    "Editing a legacy all-ordinary-tools filter must preserve its scope");
            toolChip(panel, "Extensions").doClick();
            assertTrue(controller.selectedStep().triggerRule().allowedToolTypes().contains("EXTENSIONS"));
            String saved = new FlowSerializer().serialize(controller.flows());
            assertTrue(new FlowSerializer().deserialize(saved).getFirst().steps().getFirst().triggerRule()
                    .matchesRequest("EXTENSIONS", "GET", "example.test", "/tools", "", List.of(), ""));
            for (String label : List.of("Proxy", "Repeater", "Scanner", "Intruder", "Target", "Logger", "Extensions")) {
                var chip = toolChip(panel, label); if (chip.isSelected()) chip.doClick();
            }
            assertEquals(List.of(StepTriggerRule.NO_TOOLS), controller.selectedStep().triggerRule().allowedToolTypes());
            assertFalse(controller.selectedStep().triggerRule().matches("SCANNER", "host", "/", List.of(), ""));
            assertTrue(panel.toolChips.getValues().isEmpty());
            assertEquals("Never fires: no source tool is selected.", TriggerPanel.summary(controller.activeFlow(), controller.selectedStep(), ""));
        });
    }
    @Test void reviewDialogsUsePlainWrappedGuidanceFitTheScreenAndKeepCancelAndApplyWorking() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var controllerRef = new java.util.concurrent.atomic.AtomicReference<FlowWorkspaceController>();
        var panelRef = new java.util.concurrent.atomic.AtomicReference<TriggerPanel>();
        SwingUtilities.invokeAndWait(() -> {
            FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
            var controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(), new FlowSerializer(), new PersistenceMigrationService()));
            var original = FlowisePerformanceTest.flow("review");
            var rule = new InjectRule("inject", "Actor", true, InjectRule.Target.REQUEST_HEADER, "X-Actor",
                    InjectRule.ValueSourceType.VARIABLE, "credentials.username", "", null);
            var step = original.steps().getFirst().withInjectRules(List.of(rule));
            var flow = new FlowDefinition(original.id(), original.name(), "", true, List.of(step), null, null, null);
            controller.addFlow(flow); controller.setActiveFlow(flow); controller.setSelectedStep(step);
            controllerRef.set(controller); panelRef.set(new TriggerPanel(controller));
        });
        try {
            SwingUtilities.invokeLater(() -> ((JButton) find(panelRef.get(), "triggerCheckInputs")).doClick());
            JDialog check = awaitDialog("Auto-trigger input check");
            SwingUtilities.invokeAndWait(() -> {
                assertPlainAndBounded(check);
                findType(check, JOptionPane.class).setValue(JOptionPane.OK_OPTION);
            });
            for (int choice : List.of(JOptionPane.CANCEL_OPTION, JOptionPane.OK_OPTION, JOptionPane.OK_OPTION)) {
                var closed = new java.util.concurrent.CountDownLatch(1);
                SwingUtilities.invokeLater(() -> {
                    try { findButton(panelRef.get(), "Target inject rules…").doClick(); }
                    finally { closed.countDown(); }
                });
                JDialog target = awaitDialog("Auto-trigger target inject rules");
                var expected = new java.util.concurrent.atomic.AtomicReference<List<String>>();
                SwingUtilities.invokeAndWait(() -> {
                    assertPlainAndBounded(target);
                    var table = findType(target, JTable.class);
                    table.setValueAt(!Boolean.TRUE.equals(table.getValueAt(0, 0)), 0, 0);
                    expected.set(choice == JOptionPane.CANCEL_OPTION ? List.of()
                            : Boolean.FALSE.equals(table.getValueAt(0, 0)) ? List.of("inject") : List.of());
                    findType(target, JOptionPane.class).setValue(choice);
                });
                assertTrue(closed.await(5, java.util.concurrent.TimeUnit.SECONDS));
                SwingUtilities.invokeAndWait(() -> {
                    var exclusions = controllerRef.get().selectedStep().triggerRule().inputBindings().excludedTargetRuleIds();
                    assertEquals(expected.get(), exclusions);
                    assertTrue(controllerRef.get().selectedStep().injectRules().getFirst().enabled());
                });
            }
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                for (var window : java.awt.Window.getWindows()) if (window instanceof JDialog dialog
                        && dialog.getTitle().startsWith("Auto-trigger")) dialog.dispose();
            });
        }
    }

    private static void assertPlainAndBounded(JDialog dialog) {
        var guidance = findType(dialog, WrappedText.class);
        assertNotNull(guidance); assertTrue(guidance.getText().contains("\n"));
        assertFalse(guidance.getText().contains("<br>")); assertFalse(guidance.getText().contains("<html>"));
        assertNotNull(findType(dialog, TableReviewPanel.class));
        var bounds = dialog.getGraphicsConfiguration().getBounds();
        assertTrue(dialog.getWidth() <= bounds.width); assertTrue(dialog.getHeight() <= bounds.height);
        assertTrue(dialog.getWidth() < 1000, "Guidance must not create a very wide window");
    }

    private static JDialog awaitDialog(String title) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        var found = new java.util.concurrent.atomic.AtomicReference<JDialog>();
        while (System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> {
                for (var window : java.awt.Window.getWindows()) if (window instanceof JDialog dialog
                        && title.equals(dialog.getTitle()) && dialog.isShowing()) found.set(dialog);
            });
            if (found.get() != null) return found.get();
            Thread.sleep(10);
        }
        throw new AssertionError("Dialog did not open: " + title);
    }

    private static <T extends Component> T findType(Component root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            T found = findType(child, type); if (found != null) return found;
        }
        return null;
    }

    private static JButton findButton(Component root, String text) {
        if (root instanceof JButton button && text.equals(button.getText())) return button;
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            JButton found = findButton(child, text); if (found != null) return found;
        }
        return null;
    }

    @Test void sourceChoicesSaveOnlyTriggerBindingsAndSurviveOtherTriggerEditsAndFlowSwitches() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
            var repository = new FlowRepository(FlowisePerformanceTest.persistence(), new FlowSerializer(), new PersistenceMigrationService());
            var controller = new FlowWorkspaceController(repository);
            var profiles = new InMemoryAccessRepository();
            profiles.saveAuthProfile(new AuthProfile("alice", "Alice", "", "manual", Map.of("username", "private"), AuthState.empty(), true));
            profiles.saveDataProfile(DataProfile.enabled("data", "Account A", "someone-else", Map.of("id", "1")));
            var flow = FlowisePerformanceTest.flow("one");
            var base = flow.steps().getFirst();
            var rules = List.of(new InjectRule("user", "User", true, InjectRule.Target.REQUEST_HEADER, "X-User",
                    InjectRule.ValueSourceType.VARIABLE, "credentials.username", "", null));
            var step = base.withInjectRules(rules);
            flow = new FlowDefinition(flow.id(), flow.name(), "", true, List.of(step), null, null, null);
            controller.addFlow(flow);
            controller.setActiveFlow(flow); controller.setSelectedStep(step);
            var panel = new TriggerPanel(controller, new AccessUiController(profiles));
            var auth = (JComboBox<?>) find(panel, "triggerAuthProfile");
            var data = (JComboBox<?>) find(panel, "triggerDataProfile");
            var status = (JLabel) find(panel, "triggerInputStatus");
            assertEquals("None", auth.getSelectedItem().toString());
            assertTrue(status.getText().contains("missing"));
            auth.setSelectedIndex(1); data.setSelectedIndex(1);
            assertEquals(new TriggerInputBindings("alice", "data"), controller.selectedStep().triggerRule().inputBindings());
            assertFalse(status.getText().contains("missing"));
            assertFalse(status.getText().contains("private"));
            assertEquals(rules, controller.selectedStep().injectRules());
            JCheckBox enabled = findCheckbox(panel, "Enable auto-trigger for this step");
            enabled.doClick();
            assertTrue(controller.selectedStep().triggerRule().enabled());
            assertEquals(new TriggerInputBindings("alice", "data"), controller.selectedStep().triggerRule().inputBindings());
            var saved = controller.activeFlow();
            var second = FlowisePerformanceTest.flow("two");
            controller.addFlow(second); controller.setActiveFlow(second); controller.setSelectedStep(second.steps().getFirst());
            assertEquals("None", auth.getSelectedItem().toString());
            assertEquals("None", data.getSelectedItem().toString());
            controller.setActiveFlow(saved); controller.setSelectedStep(saved.steps().getFirst());
            assertEquals("Alice", auth.getSelectedItem().toString());
            assertEquals("Account A", data.getSelectedItem().toString());
            profiles.saveAuthProvider(new dev.nquangit.corestra.auth.AuthProvider("shop", "Shop", "", true, "", "", "", List.of(new dev.nquangit.corestra.auth.AuthInjectionRule("i", "User", true,
                    dev.nquangit.corestra.auth.AuthInjectionLocation.HEADER, "X-User", "{{credentials.username}}", null)), List.of(), List.of(),
                    dev.nquangit.corestra.auth.AuthFallbackPolicy.LOGIN_ONLY, dev.nquangit.corestra.auth.AuthRetryPolicy.NO_RETRY));
            controller.setSelectedStep(controller.selectedStep());
            assertFalse(panel.sessionSource.isEnabled());
            findCheckbox(panel, "Use the session of the triggering request for the whole run").doClick();
            assertTrue(controller.selectedStep().triggerRule().inheritsProfileSession());
            panel.sessionSource.setSelectedIndex(1);
            assertEquals("shop", controller.selectedStep().triggerRule().sessionProviderId());
            assertTrue(panel.sessionSource.isEnabled());
            auth.setSelectedIndex(0);
            assertFalse(status.getText().contains("missing"), status.getText()); // the request gives credentials.username
            findCheckbox(panel, "Use the session of the triggering request for the whole run").doClick();
            findCheckbox(panel, "Use the session of the triggering request for the whole run").doClick();
            assertEquals("Same user as the session", auth.getSelectedItem().toString()); // nothing picked: follows the session
            assertTrue(controller.selectedStep().triggerRule().inputBindings().sameUserAsSession());
            assertFalse(status.getText().contains("not found") || status.getText().contains("missing"), status.getText());
            findCheckbox(panel, "Use the session of the triggering request for the whole run").doClick();
            assertEquals("None", auth.getSelectedItem().toString()); // no session, nobody to follow
            findCheckbox(panel, "Use the session of the triggering request for the whole run").doClick();
            for (int i = 0; i < auth.getItemCount(); i++) if (auth.getItemAt(i).toString().equals("Alice")) auth.setSelectedIndex(i);
            panel.sessionSource.setSelectedIndex(0);
            profiles.deleteAuthProfile("alice");
            controller.setSelectedStep(controller.selectedStep());
            assertEquals("(deleted profile)", auth.getSelectedItem().toString());
            assertTrue(status.getText().contains("not found"));
            assertEquals("alice", controller.selectedStep().triggerRule().inputBindings().authProfileId());
            auth.setSelectedIndex(0);
            assertEquals("", controller.selectedStep().triggerRule().inputBindings().authProfileId());
            assertTrue(status.getText().contains("missing"));
            assertEquals("data", controller.selectedStep().triggerRule().inputBindings().dataProfileId());
            assertFalse(new FlowSerializer().serialize(controller.flows()).contains("private"));
        });
    }

    @Test void criteriaShowReadableTextEmptyHintAndMatchModeSurvivesCriterionEdits() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
            var controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(), new FlowSerializer(), new PersistenceMigrationService()));
            var flow = FlowisePerformanceTest.flow("criteria");
            controller.addFlow(flow); controller.setActiveFlow(flow); controller.setSelectedStep(flow.steps().getFirst());
            var panel = new TriggerPanel(controller);
            var table = (JTable) find(panel, "triggerCriteria");
            assertEquals(0, table.getRowCount());
            assertTrue(((dev.nquangit.corestra.ui.component.WrappedText) find(panel, "triggerSummary")).getText().startsWith("Off"));

            var step = controller.selectedStep();
            var rule = new StepTriggerRule(true, List.of(), List.of(
                    new StepTriggerRule.MatchCriterion(StepTriggerRule.MatchCriterion.MatchType.METHOD, "", "^(?:GET|POST)$"),
                    new StepTriggerRule.MatchCriterion(StepTriggerRule.MatchCriterion.MatchType.PATH, "", "/admin", true, false)),
                    null, "", false, List.of(), null, StepTriggerRule.MatchMode.ANY);
            var updated = step.withTriggerRule(rule);
            controller.updateFlow(new FlowDefinition(flow.id(), flow.name(), "", true, List.of(updated), null, null, null));
            controller.setSelectedStep(updated);
            assertEquals("Method is GET|POST", table.getValueAt(0, 0));
            assertEquals("NOT Path ~ /admin", table.getValueAt(1, 0));
            assertEquals(StepTriggerRule.MatchMode.ANY, ((dev.nquangit.corestra.ui.component.SegmentedControl<?>) find(panel, "triggerMatchMode")).getSelected());
            assertTrue(((dev.nquangit.corestra.ui.component.WrappedText) find(panel, "triggerSummary")).getText().contains("any of 2 rules"));

            findCheckbox(panel, "Enable auto-trigger for this step").doClick();
            assertEquals(StepTriggerRule.MatchMode.ANY, controller.selectedStep().triggerRule().matchMode(),
                    "saving other trigger controls keeps the match mode");
        });
    }

    @Test void criterionFormValidatesRegexAndBuildsMethodPatterns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var form = new TriggerPanel.CriterionForm(null);
            assertEquals(StepTriggerRule.MatchCriterion.MatchType.METHOD, form.type());
            assertTrue(form.read().isEmpty(), "a method rule needs a method or regex");
            chip(form.methodChips, "GET").doClick();
            chip(form.methodChips, "DELETE").doClick();
            assertEquals("^(?:GET|DELETE)$", form.patternField.getText());
            assertEquals("^(?:GET|DELETE)$", form.read().orElseThrow().pattern());

            var edit = new TriggerPanel.CriterionForm(new StepTriggerRule.MatchCriterion(
                    StepTriggerRule.MatchCriterion.MatchType.METHOD, "", "^(?:PUT|PATCH)$", true, false));
            assertTrue(chip(edit.methodChips, "PUT").isSelected());
            assertTrue(chip(edit.methodChips, "PATCH").isSelected());
            assertFalse(chip(edit.methodChips, "GET").isSelected());
            assertTrue(edit.negateBox.isSelected());

            var cookie = new TriggerPanel.CriterionForm(new StepTriggerRule.MatchCriterion(
                    StepTriggerRule.MatchCriterion.MatchType.COOKIE, "", "x"));
            assertTrue(cookie.read().isEmpty(), "cookie name is required");
            cookie.selectorField.setText("role");
            cookie.patternField.setText("adm(");
            assertTrue(cookie.read().isEmpty(), "invalid regex is rejected");
            cookie.patternField.setText("adm");
            cookie.ignoreCaseBox.doClick();
            var built = cookie.read().orElseThrow();
            assertEquals("role", built.selector());
            assertTrue(built.ignoreCase());
        });
    }

    private static FlowWorkspaceController controllerWith(FlowDefinition flow, int selected) {
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        var controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(), new FlowSerializer(), new PersistenceMigrationService()));
        controller.addFlow(flow); controller.setActiveFlow(flow); controller.setSelectedStep(flow.steps().get(selected));
        return controller;
    }

    @Test void enablingWithoutMatchRulesFillsMethodHostAndPathAndFromRequestAddsOnlyMissingOnes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controllerWith(FlowisePerformanceTest.flow("gen"), 0);
            var panel = new TriggerPanel(controller);
            assertEquals(List.of("Matches every request from the selected tools"), TriggerPanel.problems(controller.activeFlow(),
                    controller.selectedStep().withTriggerRule(new StepTriggerRule(true, List.of(), List.of()))));
            findCheckbox(panel, "Enable auto-trigger for this step").doClick();
            var rule = controller.selectedStep().triggerRule();
            assertTrue(rule.enabled());
            assertEquals(List.of("Method is GET", "Host is example.test", "Path is /gen"),
                    rule.criteria().stream().map(StepTriggerRule.MatchCriterion::describe).toList());
            assertEquals(List.of(), TriggerPanel.problems(controller.activeFlow(), controller.selectedStep()));

            panel.addFromRequest(); // nothing missing: unchanged
            assertEquals(3, controller.selectedStep().triggerRule().criteria().size());
            ((JTable) find(panel, "triggerCriteria")).setRowSelectionInterval(0, 0);
            findCheckbox(panel, "Enable auto-trigger for this step").doClick(); // off keeps the rules
            assertEquals(3, controller.selectedStep().triggerRule().criteria().size());
            panel.clearAllCriteria();
            panel.addFromRequest();
            assertEquals(3, controller.selectedStep().triggerRule().criteria().size());
        });
    }

    @Test void missingCriteriaComparesTypeSelectorAndPattern() {
        var template = FlowisePerformanceTest.flow("m").steps().getFirst().requestTemplate();
        var host = StepTriggerRule.criteriaFromTemplate(template).get(1);
        var negatedHost = new StepTriggerRule.MatchCriterion(host.type(), "", host.pattern(), true, false);
        assertEquals(List.of(StepTriggerRule.MatchCriterion.MatchType.METHOD, StepTriggerRule.MatchCriterion.MatchType.PATH),
                TriggerPanel.missingCriteria(List.of(negatedHost), template).stream().map(StepTriggerRule.MatchCriterion::type).toList());
        assertEquals(3, TriggerPanel.missingCriteria(List.of(), template).size());
    }

    @Test void matchRulesEditInlineWithValidationApplyAndCancel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controllerWith(FlowisePerformanceTest.flow("inline"), 0);
            var panel = new TriggerPanel(controller);
            assertNull(find(panel, "triggerCriterionEditor"));
            panel.addCriterion();
            assertNotNull(find(panel, "triggerCriterionEditor"));
            var form = panel.criterionEditor;
            assertFalse(panel.applyCriterionEditor(), "a method rule needs a method");
            assertTrue(form.errorLabel.isVisible());
            assertTrue(controller.selectedStep().triggerRule().criteria().isEmpty(), "nothing saved while invalid");
            chip(form.methodChips, "POST").doClick();
            assertTrue(panel.applyCriterionEditor());
            assertNull(panel.criterionEditor);
            assertEquals("Method is POST", controller.selectedStep().triggerRule().criteria().getFirst().describe());

            var table = (JTable) find(panel, "triggerCriteria");
            table.setRowSelectionInterval(0, 0); // selecting a rule opens it
            assertNotNull(panel.criterionEditor);
            panel.criterionEditor.typeCombo.setSelectedIndex(2); // Path
            panel.criterionEditor.patternField.setText("^/admin");
            assertTrue(panel.applyCriterionEditor());
            assertEquals(List.of("Path ~ ^/admin"), controller.selectedStep().triggerRule().criteria().stream()
                    .map(StepTriggerRule.MatchCriterion::describe).toList(), "edited in place, not added");

            panel.addCriterion();
            panel.closeCriterionEditor();
            assertNull(find(panel, "triggerCriterionEditor"));
            assertEquals(1, controller.selectedStep().triggerRule().criteria().size());
        });
    }

    @Test void aTypedMatchRuleIsAskedAboutBeforeAnotherRuleOrStepShows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var base = FlowisePerformanceTest.flow("ask");
            var first = base.steps().getFirst();
            var flow = new FlowDefinition(base.id(), base.name(), "", true, List.of(first, StepListPanel.copyOf(first, "s2")),
                    base.rules(), base.aggregation(), base.triggerConfig());
            var controller = controllerWith(flow, 0);
            var panel = new TriggerPanel(controller);
            panel.addFromRequest();
            var table = (JTable) find(panel, "triggerCriteria");
            table.setRowSelectionInterval(2, 2);
            panel.criterionEditor.patternField.setText("^/typed");
            assertTrue(panel.hasUnsavedChanges());
            panel.leaveAsker = () -> RuleEditSession.Leave.KEEP;
            table.setRowSelectionInterval(0, 0);
            assertEquals("^/typed", panel.criterionEditor.patternField.getText());
            assertEquals(2, table.getSelectedRow());
            assertFalse(controller.maySelect(controller.activeFlow(), controller.activeFlow().steps().get(1)));
            panel.leaveAsker = () -> RuleEditSession.Leave.SAVE;
            table.setRowSelectionInterval(0, 0);
            assertEquals("Path ~ ^/typed", controller.selectedStep().triggerRule().criteria().get(2).describe());
            assertEquals(0, table.getSelectedRow());
            assertNotNull(panel.criterionEditor);
        });
    }

    @Test void aBadSessionOriginStaysTypedWithItsReason() throws Exception {
        var controller = new FlowWorkspaceController[1];
        var made = new TriggerPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            controller[0] = controllerWith(FlowisePerformanceTest.flow("origin"), 0);
            made[0] = new TriggerPanel(controller[0]);
            findCheckbox(made[0], "Use the session of the triggering request for the whole run").doClick();
            made[0].sessionOrigins.input().setText("ftp://files,");
        });
        SwingUtilities.invokeAndWait(() -> { // chips are committed on the next EDT turn
            var panel = made[0];
            assertFalse(panel.sessionOrigins.getValues().isEmpty());
            assertTrue(panel.originsProblem.isVisible());
            assertTrue(controller[0].selectedStep().triggerRule().sessionOrigins().isEmpty());
            assertTrue(panel.hasUnsavedChanges());
            panel.leaveAsker = () -> RuleEditSession.Leave.KEEP;
            assertFalse(controller[0].maySelect(null, null));
            panel.sessionOrigins.setValues(List.of("ftp://files", "https://good.test"));
            panel.sessionOrigins.input().setText("https://two.test,");
        });
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(2, controller[0].selectedStep().triggerRule().sessionOrigins().size(), "the good ones are in use");
            assertTrue(made[0].originsProblem.isVisible());
            made[0].leaveAsker = () -> RuleEditSession.Leave.DISCARD;
            assertTrue(controller[0].maySelect(null, null));
            assertFalse(made[0].hasUnsavedChanges());
        });
    }

    @Test void liveResponseAggregationIsPerTriggerAndDefaultsToTheRunRange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var base = FlowisePerformanceTest.flow("live");
            var first = base.steps().getFirst();
            var second = StepListPanel.copyOf(first, "s2").withName("Second");
            var third = StepListPanel.copyOf(first, "s3").withName("Third");
            var flow = new FlowDefinition(base.id(), base.name(), "", true, List.of(first, second, third), null, null, null);
            var controller = controllerWith(flow, 1);
            var panel = new TriggerPanel(controller);
            assertEquals(2, panel.aggSteps.getComponentCount(), "run range = steps 1–2");
            assertEquals("0 of 2 steps included", ((JLabel) find(panel, "aggregationStepCount")).getText());

            ((JCheckBox) find(panel, "triggerAggregationEnabled")).doClick();
            var agg = controller.selectedStep().triggerRule().aggregation();
            assertTrue(agg.enabled());
            assertEquals(List.of(first.id(), "s2"), agg.includedStepIds());
            assertEquals("2 of 2 steps included", ((JLabel) find(panel, "aggregationStepCount")).getText());

            ((JCheckBox) find(panel.aggSteps, "aggregationStep." + first.id())).doClick();
            assertEquals(List.of("s2"), controller.selectedStep().triggerRule().aggregation().includedStepIds());
            panel.aggMode.setSelected(AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS);
            assertEquals(AggregationPlan.Mode.APPEND_SELECTED_EXTRACTS, controller.selectedStep().triggerRule().aggregation().mode());
            assertTrue(panel.aggVars.isVisible() || panel.aggVars.getParent().isVisible());

            findCheckbox(panel, "Enable auto-trigger for this step").doClick(); // other trigger edits keep it
            assertEquals(List.of("s2"), controller.selectedStep().triggerRule().aggregation().includedStepIds());
            assertFalse(controller.activeFlow().steps().getFirst().triggerRule().aggregation().enabled(), "only this trigger");
            var saved = new FlowSerializer().deserialize(new FlowSerializer().serialize(controller.flows())).getFirst();
            assertEquals(controller.selectedStep().triggerRule().aggregation(), saved.steps().get(1).triggerRule().aggregation());
        });
    }

    @Test void wideAndNarrowLayoutsKeepTheMatchRulesListAndChipFieldsAtFullHeight() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controllerWith(FlowisePerformanceTest.flow("layout"), 0);
            var panel = new TriggerPanel(controller);
            var table = (JTable) find(panel, "triggerCriteria");
            for (int width : new int[]{640, 900}) {
                panel.layoutColumns(width >= TriggerPanel.TWO_COLUMNS_WIDTH);
                panel.setSize(width, 1400);
                layoutAll(panel);
                layoutAll(panel); // wrapped chip fields measure at their laid-out width (a revalidate in Burp)
                var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
                assertTrue(scroll.getHeight() >= table.getRowHeight() * 4, width + ": list height " + scroll.getHeight());
                assertTrue(panel.sessionOrigins.getHeight() >= panel.sessionOrigins.getPreferredSize().height - 1,
                        width + ": Where keeps its height " + panel.sessionOrigins.getHeight());
                assertTrue(panel.toolChips.getHeight() >= panel.toolChips.getPreferredSize().height - 1, width + ": tools");
            }
        });
    }

    private static void layoutAll(Component component) {
        if (component instanceof Container container) {
            container.doLayout();
            for (Component child : container.getComponents()) layoutAll(child);
        }
    }

    @Test void stopStepLabelsUseNamesAndPositionsNeverIds() {
        var base = FlowisePerformanceTest.flow("labels").steps().getFirst();
        var counts = Map.of("Login", 2L, "Profile", 1L);
        assertEquals("Login #1", TriggerPanel.stepLabel(base.withName("Login"), 0, counts));
        assertEquals("Login #3", TriggerPanel.stepLabel(base.withName("Login"), 2, counts));
        assertEquals("Profile", TriggerPanel.stepLabel(base.withName("Profile"), 1, counts));    }

    private static Component find(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            Component found = find(child, name); if (found != null) return found;
        }
        return null;
    }
    private static JCheckBox findCheckbox(Component root, String label) {
        if (root instanceof JCheckBox box && label.equals(box.getText())) return box;
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            JCheckBox found = findCheckbox(child, label); if (found != null) return found;
        }
        return null;
    }
    private static javax.swing.AbstractButton toolChip(TriggerPanel panel, String label) {
        return chip(panel.toolChips, label);
    }
    private static javax.swing.AbstractButton chip(dev.nquangit.corestra.ui.component.ChipField field, String label) {
        for (var c : field.getComponents())
            if (c instanceof javax.swing.AbstractButton b && label.equals(b.getText())) return b;
        throw new AssertionError("No chip " + label);
    }

    @Test void summaryDescribesStepsActorToolsAndRules() {
        var base = FlowisePerformanceTest.flow("sum");
        var first = base.steps().getFirst();
        var third = StepListPanel.copyOf(first, "s3");
        var rule = new StepTriggerRule(true, List.of("PROXY", "REPEATER"), List.of(
                new StepTriggerRule.MatchCriterion(StepTriggerRule.MatchCriterion.MatchType.METHOD, "", "^POST$"),
                new StepTriggerRule.MatchCriterion(StepTriggerRule.MatchCriterion.MatchType.PATH, "", "^/api/")),
                StepTriggerRule.ExecutionScope.FULL_FLOW, "", false, List.of(), null, StepTriggerRule.MatchMode.ALL);
        var second = StepListPanel.copyOf(first, "s2").withTriggerRule(rule);
        var flow = new FlowDefinition(base.id(), base.name(), "", true, List.of(first, second, third), null, null, null);
        assertEquals("Runs steps 1–3 as alice when Proxy/Repeater sends a request matching all 2 rules.",
                TriggerPanel.summary(flow, second, "alice"));
        var matched = new StepTriggerRule(true, List.of(), List.of(), StepTriggerRule.ExecutionScope.MATCHED_STEP, "", true,
                List.of(), null, StepTriggerRule.MatchMode.ANY);
        assertEquals("Runs steps 1–2 with the triggering request's session when any Burp tool sends any request.",
                TriggerPanel.summary(flow, second.withTriggerRule(matched), ""));
        assertTrue(TriggerPanel.summary(flow, first, "").startsWith("Off"));
    }
}
