package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.manual.ManualRunProgress;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.ui.component.UiPalette;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ResourceLock("MontoyaObjectFactory")
class StepListTimelineTest {
    private MontoyaObjectFactory previous;
    private FlowWorkspaceController controller;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = FlowisePerformanceTest.mock(MontoyaObjectFactory.class,
                (proxy, method, args) -> FlowisePerformanceTest.value(method));
        FlowisePerformanceTest.store = new ConcurrentHashMap<>();
        controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                new FlowSerializer(), new PersistenceMigrationService()));
        FlowDefinition base = FlowisePerformanceTest.flow("A");
        List<FlowStep> steps = new ArrayList<>();
        for (String id : List.of("a", "b", "c", "d")) {
            FlowStep step = base.steps().getFirst();
            steps.add(new FlowStep(id, id, true, "", step.requestTemplate(), List.of(), List.of(), List.of(),
                    FlowStep.StepErrorStrategy.FAIL_FLOW));
        }
        controller.addFlow(new FlowDefinition("A", "A", "", true, steps, base.rules(), base.aggregation(), base.triggerConfig()));
        controller.setActiveFlow(controller.flows().getFirst());
    }

    @AfterEach void tearDown() { ObjectFactoryLocator.FACTORY = previous; }

    @Test void numbersEveryStepAndColoursItByItsLastResult() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (StepListPanel.Presentation presentation : StepListPanel.Presentation.values()) {
                StepListPanel list = new StepListPanel(controller, null, presentation);
                list.setExecutionStatuses("A", Map.of(
                        "a", status(ManualRunProgress.State.COMPLETED, 200),
                        "b", status(ManualRunProgress.State.FAILED, 0),
                        "c", status(ManualRunProgress.State.RUNNING, 0)));
                List<StepListPanel.StepMarker> markers = all(list, StepListPanel.StepMarker.class);
                assertEquals(List.of("1", "2", "3", "4"), markers.stream().map(StepListPanel.StepMarker::getText).toList());
                assertEquals(Arrays.asList(UiPalette.Tone.OK, UiPalette.Tone.BAD, UiPalette.Tone.WARN, null),
                        markers.stream().map(marker -> marker.tone).toList(), presentation.name());
            }
        });
    }

    @Test void removeShowsOnlyOnTheHoveredOrSelectedRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.setSelectedStep(controller.activeFlow().steps().get(1));
            StepListPanel list = new StepListPanel(controller);
            List<StepListPanel.StepRow> rows = all(list, StepListPanel.StepRow.class);
            StepListPanel.StepRow row = rows.getFirst();
            row.setSize(400, 46);
            assertFalse(row.showsRemove());
            assertTrue(rows.get(1).showsRemove(), "selected");
            mouse(row, MouseEvent.MOUSE_ENTERED, 50);
            assertTrue(row.showsRemove());
            mouse(row, MouseEvent.MOUSE_EXITED, 60); // onto a child of the same row
            assertTrue(row.showsRemove());
            mouse(row, MouseEvent.MOUSE_EXITED, 500);
            assertFalse(row.showsRemove());
        });
    }

    @Test void oneStepEditReplacesOnlyItsRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (StepListPanel.Presentation presentation : StepListPanel.Presentation.values()) {
                StepListPanel list = new StepListPanel(controller, null, presentation);
                List<StepListPanel.StepRow> before = all(list, StepListPanel.StepRow.class);
                update(controller.activeFlow().steps().get(1).withName("Renamed " + presentation), controller.activeFlow().rules());
                List<StepListPanel.StepRow> after = all(list, StepListPanel.StepRow.class);
                assertEquals(List.of(true, false, true, true), same(before, after), presentation.name());
                assertTrue(after.get(1).getToolTipText().contains("Renamed " + presentation));
                assertEquals(List.of("1", "2", "3", "4"),
                        all(list, StepListPanel.StepMarker.class).stream().map(StepListPanel.StepMarker::getText).toList());
            }
        });
    }

    @Test void flowRulesShownOnRowsUpdateExactlyTheAffectedRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepListPanel list = new StepListPanel(controller, null, StepListPanel.Presentation.FLOWISE);
            var prod = new dev.nquangit.corestra.flow.TargetRule("prod", "Prod", true, "*", "https://prod.test", false, null, "", null, "");
            List<StepListPanel.StepRow> before = all(list, StepListPanel.StepRow.class);
            controller.updateActiveFlowRules(controller.activeFlow().rules().withTargetRules(List.of(prod)));
            List<StepListPanel.StepRow> targeted = all(list, StepListPanel.StepRow.class);
            assertEquals(List.of(false, false, false, false), same(before, targeted));
            assertTrue(targeted.stream().allMatch(row -> row.getToolTipText().contains("Target rule 'Prod' (flow)")));

            controller.updateActiveFlowRules(controller.activeFlow().rules().withExcludedSteps("prod", List.of("c")));
            List<StepListPanel.StepRow> skipped = all(list, StepListPanel.StepRow.class);
            assertEquals(List.of(true, true, false, true), same(targeted, skipped));
            assertFalse(skipped.get(2).getToolTipText().contains("Target rule"));

            controller.updateActiveFlowRules(controller.activeFlow().rules().withOrganizerLog(dev.nquangit.corestra.flow.OrganizerLogMode.OFF));
            assertEquals(List.of(false, false, false, false), same(skipped, all(list, StepListPanel.StepRow.class)));

            List<StepListPanel.StepRow> unchanged = all(list, StepListPanel.StepRow.class);
            controller.updateActiveFlowRules(controller.activeFlow().rules().withDefaultVariables(Map.of("id", "1")));
            assertEquals(List.of(true, true, true, true), same(unchanged, all(list, StepListPanel.StepRow.class)));
        });
    }

    @Test void anotherFlowWithEqualStepsRebuildsEveryRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition a = controller.activeFlow();
            FlowDefinition copy = new FlowDefinition("B", "B", "", true, a.steps(), a.rules(), a.aggregation(), a.triggerConfig());
            controller.addFlow(copy);
            StepListPanel list = new StepListPanel(controller, null, StepListPanel.Presentation.FLOWISE);
            list.setExecutionStatuses("A", Map.of("a", status(ManualRunProgress.State.COMPLETED, 200)));
            controller.setActiveFlow(copy);
            assertEquals(null, all(list, StepListPanel.StepMarker.class).getFirst().tone, "flow A's run is not shown on flow B");
        });
    }

    @Test void aRefusedSwitchGoesBackToTheStoredValue() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepListPanel list = new StepListPanel(controller);
            FlowisePerformanceTest.storeFull = true;
            try {
                var box = all(list, javax.swing.JCheckBox.class).getFirst();
                org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, box::doClick);
                assertTrue(all(list, javax.swing.JCheckBox.class).getFirst().isSelected());
                assertTrue(controller.activeFlow().steps().getFirst().enabled());
            } finally {
                FlowisePerformanceTest.storeFull = false;
            }
        });
    }

    private void update(FlowStep step, dev.nquangit.corestra.flow.FlowRuleSet rules) {
        FlowDefinition flow = controller.activeFlow();
        controller.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                flow.steps().stream().map(s -> s.id().equals(step.id()) ? step : s).toList(), rules, flow.aggregation(), flow.triggerConfig()));
    }

    private static List<Boolean> same(List<?> before, List<?> after) {
        assertEquals(before.size(), after.size());
        return java.util.stream.IntStream.range(0, before.size()).mapToObj(i -> before.get(i) == after.get(i)).toList();
    }

    private static ManualRunProgress.Status status(ManualRunProgress.State state, int code) {
        return new ManualRunProgress.Status(state, 1, code, "");
    }

    private static void mouse(Component target, int id, int x) {
        target.dispatchEvent(new MouseEvent(target, id, 0, 0, x, 10, 0, false));
    }

    private static <T> List<T> all(Component root, Class<T> type) {
        List<T> found = new ArrayList<>();
        if (type.isInstance(root)) found.add(type.cast(root));
        if (root instanceof Container container) for (Component child : container.getComponents()) found.addAll(all(child, type));
        return found;
    }
}
