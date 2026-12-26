package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStepEffective;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.intel.flow.CorrelationSuggestion;
import dev.nquangit.corestra.intel.flow.ValueCorrelationService;
import dev.nquangit.corestra.ui.flowise.ValueGraph.Edge;
import dev.nquangit.corestra.ui.flowise.highlight.HighlightPalette;

import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Container;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * Keeps the {@link ValueLanes} gutter and the names on the linked rows in step with the selected step. The links come from
 * the rules at once; matches without a rule are searched in a worker, a moment after the selection rests.
 */
final class ValueLinks {
    private static final int REST_MILLIS = 250;
    /** One search at a time, never in SwingWorker's shared pool: ten slow ones there would hold up every Run button. */
    private static final ThreadPoolExecutor SEARCHES = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
        Thread thread = new Thread(task, "corestra-value-links");
        thread.setDaemon(true);
        return thread;
    });
    static { SEARCHES.allowCoreThreadTimeOut(true); }

    final ValueLanes lanes;
    private final Runnable changed;
    private final Timer rest = new Timer(REST_MILLIS, event -> search());
    private FlowDefinition flow;
    private String stepId;
    private ValueGraph graph;
    private Map<String, Integer> order = Map.of();
    private List<CorrelationSuggestion> matches = List.of();
    private SwingWorker<?, ?> worker;
    private final Map<String, List<String>> values = new LinkedHashMap<>(); // step id -> values linking it to the selected step
    private final Map<String, String> tags = new LinkedHashMap<>();

    /** @param changed called when a search found matches: update again */
    ValueLinks(Container rows, IntConsumer go, Runnable changed) {
        this.changed = changed;
        lanes = new ValueLanes(rows, index -> stepName(flow, index), go);
        rest.setRepeats(false);
        lanes.addHierarchyListener(event -> { // selected while another tab was in front: search when it can be seen
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && lanes.isShowing() && stepId != null) rest.restart();
        });
    }

    /** Shows the links of {@code stepId}; returns the text ("gives token", "uses token +1") of every linked row by step id. */
    Map<String, String> update(FlowDefinition flow, String stepId) {
        boolean sameFlow = flow == this.flow;
        if (!sameFlow) {
            this.flow = flow;
            graph = flow == null ? null : ValueGraph.of(flow);
            order = HighlightPalette.order(flow);
        }
        boolean sameStep = java.util.Objects.equals(stepId, this.stepId);
        if (!sameFlow || !sameStep) {
            this.stepId = stepId;
            if (!sameStep) matches = List.of(); // after an edit the last answer stays until the new one is there
            if (worker != null) worker.cancel(true);
            if (stepId == null) rest.stop(); else rest.restart();
        }
        values.clear();
        tags.clear();
        int selected = index();
        List<Edge> in = selected < 0 ? List.of() : graph.into(selected, matches), out = selected < 0 ? List.of() : graph.outOf(selected);
        // Room for the lines only in a flow that can have some: two steps, with a rule or a saved response to match.
        lanes.show(flow != null && flow.steps().size() > 1 && flow.steps().stream().anyMatch(step -> step.lastResponseRaw() != null
                || !step.injectRules().isEmpty() || !step.extractRules().isEmpty()), selected, in, out, order);
        for (Edge edge : in) if (edge.from() >= 0) link(edge.from(), edge.variable());
        for (Edge edge : out) link(edge.to(), edge.variable());
        values.forEach((id, names) -> tags.put(id, (indexOf(id) < selected ? "gives " : "uses ")
                + dev.nquangit.corestra.ui.component.ChooserPopup.clip(names.getFirst(), 18) + (names.size() > 1 ? " +" + (names.size() - 1) : "")));
        return Map.copyOf(tags);
    }

    Color colour(String linkedStepId) { return lanes.colour(values.get(linkedStepId).getFirst()); }

    String tooltip(String linkedStepId) {
        boolean gives = indexOf(linkedStepId) < index();
        return (gives ? "Gives to " : "Uses from ") + stepName(flow, index()) + ": " + String.join(", ", values.get(linkedStepId));
    }

    /** "step 6 · Transfer page" */
    static String stepName(FlowDefinition flow, int index) {
        String name = flow.steps().get(index).name();
        return "step " + (index + 1) + (name.isBlank() ? "" : " · " + dev.nquangit.corestra.ui.component.ChooserPopup.clip(name, 60));
    }

    private void link(int step, String variable) {
        List<String> names = values.computeIfAbsent(flow.steps().get(step).id(), id -> new ArrayList<>());
        if (!names.contains(variable)) names.add(variable);
    }

    private int index() { return stepId == null ? -1 : indexOf(stepId); }

    private int indexOf(String id) {
        for (int i = 0; flow != null && i < flow.steps().size(); i++) if (flow.steps().get(i).id().equals(id)) return i;
        return -1;
    }

    /** Matches the selected request's values with earlier responses, off the EDT; an answer for another selection is dropped. */
    private void search() {
        FlowDefinition searched = flow;
        int index = index();
        if (index < 1 || !lanes.isShowing()) return;
        String id = stepId;
        worker = new SwingWorker<List<CorrelationSuggestion>, Void>() {
            @Override protected List<CorrelationSuggestion> doInBackground() {
                FlowDefinition whole = FlowStepEffective.materialize(searched); // a shared rule sets a field too
                return new ValueCorrelationService().suggest(whole, whole.steps().get(index)).stream()
                        // A value first seen in an earlier request was made up by the client: that step gives nothing.
                        .filter(found -> found.newExtractRule() == null || found.newExtractRule().sourceSide() == ExtractRule.SourceSide.RESPONSE)
                        .toList();
            }

            @Override protected void done() {
                if (isCancelled() || searched != flow || !id.equals(stepId)) return;
                boolean had = !matches.isEmpty();
                try {
                    matches = get();
                } catch (Exception failed) { // the lines of the rules stay; only the dashed ones are missing
                    CorestraLog.warn(CorestraLog.Area.FLOWISE, searched.name(), "Could not match the values of " + stepName(searched, index),
                            CorestraLog.describe(failed));
                    return;
                }
                if (had || !matches.isEmpty()) changed.run();
            }
        };
        SEARCHES.execute(worker);
    }
}
