package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
class StepTargetPanelTest {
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
        controller.setSelectedStep(controller.activeFlow().steps().getFirst());
    }

    @AfterEach void tearDown() { ObjectFactoryLocator.FACTORY = previous; }

    private FlowStep step(int index) { return controller.activeFlow().steps().get(index); }

    @Test void overrideCheckBoxCreatesThePrefilledRuleAndRemovesItAfterConfirming() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepTargetPanel panel = new StepTargetPanel(controller);
            assertFalse(panel.overrideBox.isSelected());
            assertNull(panel.form, "no form until the step overrides");

            panel.overrideBox.doClick();
            TargetRule own = step(0).targetRule();
            assertNotNull(own);
            assertTrue(own.enabled());
            assertEquals(step(0).requestTemplate().scheme() + "://" + step(0).requestTemplate().authority(), own.connectTo());
            assertTrue(panel.form.isVisible());
            assertEquals("Own rule", panel.source.getText());

            boolean[] asked = {false};
            panel.confirm = message -> { asked[0] = true; return false; };
            panel.overrideBox.doClick();
            assertTrue(asked[0]);
            assertNotNull(step(0).targetRule(), "cancel keeps the override");
            assertTrue(panel.overrideBox.isSelected());

            panel.confirm = message -> true;
            panel.overrideBox.doClick();
            assertNull(step(0).targetRule());
            assertFalse(panel.overrideBox.isSelected());
            assertEquals("Captured", panel.source.getText());
        });
    }

    @Test void validEditsSaveAndInvalidOnesDoNot() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepTargetPanel panel = new StepTargetPanel(controller);
            panel.overrideBox.doClick();
            panel.form.connectField.setText("https://prod.example");
            panel.form.connectField.postActionEvent(); // Enter
            assertEquals("https://prod.example", step(0).targetRule().connectTo());

            panel.form.nameField.setText(" ");
            assertFalse(panel.form.commit());
            assertEquals("Not saved: Name is required.", panel.form.stateLine.getText());
            assertFalse(step(0).targetRule().name().isBlank(), "the last saved rule stays");
        });
    }

    @Test void switchingStepsNeverSavesIntoTheOtherStep() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepTargetPanel panel = new StepTargetPanel(controller);
            panel.overrideBox.doClick();
            TargetRule first = step(0).targetRule();
            controller.setSelectedStep(step(1));
            controller.setSelectedStepTargetRule(first); // same rule id on both steps
            panel.form.connectField.setText("https://typed.example");
            controller.setSelectedStep(step(0));
            panel.form.commit();
            assertEquals("https://typed.example", step(1).targetRule().connectTo(), "saved where it was typed");
            assertEquals(first, step(0).targetRule(), "step 1 untouched");
        });
    }

    @Test void useFlowTargetCheckBoxSkipsEveryFlowTargetRuleForThisStepOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepTargetPanel panel = new StepTargetPanel(controller);
            assertFalse(panel.useFlowBox.isVisible(), "no flow target rules");
            TargetRule prod = new TargetRule("prod", "Prod", true, "*", "https://prod.test", false, null, "", null, "");
            controller.updateActiveFlowRules(controller.activeFlow().rules().withTargetRules(List.of(prod)));
            assertTrue(panel.useFlowBox.isVisible());
            assertTrue(panel.useFlowBox.isSelected());
            panel.useFlowBox.doClick();
            assertEquals(java.util.Set.of(step(0).id()), controller.activeFlow().rules().excludedSteps("prod"));
            assertEquals("Captured", panel.source.getText());
            assertFalse(panel.useFlowBox.isSelected());
            panel.useFlowBox.doClick();
            assertTrue(controller.activeFlow().rules().excludedSteps("prod").isEmpty());
            assertEquals("Flow rule", panel.source.getText());
        });
    }
}
