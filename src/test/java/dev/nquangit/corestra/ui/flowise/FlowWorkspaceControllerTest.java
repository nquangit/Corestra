package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.persistence.Persistence;
import burp.api.montoya.persistence.PersistedObject;
import burp.api.montoya.persistence.Preferences;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.HttpSendMode;
import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FlowWorkspaceControllerTest {

    private static final StoredRequestTemplate TEMPLATE =
            new StoredRequestTemplate("GET", "https", "example.com", 443, "/", List.of(), "");

    private InMemoryPersistence persistence;
    private FlowWorkspaceController controller;

    @BeforeEach
    void setUp() {
        persistence = new InMemoryPersistence();
        controller = new FlowWorkspaceController(flowRepository(persistence));
    }

    @Test
    void aFlowSavedWhileTheUserIsAskedIsTheOneShown() {
        FlowStep one = new FlowStep("s1", "One", true, "", TEMPLATE, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        FlowDefinition flow = new FlowDefinition("f", "F", "", true, List.of(one), null, null, null);
        controller.addFlow(flow);
        controller.addSelectionVeto((f, s) -> {
            controller.updateFlow(new FlowDefinition("f", "F", "", true, List.of(one.withName("Saved")), null, null, null));
            return true;
        });

        assertTrue(controller.setActiveFlow(flow, one));

        assertEquals("Saved", controller.activeFlow().steps().getFirst().name());
        assertEquals("Saved", controller.selectedStep().name());
    }

    @Test
    void triggerSessionControlsSaveRestoreAndPreserveScopeAndCriteria() throws Exception {
        var criteria = List.of(new dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion(
                dev.nquangit.corestra.flow.StepTriggerRule.MatchCriterion.MatchType.HEADER, "X-User", "^x$"));
        var rule = new dev.nquangit.corestra.flow.StepTriggerRule(true, List.of("REPEATER"), criteria,
                dev.nquangit.corestra.flow.StepTriggerRule.ExecutionScope.FULL_FLOW, "");
        var panelRef = new java.util.concurrent.atomic.AtomicReference<TriggerPanel>();
        var checkboxRef = new java.util.concurrent.atomic.AtomicReference<javax.swing.JCheckBox>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                var initial = flow("f1", "Flow", List.of(step("s1", "One").withTriggerRule(rule), step("s2", "Two")));
                controller.addFlow(initial); controller.setActiveFlow(initial);
                TriggerPanel panel = new TriggerPanel(controller);
                var checkField = TriggerPanel.class.getDeclaredField("inheritSessionBox"); checkField.setAccessible(true);
                var checkbox = (javax.swing.JCheckBox) checkField.get(panel);
                panelRef.set(panel); checkboxRef.set(checkbox);
                assertFalse(checkbox.isSelected()); assertFalse(panel.sessionOrigins.isEnabled());
                checkbox.doClick(); assertTrue(controller.selectedStep().triggerRule().inheritSession());
                panel.sessionOrigins.input().setText("https://API.TEST, https://files.test:8443,");
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        SwingUtilities.invokeAndWait(() -> { }); // chips are committed on the next EDT turn
        SwingUtilities.invokeAndWait(() -> {
            TriggerPanel panel = panelRef.get();
            var checkbox = checkboxRef.get();
            var saved = controller.selectedStep().triggerRule();
            assertEquals(List.of("https://api.test:443", "https://files.test:8443"), saved.sessionOrigins());
            assertEquals(criteria, saved.criteria()); assertEquals(rule.scope(), saved.scope());
            assertEquals(saved, flowRepository(persistence).loadAll().getFirst().steps().getFirst().triggerRule());
            controller.setSelectedStep(controller.activeFlow().steps().get(1));
            assertFalse(checkbox.isSelected()); assertEquals(List.of(), panel.sessionOrigins.getValues());
            assertFalse(controller.selectedStep().triggerRule().inheritSession());
            controller.setSelectedStep(controller.activeFlow().steps().getFirst());
            assertTrue(checkbox.isSelected());
            assertEquals(List.of("https://api.test:443", "https://files.test:8443"), panel.sessionOrigins.getValues());
            controller.setActiveFlow(null); assertFalse(checkbox.isEnabled()); assertFalse(panel.sessionOrigins.isEnabled());
        });
    }

    @Test
    void sendViaMenuChangesOnlyTheClickedStepAndShowsItsCurrentChoice() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition initial = flow("f1", "Flow", List.of(step("s1", "One"), step("s2", "Two")));
            controller.addFlow(initial);
            controller.setActiveFlow(initial);
            controller.setSelectedStep(initial.steps().getFirst());
            javax.swing.JMenu menu = RequestSendModeControl.menu(controller, initial.steps().get(1));
            assertEquals("Send via", menu.getText());
            assertEquals(3, menu.getItemCount());
            assertTrue(menu.getItem(0).isSelected());
            menu.getItem(2).doClick();
            assertEquals(HttpSendMode.PROXY_PIPELINE, controller.activeFlow().steps().get(1).sendModeOverride());
            assertNull(controller.activeFlow().steps().getFirst().sendModeOverride());
            assertEquals("s2", controller.selectedStep().id());
            assertTrue(RequestSendModeControl.menu(controller, controller.activeFlow().steps().get(1)).getItem(2).isSelected());
        });
    }

    @Test
    void routeSelectorSavesOnlySelectedRequestAndRestoresInheritanceWithoutChangingOtherSteps() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FlowDefinition initial = flow("f1", "Flow", List.of(step("s1", "One"), step("s2", "Two")));
            controller.addFlow(initial);
            controller.setActiveFlow(initial);
            controller.setSelectedStep(initial.steps().getFirst());
            RequestSendModeControl control = new RequestSendModeControl(controller);
            var combo = control.selector();
            assertTrue(combo.isEnabled());
            assertEquals("Default", combo.getSelected().toString());
            combo.setSelected(RequestSendModeControl.Choice.PROXY);
            assertEquals(HttpSendMode.PROXY_PIPELINE, controller.selectedStep().sendModeOverride());
            assertNull(controller.activeFlow().steps().get(1).sendModeOverride());
            FlowDefinition restored = flowRepository(persistence).loadAll().getFirst();
            assertEquals(HttpSendMode.PROXY_PIPELINE, restored.steps().getFirst().sendModeOverride());
            controller.setSelectedStep(controller.activeFlow().steps().get(1));
            assertEquals("Default", combo.getSelected().toString());
            combo.setSelected(RequestSendModeControl.Choice.STANDARD);
            assertEquals(HttpSendMode.STANDARD, controller.selectedStep().sendModeOverride());
            controller.setSelectedStep(controller.activeFlow().steps().getFirst());
            assertEquals("Proxy", combo.getSelected().toString());
            combo.setSelected(RequestSendModeControl.Choice.PROJECT);
            assertNull(controller.selectedStep().sendModeOverride());
            assertEquals(HttpSendMode.STANDARD, controller.activeFlow().steps().get(1).sendModeOverride());
            controller.setSelectedStep(step("foreign", "Not in this flow"));
            assertFalse(combo.isEnabled());
            controller.setSelectedStepSendModeOverride(HttpSendMode.PROXY_PIPELINE);
            assertNull(controller.activeFlow().steps().getFirst().sendModeOverride());
        });
    }

    // -------------------------------------------------------------------------
    // Initial state
    // -------------------------------------------------------------------------

    @Test
    void startsWithNoFlows() {
        assertTrue(controller.flows().isEmpty());
    }

    @Test
    void loadsExistingFlowsFromRepository() {
        FlowDefinition flow = emptyFlow("f1", "Flow 1");
        FlowRepository repo = flowRepository(persistence);
        repo.saveAll(List.of(flow));
        controller = new FlowWorkspaceController(repo);
        assertEquals(1, controller.flows().size());
        assertEquals("f1", controller.flows().get(0).id());
    }

    @Test
    void activeFlowIsNullInitially() {
        assertNull(controller.activeFlow());
    }

    @Test
    void selectedStepIsNullInitially() {
        assertNull(controller.selectedStep());
    }

    @Test
    void lastExecutionResultIsNullInitially() {
        assertNull(controller.lastExecutionResult());
    }

    // -------------------------------------------------------------------------
    // addFlow
    // -------------------------------------------------------------------------

    @Test
    void addFlowAppendsToList() {
        controller.addFlow(emptyFlow("f1", "Flow 1"));
        assertEquals(1, controller.flows().size());
    }

    @Test
    void addFlowPersists() {
        controller.addFlow(emptyFlow("f1", "Flow 1"));
        assertEquals(1, flowRepository(persistence).loadAll().size());
    }

    @Test
    void addFlowNotifiesListeners() {
        AtomicInteger count = new AtomicInteger();
        controller.addFlowChangeListener(count::incrementAndGet);
        controller.addFlow(emptyFlow("f1", "F"));
        assertEquals(1, count.get());
    }

    // -------------------------------------------------------------------------
    // removeFlow
    // -------------------------------------------------------------------------

    @Test
    void removeFlowDropsFromList() {
        FlowDefinition flow = emptyFlow("f1", "F");
        controller.addFlow(flow);
        controller.removeFlow(flow);
        assertTrue(controller.flows().isEmpty());
    }

    @Test
    void removeActiveFlowClearsSelection() {
        FlowDefinition flow = emptyFlow("f1", "F");
        controller.addFlow(flow);
        controller.setActiveFlow(flow);
        controller.removeFlow(flow);
        assertNull(controller.activeFlow());
        assertNull(controller.selectedStep());
    }

    // -------------------------------------------------------------------------
    // updateFlow
    // -------------------------------------------------------------------------

    @Test
    void updateFlowReplacesByIdInList() {
        controller.addFlow(emptyFlow("f1", "Original"));
        controller.updateFlow(emptyFlow("f1", "Renamed"));
        assertEquals("Renamed", controller.flows().get(0).name());
    }

    @Test
    void updateActiveFlowUpdatesActiveReference() {
        FlowDefinition flow = emptyFlow("f1", "F");
        controller.addFlow(flow);
        controller.setActiveFlow(flow);
        controller.updateFlow(emptyFlow("f1", "Renamed"));
        assertEquals("Renamed", controller.activeFlow().name());
    }

    @Test
    void updateFlowThrowsWhenIdNotFound() {
        assertThrows(IllegalArgumentException.class,
                () -> controller.updateFlow(emptyFlow("unknown", "X")));
    }

    // -------------------------------------------------------------------------
    // Failed saves and failing listeners
    // -------------------------------------------------------------------------

    @Test
    void failedSaveKeepsMemoryEqualToTheStoreTellsViewsAndSaysWhy() {
        FlowDefinition first = flow("f1", "Login", List.of(step("s1", "One"), step("s2", "Two")));
        FlowDefinition second = flow("f2", "Order", List.of());
        controller.addFlow(first);
        controller.addFlow(second);
        controller.setActiveFlow(first);
        controller.setSelectedStep(first.steps().get(1));
        FlowStep selected = controller.selectedStep();
        List<FlowDefinition> stored = controller.flows();
        AtomicInteger shown = new AtomicInteger();
        controller.addFlowChangeListener(shown::incrementAndGet);
        var log = new dev.nquangit.corestra.diagnostics.CorestraLog();
        var previousLog = dev.nquangit.corestra.diagnostics.CorestraLog.installed().orElse(null);
        dev.nquangit.corestra.diagnostics.CorestraLog.install(log);
        try {
            persistence.full = true;
            List<Runnable> saves = List.of(
                    () -> controller.updateFlow(flow("f1", "Renamed", List.of())),
                    () -> controller.addFlow(flow("f3", "New", List.of())),
                    () -> controller.removeFlow(first),
                    () -> controller.reorderFlows(List.of("f2", "f1")),
                    () -> controller.replaceAll(List.of(second)));
            for (int i = 0; i < saves.size(); i++) {
                var failure = assertThrows(IllegalStateException.class, saves.get(i)::run);
                assertTrue(failure.getMessage().contains("project file is full"), failure.getMessage());
                assertEquals(stored, controller.flows());
                assertSame(first, controller.activeFlow());
                assertSame(selected, controller.selectedStep());
                assertEquals(i + 1, shown.get(), "views go back to the stored values");
                assertEquals(failure.getMessage(), log.snapshot().getFirst().message());
            }
            assertTrue(log.snapshot().stream().anyMatch(entry -> entry.message().contains("\"Renamed\"")));
            assertEquals(stored, flowRepository(persistence).loadAll());
            persistence.full = false;
            controller.updateFlow(flow("f1", "Renamed", List.of()));
            assertEquals("Renamed", flowRepository(persistence).loadAll().getFirst().name());
        } finally {
            dev.nquangit.corestra.diagnostics.CorestraLog.install(previousLog);
        }
    }

    @Test
    void aListenerThatSavesOnRefreshDoesNotLoopWhenTheStoreIsFull() {
        controller.addFlow(flow("f1", "Login", List.of()));
        AtomicInteger calls = new AtomicInteger();
        controller.addFlowChangeListener(() -> {
            if (calls.incrementAndGet() < 50) controller.updateFlow(flow("f1", "Typed", List.of()));
        });
        persistence.full = true;
        assertThrows(IllegalStateException.class, () -> controller.updateFlow(flow("f1", "Renamed", List.of())));
        assertEquals(1, calls.get());
    }

    @Test
    void aFailingListenerDoesNotStopTheOthersAndIsLogged() {
        AtomicInteger after = new AtomicInteger();
        controller.addFlowChangeListener(() -> { throw new IllegalArgumentException("broken view"); });
        controller.addFlowChangeListener(after::incrementAndGet);
        var log = new dev.nquangit.corestra.diagnostics.CorestraLog();
        var previousLog = dev.nquangit.corestra.diagnostics.CorestraLog.installed().orElse(null);
        dev.nquangit.corestra.diagnostics.CorestraLog.install(log);
        try {
            controller.addFlow(emptyFlow("f1", "Flow 1"));
        } finally {
            dev.nquangit.corestra.diagnostics.CorestraLog.install(previousLog);
        }
        assertEquals(1, after.get());
        assertEquals(1, controller.flows().size());
        assertTrue(log.snapshot().getFirst().details().contains("broken view"));
    }

    // -------------------------------------------------------------------------
    // setActiveFlow
    // -------------------------------------------------------------------------

    @Test
    void setActiveFlowSelectsFirstStep() {
        FlowStep first = step("s1", "First");
        FlowStep second = step("s2", "Second");
        FlowDefinition flow = flow("f1", "F", List.of(first, second));
        controller.addFlow(flow);
        controller.setActiveFlow(flow);
        assertSame(first, controller.selectedStep());
    }

    @Test
    void setActiveEmptyFlowClearsSelectedStep() {
        FlowDefinition populated = flow("f1", "Populated", List.of(step("s1", "S")));
        FlowDefinition empty = emptyFlow("f2", "Empty");
        controller.addFlow(populated);
        controller.addFlow(empty);
        controller.setActiveFlow(populated);

        controller.setActiveFlow(empty);

        assertNull(controller.selectedStep());
    }

    // -------------------------------------------------------------------------
    // setLastExecutionResult
    // -------------------------------------------------------------------------

    @Test
    void setLastExecutionResultStoresResult() {
        ExecutionResult result = ExecutionResult.success("f1", "F", List.of());
        controller.setLastExecutionResult(result);
        assertSame(result, controller.lastExecutionResult());
    }

    @Test
    void setLastExecutionResultNotifiesListeners() {
        AtomicInteger count = new AtomicInteger();
        controller.addFlowChangeListener(count::incrementAndGet);
        controller.setLastExecutionResult(ExecutionResult.success("f1", "F", List.of()));
        assertEquals(1, count.get());
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static FlowRepository flowRepository(InMemoryPersistence p) {
        return new FlowRepository(p.asPersistence(), new FlowSerializer(), new PersistenceMigrationService());
    }

    private static FlowDefinition emptyFlow(String id, String name) {
        return flow(id, name, List.of());
    }

    private static FlowDefinition flow(String id, String name, List<FlowStep> steps) {
        return new FlowDefinition(id, name, "", true, steps,
                FlowRuleSet.empty(), AggregationPlan.disabled(), FlowTriggerConfig.none());
    }

    private static FlowStep step(String id, String name) {
        return new FlowStep(id, name, true, "", TEMPLATE,
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    // -------------------------------------------------------------------------
    // Fake persistence
    // -------------------------------------------------------------------------

    private static final class InMemoryPersistence {
        private final Map<String, String> store = new HashMap<>();
        private boolean full;

        Persistence asPersistence() {
            PersistedObject extensionData = (PersistedObject) Proxy.newProxyInstance(
                    PersistedObject.class.getClassLoader(),
                    new Class<?>[]{PersistedObject.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getString" -> store.get((String) args[0]);
                        case "setString" -> {
                            if (full) throw new IllegalStateException("project file is full");
                            store.put((String) args[0], (String) args[1]);
                            yield null;
                        }
                        case "deleteString" -> {
                            store.remove((String) args[0]);
                            yield null;
                        }
                        case "stringKeys" -> Set.copyOf(store.keySet());
                        case "toString" -> "InMemoryExtensionData";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });

            Preferences preferences = (Preferences) Proxy.newProxyInstance(
                    Preferences.class.getClassLoader(),
                    new Class<?>[]{Preferences.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "toString" -> "InMemoryPreferences";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });

            return (Persistence) Proxy.newProxyInstance(
                    Persistence.class.getClassLoader(),
                    new Class<?>[]{Persistence.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "extensionData" -> extensionData;
                        case "preferences" -> preferences;
                        case "toString" -> "InMemoryPersistence";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
