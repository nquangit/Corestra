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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
            assertEquals(List.of("D", "C", "B"), controller.flows().subList(3, 6).stream().map(FlowDefinition::name).toList());
        });
    }

    @Test void aRefusedDuplicateGroupAddsNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String id : List.of("A", "B", "C")) controller.addFlow(FlowisePerformanceTest.flow(id));
            ProjectSettingsRepository settings = new ProjectSettingsRepository(FlowisePerformanceTest.persistence());
            List<FlowGroup> groups = List.of(new FlowGroup("g", "Login", 2, false, List.of("B", "C")));
            settings.save(settings.load().withFlowGroups(groups));
            var tabs = tabs();
            FlowisePerformanceTest.storeFull = true;
            try {
                org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> tabs.duplicateGroup("g"));
            } finally {
                FlowisePerformanceTest.storeFull = false;
            }
            assertEquals(List.of("A", "B", "C"), order());
            assertEquals(groups, settings.load().flowGroups());
        });
    }

    @Test void aStepEditRebuildsNoTabAndReadsTheSettingsOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.replaceAll(java.util.stream.IntStream.range(0, 30).mapToObj(i -> FlowisePerformanceTest.flow("F" + i)).toList());
            controller.setActiveFlow(flow("F3"));
            ProjectSettingsRepository settings = new ProjectSettingsRepository(FlowisePerformanceTest.persistence());
            settings.save(settings.load().withFlowGroups(List.of(new FlowGroup("g", "Login", 0, false, List.of("F1", "F2")))));
            var tabs = tabs();
            List<java.awt.Component> before = components(tabs);
            FlowisePerformanceTest.reads = 0;
            var step = flow("F3").steps().getFirst().withNotes("edited");
            controller.updateFlow(with(flow("F3"), "F3", true, List.of(step)));
            assertEquals(before, components(tabs), "no tab is rebuilt");
            assertTrue(FlowisePerformanceTest.reads <= 5, "settings reads: " + FlowisePerformanceTest.reads);

            // The strip still selects the flow as it is now, not the one it was built from.
            controller.setActiveFlow(flow("F4"));
            tabs.setSelectedIndex(4); // F0, [Login], F1, F2, F3
            assertEquals("F3", controller.activeFlow().id());
            assertEquals("edited", controller.selectedStep().notes());
        });
    }

    @Test void renameColourGroupOrderAndEnabledStillUpdateTheStrip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String id : List.of("A", "B", "C")) controller.addFlow(FlowisePerformanceTest.flow(id));
            controller.setActiveFlow(flow("A"));
            ProjectSettingsRepository settings = new ProjectSettingsRepository(FlowisePerformanceTest.persistence());
            var tabs = tabs();
            controller.updateFlow(with(flow("B"), "Renamed", true, flow("B").steps()));
            assertEquals("Renamed", name(tabs, 1));

            java.awt.Component coloured = tabs.getTabComponentAt(1);
            ((javax.swing.JMenu) item(tabs.tabMenu("B"), "Change Color")).getItem(3).doClick();
            assertNotSame(coloured, tabs.getTabComponentAt(1));

            controller.reorderFlows(List.of("C", "A", "B"));
            assertEquals(List.of("C", "A", "Renamed"), List.of(name(tabs, 0), name(tabs, 1), name(tabs, 2)));

            controller.updateFlow(with(flow("B"), "Renamed", false, flow("B").steps()));
            item(tabs.tabMenu("B"), "Enable").doClick(); // the menu follows the flow although its tab was not rebuilt
            assertTrue(flow("B").enabled());

            settings.save(settings.load().withFlowGroups(List.of(new FlowGroup("g", "Login", 0, false, List.of("C")))));
            controller.setLastExecutionResult(null);
            assertEquals(5, tabs.getTabCount()); // label, C, A, B, +
            java.awt.Component label = tabs.getTabComponentAt(0), member = tabs.getTabComponentAt(1);
            settings.save(settings.load().withFlowGroups(List.of(new FlowGroup("g", "Login", 5, false, List.of("C")))));
            controller.setLastExecutionResult(null);
            assertNotSame(label, tabs.getTabComponentAt(0), "group colour");
            assertNotSame(member, tabs.getTabComponentAt(1), "group colour on its flows");
        });
    }

    @Test void duplicateFromTheMenuCopiesTheFlowAsItIsNow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(FlowisePerformanceTest.flow("A"));
            var tabs = tabs();
            controller.updateFlow(with(flow("A"), "A", true, List.of(flow("A").steps().getFirst().withNotes("latest"))));
            item(tabs.tabMenu("A"), "Duplicate").doClick();
            assertEquals("latest", controller.flows().getLast().steps().getFirst().notes());
        });
    }

    @Test void deletingAFlowNamesWhatRunsIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String id : List.of("A", "B", "C")) controller.addFlow(FlowisePerformanceTest.flow(id));
            var trigger = new dev.nquangit.corestra.flow.control.StepAction("t", "Run A", true,
                    dev.nquangit.corestra.flow.control.StepActionType.TRIGGER_FLOW, java.util.Map.of("flowId", "A"));
            var rule = new dev.nquangit.corestra.flow.control.StepConditionActionRule("r", "Always", true,
                    dev.nquangit.corestra.flow.control.ConditionMatchPolicy.ALL, List.of(), List.of(trigger));
            FlowDefinition b = flow("B");
            controller.updateFlow(with(b, "Checkout", true, List.of(b.steps().getFirst().withConditionActionRules(List.of(rule)))));
            var access = new dev.nquangit.corestra.access.repository.InMemoryAccessRepository();
            access.saveAuthProvider(new dev.nquangit.corestra.auth.AuthProvider("shop", "Shop", "", true, "A", "", "A",
                    List.of(), List.of(), List.of(), null, null));
            var ui = new dev.nquangit.corestra.ui.access.AccessUiController(access);
            ui.setSessionFlowUsers(id -> "A".equals(id) ? List.of("Session profile \"General\" (login)") : List.of());
            var tabs = new FlowTabsPanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()), ui, new FlowExecutionLog());

            var row = new dev.nquangit.corestra.access.matrix.AccessTestCase("row", "Read order", "tpl", "", "",
                    new dev.nquangit.corestra.access.matrix.SetupConfig(dev.nquangit.corestra.access.matrix.SetupMode.RUN_SETUP_FLOW, "C", "", "", null, null),
                    dev.nquangit.corestra.access.matrix.TargetBinding.empty(), null, List.of(), true, null, 0);
            access.saveTestCase(row);
            assertEquals(List.of("Flow \"Checkout\"", "Auth Provider \"Shop\" (login, validate)", "Session profile \"General\" (login)"),
                    tabs.usersOf("A"));
            assertEquals(List.of("1 Matrix row (setup or teardown): Read order"), tabs.usersOf("C"));
            assertEquals(List.of(), tabs.usersOf("B"));
        });
    }

    @Test void theCloseButtonDeletesTheFlowAsItIsNow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.addFlow(with(FlowisePerformanceTest.flow("A"), "A", true, List.of()));
            List<FlowDefinition> deleted = new java.util.ArrayList<>();
            FlowTabsPanel.Host host = FlowisePerformanceTest.mock(FlowTabsPanel.Host.class, (proxy, method, args) -> switch (method.getName()) {
                case "groups", "flowMenu", "groupMenu" -> List.of();
                case "canEdit", "canSelect" -> true;
                case "delete" -> { deleted.add((FlowDefinition) args[0]); yield null; }
                default -> null;
            });
            var tabs = new FlowTabsPanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()), host);
            controller.updateFlow(FlowisePerformanceTest.flow("A")); // now one step: the tab itself is not rebuilt
            ((javax.swing.JButton) ((java.awt.Container) tabs.getTabComponentAt(0)).getComponent(1)).doClick();
            assertEquals(1, deleted.getFirst().steps().size());
        });
    }

    private FlowTabsPanel tabs() {
        return new FlowTabsPanel(controller, FlowisePerformanceTest.api(FlowisePerformanceTest.persistence()), null, new FlowExecutionLog());
    }

    private static FlowDefinition with(FlowDefinition flow, String name, boolean enabled, List<dev.nquangit.corestra.flow.FlowStep> steps) {
        return new FlowDefinition(flow.id(), name, flow.description(), enabled, steps, flow.rules(), flow.aggregation(), flow.triggerConfig());
    }

    private static List<java.awt.Component> components(FlowTabsPanel tabs) {
        return java.util.stream.IntStream.range(0, tabs.getTabCount()).mapToObj(tabs::getTabComponentAt).toList();
    }

    private static String name(FlowTabsPanel tabs, int index) {
        return ((javax.swing.JLabel) ((java.awt.Container) tabs.getTabComponentAt(index)).getComponent(0)).getText();
    }

    private static javax.swing.JMenuItem item(javax.swing.JPopupMenu menu, String label) {
        for (java.awt.Component c : menu.getComponents()) if (c instanceof javax.swing.JMenuItem item && label.equals(item.getText())) return item;
        throw new AssertionError(label);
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
