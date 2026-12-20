package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.control.*;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.persistence.FlowSerializer;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The inline If/Then editor page: cards, parameters, validation and layout. */
class ConditionActionEditorTest {

    @Test void savedRetryBudgetRemainsEditableAndSurvivesAnUnrelatedEditAndSerialization() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (var type : List.of(StepActionType.RETRY_CURRENT_STEP, StepActionType.RETRY_FLOW_FROM_START)) {
                var original = new StepAction("retry", "My retry", true, type, Map.of("maxAttempts", "5", "futureOption", "preserve"));
                var page = page(List.of(), List.of(original), List.of());
                var card = page.actionCards().getFirst();
                assertEquals(5, card.retries.getValue());
                assertTrue(card.retries.isVisible());
                assertEquals(original, card.action());
                assertFalse(page.dirty());
                card.retries.setValue(7);
                assertTrue(page.dirty());
                var saved = card.action();
                assertEquals("7", saved.parameters().get("maxAttempts"));
                assertEquals("preserve", saved.parameters().get("futureOption"));
                var rule = new StepConditionActionRule("rule", "Rule", true, ConditionMatchPolicy.ANY,
                        List.of(status(StepConditionOperator.IN, "403,429")), List.of(saved));
                var step = new dev.nquangit.corestra.flow.FlowStep("s", "S", true, "",
                        new dev.nquangit.corestra.flow.StoredRequestTemplate("GET", "https", "api.test", 443, "/", List.of(), ""),
                        List.of(), List.of(), List.of(), dev.nquangit.corestra.flow.FlowStep.StepErrorStrategy.FAIL_FLOW)
                        .withConditionActionRules(List.of(rule));
                var flow = new FlowDefinition("flow", "Flow", "", true, List.of(step), null, null, null);
                var serializer = new FlowSerializer();
                assertEquals(saved, serializer.deserialize(serializer.serialize(List.of(flow))).getFirst().steps().getFirst()
                        .conditionActionRules().getFirst().actions().getFirst());
            }
        });
    }

    @Test void conditionFieldsFollowSourceAndOperatorAndChangesClearUnusedValues() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var page = page(List.of(new StepCondition("c", "C", true, StepConditionSource.RESPONSE_HEADER, "X-Error",
                    StepConditionOperator.CONTAINS, ConditionValueSource.VARIABLE, "expected", true, false)), List.of(), List.of());
            var card = page.conditionCards().getFirst();
            for (JComponent field : List.of(card.selector, card.valueSource, card.expected, card.caseSensitive)) assertTrue(field.isVisible());

            card.operator.setSelectedItem(StepConditionOperator.MATCHES_REGEX);
            assertFalse(card.caseSensitive.isVisible(), "regex ignores the Case flag");
            assertFalse(card.caseSensitive.isSelected());

            card.operator.setSelectedItem(StepConditionOperator.EXISTS);
            assertFalse(card.valueSource.isVisible());
            assertFalse(card.expected.isVisible());
            assertEquals("", card.expected.getText());
            assertEquals(ConditionValueSource.STATIC, card.valueSource.getSelectedItem());

            card.source.setSelectedItem(StepConditionSource.RESPONSE_BODY);
            assertFalse(card.selector.isVisible());
            var saved = card.condition();
            assertEquals("", saved.selector());
            assertEquals(StepConditionOperator.EXISTS, saved.operator());
        });
    }

    @Test void typeChangesStartFromTheTypeDefaultAndDoNotReuseSleepSecondsAsRetryCount() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var page = page(List.of(), List.of(new StepAction("a", "Sleep", true, StepActionType.SLEEP, Map.of("seconds", "10"))), List.of());
            var card = page.actionCards().getFirst();
            card.type.setSelectedItem(StepActionType.RETRY_FLOW_FROM_START);
            assertEquals(Map.of("maxAttempts", Integer.toString(FlowEngine.DEFAULT_RETRY_LIMIT)), card.action().parameters());
            card.type.setSelectedItem(StepActionType.BREAK_FLOW);
            assertFalse(card.seconds.isVisible() || card.retries.isVisible() || card.flow.isVisible());
            assertTrue(card.action().parameters().isEmpty());
            var legacy = page(List.of(), List.of(new StepAction("b", "Retry", true, StepActionType.RETRY_CURRENT_STEP, Map.of())), List.of());
            assertEquals(1, legacy.actionCards().getFirst().retries.getValue());
        });
    }

    @Test void numberParametersStayInsideEngineBounds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var page = page(List.of(), List.of(
                    new StepAction("a", "Retry", true, StepActionType.RETRY_FLOW_FROM_START, Map.of("maxAttempts", "999")),
                    new StepAction("b", "Sleep", true, StepActionType.SLEEP, Map.of("seconds", "forever"))), List.of());
            assertEquals(FlowEngine.MAX_RETRY_LIMIT, page.actionCards().get(0).retries.getValue());
            assertEquals(1, page.actionCards().get(1).seconds.getValue());
            assertThrows(IllegalArgumentException.class, () -> ConditionActionEditorPage.parametersFor(StepActionType.SLEEP, "10000"));
            assertThrows(IllegalArgumentException.class, () -> ConditionActionEditorPage.parametersFor(StepActionType.RETRY_CURRENT_STEP, "-1"));
            assertEquals(Map.of("seconds", "10"), ConditionActionEditorPage.parametersFor(StepActionType.SLEEP, 10));
        });
    }

    @Test void addingAndRemovingCardsMarksThePageDirtyAndSaveBuildsTheRule() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var page = page(List.of(), List.of(), List.of());
            assertFalse(page.dirty());
            page.addCondition();
            page.addAction();
            assertTrue(page.dirty());
            var card = page.conditionCards().getFirst();
            card.expected.setText("429");
            card.toggle();
            var rule = page.validated().orElseThrow();
            assertEquals("Rule", rule.name());
            assertFalse(rule.conditions().getFirst().enabled());
            assertEquals("429", rule.conditions().getFirst().expectedValue());
            assertEquals(StepActionType.BREAK_FLOW, rule.actions().getFirst().type());
        });
    }

    @Test void invalidConditionsAreReportedUnderTheirCardOrAtTheBottom() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var page = page(List.of(status(StepConditionOperator.EQUALS, "403,429")), List.of(), List.of());
            assertTrue(page.validated().isEmpty());
            assertTrue(page.conditionCards().getFirst().error.isVisible());
            assertTrue(page.errorText().contains("IN"));

            var both = page(List.of(status(StepConditionOperator.EQUALS, "403"), status(StepConditionOperator.EQUALS, "429")), List.of(), List.of());
            assertTrue(both.validated().isEmpty());
            assertTrue(both.errorText().contains("ANY"));
            both.nameField().setText(" ");
            assertTrue(both.validated().isEmpty());
            assertEquals("Rule name must not be blank", both.errorText());
        });
    }

    @Test void statusValidationExplainsImpossibleAndMisformatted403Or429Conditions() {
        var two = List.of(status(StepConditionOperator.EQUALS, "403"), status(StepConditionOperator.EQUALS, "429"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> ConditionActionEditorPage.validateConditions(ConditionMatchPolicy.ALL, two))
                .getMessage().contains("ANY"));
        assertDoesNotThrow(() -> ConditionActionEditorPage.validateConditions(ConditionMatchPolicy.ANY, two));
        assertDoesNotThrow(() -> ConditionActionEditorPage.validateConditions(ConditionMatchPolicy.ALL, List.of(status(StepConditionOperator.IN, "403, 429"))));
        for (var operator : List.of(StepConditionOperator.EQUALS, StepConditionOperator.IN)) {
            assertThrows(IllegalArgumentException.class, () -> ConditionActionEditorPage.validateConditions(ConditionMatchPolicy.ALL,
                    List.of(status(operator, "403|429"))));
        }
        assertDoesNotThrow(() -> ConditionActionEditorPage.validateConditions(ConditionMatchPolicy.ALL,
                List.of(status(StepConditionOperator.MATCHES_REGEX, "^(403|429)$"))));
        var negated = new StepCondition("not429", "Not 429", true, StepConditionSource.RESPONSE_STATUS, "",
                StepConditionOperator.EQUALS, ConditionValueSource.STATIC, "429", false, true);
        assertDoesNotThrow(() -> ConditionActionEditorPage.validateConditions(ConditionMatchPolicy.ALL, List.of(two.getFirst(), negated)));
    }

    @Test void cardsFitA420PixelDrawerWithoutSqueezingFields() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var page = page(List.of(new StepCondition("c", "C", true, StepConditionSource.RESPONSE_JSON_PATH, "data.status",
                    StepConditionOperator.NUMERIC_GTE, ConditionValueSource.VARIABLE, "limit", false, true)), List.of(
                    new StepAction("a", "Sleep", true, StepActionType.SLEEP, Map.of("seconds", "2")),
                    new StepAction("b", "Run", true, StepActionType.TRIGGER_FLOW, Map.of("flowId", "f2"))),
                    List.of(new FlowDefinition("f2", "A flow with a rather long name to choose", "", true, List.of(), null, null, null)));
            page.setSize(420, 600);
            layout(page);
            var condition = page.conditionCards().getFirst();
            var sleep = page.actionCards().get(0);
            var run = page.actionCards().get(1);
            for (JComponent field : List.of(page.nameField(), condition.source, condition.selector, condition.operator,
                    condition.valueSource, condition.expected, condition.negate, sleep.type, sleep.seconds, run.flow)) {
                assertTrue(field.getHeight() >= field.getPreferredSize().height, field.getClass().getSimpleName() + " height " + field.getHeight());
                assertTrue(field.getWidth() > (field instanceof javax.swing.JToggleButton ? 15 : 40),
                        field.getClass().getSimpleName() + " width " + field.getWidth());
                var right = SwingUtilities.convertPoint(field, field.getWidth(), 0, page).x;
                assertTrue(right <= 420, field.getClass().getSimpleName() + " ends at " + right);
            }
        });
    }

    private static ConditionActionEditorPage page(List<StepCondition> conditions, List<StepAction> actions, List<FlowDefinition> flows) {
        var rule = new StepConditionActionRule("r", "Rule", true, ConditionMatchPolicy.ALL, conditions, actions);
        return new ConditionActionEditorPage("f", "s", rule, flows, () -> { }, () -> { });
    }

    static StepCondition status(StepConditionOperator operator, String expected) {
        return new StepCondition("status-" + expected, "Status", true, StepConditionSource.RESPONSE_STATUS, "", operator,
                ConditionValueSource.STATIC, expected, false, false);
    }

    private static void layout(Component component) {
        if (component instanceof Container container) {
            container.doLayout();
            for (Component child : container.getComponents()) layout(child);
        }
    }
}
