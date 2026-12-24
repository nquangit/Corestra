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
