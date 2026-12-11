package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroup;
import dev.nquangit.corestra.flow.FlowGroups;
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

    private List<String> order() { return controller.flows().stream().map(FlowDefinition::id).toList(); }

    @Test void dropAddFlowAndDuplicateGroupReorderAndRegroupFlows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String id : List.of("A", "B", "C", "D")) controller.addFlow(FlowisePerformanceTest.flow(id));
            controller.setActiveFlow(flow("A"));
            ProjectSettingsRepository settings = new ProjectSettingsRepository(FlowisePerformanceTest.persistence());
            settings.save(settings.load().withFlowGroups(List.of(new FlowGroup("g", "Login", 2, false, List.of("B", "C")))));
            var tabs = new FlowTabsPanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()), null, new FlowExecutionLog());
            // Strip: A, [Login], B, C, D, +

            tabs.drop(new FlowGroups.Tab(flow("D"), null), 2, false); // D onto B's left half → joins Login before B
            assertEquals(List.of("A", "D", "B", "C"), order());
            assertEquals(List.of("B", "C", "D"), settings.load().flowGroups().getFirst().flowIds());

            FlowGroup login = settings.load().flowGroups().getFirst();
            tabs.drop(new FlowGroups.Label(login, 3), 0, false); // whole group before A
            assertEquals(List.of("D", "B", "C", "A"), order());

            tabs.drop(new FlowGroups.Tab(flow("B"), login), tabs.getTabCount() - 1, false); // onto "+" → end, ungrouped
            assertEquals(List.of("D", "C", "A", "B"), order());
            assertEquals(List.of("C", "D"), settings.load().flowGroups().getFirst().flowIds());

            tabs.addToGroup("B", "g"); // appended after the group's last flow
            assertEquals(List.of("D", "C", "B", "A"), order());

            tabs.duplicateGroup("g");
            List<FlowGroup> groups = settings.load().flowGroups();
            assertEquals(2, groups.size());
            assertEquals("Login (copy)", groups.get(1).name());
            assertEquals(2, groups.get(1).color());
            assertEquals(7, controller.flows().size());
            assertEquals(List.of("D", "C", "B"), order().subList(0, 3));
            assertEquals(groups.get(1).flowIds(), order().subList(3, 6)); // copies sit right after the original group
            assertEquals("A", order().getLast());
            assertEquals(List.of("D (copy)", "C (copy)", "B (copy)"), controller.flows().subList(3, 6).stream().map(FlowDefinition::name).toList());
        });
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
