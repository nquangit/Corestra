package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroup;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Flow tabs render group labels and hide collapsed groups' flows (except the active one). */
@ResourceLock("MontoyaObjectFactory")
class FlowTabsGroupTest {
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

    private FlowDefinition flow(String id) {
        return controller.flows().stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow();
    }

    @Test void collapsedGroupKeepsOnlyTheActiveFlowAndLabelSelectionIsIgnored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String id : List.of("A", "B", "C")) controller.addFlow(FlowisePerformanceTest.flow(id));
            controller.setActiveFlow(flow("C"));
            ProjectSettingsRepository settings = new ProjectSettingsRepository(FlowisePerformanceTest.persistence());
            settings.save(settings.load().withFlowGroups(List.of(new FlowGroup("g", "Login", 0, false, List.of("A", "B")))));

            var tabs = new FlowTabsPanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()), null, new FlowExecutionLog());
            assertEquals(5, tabs.getTabCount()); // label, A, B, C, +
            assertEquals(3, tabs.getSelectedIndex());

            settings.save(settings.load().withFlowGroups(List.of(new FlowGroup("g", "Login", 0, true, List.of("A", "B")))));
            controller.setActiveFlow(flow("A")); // refresh re-reads the groups
            assertEquals(4, tabs.getTabCount()); // label, A (active), C, +
            assertEquals(1, tabs.getSelectedIndex());

            controller.setActiveFlow(flow("C"));
            assertEquals(3, tabs.getTabCount()); // label, C, +

            tabs.setSelectedIndex(0); // keyboard onto the group label
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> assertEquals("C", controller.activeFlow().id()));
    }
}
