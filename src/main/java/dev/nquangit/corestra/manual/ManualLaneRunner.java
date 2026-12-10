package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.control.StepActionExecutionRecord;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.StepExecutionProgress;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Runs one manual range for several actors ("lanes"). Each lane runs the whole range through the normal
 * {@link ManualTestRunner} path, so retry/condition/action semantics are exactly those of a single run;
 * lanes differ only in variables, continuation state and session options.
 */
public final class ManualLaneRunner {
    /** How lanes share the wall clock: whole lanes in list order, or all lanes at once. */
    public enum Order { ONE_AFTER_ANOTHER, PARALLEL }
    /** Input of one lane. */
    /** Input of one lane; {@code runId} is chosen up front so send-time hooks (Watch) can map it to the lane. */
    public record Lane(String laneId, Map<String, String> variables, ManualTestRunner.State previous, ManualRunOptions options, String runId) {
        public Lane {
            Objects.requireNonNull(laneId); variables = Map.copyOf(variables); Objects.requireNonNull(previous); Objects.requireNonNull(options);
            if (runId == null || runId.isBlank()) runId = UUID.randomUUID().toString();
        }
        public Lane(String laneId, Map<String, String> variables, ManualTestRunner.State previous, ManualRunOptions options) {
            this(laneId, variables, previous, options, null);
        }
    }
    /** Progress of one lane; delivered on the lane's thread. */
    public record Event(String laneId, StepExecutionProgress progress) { }
    /** Result of one lane: an outcome, or the failure that stopped it before a result (e.g. session binding refused). */
    public record LaneOutcome(String laneId, String runId, ManualTestRunner.Outcome outcome, RuntimeException failure) { }
    /** What to do at a breakpoint. */
    public enum Action { CONTINUE, SKIP_STEP, STOP }
    /**
     * One paused lane: the input of its next segment (variables, previous state with session binding, run options),
     * its run id and its latest segment result (null before it sent anything).
     */
    public record LaneSnapshot(Lane lane, String runId, LaneOutcome lastOutcome) { }
    /** Paused before {@code nextStep} (flow index {@code nextIndex}); {@code lanes} = lanes still running, in input order. */
    public record Pause(FlowDefinition flow, int nextIndex, FlowStep nextStep, List<LaneSnapshot> lanes) { }
    /**
     * Answer to a pause. {@code variables}: laneId to that lane's full new variable map (absent = unchanged).
     * {@code sessionFrom}: laneId to the lane whose session (run options + session binding) it uses for the rest of the
     * run (absent = its own); it must be a permutation of paused lanes. Both apply for CONTINUE and SKIP_STEP.
     */
    public record Decision(Action action, Map<String, Map<String, String>> variables, Map<String, String> sessionFrom) {
        public Decision {
            Objects.requireNonNull(action);
            Map<String, Map<String, String>> copy = new LinkedHashMap<>();
            if (variables != null) variables.forEach((lane, values) -> copy.put(lane, Map.copyOf(values)));
            variables = Collections.unmodifiableMap(copy);
            sessionFrom = sessionFrom == null ? Map.of() : Map.copyOf(sessionFrom);
        }
        public static Decision of(Action action) { return new Decision(action, Map.of(), Map.of()); }
    }
    /**
     * Called on the run thread (never the EDT) at each breakpoint and may block, e.g. on a {@code CompletableFuture}
     * the UI completes. Returning null or throwing {@link InterruptedException} stops the run like {@link Action#STOP}.
     */
    @FunctionalInterface public interface PauseHandler { Decision onPause(Pause pause) throws InterruptedException; }

    private final ManualTestRunner runner;
    private final String renderStepId;

    public ManualLaneRunner(ManualTestRunner runner) { this(runner, null); }
    private ManualLaneRunner(ManualTestRunner runner, String renderStepId) { this.runner = Objects.requireNonNull(runner); this.renderStepId = renderStepId; }

    /** A runner whose runs prepare {@code stepId} (variables, rules, session) and stop there without sending it. */
    public ManualLaneRunner rendering(String stepId) { return new ManualLaneRunner(runner, Objects.requireNonNull(stepId)); }

    /**
     * Runs every lane and returns one outcome per started lane, in input order. A lane failure does not stop the
     * others; {@code cancelled} (or interrupting the calling thread) stops lanes not yet finished.
     */
    public List<LaneOutcome> run(FlowDefinition flow, int first, int last, boolean singleStep, List<Lane> lanes, Order order,
                                 AtomicBoolean cancelled, Consumer<Event> progress) {
        validate(lanes);
        Map<String, String> runIds = new HashMap<>();
        lanes.forEach(lane -> runIds.put(lane.laneId(), lane.runId()));
        return runSegment(flow, first, last, singleStep, lanes, runIds, order, cancelled, progress);
    }

    /**
     * Runs the range in segments split at {@code breakpoints} (step ids, see {@link ManualSegments}): every lane runs a
     * segment with the {@link #run} order semantics, then all lanes pause together and {@code onPause} decides. Lane state
     * carries over between segments and each lane keeps one run id for the whole run. A lane whose segment fails, breaks
     * or throws ends there and is not offered to later pauses. STOP, cancellation or interruption sends nothing more.
     * Must not be called on the EDT. Returns one merged outcome per lane that ran anything, in input order (records of
     * all its segments, last state); when a later segment throws, both {@code outcome} (earlier segments) and
     * {@code failure} are set.
     */
    public List<LaneOutcome> runWithBreakpoints(FlowDefinition flow, int first, int last, boolean singleStep, Set<String> breakpoints,
                                                List<Lane> lanes, Order order, AtomicBoolean cancelled, Consumer<Event> progress,
                                                PauseHandler onPause) {
        validate(lanes);
        if (java.awt.EventQueue.isDispatchThread()) throw new IllegalStateException("Breakpoint runs must not block the EDT");
        var segments = ManualSegments.split(flow.steps(), first, last, singleStep, breakpoints);
        Map<String, String> runIds = new HashMap<>();
        Map<String, Lane> active = new LinkedHashMap<>();
        Map<String, List<LaneOutcome>> parts = new LinkedHashMap<>();
        for (Lane lane : lanes) {
            runIds.put(lane.laneId(), lane.runId()); active.put(lane.laneId(), lane); parts.put(lane.laneId(), new ArrayList<>());
        }
        for (var segment : segments) {
            if (cancelled.get() || Thread.currentThread().isInterrupted()) break;
            int from = segment.first();
            if (segment.pauseBefore()) {
                List<LaneSnapshot> snapshots = active.values().stream().map(l -> new LaneSnapshot(l, runIds.get(l.laneId()),
                        parts.get(l.laneId()).isEmpty() ? null : parts.get(l.laneId()).getLast())).toList();
                Decision decision;
                try { decision = onPause.onPause(new Pause(flow, from, flow.steps().get(from), snapshots)); }
                catch (InterruptedException interrupted) { cancelled.set(true); Thread.currentThread().interrupt(); break; }
                if (decision == null || decision.action() == Action.STOP || cancelled.get()) break;
                apply(decision, active);
                if (decision.action() == Action.SKIP_STEP) from++;
            }
            if (from > segment.last() || !ManualSegments.runnable(flow.steps(), from, segment.last(), singleStep)) continue;
            for (LaneOutcome outcome : runSegment(flow, from, segment.last(), singleStep, List.copyOf(active.values()), runIds, order, cancelled, progress)) {
                parts.get(outcome.laneId()).add(outcome);
                var result = outcome.outcome() == null ? null : outcome.outcome().result();
                // A failed (FAIL_FLOW) or broken (BREAK_FLOW reason) segment ends the lane, as it would end a plain run.
                if (result == null || !result.success() || !"COMPLETED".equals(result.completionReason())) active.remove(outcome.laneId());
                else {
                    var state = outcome.outcome().state();
                    active.put(outcome.laneId(), new Lane(outcome.laneId(), state.variables(), state, state.options()));
                }
            }
            if (active.isEmpty()) break;
        }
        return parts.values().stream().filter(p -> !p.isEmpty()).map(ManualLaneRunner::merge).toList();
    }

    private static void validate(List<Lane> lanes) {
        if (lanes.isEmpty()) throw new IllegalArgumentException("Add an actor first");
        if (lanes.stream().map(Lane::laneId).distinct().count() != lanes.size()) throw new IllegalArgumentException("Duplicate lane id");
    }

    /** Applies edited variables and session swaps; validated before anything changes. */
    private static void apply(Decision decision, Map<String, Lane> active) {
        var from = decision.sessionFrom();
        if (!active.keySet().containsAll(decision.variables().keySet()) || !active.keySet().containsAll(from.keySet())
                || !from.keySet().equals(new HashSet<>(from.values())))
            throw new IllegalArgumentException("Pause decision names unknown lanes or is not a session permutation");
        Map<String, Lane> before = new LinkedHashMap<>(active);
        before.forEach((id, lane) -> {
            Lane source = before.get(from.getOrDefault(id, id));
            // Own variables and step history, the other lane's options + binding: the runner reuses both while options match.
            var previous = source == lane ? lane.previous() : new ManualTestRunner.State(lane.previous().variables(),
                    lane.previous().history(), source.previous().binding(), source.previous().options());
            active.put(id, new Lane(id, decision.variables().getOrDefault(id, lane.variables()), previous, source.options()));
        });
    }

    /** Joins a lane's segment results: all step/action records, the last state and the last completion or failure. */
    private static LaneOutcome merge(List<LaneOutcome> parts) {
        if (parts.size() == 1) return parts.getFirst();
        var last = parts.getLast();
        var ran = parts.stream().filter(p -> p.outcome() != null).map(LaneOutcome::outcome).toList();
        if (ran.isEmpty()) return last;
        List<StepExecutionRecord> records = ran.stream().flatMap(o -> o.result().stepRecords().stream()).toList();
        List<StepActionExecutionRecord> actions = ran.stream().flatMap(o -> o.result().actionRecords().stream()).toList();
        var r = ran.getLast().result();
        var result = r.success()
                ? ExecutionResult.success(r.flowId(), r.flowName(), records, actions, r.finalContext().orElse(null), r.completionReason())
                : ExecutionResult.failure(r.flowId(), r.flowName(), records, actions, r.failureMessage(), r.finalContext().orElse(null));
        return new LaneOutcome(last.laneId(), last.runId(), new ManualTestRunner.Outcome(result, ran.getLast().state()), last.failure());
    }

    private List<LaneOutcome> runSegment(FlowDefinition flow, int first, int last, boolean singleStep, List<Lane> lanes,
                                         Map<String, String> runIds, Order order, AtomicBoolean cancelled, Consumer<Event> progress) {
        if (lanes.size() == 1 || order == Order.ONE_AFTER_ANOTHER) {
            List<LaneOutcome> outcomes = new ArrayList<>();
            for (Lane lane : lanes) {
                if (cancelled.get() || Thread.currentThread().isInterrupted()) break;
                outcomes.add(runLane(flow, first, last, singleStep, lane, runIds.get(lane.laneId()), cancelled, progress));
            }
            return outcomes;
        }
        ExecutorService pool = Executors.newFixedThreadPool(lanes.size(), r -> { Thread t = new Thread(r, "corestra-manual-lane"); t.setDaemon(true); return t; });
        List<Future<LaneOutcome>> futures = new ArrayList<>();
        try {
            for (Lane lane : lanes) futures.add(pool.submit(() -> runLane(flow, first, last, singleStep, lane, runIds.get(lane.laneId()), cancelled, progress)));
            List<LaneOutcome> outcomes = new ArrayList<>();
            for (Future<LaneOutcome> future : futures) outcomes.add(future.get());
            return outcomes;
        } catch (InterruptedException interrupted) {
            cancelled.set(true);
            futures.forEach(f -> f.cancel(true));
            Thread.currentThread().interrupt();
            throw new dev.nquangit.corestra.session.SessionBindingException("Manual run cancelled");
        } catch (ExecutionException unexpected) {
            // runLane catches RuntimeException; only an Error can get here.
            futures.forEach(f -> f.cancel(true));
            throw new IllegalStateException("Manual lane failed", unexpected.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    private LaneOutcome runLane(FlowDefinition flow, int first, int last, boolean singleStep, Lane lane, String runId,
                                AtomicBoolean cancelled, Consumer<Event> progress) {
        try {
            var outcome = runner.run(runId, flow, first, last, singleStep, lane.variables(), lane.previous(), lane.options(), cancelled,
                    event -> progress.accept(new Event(lane.laneId(), event)), renderStepId);
            return new LaneOutcome(lane.laneId(), runId, outcome, null);
        } catch (RuntimeException failure) {
            return new LaneOutcome(lane.laneId(), runId, null, failure);
        }
    }
}
