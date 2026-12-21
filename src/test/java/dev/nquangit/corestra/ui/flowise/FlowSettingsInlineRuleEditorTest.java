package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.function.Predicate;

import static dev.nquangit.corestra.flow.FlowSettingsFixtures.bodyRegex;
import static dev.nquangit.corestra.flow.FlowSettingsFixtures.header;
import static org.junit.jupiter.api.Assertions.*;

/** Flow settings shared rules are edited in place (as Flowise steps), with the drawer save model. */
@ResourceLock("MontoyaObjectFactory")
class FlowSettingsInlineRuleEditorTest {
    private MontoyaObjectFactory previous;
    private FlowWorkspaceController controller;
    private FlowSettingsPanel panel;

    @BeforeEach void setUp() throws Exception {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (proxy, method, args) -> FlowisePerformanceTest.value(method));
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
        controller.addFlow(FlowisePerformanceTest.flow("A"));
        controller.addFlow(FlowisePerformanceTest.flow("B"));
        controller.setActiveFlow(controller.flows().getFirst());
        controller.updateActiveFlowRules(rules().withSharedRules(List.of(bodyRegex("e1", "id=(\\d+)", "id")),
                List.of(header("i1", "X-Env", "dev"))));
        SwingUtilities.invokeAndWait(() -> panel = new FlowSettingsPanel(controller, null));
    }

    @AfterEach void tearDown() { ObjectFactoryLocator.FACTORY = previous; }

    private FlowRuleSet rules() { return controller.activeFlow().rules(); }

    @Test void editSavesInPlaceThroughTheDrawerSaveModel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            assertNotNull(panel.rulesHost.page());
            assertFalse(panel.rulesHost.hasUnsavedChanges());
            nameField().setText("Order id");
            assertTrue(panel.rulesHost.hasUnsavedChanges(), "the drawer shows Not saved and stashes");
            assertTrue(panel.rulesHost.saveChanges(), "Ctrl+S in the drawer saves the rule");
            assertNull(panel.rulesHost.page());
            assertEquals(List.of("Order id"), rules().sharedExtractRules().stream().map(ExtractRule::name).toList());
            assertEquals("e1", rules().sharedExtractRules().getFirst().id());
        });
    }

    @Test void dirtyPageAsksAndKeepOrDiscardDoWhatTheySay() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.injectTable.setRowSelectionInterval(0, 0);
            panel.editInject();
            nameField().setText("Changed");
            panel.rulesHost.setLeaveAsker(() -> RuleEditSession.Leave.KEEP);
            assertFalse(panel.rulesHost.confirmLeave());
            assertFalse(controller.setActiveFlow(controller.flows().get(1)), "Keep editing keeps the flow");
            assertEquals("A", controller.activeFlow().name());
            panel.rulesHost.setLeaveAsker(() -> RuleEditSession.Leave.DISCARD);
            assertTrue(panel.rulesHost.confirmLeave());
            assertNull(panel.rulesHost.page());
            assertEquals(List.of("i1"), rules().sharedInjectRules().stream().map(InjectRule::name).toList(), "discarded");
        });
    }

    @Test void newRuleIsAppendedAndADeletedRuleOffersSaveAsNew() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.addInject();
            assertNull(panel.rulesHost.page().session.ruleId());
            ((JTextField) find(panel.rulesHost.page(), c -> "injectSelector".equals(c.getName()))).setText("X-New");
            panel.rulesHost.save();
            assertNull(panel.rulesHost.page());
            assertEquals(2, rules().sharedInjectRules().size());

            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            nameField().setText("Kept");
            controller.updateActiveFlowRules(rules().withSharedRules(List.of(), rules().sharedInjectRules()));
            panel.rulesHost.save();
            assertTrue(panel.rulesHost.page().problemText().contains("deleted"));
            ((javax.swing.JButton) find(panel.rulesHost.page(), c -> "ruleEditorSaveAsNew".equals(c.getName()))).doClick();
            assertNull(panel.rulesHost.page());
            assertEquals(List.of("Kept"), rules().sharedExtractRules().stream().map(ExtractRule::name).toList());
            assertNotEquals("e1", rules().sharedExtractRules().getFirst().id());
        });
    }


    @Test void anImportThatDropsTheEditedFlowNeverWritesTheRuleIntoTheFlowNowActive() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            nameField().setText("Order id");
            // Import/undo replace the flow list without asking: A is gone and B becomes active.
            controller.replaceAll(List.of(controller.flows().get(1)));
            assertEquals("B", controller.activeFlow().name());
            panel.rulesHost.save();
            assertTrue(panel.rulesHost.page().problemText().contains("deleted"), panel.rulesHost.page().problemText());
            assertTrue(controller.activeFlow().rules().sharedExtractRules().isEmpty(), "B is untouched");
        });
    }

    @Test void theEditorReactsToAnImportAtOnceInsteadOfShowingTheOldForm() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            controller.replaceAll(List.of(controller.flows().get(1)));
            assertNull(panel.rulesHost.page(), "a clean page closes when its flow goes away");

            controller.addFlow(FlowisePerformanceTest.flow("C"));
            controller.setActiveFlow(controller.flows().getLast());
            controller.updateActiveFlowRules(rules().withSharedRules(List.of(bodyRegex("e2", "x=(\\d+)", "x")), List.of()));
            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            nameField().setText("Typed");
            controller.replaceAll(List.of(controller.flows().getFirst()));
            assertTrue(panel.rulesHost.page().problemText().contains("replaced"), "a dirty page says so before Save");

            controller.addFlow(FlowisePerformanceTest.flow("D"));
            controller.setActiveFlow(controller.flows().getLast());
            controller.updateActiveFlowRules(rules().withSharedRules(List.of(bodyRegex("e3", "y=(\\d+)", "y")), List.of()));
            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            nameField().setText("Typed");
            controller.updateActiveFlowRules(rules().withSharedRules(List.of(), List.of()));
            assertTrue(panel.rulesHost.page().problemText().contains("deleted"), "rule gone: Save as new offered at once");
        });
    }

    @Test void afterTheFlowIsRemovedTheEditorNeverBlocksSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            nameField().setText("Lost");
            panel.rulesHost.setLeaveAsker(() -> RuleEditSession.Leave.SAVE);
            controller.removeFlow(controller.activeFlow());
            panel.rulesHost.save();
            assertTrue(panel.rulesHost.page().problemText().contains("deleted"), panel.rulesHost.page().problemText());
            controller.addFlow(FlowisePerformanceTest.flow("C"));
            assertTrue(controller.setActiveFlow(controller.flows().getLast()), "selection is not refused");
            assertNull(panel.rulesHost.page());
        });
    }

    private JTextField nameField() {
        return (JTextField) find(panel.rulesHost.page(), c -> c instanceof JTextField field && field.isEditable());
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
}
