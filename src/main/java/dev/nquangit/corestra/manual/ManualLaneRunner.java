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
import java.util.function.Supplier;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;

/**
 * Runs one manual range for several actors ("lanes"). Each lane runs the whole range through the normal
 * {@link ManualTestRunner} path, so retry/condition/action semantics are exactly those of a single run;
 * lanes differ only in variables, continuation state and session options.
 */
public final class ManualLaneRunner {
    /** How lanes share the wall clock: whole lanes in list order, or all lanes at once. */
    public enum Order { ONE_AFTER_ANOTHER, PARALLEL }
    /**
     * Input of one lane; {@code runId} is chosen up front so send-time hooks (Watch) can map it to the lane.
     * {@code name} labels the lane in the Log (blank = "actor N" by position).
     */
    public record Lane(String laneId, Map<String, String> variables, ManualTestRunner.State previous, ManualRunOptions options, String runId,
                       String name) {
        public Lane {
            Objects.requireNonNull(laneId); variables = Map.copyOf(variables); Objects.requireNonNull(previous); Objects.requireNonNull(options);
            if (runId == null || runId.isBlank()) runId = UUID.randomUUID().toString();
            name = name == null ? "" : name.strip();
        }
        public Lane(String laneId, Map<String, String> variables, ManualTestRunner.State previous, ManualRunOptions options, String runId) {
            this(laneId, variables, previous, options, runId, "");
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
     * {@code requests}: laneId to a raw request edited by hand, sent exactly for the paused step on CONTINUE (absent = rendered as usual).
     * {@code stopped}: lanes that end here on CONTINUE and SKIP_STEP: they send nothing more and later pauses do not offer them.
     */
    public record Decision(Action action, Map<String, Map<String, String>> variables, Map<String, String> sessionFrom, Map<String, String> requests,
                           Set<String> stopped) {
        public Decision {
            Objects.requireNonNull(action);
            Map<String, Map<String, String>> copy = new LinkedHashMap<>();
            if (variables != null) variables.forEach((lane, values) -> copy.put(lane, Map.copyOf(values)));
            variables = Collections.unmodifiableMap(copy);
            sessionFrom = sessionFrom == null ? Map.of() : Map.copyOf(sessionFrom);
            requests = requests == null ? Map.of() : Map.copyOf(requests);
            stopped = stopped == null ? Set.of() : Set.copyOf(stopped);
        }
        public Decision(Action action, Map<String, Map<String, String>> variables, Map<String, String> sessionFrom, Map<String, String> requests) {
            this(action, variables, sessionFrom, requests, Set.of());
        }
        public Decision(Action action, Map<String, Map<String, String>> variables, Map<String, String> sessionFrom) { this(action, variables, sessionFrom, Map.of()); }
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
     * Prepares the paused step for one lane as {@code draft} would leave it (edited variables, swapped session) without
     * sending it, and returns the raw request. Nothing is kept: the run continues from the pause state. Not on the EDT.
     */
    public String render(Pause pause, Decision draft, String laneId, AtomicBoolean cancelled) {
        Map<String, Lane> active = new LinkedHashMap<>();
        pause.lanes().forEach(snapshot -> active.put(snapshot.lane().laneId(), snapshot.lane()));
        apply(draft, active);
        Lane lane = active.get(laneId);
        if (lane == null) throw new IllegalArgumentException("Unknown actor");
        String laneRun = pause.lanes().stream().filter(l -> l.lane().laneId().equals(laneId)).findFirst().map(LaneSnapshot::runId).orElseThrow();
        // Own run id: Continue (the next segment) or another render may start while this one is still preparing.
        String runId = laneRun + ":render:" + UUID.randomUUID();
        String stepId = pause.nextStep().id();
        var outcome = runner.run(runId, pause.flow(), pause.nextIndex(), pause.nextIndex(), true, lane.variables(), lane.previous(), lane.options(),
                cancelled, event -> { }, stepId);
        var record = outcome.result().stepRecords().stream().filter(r -> r.stepId().equals(stepId)).reduce((a, b) -> b).orElse(null);
        // A refused step also keeps its text: the request before the session, i.e. with the captured identity.
        if (record == null || record.failureType() != dev.nquangit.corestra.flow.execution.ExecutionFailureType.RENDERED)
            throw new IllegalStateException(record == null ? "The request could not be prepared" : record.errorMessage());
        return record.renderedRequest();
    }

    /**
     * Runs every lane and returns one outcome per started lane, in input order. A lane failure does not stop the
     * others; {@code cancelled} (or interrupting the calling thread) stops lanes not yet finished.
     */
    public List<LaneOutcome> run(FlowDefinition flow, int first, int last, boolean singleStep, List<Lane> lanes, Order order,
                                 AtomicBoolean cancelled, Consumer<Event> progress) {
        validate(lanes);
        lanes = named(lanes);
        // One M-n trace for the whole run, shared by every lane (parallel lanes reopen it on their threads).
        try (var trace = LogTrace.openIfAbsent(LogTrace.MANUAL)) {
        Map<String, String> runIds = new HashMap<>();
        lanes.forEach(lane -> runIds.put(lane.laneId(), lane.runId()));
        return runSegment(flow, first, last, singleStep, lanes, runIds, order, cancelled, progress, Map.of());
        }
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
        try (var trace = LogTrace.openIfAbsent(LogTrace.MANUAL)) {
            return runSegments(flow, first, last, singleStep, breakpoints, named(lanes), order, cancelled, progress, onPause);
        }
    }

    private List<LaneOutcome> runSegments(FlowDefinition flow, int first, int last, boolean singleStep, Set<String> breakpoints,
                                          List<Lane> lanes, Order order, AtomicBoolean cancelled, Consumer<Event> progress,
                                          PauseHandler onPause) {
        var segments = ManualSegments.split(flow.steps(), first, last, singleStep, breakpoints);
        Map<String, String> runIds = new HashMap<>();
        Map<String, Lane> active = new LinkedHashMap<>();
        Map<String, List<LaneOutcome>> parts = new LinkedHashMap<>();
        Map<String, Lane> original = new HashMap<>();
        Map<String, String> holder = new HashMap<>(); // lane → lane whose session it uses now
        Map<String, Map<String, String>> bindings = new HashMap<>(); // session owner → binding its session ended with
        for (Lane lane : lanes) {
            runIds.put(lane.laneId(), lane.runId()); active.put(lane.laneId(), lane); parts.put(lane.laneId(), new ArrayList<>());
            original.put(lane.laneId(), lane); holder.put(lane.laneId(), lane.laneId());
        }
        for (var segment : segments) {
            if (cancelled.get() || Thread.currentThread().isInterrupted()) break;
            Map<String, ManualTestRunner.RequestOverride> overrides = new HashMap<>();
            int from = segment.first();
            if (segment.pauseBefore()) {
                List<LaneSnapshot> snapshots = active.values().stream().map(l -> new LaneSnapshot(l, runIds.get(l.laneId()),
                        parts.get(l.laneId()).isEmpty() ? null : parts.get(l.laneId()).getLast())).toList();
                Decision decision;
                try { decision = onPause.onPause(new Pause(flow, from, flow.steps().get(from), snapshots)); }
                catch (InterruptedException interrupted) { cancelled.set(true); Thread.currentThread().interrupt(); break; }
                if (decision == null || decision.action() == Action.STOP || cancelled.get()) break;
                if (!active.keySet().containsAll(decision.stopped())) throw new IllegalArgumentException("Pause decision stops unknown lanes");
                apply(decision, active);
                Map<String, String> held = new HashMap<>(holder);
                decision.sessionFrom().forEach((lane, source) -> holder.put(lane, held.get(source)));
                // After the swap: a lane that goes on may use the session of one that stops here.
                for (String laneId : decision.stopped()) {
                    String name = active.remove(laneId).name();
                    log(CorestraLog.Level.INFO, "Manual run stopped at breakpoint: " + name, () -> CorestraLog.details("Flow", flow.name(), "Actor", name,
                            "Before step", (segment.first() + 1) + " · " + flow.steps().get(segment.first()).name()));
                }
                if (active.isEmpty()) break;
                if (decision.action() == Action.SKIP_STEP) from++;
                else decision.requests().forEach((laneId, raw) -> overrides.put(laneId, new ManualTestRunner.RequestOverride(flow.steps().get(segment.first()).id(), raw)));
            }
            if (from > segment.last() || !ManualSegments.runnable(flow.steps(), from, segment.last(), singleStep)) continue;
            for (LaneOutcome outcome : runSegment(flow, from, segment.last(), singleStep, List.copyOf(active.values()), runIds, order, cancelled, progress, overrides)) {
                parts.get(outcome.laneId()).add(outcome);
                if (outcome.outcome() != null) bindings.put(holder.get(outcome.laneId()), outcome.outcome().state().binding());
                var result = outcome.outcome() == null ? null : outcome.outcome().result();
                // A failed (FAIL_FLOW) or broken (BREAK_FLOW reason) segment ends the lane, as it would end a plain run.
                if (result == null || !result.success() || !"COMPLETED".equals(result.completionReason())) active.remove(outcome.laneId());
                else {
                    var state = outcome.outcome().state();
                    active.put(outcome.laneId(), new Lane(outcome.laneId(), state.variables(), state, state.options(), null,
                            active.get(outcome.laneId()).name()));
                }
            }
            if (active.isEmpty()) break;
        }
        return ownSessions(parts.values().stream().filter(p -> !p.isEmpty()).map(ManualLaneRunner::merge).toList(), bindings, original);
    }

    /**
     * A breakpoint session swap lasts for that run only: each lane leaves with its own session options and the binding
     * its own session ended with (kept by whichever lane used it last), so the next run continues as usual.
     */
    private static List<LaneOutcome> ownSessions(List<LaneOutcome> outcomes, Map<String, Map<String, String>> bindings, Map<String, Lane> original) {
        return outcomes.stream().map(o -> {
            if (o.outcome() == null) return o;
            Lane own = original.get(o.laneId());
            Map<String, String> binding = bindings.getOrDefault(o.laneId(),
                    own.options().equals(own.previous().options()) ? own.previous().binding() : Map.of());
            var s = o.outcome().state();
            return new LaneOutcome(o.laneId(), o.runId(), new ManualTestRunner.Outcome(o.outcome().result(),
                    new ManualTestRunner.State(s.variables(), s.history(), binding, own.options())), o.failure());
        }).toList();
    }

    /** Lanes with a Log label: their name, else "actor N" by position. */
    private static List<Lane> named(List<Lane> lanes) {
        List<Lane> named = new ArrayList<>();
        for (int i = 0; i < lanes.size(); i++) {
            Lane lane = lanes.get(i);
            named.add(!lane.name().isEmpty() ? lane : new Lane(lane.laneId(), lane.variables(), lane.previous(), lane.options(),
                    lane.runId(), "actor " + (i + 1)));
        }
        return named;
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
            active.put(id, new Lane(id, decision.variables().getOrDefault(id, lane.variables()), previous, source.options(), null, lane.name()));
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
                                         Map<String, String> runIds, Order order, AtomicBoolean cancelled, Consumer<Event> progress,
                                         Map<String, ManualTestRunner.RequestOverride> overrides) {
        if (lanes.size() == 1 || order == Order.ONE_AFTER_ANOTHER) {
            List<LaneOutcome> outcomes = new ArrayList<>();
            for (Lane lane : lanes) {
                if (cancelled.get() || Thread.currentThread().isInterrupted()) break;
                outcomes.add(runLane(flow, first, last, singleStep, lane, runIds.get(lane.laneId()), cancelled, progress, overrides.get(lane.laneId())));
            }
            return outcomes;
        }
        ExecutorService pool = Executors.newFixedThreadPool(lanes.size(), r -> { Thread t = new Thread(r, "corestra-manual-lane"); t.setDaemon(true); return t; });
        List<Future<LaneOutcome>> futures = new ArrayList<>();
        String trace = LogTrace.current();
        try {
            for (Lane lane : lanes) futures.add(pool.submit(() -> {
                try (var scope = LogTrace.open(trace)) {
                    return runLane(flow, first, last, singleStep, lane, runIds.get(lane.laneId()), cancelled, progress, overrides.get(lane.laneId()));
                }
            }));
            List<LaneOutcome> outcomes = new ArrayList<>();
            for (Future<LaneOutcome> future : futures) outcomes.add(future.get());
            return outcomes;
        } catch (InterruptedException interrupted) {
            // Stop: lanes send nothing more, but a send in flight still returns; keep what each lane did and return after.
            cancelled.set(true);
            pool.shutdownNow().forEach(never -> ((Future<?>) never).cancel(false));
            List<LaneOutcome> outcomes = new ArrayList<>();
            for (Future<LaneOutcome> future : futures) {
                LaneOutcome outcome = awaitUninterruptibly(future);
                if (outcome != null) outcomes.add(outcome);
            }
            Thread.currentThread().interrupt();
            return outcomes;
        } catch (ExecutionException unexpected) {
            // runLane catches RuntimeException; only an Error can get here.
            futures.forEach(f -> f.cancel(true));
            throw new IllegalStateException("Manual lane failed", unexpected.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    /** The lane's outcome once its thread ended; null when it never started or died with an Error. */
    private static LaneOutcome awaitUninterruptibly(Future<LaneOutcome> future) {
        while (true) {
            try { return future.get(); }
            catch (InterruptedException again) { /* already stopping: keep waiting for the send in flight */ }
            catch (CancellationException | ExecutionException ended) { return null; }
        }
    }

    private LaneOutcome runLane(FlowDefinition flow, int first, int last, boolean singleStep, Lane lane, String runId,
                                AtomicBoolean cancelled, Consumer<Event> progress, ManualTestRunner.RequestOverride override) {
        String label = "'" + flow.name() + "' — " + lane.name();
        if (renderStepId == null) {
            log(CorestraLog.Level.INFO, "Manual run started: " + label, () -> CorestraLog.details("Flow", flow.name(),
                    "Actor", lane.name(), "Steps", (first + 1) + "–" + (last + 1),
                    "Session", runner.sessionSummary(lane.options(),
                            lane.options().equals(lane.previous().options()) ? lane.previous().binding() : Map.of())));
        }
        try {
            var outcome = runner.run(runId, flow, first, last, singleStep, lane.variables(), lane.previous(), lane.options(), cancelled,
                    event -> progress.accept(new Event(lane.laneId(), event)), renderStepId, override);
            if (renderStepId == null) {
                ExecutionResult result = outcome.result();
                log(CorestraLog.Level.INFO, "Manual run finished: " + label + ": " + (result.success() ? "completed" : "failed"),
                        () -> CorestraLog.details("Status", result.success() ? result.completionReason() : "FAILED",
                                "Failure", result.success() ? null : result.failureMessage(),
                                "Requests", result.stepRecords().size(),
                                "Session", runner.sessionSummary(outcome.state().options(), outcome.state().binding())));
            }
            return new LaneOutcome(lane.laneId(), runId, outcome, null);
        } catch (RuntimeException failure) {
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName()
                    : failure.getMessage().replace(dev.nquangit.corestra.session.SessionBindingException.PREFIX, "");
            boolean cancelledRun = reason.equals("Manual run cancelled");
            log(cancelledRun ? CorestraLog.Level.INFO : CorestraLog.Level.ERROR,
                    "Manual run " + (cancelledRun ? "cancelled: " + label : "failed: " + label + ": " + reason),
                    () -> CorestraLog.details("Flow", flow.name(), "Actor", lane.name(), "Error", CorestraLog.describe(failure)));
            return new LaneOutcome(lane.laneId(), runId, null, failure);
        }
    }

    private static void log(CorestraLog.Level level, String message, Supplier<String> details) {
        if (!CorestraLog.isEnabled(level)) return;
        try { CorestraLog.report(level, CorestraLog.Area.MANUAL_TESTING, "Manual Testing", message, details.get()); }
        catch (RuntimeException ignored) { /* Logging must not change a run outcome. */ }
    }
}
