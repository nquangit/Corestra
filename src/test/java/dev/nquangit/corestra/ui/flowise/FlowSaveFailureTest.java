package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.HttpSendMode;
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

import static dev.nquangit.corestra.flow.FlowSettingsFixtures.bodyRegex;
import static org.junit.jupiter.api.Assertions.*;

/** When the project store refuses a flow change, editors keep the typed text open and switches show the stored value. */
@ResourceLock("MontoyaObjectFactory")
class FlowSaveFailureTest {
    private MontoyaObjectFactory previous;
    private FlowWorkspaceController controller;
    private FlowDefinition stored;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (proxy, method, args) -> FlowisePerformanceTest.value(method));
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
        FlowDefinition base = FlowisePerformanceTest.flow("A");
        controller.addFlow(new FlowDefinition(base.id(), base.name(), "", true,
                List.of(base.steps().getFirst().withExtractRules(List.of(bodyRegex("own", "a=(\\d+)", "a")))),
                base.rules().withSharedRules(List.of(bodyRegex("e1", "id=(\\d+)", "id")), List.of()), base.aggregation(), base.triggerConfig()));
        controller.setActiveFlow(controller.flows().getFirst());
        stored = controller.activeFlow();
    }

    @AfterEach void tearDown() {
        FlowisePerformanceTest.storeFull = false;
        ObjectFactoryLocator.FACTORY = previous;
    }

    @Test void theStepRulePageStaysOpenWithTheTypedTextAndSavesLater() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RuleSummaryPanel panel = new RuleSummaryPanel(controller);
            panel.useInlineEditor();
            panel.selectRows(true, 0, 0);
            panel.editSelectedExtractRule();
            name(panel.editorPage()).setText("Typed");
            FlowisePerformanceTest.storeFull = true;
            panel.saveEditor();
            assertNotNull(panel.editorPage());
            assertEquals("Typed", name(panel.editorPage()).getText());
            assertTrue(panel.editorPage().problemText().contains("project file is full"), panel.editorPage().problemText());
            assertEquals(stored, controller.activeFlow());
            FlowisePerformanceTest.storeFull = false;
            panel.saveEditor();
            assertNull(panel.editorPage());
            assertEquals("Typed", controller.activeFlow().steps().getFirst().extractRules().getFirst().name());
        });
    }

    @Test void theSharedRulePageStaysOpenAndDirty() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowSettingsPanel panel = new FlowSettingsPanel(controller, null);
            panel.extractTable.setRowSelectionInterval(0, 0);
            panel.editExtract();
            name(panel.rulesHost.page()).setText("Typed");
            FlowisePerformanceTest.storeFull = true;
            assertFalse(panel.rulesHost.saveChanges());
            assertTrue(panel.rulesHost.hasUnsavedChanges());
            assertTrue(panel.rulesHost.page().problemText().contains("project file is full"));
            FlowisePerformanceTest.storeFull = false;
            assertTrue(panel.rulesHost.saveChanges());
            assertEquals("Typed", controller.activeFlow().rules().sharedExtractRules().getFirst().name());
        });
    }

    @Test void theIfThenPageStaysOpenAndSaysWhy() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConditionActionPanel panel = new ConditionActionPanel(controller);
            panel.addRule();
            panel.editorPage().nameField().setText("Back off");
            panel.editorPage().addAction();
            FlowisePerformanceTest.storeFull = true;
            panel.saveEditor();
            assertNotNull(panel.editorPage());
            assertTrue(panel.hasUnsavedChanges());
            assertTrue(panel.editorPage().errorText().contains("project file is full"), panel.editorPage().errorText());
        });
    }

    @Test void theTargetFormKeepsTheTypedUrlMarkedNotSaved() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepTargetPanel panel = new StepTargetPanel(controller);
            panel.overrideBox.doClick();
            String before = controller.activeFlow().steps().getFirst().targetRule().connectTo();
            FlowisePerformanceTest.storeFull = true;
            panel.form.connectField.setText("https://typed.example");
            assertThrows(IllegalStateException.class, () -> panel.form.commit());
            assertEquals("https://typed.example", panel.form.connectField.getText());
            assertTrue(panel.form.stateLine.getText().startsWith("Not saved yet"), panel.form.stateLine.getText());
            assertEquals(before, controller.activeFlow().steps().getFirst().targetRule().connectTo());
            FlowisePerformanceTest.storeFull = false;
            assertTrue(panel.form.commit(), "Enter again saves it");
            assertEquals("https://typed.example", controller.activeFlow().steps().getFirst().targetRule().connectTo());
            assertTrue(panel.form.stateLine.getText().startsWith("Saved"), panel.form.stateLine.getText());
        });
    }

    @Test void anInvalidTargetEditIsAskedAboutBeforeAnotherStepShows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition flow = controller.activeFlow();
            var second = StepListPanel.copyOf(flow.steps().getFirst(), "second");
            controller.updateFlow(new FlowDefinition(flow.id(), flow.name(), "", true, List.of(flow.steps().getFirst(), second),
                    flow.rules(), flow.aggregation(), flow.triggerConfig()));
            controller.setSelectedStep(controller.activeFlow().steps().getFirst());
            StepTargetPanel panel = new StepTargetPanel(controller);
            panel.overrideBox.doClick();
            panel.form.connectField.setText("https://typed.example");
            panel.form.nameField.setText("");
            assertTrue(panel.form.hasUnsavedChanges());
            panel.form.leaveAsker = problem -> {
                assertTrue(problem.contains("Name is required"), problem);
                return RuleEditSession.Leave.KEEP;
            };
            assertFalse(controller.setSelectedStep(controller.activeFlow().steps().get(1)));
            assertEquals("https://typed.example", panel.form.connectField.getText());
            panel.form.leaveAsker = problem -> RuleEditSession.Leave.DISCARD;
            assertTrue(controller.setSelectedStep(controller.activeFlow().steps().get(1)));
        });
    }

    @Test void aRepeatedVariableNameKeepsTheTypedRowsAndSavesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.updateActiveFlowRules(controller.activeFlow().rules().withDefaultVariables(
                    new java.util.LinkedHashMap<>(java.util.Map.of("a", "1"))));
            FlowSettingsPanel settings = new FlowSettingsPanel(controller, null);
            var table = settings.variablesTable;
            ((javax.swing.table.DefaultTableModel) table.getModel()).addRow(new Object[]{"a", "2"});
            assertTrue(settings.variablesProblem.isVisible());
            assertEquals(java.util.Map.of("a", "1"), controller.activeFlow().rules().defaultVariables());
            controller.updateActiveFlowRules(controller.activeFlow().rules().withOrganizerLog(dev.nquangit.corestra.flow.OrganizerLogMode.OFF));
            assertEquals(2, table.getRowCount(), "a refresh keeps the typed row");
            table.setValueAt("b", 1, 0);
            assertFalse(settings.variablesProblem.isVisible());
            assertEquals(java.util.Map.of("a", "1", "b", "2"), controller.activeFlow().rules().defaultVariables());
        });
    }

    @Test void controlsThatSaveAtOnceGoBackToTheStoredValue() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RequestSendModeControl route = new RequestSendModeControl(controller);
            FlowSettingsPanel settings = new FlowSettingsPanel(controller, null);
            settings.extractTable.setRowSelectionInterval(0, 0);
            settings.excludeSteps(true);
            FlowisePerformanceTest.storeFull = true;
            assertThrows(IllegalStateException.class, () -> route.selector().setSelected(RequestSendModeControl.Choice.PROXY));
            assertEquals(RequestSendModeControl.Choice.PROJECT, route.selector().getSelected());
            var box = settings.sharedExclude.form.boxes.values().iterator().next();
            assertThrows(IllegalStateException.class, box::doClick);
            assertTrue(box.isSelected(), "the step still uses the rule");
            assertEquals(stored, controller.activeFlow());
            FlowisePerformanceTest.storeFull = false;
            route.selector().setSelected(RequestSendModeControl.Choice.PROXY);
            assertEquals(HttpSendMode.PROXY_PIPELINE, controller.activeFlow().steps().getFirst().sendModeOverride());
        });
    }

    @Test void aVariableCellShowsTheStoredValueAgain() throws Exception {
        FlowSettingsPanel[] settings = {null};
        SwingUtilities.invokeAndWait(() -> {
            controller.updateActiveFlowRules(controller.activeFlow().rules().withDefaultVariables(java.util.Map.of("id", "1")));
            settings[0] = new FlowSettingsPanel(controller, null);
            var table = settings[0].variablesTable;
            assertTrue(table.editCellAt(0, 1));
            ((JTextField) table.getEditorComponent()).setText("2");
            FlowisePerformanceTest.storeFull = true;
            table.getCellEditor().stopCellEditing();
            assertFalse(table.isEditing());
        });
        SwingUtilities.invokeAndWait(() -> assertEquals("1", settings[0].variablesTable.getValueAt(0, 1)));
    }

    private static JTextField name(Component root) {
        if (root instanceof JTextField field && "ruleName".equals(root.getName())) return field;
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            JTextField found = name(child);
            if (found != null) return found;
        }
        return null;
    }
}
