package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.ui.component.UndoSlot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.JTable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemovalUndoTest {
    private final UndoSlot slot = new UndoSlot();
    private final JPanel anchor = new JPanel();
    private FlowWorkspaceController controller;

    @BeforeEach void setUp() {
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
        FlowStep base = FlowisePerformanceTest.flow("A").steps().getFirst();
        List<FlowStep> steps = new ArrayList<>();
        for (String id : List.of("a", "b", "c")) steps.add(StepListPanel.copyOf(base, id).withName(id)
                .withInjectRules(List.of(rule(id + 1), rule(id + 2), rule(id + 3))));
        FlowRuleSet rules = new FlowRuleSet(List.of(), List.of(rule("s1"), rule("s2")), Map.of("s1", List.of("b"), "t1", List.of("c")),
                Map.of("host", "x"), List.of(new TargetRule("t1", "Prod", true, "*", "https://prod.test", false, null, "", null, "")));
        controller.addFlow(new FlowDefinition("A", "A", "", true, steps, rules,
                new AggregationPlan(true, AggregationPlan.Mode.values()[0], "c", List.of(), false), null));
        controller.setActiveFlow(controller.flows().getFirst());
    }

    @Test void aStepComesBackAtItsPlaceNextToWhatChangedMeanwhile() {
        remove(flow -> with(flow, flow.steps().stream().filter(step -> !step.id().equals("b")).toList(), flow.rules()));
        step("a", step -> step.withName("renamed"));
        slot.run();
        assertEquals(List.of("renamed", "b", "c"), controller.activeFlow().steps().stream().map(FlowStep::name).toList());
        assertFalse(slot.available());
    }

    @Test void theAggregationThatEndedWithItsStepComesBackWithIt() {
        remove(flow -> new FlowDefinition(flow.id(), flow.name(), "", true, flow.steps().subList(0, 2), flow.rules(), AggregationPlan.disabled(), flow.triggerConfig()));
        slot.run();
        assertTrue(controller.activeFlow().aggregation().enabled());
        assertEquals("c", controller.activeFlow().aggregation().finalStepId());
    }

    @Test void severalRulesComeBackInOrderAndNothingIsOverwritten() {
        remove(flow -> with(flow, map(flow, "a", step -> step.withInjectRules(List.of())), flow.rules()));
        step("a", step -> step.withInjectRules(List.of(rule("a2", false), rule("new"))));
        slot.run();
        List<InjectRule> now = controller.activeFlow().steps().getFirst().injectRules();
        assertEquals(List.of("a1", "a2", "a3", "new"), now.stream().map(InjectRule::id).toList());
        assertFalse(now.get(1).enabled(), "the rule that is there again keeps what it says now");
    }

    @Test void sharedRulesComeBackWithTheStepsTheySkip() {
        remove(flow -> with(flow, flow.steps(), flow.rules().withSharedRules(List.of(), List.of()).withTargetRules(List.of())));
        assertTrue(controller.activeFlow().rules().excludedSteps().isEmpty());
        slot.run();
        FlowRuleSet rules = controller.activeFlow().rules();
        assertEquals(List.of("s1", "s2"), rules.sharedInjectRules().stream().map(InjectRule::id).toList());
        assertEquals(1, rules.targetRules().size());
        assertEquals(Map.of("s1", List.of("b"), "t1", List.of("c")), rules.excludedSteps());
        assertEquals(Map.of("host", "x"), rules.defaultVariables());
    }

    @Test void oneOfTwoEqualMatchRulesComesBack() {
        var host = new MatchCriterion(MatchCriterion.MatchType.HOST, "", "x");
        step("a", step -> step.withTriggerRule(step.triggerRule().withCriteria(List.of(host, host))));
        remove(flow -> with(flow, map(flow, "a", step -> step.withTriggerRule(step.triggerRule().withCriteria(List.of(host)))), flow.rules()));
        slot.run();
        assertEquals(List.of(host, host), controller.activeFlow().steps().getFirst().triggerRule().criteria());
    }

    @Test void aFlowOrStepThatIsGoneIsLeftAlone() {
        remove(flow -> with(flow, map(flow, "a", step -> step.withInjectRules(List.of())), flow.rules()));
        FlowDefinition flow = controller.activeFlow();
        controller.updateFlow(with(flow, flow.steps().subList(1, 3), flow.rules()));
        FlowDefinition now = controller.activeFlow();
        slot.run();
        assertEquals(now, controller.activeFlow());

        remove(f -> with(f, f.steps().subList(1, 2), f.rules()));
        controller.removeFlow(controller.activeFlow());
        slot.run();
        assertTrue(controller.flows().isEmpty());
        assertFalse(slot.available());
    }

    @Test void aRefusedSaveKeepsTheUndo() {
        remove(flow -> with(flow, flow.steps().subList(2, 3), flow.rules()));
        FlowisePerformanceTest.storeFull = true;
        try {
            assertThrows(IllegalStateException.class, slot::run);
        } finally {
            FlowisePerformanceTest.storeFull = false;
        }
        assertTrue(slot.available());
        slot.run();
        assertEquals(3, controller.activeFlow().steps().size());
    }

    @Test void deletingRulesInTheTablesAsksNothingAndCtrlZPutsThemBack() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            controller.setSelectedStep(controller.activeFlow().steps().getFirst());
            FlowDefinition full = controller.activeFlow();
            RuleSummaryPanel rules = new RuleSummaryPanel(controller);
            JTable inject = table(rules, "a1");
            inject.setRowSelectionInterval(0, 1);
            press(inject, "DELETE");
            assertEquals(1, controller.selectedStep().injectRules().size());
            press(inject, "ctrl Z");
            assertEquals(full, controller.activeFlow());
            rules.clearAllInjectRules();
            assertTrue(controller.selectedStep().injectRules().isEmpty());
            press(inject, "ctrl Z");
            assertEquals(full, controller.activeFlow());
            inject.setRowSelectionInterval(inject.getRowCount() - 1, inject.getRowCount() - 1); // a Flow settings row
            press(inject, "DELETE");
            press(inject, "ctrl Z");
            assertEquals(full, controller.activeFlow());

            FlowSettingsPanel settings = new FlowSettingsPanel(controller, null);
            settings.injectTable.selectAll();
            settings.remove(false);
            assertTrue(controller.activeFlow().rules().sharedInjectRules().isEmpty());
            press(settings.injectTable, "ctrl Z");
            assertEquals(full, controller.activeFlow());
        });
    }

    private static JTable table(java.awt.Container root, String ruleName) {
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof JTable table) {
                if (table.getRowCount() > 0 && table.getValueAt(0, 0) instanceof RuleRowRenderer.Row row && row.rule() instanceof InjectRule rule && rule.id().equals(ruleName)) return table;
            } else if (child instanceof java.awt.Container inner && table(inner, ruleName) instanceof JTable found) return found;
        }
        return null;
    }

    private static void press(JTable table, String key) {
        var action = table.getActionForKeyStroke(javax.swing.KeyStroke.getKeyStroke(key));
        action.actionPerformed(new java.awt.event.ActionEvent(table, 0, key));
    }

    private void remove(UnaryOperator<FlowDefinition> change) {
        FlowDefinition before = controller.activeFlow();
        controller.updateFlow(change.apply(before));
        RemovalUndo.offer(slot, anchor, controller, "Deleted", before);
        assertTrue(slot.available());
    }

    private void step(String id, UnaryOperator<FlowStep> change) {
        FlowDefinition flow = controller.activeFlow();
        controller.updateFlow(with(flow, map(flow, id, change), flow.rules()));
    }

    private static List<FlowStep> map(FlowDefinition flow, String id, UnaryOperator<FlowStep> change) {
        return flow.steps().stream().map(step -> step.id().equals(id) ? change.apply(step) : step).toList();
    }

    private static FlowDefinition with(FlowDefinition flow, List<FlowStep> steps, FlowRuleSet rules) {
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), steps, rules, flow.aggregation(), flow.triggerConfig());
    }

    private static InjectRule rule(String id) { return rule(id, true); }

    private static InjectRule rule(String id, boolean enabled) {
        return new InjectRule(id, id, enabled, InjectRule.Target.REQUEST_HEADER, "X-" + id, InjectRule.ValueSourceType.STATIC, "", "v", InjectRule.WriteStrategy.OVERWRITE);
    }
}
