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
            assertTrue(visible(detail, "flowSettingsPanel"));
            controller.setSelectedStep(controller.activeFlow().steps().get(1));
            assertFalse(controller.flowSettingsSelected());
            assertFalse(visible(detail, "flowSettingsPanel"));
            controller.selectFlowSettings();
            controller.setActiveFlow(controller.activeFlow());
            assertFalse(controller.flowSettingsSelected(), "switching flow returns to the first step");

            controller.updateActiveFlowRules(new FlowRuleSet(List.of(), List.of(header("ua", "User-Agent", "A")), null, Map.of("k", "v")));
            assertEquals("2", ((JLabel) ((Container) row).getComponent(1)).getText(), "badge = enabled shared rules + defaults");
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
        assertTrue(RuleSummaryPanel.sharedRulesNote(withSettings, withSettings.steps().getFirst()).contains("ua (REQUEST_HEADER User-Agent)"));
        assertEquals("", RuleSummaryPanel.sharedRulesNote(withSettings, withSettings.steps().get(1)));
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

    private static boolean visible(Container cards, String name) {
        Component panel = find(cards, name);
        return panel != null && panel.isVisible();
    }
}
