package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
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

import static org.junit.jupiter.api.Assertions.*;

/** Inline (in-place) rename of flow tabs and step rows. */
@ResourceLock("MontoyaObjectFactory")
class InlineRenameTest {
    private MontoyaObjectFactory previous;
    private FlowWorkspaceController controller;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class, (p, m, a) -> FlowisePerformanceTest.value(m));
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
    }

    @AfterEach void tearDown() { ObjectFactoryLocator.FACTORY = previous; }

    private static JTextField editor(Component c) {
        if (c instanceof JTextField f && "inlineEditor".equals(f.getName())) return f;
        if (c instanceof Container ct) for (Component child : ct.getComponents()) {
            JTextField f = editor(child);
            if (f != null) return f;
        }
        return null;
    }

    private FlowDefinition flow(String id) {
        return controller.flows().stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow();
    }

    @Test void stepRenameCommitsOnEnterAndCancelsOnEscape() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(FlowisePerformanceTest.flow("A"));
            controller.setActiveFlow(flow("A"));
            StepListPanel list = new StepListPanel(controller);
            list.renameStep(flow("A").steps().getFirst());
            JTextField field = editor(list);
            assertNotNull(field);
            assertEquals("Request", field.getText());
            field.setText("  Login ");
            field.postActionEvent();
            assertEquals("Login", flow("A").steps().getFirst().name());
            assertNull(editor(list));

            list.renameStep(flow("A").steps().getFirst());
            field = editor(list);
            field.setText("Discarded");
            field.getActionMap().get("inlineCancel").actionPerformed(null);
            assertEquals("Login", flow("A").steps().getFirst().name());
            assertNull(editor(list));
        });
    }

    @Test void stepRenameInProgressCommitsToItsOwnFlowWhenTheListIsRebuilt() throws Exception {
        StepListPanel[] list = new StepListPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(FlowisePerformanceTest.flow("A"));
            controller.addFlow(FlowisePerformanceTest.flow("B"));
            controller.setActiveFlow(flow("A"));
            list[0] = new StepListPanel(controller);
            list[0].renameStep(flow("A").steps().getFirst());
            editor(list[0]).setText("Typed");
            controller.setActiveFlow(flow("B")); // rebuilds the rows while editing
        });
        SwingUtilities.invokeAndWait(() -> { });

        assertEquals("Typed", flow("A").steps().getFirst().name());
        assertEquals("Request", flow("B").steps().getFirst().name());
        assertNull(editor(list[0]));
    }

    @Test void aRefusedRenameKeepsTheTypedNameInItsField() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(FlowisePerformanceTest.flow("A"));
            controller.setActiveFlow(flow("A"));
            StepListPanel list = new StepListPanel(controller);
            var tabs = new FlowTabsPanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()), null, new FlowExecutionLog());
            list.renameStep(flow("A").steps().getFirst());
            tabs.renameFlow(flow("A"));
            for (Container place : List.of(list, (Container) tabs.getTabComponentAt(0))) {
                FlowisePerformanceTest.storeFull = true;
                try {
                    editor(place).setText("Typed");
                    assertThrows(IllegalStateException.class, () -> editor(place).postActionEvent());
                    assertNotNull(editor(place), "still open");
                    assertEquals("Typed", editor(place).getText());
                } finally {
                    FlowisePerformanceTest.storeFull = false;
                }
                editor(place).postActionEvent();
                assertNull(editor(place));
            }
            assertEquals("Typed", flow("A").name());
            assertEquals("Typed", flow("A").steps().getFirst().name());
        });
    }

    @Test void flowTabRenameEditsTheTabTitleInPlace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(FlowisePerformanceTest.flow("A"));
            controller.addFlow(FlowisePerformanceTest.flow("B"));
            var tabs = new FlowTabsPanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()), null, new FlowExecutionLog());
            tabs.renameFlow(flow("B"));
            JTextField field = editor(tabs.getTabComponentAt(1));
            assertNotNull(field);
            assertEquals("B", field.getText());
            field.setText("Checkout");
            field.postActionEvent();

            assertEquals("Checkout", flow("B").name());
            assertEquals("A", flow("A").name());
            assertNull(editor(tabs.getTabComponentAt(1)));
            assertEquals(List.of("A", "Checkout"), controller.flows().stream().map(FlowDefinition::name).toList());
        });
    }
}
