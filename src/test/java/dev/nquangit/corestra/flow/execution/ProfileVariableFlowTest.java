package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.ManualRequestTemplate;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("ProfileValues")
class ProfileVariableFlowTest {
    private final List<HttpRequest> sent = new ArrayList<>();
    private final FlowEngine engine = TestFlowEngineFactory.withHttpClient(request -> {
        sent.add(request);
        return ManualTestMessages.response("ok");
    });

    @BeforeEach void install() {
        engine.setProfileVariables(true);
        ProfileValues.install(() -> List.of(new ProfileValues.Profile("Alice", Set.of("auth"), true, 0, Map.of("auth.token", "tok"))));
    }

    @AfterEach void reset() { ProfileValues.reset(); }

    @Test
    void injectRulesReadANamedProfileEvenInAStrictRun() {
        for (InjectRule rule : List.of(rule(InjectRule.ValueSourceType.VARIABLE, "profile.alice.auth.token", ""),
                rule(InjectRule.ValueSourceType.TEMPLATE, "", "{{profile.alice.auth.token}}"))) {
            assertEquals(List.of(), rule.referencedVariableKeys(), "nothing for a run to ask for");
            ExecutionResult result = run(step("").withInjectRules(List.of(rule)), Map.of(FlowInputValidator.REQUIRE_INPUTS, "true"));
            assertTrue(result.success(), result.failureMessage());
            assertEquals("tok", sent.getLast().headerValue("X-Token"));
        }
    }

    @Test
    void manualTemplatesReadANamedProfile() {
        ExecutionResult result = run(step("X-Token: {{profile.alice.auth.token}}"), Map.of(ManualRequestTemplate.ENABLED, "true"));
        assertTrue(result.success(), result.failureMessage());
        assertEquals("tok", sent.getLast().headerValue("X-Token"));
    }

    @Test
    void aMissingValueStopsTheStepBeforeSending() {
        ExecutionResult rule = run(step("").withInjectRules(List.of(
                rule(InjectRule.ValueSourceType.VARIABLE, "profile.bob.auth.token", ""))), Map.of());
        ExecutionResult manual = run(step("X-Token: {{profile.alice.auth.nope}}"), Map.of(ManualRequestTemplate.ENABLED, "true"));

        assertFalse(rule.success());
        assertTrue(rule.failureMessage().contains("no profile named 'bob'"), rule.failureMessage());
        assertFalse(manual.success());
        assertTrue(manual.failureMessage().contains("auth.nope"), manual.failureMessage());
        assertEquals(List.of(), sent);
    }

    @Test
    void otherEnginesRefuseThem() {
        engine.setProfileVariables(false); // login flows and Access Testing
        ExecutionResult result = run(step("").withInjectRules(List.of(
                rule(InjectRule.ValueSourceType.VARIABLE, "profile.alice.auth.token", ""))), Map.of());
        assertFalse(result.success());
        assertTrue(result.failureMessage().contains("not available"), result.failureMessage());
        assertEquals(List.of(), sent);
    }

    private ExecutionResult run(FlowStep step, Map<String, String> metadata) {
        return engine.execute(new FlowDefinition("flow", "F", "", true, List.of(step), null, null, null),
                ExecutionContext.start("run", "flow", metadata, 1_000L));
    }

    private static InjectRule rule(InjectRule.ValueSourceType type, String key, String text) {
        return new InjectRule("r", "R", true, InjectRule.Target.REQUEST_HEADER, "X-Token", type, key, text,
                InjectRule.WriteStrategy.OVERWRITE);
    }

    private static FlowStep step(String header) {
        List<String> headers = header.isEmpty() ? List.of("Host: example.test") : List.of("Host: example.test", header);
        return new FlowStep("s", "s", true, "", new StoredRequestTemplate("GET", "https", "example.test", 443, "/", headers, ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }
}
