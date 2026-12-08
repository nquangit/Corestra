package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PkceFlowExecutionTest {
    @Test
    void sharesPkcePairAcrossRequiredStepsAndChangesItForANewRun() {
        List<HttpRequest> sent = new ArrayList<>();
        FlowEngine engine = TestFlowEngineFactory.withHttpClient(request -> {
            sent.add(request);
            return ManualTestMessages.response("ok");
        });
        FlowDefinition flow = flow();

        ExecutionResult first = engine.execute(flow, context("run-1"));
        ExecutionResult second = engine.execute(flow, context("run-2"));

        assertTrue(first.success(), first.failureMessage());
        assertTrue(second.success(), second.failureMessage());
        String firstChallenge = sent.get(0).headerValue("X-PKCE-Challenge");
        String firstVerifier = sent.get(1).headerValue("X-PKCE-Verifier");
        String expectedChallenge = new ValueTransformService().apply(firstVerifier, List.of("pkceS256")).value();
        assertEquals(expectedChallenge, firstChallenge);
        assertNotEquals(firstVerifier, sent.get(3).headerValue("X-PKCE-Verifier"));
    }

    @Test
    void rendersPkcePlaceholderInManualRequestTemplate() {
        List<HttpRequest> sent = new ArrayList<>();
        FlowEngine engine = TestFlowEngineFactory.withHttpClient(request -> {
            sent.add(request);
            return ManualTestMessages.response("ok");
        });
        FlowStep step = step("manual").withRequestTemplate(new StoredRequestTemplate(
                "GET", "https", "example.test", 443, "/manual",
                List.of("Host: example.test", "X-PKCE-Challenge: {{pkce.challenge}}"), ""));
        FlowDefinition flow = new FlowDefinition("flow", "PKCE", "", true, List.of(step), null, null, null);

        ExecutionResult result = engine.execute(flow, ExecutionContext.start("manual-run", "flow",
                Map.of(dev.nquangit.corestra.manual.ManualRequestTemplate.ENABLED, "true"), 1_000L));

        assertTrue(result.success(), result.failureMessage());
        assertTrue(sent.getFirst().headerValue("X-PKCE-Challenge").matches("[A-Za-z0-9_-]{43}"));
    }

    private static FlowDefinition flow() {
        InjectRule challenge = new InjectRule("challenge", "Challenge", true,
                InjectRule.Target.REQUEST_HEADER, "X-PKCE-Challenge", InjectRule.ValueSourceType.TEMPLATE,
                "", "{{pkce.challenge}}", InjectRule.WriteStrategy.OVERWRITE);
        InjectRule verifier = new InjectRule("verifier", "Verifier", true,
                InjectRule.Target.REQUEST_HEADER, "X-PKCE-Verifier", InjectRule.ValueSourceType.VARIABLE,
                "pkce.verifier", "", InjectRule.WriteStrategy.OVERWRITE);
        FlowStep authorize = step("authorize").withInjectRules(List.of(challenge));
        FlowStep token = step("token").withInjectRules(List.of(verifier));
        return new FlowDefinition("flow", "PKCE", "", true, List.of(authorize, token), null, null, null);
    }

    private static FlowStep step(String id) {
        return new FlowStep(id, id, true, "",
                new StoredRequestTemplate("POST", "https", "example.test", 443, "/" + id,
                        List.of("Host: example.test"), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static ExecutionContext context(String runId) {
        return ExecutionContext.start(runId, "flow", Map.of(FlowInputValidator.REQUIRE_INPUTS, "true"), 1_000L);
    }
}
