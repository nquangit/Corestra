package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepAction;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.ui.component.OverlayHost;
import dev.nquangit.corestra.ui.component.ViewRail;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Target, If/Then and Trigger are rail views of the Flowise tab; badges count per step; aggregation lists every step. */
@ResourceLock("MontoyaObjectFactory")
class FlowiseRailViewsTest {
    private MontoyaObjectFactory previous;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (p, m, a) -> FlowisePerformanceTest.value(m));
    }

    @AfterEach void tearDown() {
        ObjectFactoryLocator.FACTORY = previous;
    }

    private static FlowWorkspaceController controller() {
        return new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(), new FlowSerializer(),
                new PersistenceMigrationService()));
    }

    private static FlowDefinition withSteps(FlowDefinition flow, List<FlowStep> steps) {
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), true, steps, flow.rules(), flow.aggregation(),
                flow.triggerConfig());
    }

    @Test void viewsAreOnTheRailForTheFlowiseTabOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            var flowise = new FlowisePanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()));
            var other = new JPanel();
            var root = new JTabbedPane();
            root.addTab("Flowise", flowise);
            root.addTab("Other", other);
            var host = new OverlayHost(root);
            host.setTabs(root);
            host.setSize(1200, 700);
            host.doLayout();
            var rail = new ViewRail(host, root);
            rail.setSize(ViewRail.WIDTH, 500);
            flowise.setViewRail(rail);

            FlowDefinition flow = FlowisePerformanceTest.flow("rail-" + System.nanoTime()); // the test store is shared
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            assertEquals(List.of("rail.Target", "rail.If/Then", "rail.Trigger"), visible(rail));
            assertTrue(rail.show("Target") instanceof StepTargetPanel);
            assertTrue(rail.show("If/Then") instanceof ConditionActionPanel);
            assertTrue(rail.show("Trigger") instanceof TriggerTab);
            root.setSelectedComponent(other);
            assertEquals(List.of(), visible(rail));
        });
    }

    private static List<String> visible(ViewRail rail) {
        rail.doLayout();
        List<String> names = new ArrayList<>();
        for (Component item : rail.getComponents()) if (item.isVisible()) names.add(item.getName());
        return names;
    }

    @Test void countsFollowTheStep() {
        FlowDefinition base = FlowisePerformanceTest.flow("A");
        FlowStep plain = base.steps().getFirst();
        var action = new StepAction("a", "Stop", true, StepActionType.BREAK_FLOW, Map.of());
        FlowStep busy = plain.withConditionActionRules(List.of(
                        new StepConditionActionRule("c1", "On", true, ConditionMatchPolicy.ALL, List.of(), List.of(action)),
                        new StepConditionActionRule("c2", "Off", false, ConditionMatchPolicy.ALL, List.of(), List.of(action))))
                .withTriggerRule(new StepTriggerRule(true, List.of("PROXY"), List.of()))
                .withTargetRule(new TargetRule("t", "Own", true, "", "https://other.test", false, null, "", null, ""));
        assertEquals(0, StepTargetPanel.count(base, plain));
        assertEquals(1, StepTargetPanel.count(base, busy));
        assertEquals(1, ConditionActionPanel.count(busy));
        assertEquals(0, ConditionActionPanel.count(plain));
        assertEquals(0, ConditionActionPanel.count(null));
        assertEquals(1, TriggerTab.count(busy));
        assertEquals(0, TriggerTab.count(plain));

        // A flow target rule that matches the step counts too; a disabled one does not.
        var flowRule = new TargetRule("f", "Flow", true, "*", "https://other.test", false, null, "", null, "");
        FlowDefinition withFlowTarget = new FlowDefinition(base.id(), base.name(), "", true, base.steps(),
                base.rules().withTargetRules(List.of(flowRule)), base.aggregation(), base.triggerConfig());
        assertEquals(1, StepTargetPanel.count(withFlowTarget, plain));
        FlowDefinition disabled = new FlowDefinition(base.id(), base.name(), "", true, base.steps(),
                base.rules().withTargetRules(List.of(flowRule.withEnabled(false))), base.aggregation(), base.triggerConfig());
        assertEquals(0, StepTargetPanel.count(disabled, plain));
    }

    @Test void flowAggregationListsEveryStepAndTogglesIncludeInAggregation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            FlowDefinition base = FlowisePerformanceTest.flow("agg-" + System.nanoTime()); // the test store is shared
            FlowStep first = base.steps().getFirst();
            FlowStep second = new FlowStep("step-B", "Second", true, "", first.requestTemplate(), List.of(), List.of(), List.of(),
                    FlowStep.StepErrorStrategy.FAIL_FLOW);
            FlowDefinition flow = withSteps(base, List.of(first, second));
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(second);
            var flowPart = new AggregationPanel(controller, AggregationPanel.Part.FLOW);
            assertEquals("0 of 2 steps included", ((JLabel) named(flowPart, "aggregationStepCount")).getText());
            var box = (JCheckBox) named(flowPart.stepList, "aggregationStep.step-B");
            assertNotNull(box);
            assertEquals("2 · GET · Second", box.getText());

            box.doClick();
            assertTrue(controller.activeFlow().steps().get(1).includeInAggregation());
            assertFalse(controller.activeFlow().steps().get(0).includeInAggregation());
            assertEquals("1 of 2 steps included", ((JLabel) named(flowPart, "aggregationStepCount")).getText());
            assertTrue(((JCheckBox) named(flowPart.stepList, "aggregationStep.step-B")).isSelected());
        });
    }

    @Test void triggerViewShowsTheFormAtOnceWithSummaryAndWarnings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            FlowDefinition base = FlowisePerformanceTest.flow("tab-" + System.nanoTime()); // the test store is shared
            FlowStep step = base.steps().getFirst().withTriggerRule(new StepTriggerRule(true, List.of("PROXY"), List.of()));
            FlowDefinition flow = withSteps(base, List.of(step));
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(step);
            var tab = new TriggerTab(controller, null);
            assertNotNull(named(tab, "triggerCriteria"), "the form is shown directly");
            org.junit.jupiter.api.Assertions.assertNull(findButton(tab, "Edit…"));
            assertEquals(TriggerPanel.summary(flow, step, ""), tab.summary.getText());
            assertFalse(named(tab.form, "triggerSummary").isVisible(), "the header carries the summary");
            assertTrue(tab.problems.isVisible());
            assertEquals("Matches every request from the selected tools",
                    ((dev.nquangit.corestra.ui.component.StatusPill) tab.problems.getComponent(0)).getText());
        });
    }

    private static javax.swing.JButton findButton(Component root, String text) {
        if (root instanceof javax.swing.JButton button && text.equals(button.getText())) return button;
        if (root instanceof Container c) for (Component child : c.getComponents()) {
            javax.swing.JButton found = findButton(child, text);
            if (found != null) return found;
        }
        return null;
    }

    @Test void triggerEditorUsesTwoColumnsWhenWide() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new TriggerPanel(controller());
            assertFalse(panel.twoColumns());
            panel.layoutColumns(true);
            assertTrue(panel.twoColumns());
            assertNotNull(named(panel, "triggerCriteria"));
            assertNotNull(named(panel, "triggerTools"));
            panel.layoutColumns(false);
            assertFalse(panel.twoColumns());
            assertNotNull(named(panel, "triggerCriteria"));
        });
    }

    private static Component named(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container c) for (Component child : c.getComponents()) {
            Component found = named(child, name);
            if (found != null) return found;
        }
        return null;
    }

    private static JCheckBox firstCheckBox(Component root) {
        if (root instanceof JCheckBox box) return box;
        if (root instanceof Container c) for (Component child : c.getComponents()) {
            JCheckBox found = firstCheckBox(child);
            if (found != null) return found;
        }
        return null;
    }
}
