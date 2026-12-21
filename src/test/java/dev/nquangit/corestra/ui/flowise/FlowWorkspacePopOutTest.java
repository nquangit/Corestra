package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.ui.component.CollapsibleTabs;
import dev.nquangit.corestra.ui.component.PopOutTestWindows;
import dev.nquangit.corestra.ui.component.PopOutWindow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ⧉ pop-out moves the real detail tabs to one window and docks them back where they were. */
@ResourceLock("MontoyaObjectFactory")
class FlowWorkspacePopOutTest {
    private MontoyaObjectFactory previous;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (p, m, a) -> FlowisePerformanceTest.value(m));
    }

    @AfterEach void tearDown() {
        ObjectFactoryLocator.FACTORY = previous;
    }

    @Test void flowSettingsShowsTheFlowViewOnAnEmptyFlow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var persistence = FlowisePerformanceTest.persistence();
            var controller = new FlowWorkspaceController(
                    new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()));
            FlowDefinition empty = new FlowDefinition("E", "E", "", true, List.of(),
                    dev.nquangit.corestra.flow.FlowRuleSet.empty(), dev.nquangit.corestra.flow.AggregationPlan.disabled(),
                    dev.nquangit.corestra.flow.FlowTriggerConfig.none());
            controller.addFlow(empty);
            controller.setActiveFlow(empty);
            var workspace = new FlowWorkspacePanel(controller, FlowisePerformanceTest.api(persistence), null, new FlowExecutionLog());
            Component view = field(workspace, "viewRegion");
            assertFalse(view.isVisible(), "empty flow: the capture card is shown");

            controller.showFlowSettings(true);
            assertTrue(view.isVisible(), "Flow settings opens over the flow view");

            controller.showFlowSettings(false);
            assertFalse(view.isVisible(), "closed: back to the capture card");
        });
    }

    @Test void popOutMovesTheTabsToOneWindowAndDocksThemBack() throws Exception {
        List<PopOutWindow> windows = new ArrayList<>();
        CollapsibleTabs[] split0 = new CollapsibleTabs[1];
        SwingUtilities.invokeAndWait(() -> {
            var persistence = FlowisePerformanceTest.persistence();
            var controller = new FlowWorkspaceController(
                    new FlowRepository(persistence, new FlowSerializer(), new PersistenceMigrationService()));
            FlowDefinition flow = FlowisePerformanceTest.flow("A");
            controller.addFlow(flow);
            controller.setActiveFlow(flow);
            controller.setSelectedStep(flow.steps().getFirst());
            var workspace = new FlowWorkspacePanel(controller, FlowisePerformanceTest.api(persistence), null, new FlowExecutionLog());
            workspace.popOutFactory = () -> { PopOutWindow w = PopOutTestWindows.headless(); windows.add(w); return w; };
            JTabbedPane tabs = field(workspace, "detailTabs");
            CollapsibleTabs split = field(workspace, "leftSplit");
            Container left = field(workspace, "leftColumn");
            Component steps = field(workspace, "stepList");
            Component rules = tabs.getComponentAt(FlowWorkspacePanel.RULES_TAB);
            tabs.setSelectedIndex(FlowWorkspacePanel.RULES_TAB);
            split.setMode(CollapsibleTabs.Mode.MAXIMIZED);

            workspace.popOut();
            assertTrue(workspace.isPoppedOut());
            assertFalse(SwingUtilities.isDescendingFrom(tabs, left), "tabs moved to the window");
            assertTrue(SwingUtilities.isDescendingFrom(steps, left), "steps keep the column");
            assertFalse(SwingUtilities.isDescendingFrom(split, left), "split leaves the column");
            assertTrue(SwingUtilities.isDescendingFrom(rules, tabs), "same Rules panel (highlight link)");
            assertEquals("Corestra · A › Step 1: Request", PopOutTestWindows.title(windows.getFirst()));

            workspace.popOut(); // again: focus, never a second window or a second move
            assertEquals(1, windows.size());
            assertTrue(workspace.isPoppedOut());

            windows.getFirst().close(); // window X
            assertFalse(workspace.isPoppedOut());
            assertTrue(SwingUtilities.isDescendingFrom(tabs, split), "tabs docked");
            assertTrue(SwingUtilities.isDescendingFrom(split, left));
            assertSame(steps, split.getTopComponent());
            assertEquals(FlowWorkspacePanel.RULES_TAB, tabs.getSelectedIndex());

            workspace.popOut(); // reuses the window
            assertEquals(1, windows.size());
            windows.getFirst().close();
            split0[0] = split;
        });
        SwingUtilities.invokeAndWait(() -> { }); // the queued mode restore
        assertEquals(CollapsibleTabs.Mode.MAXIMIZED, split0[0].mode());
    }

    @Test void titleNamesFlowAndStep() {
        FlowDefinition flow = FlowisePerformanceTest.flow("A");
        assertEquals("Corestra · A › Step 1: Request", FlowWorkspacePanel.popOutTitle(flow, flow.steps().getFirst()));
        assertEquals("Corestra · A", FlowWorkspacePanel.popOutTitle(flow, null));
        assertEquals("Corestra · no flow", FlowWorkspacePanel.popOutTitle(null, null));
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object target, String name) {
        try {
            Field f = FlowWorkspacePanel.class.getDeclaredField(name);
            f.setAccessible(true);
            return (T) f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
