package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ConditionActionPanelInlineEditorTest {

    private static final StepConditionActionRule RETRY = new StepConditionActionRule("r1", "Retry on 429", true,
            ConditionMatchPolicy.ALL, List.of(ConditionActionEditorTest.status(StepConditionOperator.EQUALS, "429")), List.of());

    private final FlowWorkspaceController controller = new FlowWorkspaceController(RuleSummaryPanelTest.repository());
    private final AtomicInteger asked = new AtomicInteger();
    private ConditionActionPanel panel;

    @Test void addOpensThePageAndSaveWritesTheRuleToTheStep() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.addRule();
            var page = panel.editorPage();
            assertNotNull(page);
            assertNull(page.ruleId);
            assertFalse(panel.hasUnsavedChanges());
            page.nameField().setText("Back off");
            page.addAction();
            page.actionCards().getFirst().type.setSelectedItem(StepActionType.SLEEP);
            assertTrue(panel.hasUnsavedChanges());
            panel.saveEditor();
            assertNull(panel.editorPage());
            assertFalse(panel.hasUnsavedChanges());
            var rules = rules();
            assertEquals(List.of("Retry on 429", "Back off"), rules.stream().map(StepConditionActionRule::name).toList());
            assertEquals(StepActionType.SLEEP, rules.get(1).actions().getFirst().type());
        });
        assertEquals(0, asked.get());
    }

    @Test void editReplacesTheRuleFoundAgainById() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            editFirst();
            panel.editorPage().nameField().setText("Renamed");
            // Meanwhile another rule is put in front: the edited rule is found by id, not position.
            var other = new StepConditionActionRule("r0", "Other", true, ConditionMatchPolicy.ALL, List.of(), List.of());
            controller.updateFlow(withRules(List.of(other, RETRY)));
            panel.saveEditor();
            assertEquals(List.of("Other", "Renamed"), rules().stream().map(StepConditionActionRule::name).toList());
        });
    }

    @Test void aRuleDeletedWhileEditingIsSavedAsNew() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            editFirst();
            panel.editorPage().nameField().setText("Kept");
            controller.updateFlow(withRules(List.of()));
            panel.saveEditor();
            assertEquals(List.of("Kept"), rules().stream().map(StepConditionActionRule::name).toList());
        });
    }

    @Test void cancelWithoutChangesLeavesAtOnceAndChangesAsk() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            editFirst();
            assertTrue(panel.confirmLeaveEditor());
            assertNull(panel.editorPage());
            assertEquals(0, asked.get());

            editFirst();
            panel.editorPage().nameField().setText("Changed");
            assertTrue(((UnsavedChanges) panel).hasUnsavedChanges());
            assertFalse(panel.confirmLeaveEditor(), "Keep editing");
            assertNotNull(panel.editorPage());
            panel.setLeaveAsker(() -> RuleEditSession.Leave.DISCARD);
            assertTrue(panel.confirmLeaveEditor());
            assertNull(panel.editorPage());
            assertEquals(List.of(RETRY), rules(), "discard saves nothing");
        });
        assertEquals(1, asked.get());
    }

    @Test void anotherStepAsksFirstAndKeepEditingRefusesTheChange() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        FlowStep other = new FlowStep("t", "Other", true, "", RuleSummaryPanelTest.step(List.of(), List.of()).requestTemplate(),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition flow = controller.activeFlow();
            controller.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                    List.of(flow.steps().getFirst(), other), flow.rules(), flow.aggregation(), flow.triggerConfig()));
            editFirst();
            panel.editorPage().nameField().setText("Changed");
            assertFalse(controller.setSelectedStep(other));
            assertEquals("s", controller.selectedStep().id());
            panel.setLeaveAsker(() -> RuleEditSession.Leave.SAVE);
            assertTrue(controller.setSelectedStep(other));
            assertEquals("t", controller.selectedStep().id());
            assertEquals("Changed", controller.activeFlow().steps().getFirst().conditionActionRules().getFirst().name());
            assertTrue(controller.activeFlow().steps().get(1).conditionActionRules().isEmpty(), "never written to the other step");
        });
        assertEquals(1, asked.get());
    }

    private static final StepConditionActionRule STOP_ON_401 = new StepConditionActionRule("shared-401", "Stop on 401", true,
            ConditionMatchPolicy.ALL, List.of(ConditionActionEditorTest.status(StepConditionOperator.EQUALS, "401")), List.of());

    @Test void aStepListsFlowSettingsRulesAfterItsOwnAndItsCheckBoxSkipsThemThere() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            controller.updateActiveFlowRules(controller.activeFlow().rules().withSharedConditionActionRules(List.of(STOP_ON_401)));
            assertEquals(2, ConditionActionPanel.count(controller.activeFlow(), controller.selectedStep()));
            panel.selectRow(2); // own rule, "⚙ From flow settings" header, shared rule
            panel.toggleRule();
            assertEquals(java.util.Set.of("s"), controller.activeFlow().rules().excludedSteps("shared-401"));
            assertTrue(controller.activeFlow().rules().sharedConditionActionRules().getFirst().enabled(), "still on for the flow");
            assertEquals(1, ConditionActionPanel.count(controller.activeFlow(), controller.selectedStep()));
            panel.selectRow(2);
            panel.toggleRule();
            assertTrue(controller.activeFlow().rules().excludedSteps("shared-401").isEmpty());
            panel.selectRow(1);
            panel.toggleRule(); // the header does nothing
            assertEquals(List.of(RETRY), rules());
        });
    }

    @Test void theFlowSettingsPageEditsTheSharedRules() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            StepConditionActionRule[] excluded = {null};
            ConditionActionPanel shared = ConditionActionPanel.forFlowSettings(controller, rule -> excluded[0] = rule);
            shared.addRule();
            shared.editorPage().nameField().setText("Stop");
            shared.editorPage().addAction();
            shared.saveEditor();
            assertEquals(List.of("Stop"), controller.activeFlow().rules().sharedConditionActionRules().stream()
                    .map(StepConditionActionRule::name).toList());
            assertEquals(List.of(RETRY), rules(), "the step keeps its own rules");
            shared.setAllEnabled(false);
            assertFalse(controller.activeFlow().rules().sharedConditionActionRules().getFirst().enabled());
            shared.selectRow(0);
            shared.toggleRule();
            assertTrue(controller.activeFlow().rules().sharedConditionActionRules().getFirst().enabled());
            shared.clearAllRules();
            assertTrue(controller.activeFlow().rules().sharedConditionActionRules().isEmpty());
        });
    }

    @Test void aHalfTypedNumberCountsAsUnsavedAndIsSavedOrExplained() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            editFirst();
            panel.editorPage().addAction();
            panel.editorPage().actionCards().getFirst().type.setSelectedItem(StepActionType.SLEEP);
            panel.saveEditor();
            editFirst();
            assertFalse(panel.hasUnsavedChanges());
            var card = panel.editorPage().actionCards().getFirst();
            typed(card.seconds).setText("9999");
            assertTrue(panel.hasUnsavedChanges(), "typed, not taken as the value yet");
            panel.saveEditor();
            assertNotNull(panel.editorPage());
            assertEquals("Sleep seconds must be a whole number between 0 and 300", panel.editorPage().errorText());
            assertEquals("9999", typed(card.seconds).getText(), "nothing typed is lost");
            typed(card.seconds).setText("25");
            assertTrue(panel.saveChanges(), "Ctrl+S of the drawer saves too");
            assertEquals("25", rules().getFirst().actions().getFirst().parameters().get("seconds"));
        });
    }

    private static javax.swing.JFormattedTextField typed(javax.swing.JSpinner spinner) {
        return ((javax.swing.JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
    }

    private void editFirst() {
        panel.selectRow(0);
        panel.editRule();
        assertNotNull(panel.editorPage());
    }

    private void setUp(RuleEditSession.Leave answer) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel = new ConditionActionPanel(controller);
            panel.setLeaveAsker(() -> {
                asked.incrementAndGet();
                return answer;
            });
            FlowDefinition flow = new FlowDefinition("f", "Flow", "", true,
                    List.of(RuleSummaryPanelTest.step(List.of(), List.of()).withConditionActionRules(List.of(RETRY))), null, null, null);
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
        });
    }

    private FlowDefinition withRules(List<StepConditionActionRule> rules) {
        FlowDefinition flow = controller.activeFlow();
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                List.of(flow.steps().getFirst().withConditionActionRules(rules)), flow.rules(), flow.aggregation(), flow.triggerConfig());
    }

    private List<StepConditionActionRule> rules() {
        return controller.activeFlow().steps().getFirst().conditionActionRules();
    }
}
