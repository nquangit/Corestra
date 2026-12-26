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

    @Test void theListFollowsTheRunningStepUntilTheUserScrollsAway() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepListPanel list = new StepListPanel(controller);
            list.addNotify(); // validate() only lays out what has a peer
            list.setSize(320, 100); // the first two rows at most, never "c"
            layoutTree(list);
            javax.swing.JViewport view = all(list, javax.swing.JViewport.class).getFirst();
            list.setExecutionStatuses("A", Map.of("a", status(ManualRunProgress.State.RUNNING, 0)));
            list.setExecutionStatuses("A", Map.of("a", status(ManualRunProgress.State.COMPLETED, 200))); // an event of its own, as in a real run
            list.setExecutionStatuses("A", Map.of("a", status(ManualRunProgress.State.COMPLETED, 200), "d", status(ManualRunProgress.State.RUNNING, 0)));
            assertTrue(view.getViewPosition().y > 0, "follows the running step");
            view.setViewPosition(new java.awt.Point(0, 0)); // the user looks at the first step
            list.setExecutionStatuses("A", Map.of("a", status(ManualRunProgress.State.COMPLETED, 200), "c", status(ManualRunProgress.State.RUNNING, 0)));
            list.setExecutionStatuses("A", Map.of("c", status(ManualRunProgress.State.COMPLETED, 200), "d", status(ManualRunProgress.State.RUNNING, 0)));
            assertEquals(0, view.getViewPosition().y, "stays where the user put it");
        });
    }

    private static void layoutTree(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) for (java.awt.Component child : container.getComponents()) layoutTree(child);
    }

    @Test void theRowMenuButtonShowsOnlyOnTheHoveredOrSelectedRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.setSelectedStep(controller.activeFlow().steps().get(1));
            StepListPanel list = new StepListPanel(controller);
            List<StepListPanel.StepRow> rows = all(list, StepListPanel.StepRow.class);
            StepListPanel.StepRow row = rows.getFirst();
            row.setSize(400, 46);
            assertFalse(row.showsMore());
            assertTrue(rows.get(1).showsMore(), "selected");
            mouse(row, MouseEvent.MOUSE_ENTERED, 50);
            assertTrue(row.showsMore());
            mouse(row, MouseEvent.MOUSE_EXITED, 60); // onto a child of the same row
            assertTrue(row.showsMore());
            mouse(row, MouseEvent.MOUSE_EXITED, 500);
            assertFalse(row.showsMore());
        });
    }

    @Test void linesAndNamesLinkTheSelectedStepToTheStepsItGetsValuesFrom() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var steps = controller.activeFlow().steps();
            update(steps.get(0).withExtractRules(List.of(RuleRowTextTest.extract("t", dev.nquangit.corestra.flow.rule.ExtractRule.SourceSide.RESPONSE,
                    dev.nquangit.corestra.flow.rule.ExtractRule.ExtractorType.JSON_PATH, "token", "token", List.of(), null, null))), controller.activeFlow().rules());
            for (int i : new int[]{2, 3}) update(steps.get(i).withInjectRules(List.of(RuleRowTextTest.inject("t",
                    dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_HEADER, "X", dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.VARIABLE,
                    "token", "", dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy.OVERWRITE, List.of()))), controller.activeFlow().rules());
            StepListPanel list = new StepListPanel(controller, null, StepListPanel.Presentation.FLOWISE);
            controller.setSelectedStep(controller.activeFlow().steps().get(2));
            assertEquals(Arrays.asList("gives token", null, null, null), tags(list));
            controller.setSelectedStep(controller.activeFlow().steps().get(0));
            assertEquals(Arrays.asList(null, null, "uses token", "uses token"), tags(list));

            controller.setSelectedStep(controller.activeFlow().steps().get(2));
            list.setSize(420, 400);
            layout(list);
            ValueLanes lanes = all(list, ValueLanes.class).getFirst();
            assertTrue(lanes.getWidth() > 0);
            lanes.paint(new java.awt.image.BufferedImage(60, 400, java.awt.image.BufferedImage.TYPE_INT_RGB).createGraphics());
            int between = all(list, StepListPanel.StepRow.class).get(1).getY() + 20; // the line passes row 2
            int x = java.util.stream.IntStream.range(0, lanes.getWidth()).filter(at -> lanes.getToolTipText(at(lanes, at, between)) != null).findFirst().orElseThrow();
            assertTrue(lanes.getToolTipText(at(lanes, x, between)).startsWith("token: from step 1 · a, to Header X of step 3 · c"));
            lanes.dispatchEvent(at(lanes, x, between));
            assertEquals("a", controller.selectedStep().id());

            // Step 1 gives to 3 and 4: hiding 3 must not take the line to 4 away.
            all(list, StepListPanel.StepRow.class).get(2).setVisible(false);
            lanes.paint(new java.awt.image.BufferedImage(60, 400, java.awt.image.BufferedImage.TYPE_INT_RGB).createGraphics());
            int last = (int) all(list, StepListPanel.StepRow.class).get(3).getBounds().getCenterY();
            assertTrue(java.util.stream.IntStream.range(0, lanes.getWidth()).mapToObj(at -> lanes.getToolTipText(at(lanes, at, last)))
                    .anyMatch(text -> text != null && text.contains("step 4")));

            StepListPanel manual = new StepListPanel(controller);
            assertTrue(all(manual, ValueLanes.class).isEmpty());
        });
    }

    private static MouseEvent at(java.awt.Component target, int x, int y) {
        return new MouseEvent(target, MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false, MouseEvent.BUTTON1);
    }

    private static void layout(java.awt.Container root) {
        root.doLayout();
        for (java.awt.Component child : root.getComponents()) if (child instanceof java.awt.Container container) layout(container);
    }

    private static List<String> tags(StepListPanel list) {
        return all(list, StepListPanel.StepRow.class).stream().map(row -> all(row, javax.swing.JLabel.class).stream()
                .filter(label -> "stepValueTag".equals(label.getName())).map(javax.swing.JLabel::getText).findFirst().orElse(null)).toList();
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

    @Test void aFlowiseRowIs44PixelsAndNamesTheHostOnlyWhereItChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var other = new dev.nquangit.corestra.flow.StoredRequestTemplate("GET", "https", "id.other.test", 443, "/login", List.of(), "");
            update(controller.activeFlow().steps().get(2).withRequestTemplate(other), controller.activeFlow().rules());
            StepListPanel list = new StepListPanel(controller, null, StepListPanel.Presentation.FLOWISE);
            assertEquals(List.of(44, 44, 44, 44), all(list, StepListPanel.StepRow.class).stream().map(row -> row.getPreferredSize().height).toList());
            List<String> hosts = hosts(list);
            assertFalse(hosts.get(0).isEmpty(), "the first step");
            assertEquals("", hosts.get(1));
            assertEquals("id.other.test", hosts.get(2));
            assertFalse(hosts.get(3).isEmpty(), "back to the first host");

            // The row after the changed one must follow, although its own step did not change.
            update(controller.activeFlow().steps().get(3).withRequestTemplate(other), controller.activeFlow().rules());
            assertEquals("", hosts(list).get(3));
            update(controller.activeFlow().steps().get(2).withRequestTemplate(controller.activeFlow().steps().get(1).requestTemplate()), controller.activeFlow().rules());
            assertEquals(List.of("", "id.other.test"), hosts(list).subList(2, 4));
        });
    }

    @Test void aRunDoesNotFillTheRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (StepListPanel.Presentation presentation : StepListPanel.Presentation.values()) {
                StepListPanel list = new StepListPanel(controller, null, presentation);
                var before = all(list, StepListPanel.StepRow.class).getFirst().getBackground();
                list.setExecutionStatuses("A", Map.of("a", status(ManualRunProgress.State.FAILED, 403)));
                assertEquals(before, all(list, StepListPanel.StepRow.class).getFirst().getBackground());
            }
        });
    }

    @Test void aDeletedStepIsBackWithUndoWithoutAQuestion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepListPanel list = new StepListPanel(controller, null, StepListPanel.Presentation.FLOWISE);
            assertEquals(0, list.emptyAreaMenu().getComponentCount());
            FlowToolbarBarTest.item(list.rowMenu(controller.activeFlow().steps().get(1)), "Delete").doClick();
            assertEquals(List.of("a", "c", "d"), ids());
            FlowToolbarBarTest.item(list.emptyAreaMenu(), "Undo: Deleted step \"b\"").doClick();
            assertEquals(List.of("a", "b", "c", "d"), ids());
        });
    }

    @Test void theFilterHidesRowsButKeepsTheirPlacesAndTheSelectedStep() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StepListPanel list = new StepListPanel(controller, null, StepListPanel.Presentation.FLOWISE);
            var filter = all(list, dev.nquangit.corestra.ui.component.FilterField.class).getFirst();
            assertFalse(filter.getParent().isVisible(), "four steps need no filter");
            FlowDefinition flow = controller.activeFlow();
            List<FlowStep> many = new ArrayList<>(flow.steps());
            for (int i = 5; i <= 20; i++) many.add(StepListPanel.copyOf(flow.steps().getFirst(), "s" + i).withName("Step " + i));
            controller.updateFlow(new FlowDefinition("A", "A", "", true, many, flow.rules(), flow.aggregation(), flow.triggerConfig()));
            assertTrue(filter.getParent().isVisible());

            controller.setSelectedStep(null);
            filter.setText("step 1");
            assertEquals(List.of("Step 10", "Step 11", "Step 12", "Step 13", "Step 14", "Step 15", "Step 16", "Step 17", "Step 18", "Step 19"), shown(list));
            assertEquals("10 of 20", filter.countText());
            assertEquals(20, all(list, StepListPanel.StepRow.class).size(), "component index == step index");

            controller.setSelectedStep(many.get(1));
            assertEquals("b", shown(list).getFirst(), "Run step acts on it");
            assertEquals("10 of 20", filter.countText());

            StepListPanel.StepRow row = all(list, StepListPanel.StepRow.class).get(12);
            for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_DRAGGED, MouseEvent.MOUSE_RELEASED})
                row.dispatchEvent(new MouseEvent(row, id, 0, MouseEvent.BUTTON1_DOWN_MASK, 50, id == MouseEvent.MOUSE_PRESSED ? 5 : 300, 1, false, MouseEvent.BUTTON1));
            assertEquals(many.stream().map(FlowStep::id).toList(), ids(), "no reordering between hidden steps");

            filter.setText("nothing like this");
            var showAll = (javax.swing.JButton) all(list, javax.swing.JButton.class).stream().filter(b -> "stepFilterNoMatch".equals(b.getName())).findFirst().orElseThrow();
            assertTrue(showAll.isVisible());
            assertEquals("No step matches · Show all", showAll.getText());
            showAll.doClick();
            assertEquals(20, shown(list).size());
            assertFalse(showAll.isVisible());

            filter.setText("step 2");
            controller.updateFlow(flow);
            assertEquals(4, shown(list).size(), "no rows hidden by a filter that is not shown");
        });
    }

    private List<String> ids() { return controller.activeFlow().steps().stream().map(FlowStep::id).toList(); }

    private static List<String> hosts(StepListPanel list) {
        return all(list, javax.swing.JLabel.class).stream().filter(label -> "flowiseHost".equals(label.getName())).map(javax.swing.JLabel::getText).toList();
    }

    private List<String> shown(StepListPanel list) {
        List<StepListPanel.StepRow> rows = all(list, StepListPanel.StepRow.class);
        List<FlowStep> steps = controller.activeFlow().steps();
        return java.util.stream.IntStream.range(0, rows.size()).filter(i -> rows.get(i).isVisible()).mapToObj(i -> steps.get(i).name()).toList();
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
