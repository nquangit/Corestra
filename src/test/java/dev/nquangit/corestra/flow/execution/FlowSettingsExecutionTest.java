package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.nquangit.corestra.flow.FlowSettingsFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** FlowEngine applies Flow settings on every step (Flowise, Manual Testing, auth and child flows share this path). */
class FlowSettingsExecutionTest {
    @Test
    void sharedRulesAndDefaultsApplyToEveryStepWithRunAndExtractedPrecedence() {
        List<HttpRequest> sent = new ArrayList<>();
        List<String> bodies = new ArrayList<>(List.of("token=fromlogin", "ok"));
        FlowEngine engine = TestFlowEngineFactory.withHttpClient(request -> {
            sent.add(request);
            return ManualTestMessages.response(bodies.removeFirst());
        });
        FlowStep login = step("login", "Host: example.test", "If-None-Match: abc", "if-none-match: def");
        FlowStep api = step("api", "Host: example.test")
                .withInjectRules(List.of(header("own-ua", "user-agent", "Own/1")));
        FlowDefinition flow = flow(settings(
                List.of(bodyRegex("tok", "token=(\\w+)", "token")),
                List.of(header("ua", "User-Agent", "App/{{device}}"), header("auth", "Authorization", "Bearer {{token}}"),
                        removeHeader("etag", "If-None-Match")),
                Map.of("auth", List.of("login")),
                Map.of("device", "pixel", "token", "default-token", "region", "eu")), login, api);

        ExecutionResult result = engine.execute(flow, ExecutionContext.start("run", "flow",
                Map.of(FlowInputValidator.REQUIRE_INPUTS, "true"), 1L).withVariable("device", "run-device"));

        assertTrue(result.success(), result.failureMessage());
        assertEquals("App/run-device", sent.get(0).headerValue("User-Agent"), "run value beats default");
        assertNull(sent.get(0).headerValue("Authorization"), "excluded step");
        assertFalse(sent.get(0).hasHeader("If-None-Match"), "every matching header removed");
        assertEquals("Own/1", sent.get(1).headerValue("User-Agent"), "step rule with the same target wins");
        assertEquals("Bearer fromlogin", sent.get(1).headerValue("Authorization"), "extracted value beats default");
        assertEquals("eu", result.finalContext().orElseThrow().variables().get("region"));
    }

    @Test
    void validatorCountsDefaultsAndSharedRuleInputs() {
        FlowDefinition flow = flow(settings(List.of(), List.of(header("auth", "Authorization", "Bearer {{token}} {{other}}")),
                null, Map.of("token", "t")), step("s"));

        assertEquals(List.of("other"), FlowInputValidator.missingExternalVariables(flow, Map.of(), null));
    }
}
