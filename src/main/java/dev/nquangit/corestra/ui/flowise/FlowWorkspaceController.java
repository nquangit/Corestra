package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.ui.component.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Controller that owns the active flow, selected step, and the in-memory list of flow
 * definitions for the Flowise editor.
 *
 * <p>All UI state changes (active flow, selected step) must go through this controller
 * rather than being stored in individual panels. Interested panels register a
 * {@link Runnable} via {@link #addFlowChangeListener(Runnable)} and are notified
 * after each state mutation so they can refresh their own display.</p>
 *
 * <p>This class is not thread-safe. All calls should be made on the Swing Event
 * Dispatch Thread.</p>
 */
public final class FlowWorkspaceController {
    /** Component name of Flowise's ▶ Run flow; the command palette clicks it so its runs share the toolbar's run state. */
    public static final String RUN_FLOW_BUTTON = "flowiseRunFlow";

    private final FlowRepository flowRepository;
    private final FlowEngine flowEngine;
    /** Immutable snapshot, replaced on the EDT; proxy/handler threads read it through {@link #flows()}. */
    private volatile List<FlowDefinition> flows;
    private final List<Runnable> changeListeners;
    // Asked before a user-visible selection change; any false keeps the current selection.
    private final List<java.util.function.BiPredicate<FlowDefinition, FlowStep>> selectionVetoes = new CopyOnWriteArrayList<>();

    private FlowDefinition activeFlow;
    private FlowStep selectedStep;
    // The pinned "Flow settings" row is selected instead of a step (selectedStep is then null).
    private boolean flowSettingsSelected;
    // The Flow settings overlay is open (UI state only; the step selection is kept).
    private boolean flowSettingsShown;
    private int flowSettingsReveals;
    private boolean revertingViews;
    private ExecutionResult lastExecutionResult;
    // Transient per-step responses captured from Burp context menus (not persisted).
    private final Map<String, HttpResponse> capturedResponses = new HashMap<>();

    /**
     * Creates a controller and eagerly loads all persisted flows from the repository.
     *
     * @param flowRepository the repository used to load and save flow definitions
     * @throws NullPointerException if {@code flowRepository} is {@code null}
     */
    public FlowWorkspaceController(FlowRepository flowRepository) {
        this(flowRepository, null);
    }

    /**
     * Creates a controller wired to a flow engine for explicit execution.
     *
     * @param flowRepository the repository used to load and save flow definitions
     * @param flowEngine     the engine used to run flows, or {@code null} when execution is unavailable
     * @throws NullPointerException if {@code flowRepository} is {@code null}
     */
    public FlowWorkspaceController(FlowRepository flowRepository, FlowEngine flowEngine) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository");
        this.flowEngine = flowEngine;
        this.flows = List.copyOf(flowRepository.loadAll());
        this.changeListeners = new CopyOnWriteArrayList<>();
    }

    /**
     * Returns the flow engine used for explicit execution, or {@code null} when none is wired.
     *
     * @return the flow engine, or {@code null}
     */
    public FlowEngine flowEngine() {
        return flowEngine;
    }

    /**
     * Returns an unmodifiable snapshot of the current flow list.
     *
     * @return the current list of flow definitions
     */
    public List<FlowDefinition> flows() {
        return flows;
    }

    /**
     * Returns the currently active flow, or {@code null} when no flow is selected.
     *
     * @return the active flow definition, or {@code null}
     */
    public FlowDefinition activeFlow() {
        return activeFlow;
    }

    /**
     * Sets the active flow and notifies all registered change listeners.
     *
     * <p>The first step is selected automatically so the request/response editors are useful as
     * soon as the user enters a flow. Passing {@code null}, or selecting an empty flow, clears the
     * step selection.</p>
     *
     * @param flow the flow definition to make active, or {@code null} to clear the selection
     */
    public boolean setActiveFlow(FlowDefinition flow) {
        return setActiveFlow(flow, flow == null || flow.steps().isEmpty() ? null : flow.steps().getFirst());
    }

    /** {@link #setActiveFlow(FlowDefinition)} with the step to select: the user is asked about unsaved edits once. */
    public boolean setActiveFlow(FlowDefinition flow, FlowStep step) {
        if (!maySelect(flow, step)) return false;
        // Read again: answering "Save" just stored a newer version of this flow.
        FlowDefinition now = flow == null || indexOfFlowById(flow.id()) < 0 ? flow : flows.get(indexOfFlowById(flow.id()));
        this.activeFlow = now;
        this.flowSettingsShown = false;
        this.flowSettingsSelected = false;
        this.selectedStep = stored(now, step);
        notifyListeners();
        return true;
    }

    /** {@code step} as {@code flow} holds it now (itself when the flow does not hold it). */
    private static FlowStep stored(FlowDefinition flow, FlowStep step) {
        if (flow == null || step == null) return step;
        return flow.steps().stream().filter(s -> s.id().equals(step.id())).findFirst().orElse(step);
    }

    /**
     * Adds a check run before the active flow / selected step changes ({@link #setActiveFlow}, {@link #setSelectedStep},
     * {@link #selectFlowSettings}): it gets the flow and step that would be shown (step null = none / Flow settings)
     * and returns false to keep the current selection, e.g. after asking about unsaved changes.
     */
    public void addSelectionVeto(java.util.function.BiPredicate<FlowDefinition, FlowStep> veto) {
        selectionVetoes.add(Objects.requireNonNull(veto, "veto"));
    }

    /** True when every selection veto allows showing {@code flow} / {@code step}; callers ask before changing their own view. */
    public boolean maySelect(FlowDefinition flow, FlowStep step) {
        for (var veto : selectionVetoes) if (!veto.test(flow, step)) return false;
        return true;
    }

    /**
     * Returns the currently selected step, or {@code null} when no step is selected.
     *
     * @return the selected flow step, or {@code null}
     */
    public FlowStep selectedStep() {
        return selectedStep;
    }

    /** Saves a transport override for the selected request, or null to inherit Project settings. */
    public void setSelectedStepSendModeOverride(HttpSendMode mode) {
        if (activeFlow == null || selectedStep == null) return;
        FlowStep current = activeFlow.steps().stream()
                .filter(step -> step.id().equals(selectedStep.id())).findFirst().orElse(null);
        if (current == null || current.sendModeOverride() == mode) return;
        List<FlowStep> updated = activeFlow.steps().stream()
                .map(step -> step.id().equals(current.id()) ? step.withSendModeOverride(mode) : step).toList();
        updateFlow(new FlowDefinition(activeFlow.id(), activeFlow.name(), activeFlow.description(),
                activeFlow.enabled(), updated, activeFlow.rules(), activeFlow.aggregation(), activeFlow.triggerConfig()));
    }

    /** Saves a step's own Organizer log mode, or null to use the flow's. */
    public void setStepOrganizerLog(String stepId, dev.nquangit.corestra.flow.OrganizerLogMode mode) {
        if (activeFlow == null || activeFlow.steps().stream().noneMatch(step -> step.id().equals(stepId) && step.organizerLog() != mode)) return;
        List<FlowStep> updated = activeFlow.steps().stream()
                .map(step -> step.id().equals(stepId) ? step.withOrganizerLog(mode) : step).toList();
        updateFlow(new FlowDefinition(activeFlow.id(), activeFlow.name(), activeFlow.description(),
                activeFlow.enabled(), updated, activeFlow.rules(), activeFlow.aggregation(), activeFlow.triggerConfig()));
    }

    /** Saves a target override for the selected step, or null to use the flow's target rules. */
    public void setSelectedStepTargetRule(TargetRule rule) {
        if (activeFlow == null || selectedStep == null) return;
        FlowStep current = activeFlow.steps().stream()
                .filter(step -> step.id().equals(selectedStep.id())).findFirst().orElse(null);
        if (current == null || Objects.equals(current.targetRule(), rule)) return;
        List<FlowStep> updated = activeFlow.steps().stream()
                .map(step -> step.id().equals(current.id()) ? step.withTargetRule(rule) : step).toList();
        updateFlow(new FlowDefinition(activeFlow.id(), activeFlow.name(), activeFlow.description(),
                activeFlow.enabled(), updated, activeFlow.rules(), activeFlow.aggregation(), activeFlow.triggerConfig()));
    }

    /**
     * Sets the selected step and notifies all registered change listeners.
     *
     * <p>Passing {@code null} clears the step selection.</p>
     *
     * @param step the step to select, or {@code null} to clear the selection
     */
    public boolean setSelectedStep(FlowStep step) {
        if (!maySelect(activeFlow, step)) return false;
        this.selectedStep = stored(activeFlow, step); // a veto may have saved into it
        this.flowSettingsSelected = false;
        notifyListeners();
        return true;
    }

    /** Selects the active flow's pinned "Flow settings" row; clears the step selection. */
    public void selectFlowSettings() {
        if (activeFlow == null || !maySelect(activeFlow, null)) return;
        this.selectedStep = null;
        this.flowSettingsSelected = true;
        flowSettingsReveals++;
        notifyListeners();
    }

    /** Whether the "Flow settings" row of the active flow is selected (then {@link #selectedStep()} is null). */
    public boolean flowSettingsSelected() {
        return flowSettingsSelected && activeFlow != null;
    }

    /**
     * Opens (true) or closes (false) the Flow settings overlay of the active flow without changing the step
     * selection; the step detail stays visible behind it. Listeners see the state via {@link #flowSettingsShown()}.
     * Opening while already shown still notifies (a hidden overlay comes back, see {@link #flowSettingsReveals()}).
     */
    public void showFlowSettings(boolean shown) {
        boolean next = shown && activeFlow != null;
        if (flowSettingsShown == next && !next) return;
        flowSettingsShown = next;
        if (next) flowSettingsReveals++;
        notifyListeners();
    }

    /** Counts requests to show Flow settings: a change means "bring a hidden (stashed) overlay back". */
    public int flowSettingsReveals() {
        return flowSettingsReveals;
    }

    /** Whether the Flow settings overlay is requested (by {@link #showFlowSettings} or {@link #selectFlowSettings}). */
    public boolean flowSettingsShown() {
        return activeFlow != null && (flowSettingsShown || flowSettingsSelected);
    }

    /** Saves new Flow settings for the active flow. */
    public void updateActiveFlowRules(dev.nquangit.corestra.flow.FlowRuleSet rules) {
        if (activeFlow == null) return;
        updateFlow(new FlowDefinition(activeFlow.id(), activeFlow.name(), activeFlow.description(), activeFlow.enabled(),
                activeFlow.steps(), rules, activeFlow.aggregation(), activeFlow.triggerConfig()));
    }

    /**
     * Adds a flow to the in-memory list, persists the updated list, and notifies listeners.
     *
     * @param flow the flow definition to add
     * @throws NullPointerException if {@code flow} is {@code null}
     * @throws IllegalStateException if the project store refused the change (nothing changed, the user was told)
     */
    public void addFlow(FlowDefinition flow) {
        addFlows(List.of(Objects.requireNonNull(flow, "flow")));
    }

    /** {@link #addFlow} for several flows in one save: all of them are added, or none. */
    public void addFlows(List<FlowDefinition> added) {
        List<FlowDefinition> next = java.util.stream.Stream.concat(flows.stream(), added.stream()).toList();
        store(next, added.size() == 1 ? "Flow \"" + added.getFirst().name() + "\" was not added" : added.size() + " flows were not added");
        flows = next;
        notifyListeners();
    }

    /**
     * Removes a flow from the in-memory list, persists the updated list, and notifies listeners.
     *
     * <p>If the removed flow was the active flow the active selection and step selection are
     * cleared.</p>
     *
     * @param flow the flow definition to remove
     * @throws NullPointerException if {@code flow} is {@code null}
     * @throws IllegalStateException if the project store refused the change (nothing changed, the user was told)
     */
    public void removeFlow(FlowDefinition flow) {
        Objects.requireNonNull(flow, "flow");
        List<FlowDefinition> next = flows.stream().filter(existing -> !existing.id().equals(flow.id())).toList();
        store(next, "Flow \"" + flow.name() + "\" was not deleted");
        flows = next;
        pruneCapturedResponses();
        if (activeFlow != null && activeFlow.id().equals(flow.id())) {
            activeFlow = null;
            selectedStep = null;
        }
        notifyListeners();
    }

    /**
     * Replaces an existing flow with a new version, persists the list, and notifies listeners.
     *
     * <p>Replacement is done by matching on {@link FlowDefinition#id()}. If the flow to
     * replace is the active flow the active reference is updated to the new version.</p>
     *
     * @param updated the updated flow definition
     * @throws NullPointerException     if {@code updated} is {@code null}
     * @throws IllegalArgumentException if no flow with the same id exists in the list
     * @throws IllegalStateException    if the project store refused the change (nothing changed, the user was told)
     */
    public void updateFlow(FlowDefinition updated) {
        Objects.requireNonNull(updated, "updated");
        int index = indexOfFlowById(updated.id());
        if (index < 0) {
            throw new IllegalArgumentException("No flow found with id: " + updated.id());
        }
        List<FlowDefinition> next = new ArrayList<>(flows);
        next.set(index, updated);
        store(next, "Changes to flow \"" + updated.name() + "\" were not saved");
        flows = List.copyOf(next);
        pruneCapturedResponses();
        if (activeFlow != null && activeFlow.id().equals(updated.id())) {
            activeFlow = updated;
            // Freshen selectedStep so panels read the latest field values (e.g. lastResponseRaw
            // updated by background aggregation) rather than a stale snapshot.
            if (selectedStep != null) {
                selectedStep = updated.steps().stream()
                        .filter(s -> s.id().equals(selectedStep.id()))
                        .findFirst().orElse(null);
            }
        }
        notifyListeners();
    }

    /** Reorders flows by id (ids not listed keep their order at the end), persists and notifies. */
    public void reorderFlows(List<String> flowIds) {
        List<FlowDefinition> sorted = new ArrayList<>(flows);
        sorted.sort(java.util.Comparator.comparingInt(f -> {
            int i = flowIds.indexOf(f.id());
            return i < 0 ? Integer.MAX_VALUE : i;
        }));
        if (sorted.equals(flows)) return;
        store(sorted, "The new flow order was not saved");
        flows = List.copyOf(sorted);
        notifyListeners();
    }

    /** Replaces an isolated workspace atomically after persistence succeeds, preserving selection when possible. */
    public void replaceAll(List<FlowDefinition> replacements) {
        List<FlowDefinition> snapshot = List.copyOf(replacements);
        if (snapshot.stream().map(FlowDefinition::id).distinct().count() != snapshot.size()) throw new IllegalArgumentException("Duplicate flow IDs");
        store(snapshot, "The flow list was not replaced");
        String selectedFlowId = activeFlow == null ? "" : activeFlow.id();
        String selectedStepId = selectedStep == null ? "" : selectedStep.id();
        flows = snapshot; pruneCapturedResponses();
        activeFlow = flows.stream().filter(f -> f.id().equals(selectedFlowId)).findFirst().orElse(flows.isEmpty() ? null : flows.getFirst());
        selectedStep = activeFlow == null ? null : activeFlow.steps().stream().filter(s -> s.id().equals(selectedStepId)).findFirst()
                .orElse(activeFlow.steps().isEmpty() ? null : activeFlow.steps().getFirst());
        lastExecutionResult = null;
        notifyListeners();
    }

    /**
     * Returns the most recent execution result for the active flow, or {@code null} when no
     * execution has been run in this session.
     *
     * @return the last execution result, or {@code null}
     */
    public ExecutionResult lastExecutionResult() {
        return lastExecutionResult;
    }

    /**
     * Stores a response captured from Burp (e.g. via the context menu) against its step id.
     * The response is held in memory only and is not persisted.
     *
     * @param stepId   the id of the step the response belongs to
     * @param response the captured response; ignored when {@code null}
     */
    public void setCapturedResponse(String stepId, HttpResponse response) {
        if (stepId != null && response != null) {
            capturedResponses.put(stepId, response);
        }
    }

    /**
     * Returns the captured response for the given step id, or {@code null} if none exists.
     *
     * @param stepId the step id to look up
     * @return the captured response or {@code null}
     */
    public HttpResponse getCapturedResponse(String stepId) {
        return stepId == null ? null : capturedResponses.get(stepId);
    }

    /**
     * Stores the execution result and notifies all registered change listeners.
     *
     * @param result the execution result to store; may be {@code null} to clear the last result
     */
    public void setLastExecutionResult(ExecutionResult result) {
        this.lastExecutionResult = result;
        notifyListeners();
    }

    /**
     * Registers a listener that is notified after any state change.
     *
     * <p>The listener is invoked on the same thread that caused the state change —
     * callers should ensure listeners perform only safe EDT operations.</p>
     *
     * @param listener the runnable to invoke on state changes
     * @throws NullPointerException if {@code listener} is {@code null}
     */
    public void addFlowChangeListener(Runnable listener) {
        Objects.requireNonNull(listener, "listener");
        changeListeners.add(listener);
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private void pruneCapturedResponses() {
        var stepIds = flows.stream().flatMap(flow -> flow.steps().stream())
                .map(FlowStep::id).collect(java.util.stream.Collectors.toSet());
        capturedResponses.keySet().retainAll(stepIds);
    }

    /** Saves before memory changes: when it fails, memory, store and views keep the stored flows and the user is told. */
    private void store(List<FlowDefinition> next, String notSaved) {
        try {
            flowRepository.saveAll(next);
        } catch (RuntimeException failure) {
            String message = notSaved + ": " + Objects.requireNonNullElse(failure.getMessage(), failure.getClass().getSimpleName());
            CorestraLog.error(CorestraLog.Area.STORAGE, "Flows", message, CorestraLog.describe(failure));
            Toast.error(null, message);
            if (!revertingViews) { // a listener that saves on refresh fails too: do not loop
                revertingViews = true;
                try { notifyListeners(); } finally { revertingViews = false; }
            }
            throw new IllegalStateException(message, failure);
        }
    }

    private void notifyListeners() {
        for (Runnable listener : changeListeners) {
            try {
                listener.run();
            } catch (RuntimeException failure) {
                CorestraLog.error(CorestraLog.Area.FLOWISE, "Flow views", "A view could not show the latest flow change",
                        CorestraLog.describe(failure));
            }
        }
    }

    private int indexOfFlowById(String id) {
        for (int i = 0; i < flows.size(); i++) {
            if (flows.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }
}
