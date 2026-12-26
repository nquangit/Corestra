package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One bar: what changes a run is said beside Run, Stop stands where Run flow was, the status keeps its room. */
@ResourceLock("MontoyaObjectFactory")
class FlowToolbarBarTest {
    private FlowWorkspaceController controller;
    private FlowToolbar bar;

    @BeforeEach void setUp() throws Exception {
        open(null);
    }

    private void open(FlowEngine engine) throws Exception {
        FlowisePerformanceTest.store = new java.util.concurrent.ConcurrentHashMap<>();
        SwingUtilities.invokeAndWait(() -> {
            controller = new FlowWorkspaceController(new FlowRepository(FlowisePerformanceTest.persistence(),
                    new FlowSerializer(), new PersistenceMigrationService()), engine);
            FlowDefinition base = FlowisePerformanceTest.flow("A");
            List<FlowStep> steps = new ArrayList<>();
            for (int i = 1; i <= 5; i++) steps.add(StepListPanel.copyOf(base.steps().getFirst(), "s" + i).withSendModeOverride(null));
            controller.addFlow(new FlowDefinition("A", "A", "", true, steps, base.rules(), base.aggregation(), base.triggerConfig()));
            controller.setActiveFlow(controller.flows().getFirst());
            bar = new FlowToolbar(controller, null, null, null);
        });
    }

    private void via(int step, HttpSendMode mode) {
        controller.setSelectedStep(controller.activeFlow().steps().get(step - 1));
        controller.setSelectedStepSendModeOverride(mode);
    }

    @Test void aRouteOtherThanTheProjectSaysItsStepAndReach() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(bar.via.isVisible(), "every step follows Project settings");
            via(4, HttpSendMode.PROXY_PIPELINE);
            assertTrue(bar.via.isVisible());
            assertEquals("step 4 via Proxy", bar.via.getText());
            controller.setSelectedStep(controller.activeFlow().steps().getFirst());
            assertEquals("step 4 via Proxy", bar.via.getText(), "still said while another step is selected");
            via(2, HttpSendMode.PROXY_PIPELINE);
            assertEquals("steps 2, 4 via Proxy", bar.via.getText());
            via(1, HttpSendMode.STANDARD);
            assertEquals("3 steps with own route", bar.via.getText());
            for (int i = 1; i <= 5; i++) via(i, HttpSendMode.PROXY_PIPELINE);
            assertEquals("via Proxy", bar.via.getText());
            JPopupMenu one = bar.viaMenu();
            assertEquals(5, one.getComponentCount(), "one submenu per step with a route of its own");
        });
    }

    @Test void strictSitsInTheMenuAndBecomesAChipWhenOn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(bar.strictChip.isVisible());
            item(bar.moreMenu(), "Strict").doClick();
            assertTrue(bar.strict());
            assertTrue(bar.strictChip.isVisible());
            assertTrue(item(bar.moreMenu(), "Strict").isSelected());
        });
    }

    @Test void theMenuKeepsRenderAndSendViaAndSaysWhyTheyWait() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            controller.setSelectedStep(null);
            JMenuItem via = item(bar.moreMenu(), "Send via");
            assertFalse(via.isEnabled());
            assertTrue(via.getToolTipText().contains("Select a step"), via.getToolTipText());
            assertFalse(item(bar.moreMenu(), "Render").isEnabled());
            controller.setSelectedStep(controller.activeFlow().steps().get(2));
            assertTrue(item(bar.moreMenu(), "Send via (step 3)").isEnabled());
        });
    }

    @Test void stopTakesTheRunButtonsPlaceAndADoubleClickDoesNotStop() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(bar.runFlow.isVisible());
            assertFalse(bar.stop.isVisible());
            assertEquals(bar.runFlow.getPreferredSize(), bar.stop.getPreferredSize(), "nothing beside it moves");
            bar.lastRunStopClick = System.currentTimeMillis(); // the click that starts the run
            bar.execute(progress -> { release.await(); return ExecutionResult.success("A", "A", List.of()); },
                    new dev.nquangit.corestra.manual.ManualRunProgress(controller.activeFlow(), 0, 4, false), "Running flow…");
            assertFalse(bar.runFlow.isVisible());
            assertTrue(bar.stop.isVisible() && bar.stop.isEnabled());
            bar.stop.doClick();
            assertEquals("Stop", bar.stop.getText(), "second half of a double-click");
            bar.lastRunStopClick = 0;
            bar.stop.doClick();
            assertEquals("Stopping…", bar.stop.getText());
            assertFalse(bar.stop.isEnabled());
        });
        release.countDown();
        boolean[] back = {false};
        for (int i = 0; i < 150 && !back[0]; i++) {
            Thread.sleep(20);
            SwingUtilities.invokeAndWait(() -> back[0] = bar.runFlow.isVisible());
        }
        assertTrue(back[0]);
        assertTrue(System.currentTimeMillis() - bar.runEndedAt < 5_000, "a Stop aimed at the ended run must not start a new one");
    }

    private final MontoyaObjectFactory previous = ObjectFactoryLocator.FACTORY;

    @AfterEach void restoreFactory() {
        ObjectFactoryLocator.FACTORY = previous;
    }

    @Test void keysRunTheSelectedStepAndStopTheRun() throws Exception {
        CountDownLatch sent = new CountDownLatch(1), release = new CountDownLatch(1);
        JPanel scope = new JPanel();
        ObjectFactoryLocator.FACTORY = ManualTestMessages.factory();
        open(new FlowEngine(new ExtractionService(), new InjectionService(), request -> {
            sent.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("stopped");
        }));
        SwingUtilities.invokeAndWait(() -> {
            bar.bindKeys(scope);
            controller.setSelectedStep(null);
            press(scope, "ctrl ENTER");
            assertEquals("Select a step to run", bar.status.getText(), "a key that can do nothing says why");
            press(scope, "ctrl alt X"); // nothing runs: nothing happens
            assertTrue(bar.runFlow.isVisible());
            controller.setSelectedStep(controller.activeFlow().steps().get(1));
            assertTrue(bar.runStep.getToolTipText().contains("Ctrl+Enter"), bar.runStep.getToolTipText());
            press(scope, "ctrl ENTER");
            assertTrue(bar.stop.isVisible());
            assertTrue(bar.stop.getToolTipText().contains("Ctrl+Alt+X"), bar.stop.getToolTipText());
        });
        assertTrue(sent.await(10, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            press(scope, "ctrl alt X");
            assertEquals("Stopping…", bar.stop.getText());
        });
        boolean[] back = {false};
        for (int i = 0; i < 150 && !back[0]; i++) {
            Thread.sleep(20);
            SwingUtilities.invokeAndWait(() -> back[0] = bar.runFlow.isVisible());
        }
        release.countDown();
        assertTrue(back[0], "Stop ends the wait for the response");
    }

    private static void press(JPanel scope, String key) {
        Object name = scope.getInputMap(JPanel.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(KeyStroke.getKeyStroke(key));
        assertTrue(name != null, key + " is not bound");
        scope.getActionMap().get(name).actionPerformed(new java.awt.event.ActionEvent(scope, 0, key));
    }

    @Test void theStatusTakesTheFreeRoomAndItsFullTextIsInTheTooltip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String message = "HTTP 403: the voucher was refused because it was used by another order of this customer a moment ago";
            bar.showResult("A", ExecutionResult.failure("A", "A", List.of(new StepExecutionRecord("s2", "", "", 403, false, message, 0L, 1L, Map.of())), message));
            for (int width : new int[]{1240, 900}) {
                bar.setSize(width, bar.getPreferredSize().height);
                layout(bar);
                assertTrue(bar.status.getWidth() >= 120, width + " px: " + bar.status.getWidth());
            }
            assertTrue(bar.status.getToolTipText().replaceAll("\\s+", " ").contains(message), bar.status.getToolTipText());
            assertTrue(bar.status.getText().contains(message));
        });
    }

    private static void layout(java.awt.Container root) {
        root.doLayout();
        for (Component c : root.getComponents()) if (c instanceof java.awt.Container k) layout(k);
    }

    static JMenuItem item(JPopupMenu menu, String text) {
        for (Component c : menu.getComponents()) if (c instanceof JMenuItem i && i.getText().startsWith(text)) return i;
        throw new AssertionError(text + " not in " + java.util.Arrays.stream(menu.getComponents())
                .map(c -> c instanceof JMenuItem i ? i.getText() : c instanceof JLabel l ? l.getText() : "-").toList());
    }
}
