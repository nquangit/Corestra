package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.execution.StepExecutionProgress;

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

    private final ManualTestRunner runner;

    public ManualLaneRunner(ManualTestRunner runner) { this.runner = Objects.requireNonNull(runner); }

    /**
     * Runs every lane and returns one outcome per started lane, in input order. A lane failure does not stop the
     * others; {@code cancelled} (or interrupting the calling thread) stops lanes not yet finished.
     */
    public List<LaneOutcome> run(FlowDefinition flow, int first, int last, boolean singleStep, List<Lane> lanes, Order order,
                                 AtomicBoolean cancelled, Consumer<Event> progress) {
        if (lanes.isEmpty()) throw new IllegalArgumentException("Add an actor first");
        if (lanes.stream().map(Lane::laneId).distinct().count() != lanes.size()) throw new IllegalArgumentException("Duplicate lane id");
        if (lanes.size() == 1 || order == Order.ONE_AFTER_ANOTHER) {
            List<LaneOutcome> outcomes = new ArrayList<>();
            for (Lane lane : lanes) {
                if (cancelled.get() || Thread.currentThread().isInterrupted()) break;
                outcomes.add(runLane(flow, first, last, singleStep, lane, cancelled, progress));
            }
            return outcomes;
        }
        ExecutorService pool = Executors.newFixedThreadPool(lanes.size(), r -> { Thread t = new Thread(r, "corestra-manual-lane"); t.setDaemon(true); return t; });
        List<Future<LaneOutcome>> futures = new ArrayList<>();
        try {
            for (Lane lane : lanes) futures.add(pool.submit(() -> runLane(flow, first, last, singleStep, lane, cancelled, progress)));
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

    private LaneOutcome runLane(FlowDefinition flow, int first, int last, boolean singleStep, Lane lane,
                                AtomicBoolean cancelled, Consumer<Event> progress) {
        String runId = lane.runId();
        try {
            var outcome = runner.run(runId, flow, first, last, singleStep, lane.variables(), lane.previous(), lane.options(), cancelled,
                    event -> progress.accept(new Event(lane.laneId(), event)));
            return new LaneOutcome(lane.laneId(), runId, outcome, null);
        } catch (RuntimeException failure) {
            return new LaneOutcome(lane.laneId(), runId, null, failure);
        }
    }
}
