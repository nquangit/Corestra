package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowToolbarTest {
    @org.junit.jupiter.api.BeforeEach void emptyStore() {
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>(); // shared by the test classes of one JVM
    }

    private static FlowDefinition flow() {
        FlowDefinition base = FlowisePerformanceTest.flow("A");
        FlowStep first = base.steps().getFirst();
        List<FlowStep> steps = List.of(first, StepListPanel.copyOf(first, "s2"), StepListPanel.copyOf(first, "s3"));
        return new FlowDefinition(base.id(), base.name(), "", true, steps, base.rules(),
                new dev.nquangit.corestra.flow.AggregationPlan(true, dev.nquangit.corestra.flow.AggregationPlan.Mode.values()[0], "s3", List.of(), false),
                base.triggerConfig());
    }

    @Test void runFromHereKeepsTheTailAndTheFlowIdentityWithoutAggregation() {
        FlowDefinition tail = FlowToolbar.fromStep(flow(), "s2");
        assertEquals(List.of("s2", "s3"), tail.steps().stream().map(FlowStep::id).toList());
        assertEquals("A", tail.id());
        assertFalse(tail.aggregation().enabled());
        assertTrue(FlowToolbar.fromStep(flow(), "gone").steps().isEmpty());
    }

    @Test void carryOverAddsTheLastRunValuesOfTheSameFlowOverTheRunContext() {
        ExecutionContext context = ExecutionContext.start("run", "A", Map.of(), 0L).withVariable("csrf", "fresh").withVariable("user", "bob");
        ExecutionResult last = ExecutionResult.success("A", "A", List.of(), List.of(), context, "");
        Map<String, String> merged = FlowToolbar.carryOver(last, "A", Map.of("user", "alice", "env.host", "x"));
        assertEquals("fresh", merged.get("csrf"));
        assertEquals("bob", merged.get("user"), "extracted values win over Run Context values");
        assertEquals("x", merged.get("env.host"));
        assertEquals(Map.of("user", "alice"), FlowToolbar.carryOver(last, "other", Map.of("user", "alice")));
        assertEquals(Map.of(), FlowToolbar.carryOver(null, "A", Map.of()));
    }

    @Test void renderDoesNotClaimToShowTheSession() {
        var persistence = FlowisePerformanceTest.persistence();
        var controller = new FlowWorkspaceController(new dev.nquangit.corestra.persistence.FlowRepository(persistence,
                new dev.nquangit.corestra.persistence.FlowSerializer(), new dev.nquangit.corestra.persistence.PersistenceMigrationService()));
        String tip = FlowToolbar.RENDER_TIP;
        assertTrue(tip.contains("Session Handler") && tip.contains("not shown"), tip);
    }

    @Test void strictIsRememberedPerFlow() {
        var persistence = FlowisePerformanceTest.persistence();
        var controller = new FlowWorkspaceController(new dev.nquangit.corestra.persistence.FlowRepository(persistence,
                new dev.nquangit.corestra.persistence.FlowSerializer(), new dev.nquangit.corestra.persistence.PersistenceMigrationService()));
        var a = FlowisePerformanceTest.flow("A"); var b = FlowisePerformanceTest.flow("B");
        controller.addFlow(a); controller.addFlow(b); controller.setActiveFlow(a);
        FlowToolbar toolbar = new FlowToolbar(controller, null, null, null);

        toolbar.setStrict(true);
        controller.setActiveFlow(b);
        assertFalse(toolbar.strict(), "another flow starts with Strict off");
        controller.setActiveFlow(a);
        assertTrue(toolbar.strict());
    }

    @Test void theRunStatusBelongsToTheFlowThatRan() {
        var persistence = FlowisePerformanceTest.persistence();
        var controller = new FlowWorkspaceController(new dev.nquangit.corestra.persistence.FlowRepository(persistence,
                new dev.nquangit.corestra.persistence.FlowSerializer(), new dev.nquangit.corestra.persistence.PersistenceMigrationService()));
        var a = FlowisePerformanceTest.flow("A"); var b = FlowisePerformanceTest.flow("B");
        controller.addFlow(a); controller.addFlow(b); controller.setActiveFlow(a);
        FlowToolbar toolbar = new FlowToolbar(controller, null, null, null);

        toolbar.showResult("A", ExecutionResult.success("A", "A", List.of()));
        assertTrue(toolbar.status.getText().matches("Last run: OK · \\d\\d:\\d\\d · 0 steps"), toolbar.status.getText());
        controller.setActiveFlow(b);
        assertFalse(toolbar.status.isVisible(), "B never ran");
        controller.setActiveFlow(a);
        assertTrue(toolbar.status.isVisible() && toolbar.status.getText().startsWith("Last run: OK"));
    }

    @Test void anotherFlowStopsSayingRunningWhenTheRunEnds() throws Exception {
        var persistence = FlowisePerformanceTest.persistence();
        var controller = new FlowWorkspaceController(new dev.nquangit.corestra.persistence.FlowRepository(persistence,
                new dev.nquangit.corestra.persistence.FlowSerializer(), new dev.nquangit.corestra.persistence.PersistenceMigrationService()));
        var a = FlowisePerformanceTest.flow("A"); var b = FlowisePerformanceTest.flow("B");
        controller.addFlow(a); controller.addFlow(b); controller.setActiveFlow(a);
        FlowToolbar toolbar = new FlowToolbar(controller, null, null, null);
        var release = new java.util.concurrent.CountDownLatch(1);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            toolbar.execute(progress -> { release.await(); return ExecutionResult.success("A", "A", List.of()); },
                    new dev.nquangit.corestra.manual.ManualRunProgress(a, 0, 0, false), "Running…");
            controller.setActiveFlow(b);
            assertTrue(toolbar.status.getText().startsWith("Running ‘A’"), toolbar.status.getText());
        });
        release.countDown();
        boolean[] shown = {true};
        for (int i = 0; i < 150 && shown[0]; i++) {
            Thread.sleep(20);
            javax.swing.SwingUtilities.invokeAndWait(() -> shown[0] = toolbar.status.isVisible());
        }
        assertFalse(shown[0], "B never ran");
    }

    @Test void aStepThatNeverRanSaysWhatIsShownInstead() {
        assertEquals("Not run yet: showing the template and the saved response", LastRunPreview.notRun(true, true, true));
        assertEquals("Not run yet: showing the template", LastRunPreview.notRun(true, false, true));
        assertEquals("Not run yet: showing no response, none was saved", LastRunPreview.notRun(false, true, false));
    }

    @Test void renderIsShownAsRenderedNotAsAFailure() {
        var rendered = new dev.nquangit.corestra.flow.execution.FlowExecutionLog.Entry("r", "f", "F", "s", false,
                dev.nquangit.corestra.flow.execution.StepExecutor.RENDERED_MESSAGE, 0, 0L, 0L, "GET / HTTP/1.1", "", null);
        assertEquals("RENDERED (not sent)", FlowLogPanel.outcome(rendered));
        var failed = new dev.nquangit.corestra.flow.execution.FlowExecutionLog.Entry("r", "f", "F", "s", false,
                "timeout", 0, 0L, 0L, "GET / HTTP/1.1", "", null);
        assertEquals("FAIL", FlowLogPanel.outcome(failed));
    }
}
