package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** A flow as the text of a Mermaid sequence diagram (GitHub, Obsidian, HackMD draw it), for a report. */
final class FlowMermaid {
    private FlowMermaid() { }

    /** Enabled steps only, numbered as in the step list; names of values, never the values. Paths are written as captured. */
    static String of(FlowDefinition flow) {
        ValueGraph graph = ValueGraph.of(flow);
        List<Integer> run = IntStream.range(0, flow.steps().size()).filter(i -> flow.steps().get(i).enabled()).boxed().toList();
        List<String> hosts = run.stream().map(i -> flow.steps().get(i).requestTemplate().authority()).distinct().toList();
        StringBuilder out = new StringBuilder("sequenceDiagram\n  participant C as Corestra\n");
        for (int h = 0; h < hosts.size(); h++) out.append("  participant H").append(h + 1).append(" as ").append(safe(hosts.get(h))).append('\n');
        for (int i : run) {
            FlowStep step = flow.steps().get(i);
            String host = "H" + (hosts.indexOf(step.requestTemplate().authority()) + 1);
            String path = step.requestTemplate().pathAndQuery();
            int query = path.indexOf('?');
            String uses = graph.into(i).stream().map(edge -> edge.variable() + (edge.origin() == ValueGraph.Origin.NOWHERE ? " (not set)" : ""))
                    .collect(Collectors.joining(", "));
            String gives = graph.outOf(i).stream().filter(edge -> flow.steps().get(edge.to()).enabled()).map(ValueGraph.Edge::variable)
                    .distinct().collect(Collectors.joining(", "));
            out.append("  C->>").append(host).append(": ").append(i + 1).append(". ")
                    .append(safe(step.requestTemplate().method() + " " + (query < 0 ? path : path.substring(0, query) + "?…")));
            if (!uses.isEmpty()) out.append("<br/>uses ").append(safe(uses));
            int status = StepListPanel.lastStatusCode(step.lastResponseRaw());
            out.append("\n  ").append(host).append("-->>C: ").append(status > 0 ? Integer.toString(status) : "no response saved");
            if (!gives.isEmpty()) out.append("<br/>gives ").append(safe(gives));
            out.append('\n');
        }
        return out.toString();
    }

    /** Mermaid ends a message at ; or a line break, reads # as the start of an entity and < as HTML. */
    private static String safe(String text) {
        StringBuilder safe = new StringBuilder();
        text.codePoints().forEach(c -> {
            if ("#;<>&".indexOf(c) >= 0) safe.append('#').append(c).append(';');
            else safe.appendCodePoint(Character.isISOControl(c) ? ' ' : c);
        });
        return safe.toString();
    }
}
