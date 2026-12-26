package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepCondition;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.flow.control.StepConditionSource;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.intel.SuggestionConfidence;
import dev.nquangit.corestra.intel.flow.CorrelationSuggestion;
import dev.nquangit.corestra.intel.flow.ValueCorrelationService;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ValueGraphTest {
    private final List<FlowStep> steps = new ArrayList<>(List.of(
            step(0, "POST", "/login", List.of(), List.of("token")),
            step(1, "GET", "/accounts?page=1", List.of("token"), List.of("account_id")),
            step(2, "POST", "/refresh", List.of(), List.of("token")),
            step(3, "PUT", "/transfer;v=1#x", List.of("token", "account_id", "device", "auth.user", "limit", "pkce.verifier"), List.of())));

    @Test
    void theLastEnabledEarlierExtractorWins() {
        assertEquals(List.of("token STEP 2", "account_id STEP 1", "device NOWHERE -1", "auth.user OUTSIDE -1", "limit DEFAULT -1"), into(3));
        assertEquals(List.of("token STEP 0"), into(1));
        steps.set(2, steps.get(2).withEnabled(false));
        assertEquals("token STEP 0", into(3).getFirst());
        assertEquals(List.of(1, 3), graph().outOf(0).stream().map(ValueGraph.Edge::to).toList());
    }

    @Test
    void aVariableUsedTwiceIsOneLinkNamingBothPlaces() {
        steps.set(1, step(1, "GET", "/a", List.of("token", "token"), List.of()));
        assertEquals(List.of("Header X-0, Header X-1"), graph().into(1).stream().map(ValueGraph.Edge::where).toList());
    }

    @Test
    void matchesWithoutARuleAreGuessesAndNeverReplaceARule() {
        ValueGraph graph = graph();
        List<ValueGraph.Edge> edges = graph.into(1, List.of(guess(0, "csrf", SuggestionConfidence.HIGH), guess(0, "token", SuggestionConfidence.HIGH),
                guess(0, "weak", SuggestionConfidence.LOW), guess(3, "later", SuggestionConfidence.HIGH), guess(9, "gone", SuggestionConfidence.HIGH)));
        assertEquals(List.of("token false", "csrf true"), edges.stream().map(edge -> edge.variable() + " " + edge.guess()).toList());
        assertEquals(1, graph.into(1).size(), "the graph itself keeps rules only");
    }

    @Test
    void mermaidNamesValuesAndEscapesWhatWouldEndAMessage() {
        steps.set(2, steps.get(2).withEnabled(false));
        String text = FlowMermaid.of(flow());
        assertEquals("""
                sequenceDiagram
                  participant C as Corestra
                  participant H1 as app.example
                  C->>H1: 1. POST /login
                  H1-->>C: 200<br/>gives token
                  C->>H1: 2. GET /accounts?…<br/>uses token
                  H1-->>C: 200<br/>gives account_id
                  C->>H1: 4. PUT /transfer#59;v=1#35;x<br/>uses token, account_id, device (not set), auth.user, limit
                  H1-->>C: 200
                """, text);
    }

    @Test
    void transformArgumentsAndConditionsReadVariablesToo() {
        FlowStep signed = step(1, "GET", "/a", List.of(), List.of()).withInjectRules(List.of(new InjectRule("i", "in", true,
                InjectRule.Target.REQUEST_HEADER, "X", InjectRule.ValueSourceType.STATIC, "", "body", InjectRule.WriteStrategy.OVERWRITE,
                List.of("hmac:SHA256:{{token}}", "x:{{runtime.uuid}}"), null)));
        steps.set(1, signed);
        assertEquals(List.of("token STEP 0"), into(1));

        steps.set(1, step(1, "GET", "/a", List.of(), List.of("own")).withConditionActionRules(List.of(new StepConditionActionRule("r", "If", true,
                ConditionMatchPolicy.ALL, List.of(condition("token"), condition("own"), condition("nobody")), List.of()))));
        assertEquals(List.of("token STEP 0"), into(1), "not its own value, and unset is a normal outcome of a condition");
    }

    @Test
    void aStepThatNeverRunsUsesNothing() {
        steps.set(1, steps.get(1).withEnabled(false));
        assertEquals(List.of("token STEP 0"), into(1), "its own links still show");
        assertEquals(List.of(), graph().outOf(0));
    }

    @Test
    void mermaidNamesTheHostTheStepIsSentTo() {
        TargetRule rule = new TargetRule("t", "", true, "*", "https://{{env_host}}", false, null, "", null, "");
        FlowRuleSet rules = new FlowRuleSet(List.of(), List.of(), null, Map.of()).withTargetRules(List.of(rule));
        FlowDefinition flow = new FlowDefinition("f", "Flow", "", true, steps, rules, null, null);
        assertEquals("  participant H1 as {{env_host}}", FlowMermaid.of(flow).lines().toList().get(2));
        flow = new FlowDefinition("f", "Flow", "", true, steps, rules.withDefaultVariables(Map.of("env_host", "staging.test")), null, null);
        assertEquals("  participant H1 as staging.test", FlowMermaid.of(flow).lines().toList().get(2));
    }

    @Test
    void aSearchStopsWhenItsThreadIsInterrupted() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(java.util.concurrent.CancellationException.class, () -> new ValueCorrelationService().suggest(flow(), steps.get(3)));
        } finally {
            Thread.interrupted();
        }
    }

    private static StepCondition condition(String variable) {
        return new StepCondition("c" + variable, "If", true, StepConditionSource.VARIABLE, variable, StepConditionOperator.EXISTS, null, "", true, false);
    }

    private List<String> into(int step) {
        return graph().into(step).stream().map(edge -> edge.variable() + " " + edge.origin() + " " + edge.from()).toList();
    }

    private ValueGraph graph() { return ValueGraph.of(flow()); }

    private FlowDefinition flow() {
        return new FlowDefinition("f", "Flow", "", true, steps, new FlowRuleSet(List.of(), List.of(), null, Map.of("limit", "5")), null, null);
    }

    private static CorrelationSuggestion guess(int from, String variable, SuggestionConfidence confidence) {
        return new CorrelationSuggestion("s" + from, "Step", variable, null, new InjectRule("g", "in", true, InjectRule.Target.REQUEST_HEADER, "X",
                InjectRule.ValueSourceType.VARIABLE, variable, "", InjectRule.WriteStrategy.OVERWRITE, List.of(), null), "header X", "v", confidence, "");
    }

    private static FlowStep step(int index, String method, String path, List<String> uses, List<String> sets) {
        List<InjectRule> inject = new ArrayList<>();
        for (int i = 0; i < uses.size(); i++) inject.add(new InjectRule("i" + i, "in", true, InjectRule.Target.REQUEST_HEADER, "X-" + i,
                InjectRule.ValueSourceType.VARIABLE, uses.get(i), "", InjectRule.WriteStrategy.OVERWRITE, List.of(), null));
        List<ExtractRule> extract = sets.stream().map(name -> new ExtractRule("e" + name, "ex", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH, name, name, List.of())).toList();
        return new FlowStep("s" + index, "Step " + index, true, "", new StoredRequestTemplate(method, "https", "app.example", 443, path, List.of(), ""),
                extract, inject, List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW,
                Base64.getEncoder().encodeToString("HTTP/1.1 200 OK\r\n\r\n".getBytes(StandardCharsets.UTF_8)));
    }
}
