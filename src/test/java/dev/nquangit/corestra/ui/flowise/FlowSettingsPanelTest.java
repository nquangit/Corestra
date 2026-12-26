package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.RuleClipboard;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.nquangit.corestra.flow.FlowSettingsFixtures.header;
import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
class FlowSettingsPanelTest {
    private MontoyaObjectFactory previous;
    private FlowWorkspaceController controller;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (proxy, method, args) -> FlowisePerformanceTest.value(method));
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
        FlowDefinition base = FlowisePerformanceTest.flow("A");
        FlowStep second = StepListPanel.copyOf(base.steps().getFirst(), "step-2").withName("Second");
        controller.addFlow(new FlowDefinition(base.id(), base.name(), base.description(), base.enabled(),
                List.of(base.steps().getFirst(), second), base.rules(), base.aggregation(), base.triggerConfig()));
        controller.setActiveFlow(controller.flows().getFirst());
    }

    @AfterEach void tearDown() { ObjectFactoryLocator.FACTORY = previous; }

    private FlowRuleSet rules() { return controller.activeFlow().rules(); }

    @Test void anOpenVariableCellIsSavedToItsOwnFlowBeforeAnotherShows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(FlowisePerformanceTest.flow("B"));
            FlowDefinition b = controller.flows().getLast();
            controller.updateFlow(withVariables(b, Map.of("ownOfB", "keep me")));
            controller.updateActiveFlowRules(rules().withDefaultVariables(Map.of("onlyInA", "1")));
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            panel.variablesTable.editCellAt(0, 1);
            ((javax.swing.JTextField) panel.variablesTable.getEditorComponent()).setText("1z");

            assertTrue(controller.setActiveFlow(controller.flows().getLast()));

            assertEquals(Map.of("onlyInA", "1z"), controller.flows().getFirst().rules().defaultVariables());
            assertEquals(Map.of("ownOfB", "keep me"), controller.flows().getLast().rules().defaultVariables());
            assertEquals("ownOfB", panel.variablesModel.getValueAt(0, 0));
        });
    }

    @Test void rowsWithARepeatedKeyAreAskedAboutAndClearAllDropsThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(FlowisePerformanceTest.flow("B"));
            controller.updateActiveFlowRules(rules().withDefaultVariables(new java.util.LinkedHashMap<>(Map.of("a", "1", "b", "2"))));
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            panel.variablesModel.setValueAt("a", 1, 0);
            panel.variablesModel.setValueAt("a", 0, 0);
            var asked = new int[1];
            panel.variablesAsker = () -> { asked[0]++; return RuleEditSession.Leave.KEEP; };
            assertFalse(controller.setActiveFlow(controller.flows().getLast()));
            assertEquals(1, asked[0]);

            panel.clearVariables();
            assertEquals(Map.of(), rules().defaultVariables());
            assertEquals(0, panel.variablesModel.getRowCount());
            assertTrue(controller.setActiveFlow(controller.flows().getLast()));
            assertEquals(1, asked[0], "nothing typed is left");
        });
    }

    private static FlowDefinition withVariables(FlowDefinition flow, Map<String, String> variables) {
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), flow.steps(),
                flow.rules().withDefaultVariables(variables), flow.aggregation(), flow.triggerConfig());
    }

    @Test void pinnedRowSelectsSettingsWithoutChangingStepRowsAndSwapsTheDetail() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepListPanel list = new StepListPanel(controller);
            JPanel detail = FlowSettingsPanel.withStepDetail(controller, new JLabel("step detail"), new FlowSettingsPanel(controller, null));
            Component row = find(list, "flowSettingsRow");
            assertNotNull(row);
            assertTrue(row.isVisible());

            controller.selectFlowSettings();

            assertTrue(controller.flowSettingsSelected());
            assertNull(controller.selectedStep());
            assertTrue(controller.flowSettingsShown(), "the overlay is requested");
            assertEquals(1, detail.getComponentCount(), "the step detail stays in place; settings open as an overlay");
            controller.setSelectedStep(controller.activeFlow().steps().get(1));
            assertFalse(controller.flowSettingsSelected());
            assertFalse(controller.flowSettingsShown());
            FlowStep kept = controller.selectedStep();
            controller.showFlowSettings(true);
            assertTrue(controller.flowSettingsShown());
            assertEquals(kept, controller.selectedStep(), "opening the overlay keeps the step detail behind it");
            controller.showFlowSettings(false);
            controller.selectFlowSettings();
            controller.setActiveFlow(controller.activeFlow());
            assertFalse(controller.flowSettingsSelected(), "switching flow returns to the first step");

            controller.updateActiveFlowRules(new FlowRuleSet(List.of(), List.of(header("ua", "User-Agent", "A")), null, Map.of("k", "v")));
            assertEquals("2", ((JLabel) ((Container) row).getComponent(1)).getText(), "badge = enabled shared rules + defaults");
        });
    }

    @Test void showingFlowSettingsAgainAsksForAReveal() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int[] notified = {0};
            controller.addFlowChangeListener(() -> notified[0]++);
            controller.showFlowSettings(true);
            int reveals = controller.flowSettingsReveals();
            int calls = notified[0];
            controller.showFlowSettings(true); // already shown (maybe stashed by a click outside): listeners must hear it
            assertEquals(reveals + 1, controller.flowSettingsReveals());
            assertTrue(notified[0] > calls);
            controller.showFlowSettings(false);
            int after = notified[0];
            controller.showFlowSettings(false);
            assertEquals(after, notified[0], "closing twice is a no-op");
        });
    }

    @Test void pastesTogglesExcludesAndRemovesSharedRules() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.selectFlowSettings();
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            panel.transfer.clipboardReader = () -> RuleClipboard.write(List.of(), List.of(header("ua", "User-Agent", "App")));
            panel.transfer.pasteToSettings(panel, false);
            assertEquals(List.of("ua"), rules().sharedInjectRules().stream().map(InjectRule::name).toList());
            String id = rules().sharedInjectRules().getFirst().id();

            panel.injectModel.setValueAt(false, 0, 0);
            assertFalse(rules().sharedInjectRules().getFirst().enabled());

            controller.updateActiveFlowRules(rules().withExcludedSteps(id, List.of("step-2")));
            assertTrue(panel.injectModel.getValueAt(0, 5).toString().contains("2. "), panel.injectModel.getValueAt(0, 5).toString());

            panel.injectTable.setRowSelectionInterval(0, 0);
            panel.remove(false);
            assertTrue(rules().sharedInjectRules().isEmpty());
            assertTrue(rules().excludedSteps().isEmpty(), "exclusions of removed rules are dropped");
        });
    }

    @Test void excludeFormReturnsUncheckedSteps() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition flow = controller.activeFlow();
            var form = new FlowSettingsPanel.ExcludeForm(flow, "UA", Set.of("step-2"));
            assertTrue(form.boxes.get(flow.steps().getFirst().id()).isSelected());
            assertFalse(form.boxes.get("step-2").isSelected());
            form.boxes.get(flow.steps().getFirst().id()).setSelected(false);
            assertEquals(List.of(flow.steps().getFirst().id(), "step-2"), form.excluded());
        });
    }

    @Test void excludeStepsOpensInlineAndSavesEachToggle() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.updateActiveFlowRules(rules().withSharedRules(List.of(), List.of(header("ua", "User-Agent", "A"))));
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            String id = rules().sharedInjectRules().getFirst().id();
            panel.injectTable.setRowSelectionInterval(0, 0);
            panel.excludeSteps(false);
            assertTrue(panel.sharedExclude.isOpen());
            panel.sharedExclude.form.boxes.get("step-2").doClick();
            assertEquals(Set.of("step-2"), rules().excludedSteps(id));
            assertTrue(panel.sharedExclude.isOpen(), "stays open while the rule exists");
            panel.injectTable.setRowSelectionInterval(0, 0);
            panel.remove(false);
            assertFalse(panel.sharedExclude.isOpen(), "closes when its rule is removed");
        });
    }

    @Test void targetPageAddsARuleAndEditsItInlineSavingOnlyValidRules() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            panel.addTarget();
            assertEquals(1, rules().targetRules().size());
            assertEquals(0, panel.targetTable.getSelectedRow(), "the new rule is selected");
            TargetRuleForm form = panel.targetForm;
            assertNotNull(form);
            assertEquals(rules().targetRules().getFirst().id(), form.ruleValue().id());

            form.connectField.setText("https://prod.example");
            assertTrue(form.commit());
            assertEquals("https://prod.example", rules().targetRules().getFirst().connectTo());

            form.matchField.setText("(");
            form.matchMode.setSelectedItem("Regex");
            assertFalse(form.commit());
            assertEquals("*", rules().targetRules().getFirst().match(), "nothing saved while invalid");
            assertTrue(form.stateLine.getText().startsWith("Not saved: invalid match regex"), form.stateLine.getText());

            form.leaveAsker = problem -> RuleEditSession.Leave.KEEP;
            panel.addTarget();
            assertEquals(1, rules().targetRules().size(), "the invalid edit stays open");
            form.leaveAsker = problem -> RuleEditSession.Leave.DISCARD;
            panel.addTarget();
            assertEquals(List.of("Target", "Target 2"), rules().targetRules().stream().map(dev.nquangit.corestra.flow.TargetRule::name).toList());
            assertEquals(1, panel.targetTable.getSelectedRow());
            assertEquals(rules().targetRules().get(1).id(), form.ruleValue().id(), "the form follows the selection");
        });
    }

    @Test void defaultVariablesSaveFromTableEditsKeepingOrderAndDroppingBlankKeys() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.selectFlowSettings();
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            panel.variablesModel.addRow(new Object[]{"zeta", "1"});
            panel.variablesModel.addRow(new Object[]{"alpha", "2"});
            panel.variablesModel.addRow(new Object[]{" ", "ignored"});
            assertEquals(List.of("zeta", "alpha"), List.copyOf(rules().defaultVariables().keySet()));
            panel.variablesModel.setValueAt("3", 1, 1);
            assertEquals("3", rules().defaultVariables().get("alpha"));
        });
    }

    @Test void stepRulesTabListsSharedRulesThatApply() {
        FlowDefinition flow = controller.activeFlow();
        FlowDefinition withSettings = new FlowDefinition(flow.id(), flow.name(), "", true, flow.steps(),
                new FlowRuleSet(List.of(), List.of(header("ua", "User-Agent", "A")), Map.of("ua", List.of("step-2")), null), null, null);
        var first = RuleSummaryPanel.sharedRules(withSettings, withSettings.steps().getFirst());
        assertEquals(List.of("ua"), first.inject().stream().map(row -> row.rule().name()).toList());
        assertTrue(first.inject().getFirst().applies());
        assertFalse(first.inject().getFirst().overridden(), "applies, not overridden");
        var skipped = RuleSummaryPanel.sharedRules(withSettings, withSettings.steps().get(1)).inject().getFirst();
        assertFalse(skipped.applies(), "excluded step still lists the rule, unticked");
        assertFalse(skipped.overridden());
        var own = withSettings.steps().getFirst().withInjectRules(List.of(header("own", "User-Agent", "B")));
        assertTrue(RuleSummaryPanel.sharedRules(withSettings, own).inject().getFirst().overridden(), "a step rule on the same header overrides it");
    }

    @Test void stepRulesCheckBoxAppliesOrSkipsASharedRuleForThatStepOnly() {
        controller.updateActiveFlowRules(rules().withSharedRules(List.of(), List.of(header("ua", "User-Agent", "A"))));
        FlowStep first = controller.activeFlow().steps().getFirst();
        var skipped = RuleSummaryPanel.withApplies(rules(), "ua", first.id(), false);
        assertEquals(Set.of(first.id()), skipped.excludedSteps("ua"));
        assertEquals(Set.of(), RuleSummaryPanel.withApplies(skipped, "ua", first.id(), true).excludedSteps("ua"));
        assertEquals(Set.of(first.id()), RuleSummaryPanel.withApplies(skipped, "ua", first.id(), false).excludedSteps("ua"), "idempotent");
    }

    private static Component find(Container root, String name) {
        for (Component child : root.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container container) {
                Component found = find(container, name);
                if (found != null) return found;
            }
        }
        return null;
    }


    @Test void flowPageSavesEnableAndSessionPrerequisiteSwitchesAndListsTheOverlayPages() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            panel.showFlowSwitches();
            assertEquals(List.of("Shared rules", "If/Then", "Default variables", "Target", "Flow"),
                    panel.drawerSections().stream().map(dev.nquangit.corestra.ui.component.Drawer.Section::name).toList());
            assertTrue(panel.flowEnabledBox.isSelected());
            panel.flowEnabledBox.doClick();
            assertFalse(controller.activeFlow().enabled());
            panel.sessionHandlingBox.doClick();
            assertTrue(controller.activeFlow().triggerConfig().sessionHandlingIntegrationEnabled());
            assertFalse(controller.activeFlow().enabled(), "each switch keeps the other");
        });
    }
}
