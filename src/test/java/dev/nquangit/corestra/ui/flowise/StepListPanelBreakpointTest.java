package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
class StepListPanelBreakpointTest {
    private MontoyaObjectFactory previous;
    private FlowWorkspaceController controller;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (proxy, method, args) -> FlowisePerformanceTest.value(method));
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
        controller.addFlow(FlowisePerformanceTest.flow("A"));
        controller.setActiveFlow(controller.flows().getFirst());
    }

    @AfterEach void tearDown() { ObjectFactoryLocator.FACTORY = previous; }

    @Test void gutterIsOptInAndClickTogglesTheStep() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var flowise = new StepListPanel(controller, null, StepListPanel.Presentation.FLOWISE);
            assertNull(named(flowise, "stepBreakpointGutter"));

            Set<String> breakpoints = new HashSet<>();
            flowise.setBreakpointGutter(true, breakpoints::contains, id -> {
                if (!breakpoints.add(id)) breakpoints.remove(id);
            });
            JButton gutter = (JButton) named(flowise, "stepBreakpointGutter");
            assertNotNull(gutter);
            assertEquals("Pause before this request", gutter.getToolTipText());
            gutter.doClick();
            assertEquals(Set.of(controller.activeFlow().steps().getFirst().id()), breakpoints);
            assertEquals(Boolean.TRUE, named(flowise, "stepBreakpointGutter").getClientProperty("breakpointActive"));
        });
    }

    @Test void optInContextMenuTogglesAndClearsBreakpointsWhileDefaultMenuStaysUnchanged() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                StepListPanel panel = new StepListPanel(controller);
                Method menuFor = StepListPanel.class.getDeclaredMethod("buildRowContextMenu", dev.nquangit.corestra.flow.FlowStep.class);
                menuFor.setAccessible(true);
                assertNull(item((JPopupMenu) menuFor.invoke(panel, controller.activeFlow().steps().getFirst()), "Toggle breakpoint"));

                Set<String> breakpoints = new HashSet<>();
                panel.setBreakpointGutter(true, breakpoints::contains, id -> {
                    if (!breakpoints.add(id)) breakpoints.remove(id);
                });
                JPopupMenu menu = (JPopupMenu) menuFor.invoke(panel, controller.activeFlow().steps().getFirst());
                item(menu, "Toggle breakpoint").doClick();
                assertEquals(1, breakpoints.size());
                item((JPopupMenu) menuFor.invoke(panel, controller.activeFlow().steps().getFirst()), "Clear all breakpoints").doClick();
                assertTrue(breakpoints.isEmpty());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static JComponent named(Component component, String name) {
        if (component instanceof JComponent c && name.equals(c.getName())) return c;
        if (component instanceof Container container) for (Component child : container.getComponents()) {
            JComponent found = named(child, name);
            if (found != null) return found;
        }
        return null;
    }

    private static JMenuItem item(JPopupMenu menu, String label) {
        for (Component component : menu.getComponents())
            if (component instanceof JMenuItem item && label.equals(item.getText())) return item;
        return null;
    }
}
