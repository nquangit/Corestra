package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleSummaryPanelInlineEditorTest {

    private static final ExtractRule TOKEN = rule("Token");
    private static final ExtractRule SID = rule("Sid");

    private final FlowWorkspaceController controller = new FlowWorkspaceController(RuleSummaryPanelTest.repository());
    private RuleSummaryPanel panel;
    private final AtomicInteger asked = new AtomicInteger();

    @Test
    void editOpensThePageAndACleanPageLeavesWithoutAsking() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 1, 1);
            panel.editSelectedExtractRule();
            RuleEditorPage page = panel.editorPage();
            assertNotNull(page);
            assertEquals(SID.id(), page.session.ruleId());
            assertTrue(panel.confirmLeaveEditor());
            assertNull(panel.editorPage());
            assertEquals(0, asked.get());
        });
    }

    @Test
    void saveReResolvesTheRuleByIdAfterTheFlowChanged() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 1, 1);
            panel.editSelectedExtractRule();
            nameField().setText("Sid renamed");
            // Meanwhile the first rule is removed: Sid moves to index 0.
            controller.updateFlow(withRules(List.of(SID)));
            panel.saveEditor();
            assertNull(panel.editorPage());
            assertEquals(List.of("Sid renamed"), names());
        });
    }

    @Test
    void invalidSaveKeepsThePageAndSaysWhyInline() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 0, 0);
            panel.editSelectedExtractRule();
            nameField().setText(" ");
            panel.saveEditor();
            assertNotNull(panel.editorPage());
            assertEquals("Name must not be empty.", ((JLabel) find(panel, c -> "extractRuleError".equals(c.getName()))).getText());
            assertEquals(List.of("Token", "Sid"), names());
        });
    }

    @Test
    void aHalfTypedCaptureGroupCountsAsUnsavedAndIsExplained() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 0, 0);
            panel.editSelectedExtractRule();
            var group = (javax.swing.JSpinner) find(panel, c -> c instanceof javax.swing.JSpinner);
            var typed = ((javax.swing.JSpinner.DefaultEditor) group.getEditor()).getTextField();
            typed.setText("500");
            assertTrue(panel.editorPage().dirty());
            for (Component c = typed; c != panel; c = c.getParent()) c.setVisible(true);
            ((javax.swing.JComboBox<?>) find(panel, c -> c instanceof javax.swing.JComboBox<?> box
                    && box.getItemAt(0) instanceof ExtractRule.ExtractorType)).setSelectedItem(ExtractRule.ExtractorType.REGEX);
            panel.saveEditor();
            assertNotNull(panel.editorPage());
            assertEquals("Capture group must be a whole number from 0 to 100.",
                    ((JLabel) find(panel, c -> "extractRuleError".equals(c.getName()))).getText());
            assertEquals("500", typed.getText());
        });
    }

    @Test
    void rarelyUsedFieldsAreFoldedUntilAskedForOrInvalid() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 0, 0);
            panel.editSelectedExtractRule();
            JButton more = (JButton) find(panel.editorPage(), c -> "ruleMore".equals(c.getName()));
            assertTrue(more.getText().contains("Token"), "the fold says what it holds: " + more.getText());
            assertFalse(shownInPage(nameField()));
            nameField().setText(" ");
            panel.saveEditor();
            assertTrue(shownInPage(nameField()), "the field to fix is unfolded");
            more.doClick();
            assertFalse(shownInPage(nameField()));
        });
    }

    @Test
    void theEnabledSwitchInTheHeaderCountsAsAChangeAndIsSaved() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 0, 0);
            panel.editSelectedExtractRule();
            assertFalse(panel.editorPage().dirty());
            ((javax.swing.JCheckBox) find(panel.editorPage(), c -> c instanceof javax.swing.JCheckBox)).doClick();
            assertTrue(panel.editorPage().dirty());
            panel.saveEditor();
            assertFalse(controller.activeFlow().steps().getFirst().extractRules().getFirst().enabled());
        });
    }

    private boolean shownInPage(Component component) {
        for (Component c = component; c != panel.editorPage(); c = c.getParent()) if (!c.isVisible()) return false;
        return true;
    }

    @Test
    void deletedRuleKeepsTheFormOpenAndOffersSaveAsNew() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 1, 1);
            panel.editSelectedExtractRule();
            nameField().setText("Sid 2");
            controller.updateFlow(withRules(List.of(TOKEN)));
            panel.saveEditor();
            RuleEditorPage page = panel.editorPage();
            assertNotNull(page);
            assertTrue(page.problemText().contains("deleted"));
            ((JButton) find(page, c -> "ruleEditorSaveAsNew".equals(c.getName()))).doClick();
            assertNull(panel.editorPage());
            assertEquals(List.of("Token", "Sid 2"), names());
        });
    }

    @Test
    void newRuleOpensThePageAndIsAppendedOnSave() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.addExtractRule();
            assertNull(panel.editorPage().session.ruleId());
            ((JTextField) find(panel.editorPage(), c -> "extractSelector".equals(c.getName()))).setText("X-New");
            fieldAfterLabel("Save to:").setText("fresh");
            panel.saveEditor();
            assertNull(panel.editorPage());
            assertEquals(List.of("Token", "Sid", "New Extract Rule"), names());
        });
    }

    @Test
    void dirtyPageAsksOnCancelAndKeepOrDiscardDoWhatTheySay() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        SwingUtilities.invokeAndWait(() -> {
            panel.selectRows(true, 0, 0);
            panel.editSelectedExtractRule();
            nameField().setText("Changed");
            assertFalse(panel.confirmLeaveEditor());
            assertNotNull(panel.editorPage());
            panel.setLeaveAsker(() -> RuleEditSession.Leave.DISCARD);
            assertTrue(panel.confirmLeaveEditor());
            assertNull(panel.editorPage());
            assertEquals(List.of("Token", "Sid"), names(), "discard saves nothing");
        });
        assertEquals(1, asked.get());
    }

    @Test
    void switchingStepWithChangesAsksBeforeTheSelectionChanges() throws Exception {
        setUp(RuleEditSession.Leave.KEEP);
        FlowStep other = RuleSummaryPanelTest.step(List.of(), List.of());
        FlowStep otherStep = new FlowStep("t", "Other", true, "", other.requestTemplate(), List.of(), List.of(), List.of(),
                FlowStep.StepErrorStrategy.FAIL_FLOW);
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition flow = controller.activeFlow();
            controller.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                    List.of(flow.steps().getFirst(), otherStep), flow.rules(), flow.aggregation(), flow.triggerConfig()));
            panel.selectRows(true, 0, 0);
            panel.editSelectedExtractRule();
            nameField().setText("Changed");
            List<String> shown = new java.util.ArrayList<>();
            controller.addFlowChangeListener(() -> shown.add(controller.selectedStep() == null ? null : controller.selectedStep().id()));
            assertFalse(controller.setSelectedStep(otherStep), "Keep editing refuses the change");
            assertEquals(1, asked.get(), "asked at once, before the selection changes");
            assertEquals(List.of(), shown, "the other step is never shown");
            assertEquals("s", controller.selectedStep().id());
            assertNotNull(panel.editorPage());
            panel.setLeaveAsker(() -> RuleEditSession.Leave.SAVE);
            controller.setSelectedStep(otherStep);
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            assertNull(panel.editorPage());
            assertEquals("t", controller.selectedStep().id());
            assertEquals("Changed", controller.activeFlow().steps().getFirst().extractRules().getFirst().name());
        });
    }

    private void setUp(RuleEditSession.Leave answer) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel = new RuleSummaryPanel(controller);
            panel.useInlineEditor();
            panel.setLeaveAsker(() -> {
                asked.incrementAndGet();
                return answer;
            });
            FlowDefinition flow = new FlowDefinition("f", "Flow", "", true,
                    List.of(RuleSummaryPanelTest.step(List.of(TOKEN, SID), List.of())), null, null, null);
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
        });
    }

    private FlowDefinition withRules(List<ExtractRule> rules) {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = flow.steps().getFirst().withExtractRules(rules);
        return new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(), List.of(step),
                flow.rules(), flow.aggregation(), flow.triggerConfig());
    }

    private List<String> names() {
        return controller.activeFlow().steps().getFirst().extractRules().stream().map(ExtractRule::name).toList();
    }

    private JTextField nameField() {
        return (JTextField) find(panel.editorPage(), c -> "ruleName".equals(c.getName()));
    }

    private JTextField fieldAfterLabel(String label) {
        Container form = find(panel.editorPage(), c -> c instanceof JLabel l && label.equals(l.getText())).getParent();
        boolean next = false;
        for (Component child : form.getComponents()) {
            if (next && child instanceof JTextField field) return field;
            next |= child instanceof JLabel l && label.equals(l.getText());
        }
        throw new AssertionError(label);
    }

    private static Component find(Component root, Predicate<Component> match) {
        if (match.test(root)) return root;
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                Component found = find(child, match);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static ExtractRule rule(String name) {
        return RuleRowTextTest.extract(name, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.HEADER,
                "X-" + name, name.toLowerCase(), List.of(), null, null);
    }
}
