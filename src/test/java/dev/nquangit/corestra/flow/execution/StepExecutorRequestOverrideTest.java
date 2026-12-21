package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** A request edited at a Manual Testing breakpoint is sent as edited: no template rendering, inject rules or session preparation. */
@ResourceLock("MontoyaObjectFactory")
class StepExecutorRequestOverrideTest {
    private MontoyaObjectFactory previous;
    @BeforeEach void setup() { previous = ObjectFactoryLocator.FACTORY; ObjectFactoryLocator.FACTORY = ManualTestMessages.factory(); }
    @AfterEach void restore() { ObjectFactoryLocator.FACTORY = previous; }

    private final List<HttpRequest> sent = new ArrayList<>();
    private final List<ExecutionContext> sendContexts = new ArrayList<>();
    private int prepared;
    private final HttpClient client = new HttpClient() {
        @Override public HttpResponse send(HttpRequest request) { throw new AssertionError("context send expected"); }
        @Override public HttpRequest prepareForExecution(HttpRequest request, ExecutionContext context) {
            prepared++; return request.withAddedHeader("X-Session", "injected");
        }
        @Override public HttpResponse send(HttpRequest request, HttpSendMode mode, ExecutionContext context) {
            sent.add(request); sendContexts.add(context); return ManualTestMessages.response("HTTP/1.1 200 OK\r\n\r\nok");
        }
    };

    private static FlowStep step(String id, InjectRule... rules) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate("GET", "https", "api.test", 443, "/" + id, List.of(), ""),
                List.of(), List.of(rules), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }
    private static ExecutionContext context(String overrideStep, String raw, Map<String, String> variables) {
        return new ExecutionContext("run", "flow", Map.of(StepExecutor.REQUEST_OVERRIDE_STEP, overrideStep, StepExecutor.REQUEST_OVERRIDE, raw),
                variables, "", Map.of(), 0, 0);
    }
    private static final InjectRule HEADER = new InjectRule("h", "H", true, InjectRule.Target.REQUEST_HEADER, "X-Inject",
            InjectRule.ValueSourceType.STATIC, "", "rule", InjectRule.WriteStrategy.OVERWRITE);

    @Test void editedRequestIsSentAsIsAndOtherStepsAreUntouched() {
        var executor = new StepExecutor(new ExtractionService(), new InjectionService());
        String raw = "POST /edited HTTP/1.1\nHost: api.test\nX-Mine: 1\nContent-Length: 999\n\nhello";
        var record = executor.execute(step("first", HEADER), context("first", raw, Map.of()), client);
        assertTrue(record.success(), record.errorMessage());
        var request = sent.getFirst();
        assertEquals("POST", request.method()); assertEquals("/edited", request.path());
        assertEquals("1", request.headerValue("X-Mine")); assertEquals("hello", request.bodyToString());
        assertFalse(request.hasHeader("X-Inject"), "inject rules are not re-applied");
        assertFalse(request.hasHeader("X-Session"), "session preparation is skipped");
        assertEquals(0, prepared);
        assertEquals("true", sendContexts.getFirst().metadata().get(StepExecutor.SEND_EXACT));
        assertTrue(record.renderedRequest().contains("X-Mine: 1"), "the log records what was sent");
        assertEquals("999", request.headerValue("Content-Length"), "an exact send keeps the edited framing");

        // A different step in the same run renders and prepares normally.
        var other = executor.execute(step("second", HEADER), context("first", raw, Map.of("x", "7")), client);
        assertTrue(other.success(), other.errorMessage());
        assertEquals("rule", sent.get(1).headerValue("X-Inject")); assertEquals("injected", sent.get(1).headerValue("X-Session"));
        assertEquals("/second", sent.get(1).path()); assertEquals(1, prepared);
        assertNull(sendContexts.get(1).metadata().get(StepExecutor.SEND_EXACT));
    }

    @Test void exactSendDoesNotAddAHostTheUserRemoved() {
        var executor = new StepExecutor(new ExtractionService(), new InjectionService());
        var record = executor.execute(step("first"), context("first", "GET /raw HTTP/1.1\r\nX-Mine: 1\r\n\r\n", Map.of()), client);
        assertTrue(record.success(), record.errorMessage());
        assertFalse(sent.getFirst().hasHeader("Host"));
        assertFalse(sent.getFirst().hasHeader("Content-Length"));
    }

    @Test void rulesThatDidNotApplyAreListedOnTheRecord() {
        var missing = new InjectRule("m", "Tenant", true, InjectRule.Target.REQUEST_HEADER, "X-Tenant",
                InjectRule.ValueSourceType.VARIABLE, "tenant", "", InjectRule.WriteStrategy.OVERWRITE);
        var executor = new StepExecutor(new ExtractionService(), new InjectionService());
        var record = executor.execute(step("s", HEADER, missing), context("other", "", Map.of()), client);
        assertTrue(record.success(), record.errorMessage());
        assertEquals(1, record.skippedRules().size(), record.skippedRules().toString());
        assertTrue(record.skippedRules().getFirst().contains("Tenant"), record.skippedRules().toString());
        assertEquals(List.of(), record.withSkippedRules(null).skippedRules());
    }

    @Test void awsSigV4RulesReSignTheEditedRequest() {
        var sigV4 = new InjectRule("s", "SigV4", true, InjectRule.Target.REQUEST_AWS_SIGV4, "",
                InjectRule.ValueSourceType.STATIC, "", "accessKey=AKIDEXAMPLE\nsecretKey={{credentials.sk}}\nregion=us-east-1\nservice=execute-api",
                InjectRule.WriteStrategy.OVERWRITE);
        var executor = new StepExecutor(new ExtractionService(), new InjectionService());
        String raw = "PUT /edited HTTP/1.1\r\nHost: api.test\r\nAuthorization: stale\r\nX-Mine: 1\r\n\r\n{\"a\":1}";
        var record = executor.execute(step("first", HEADER, sigV4), context("first", raw, Map.of("credentials.sk", "secret")), client);
        assertTrue(record.success(), record.errorMessage());
        var request = sent.getFirst();
        assertTrue(request.headerValue("Authorization").startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/"), request.headerValue("Authorization"));
        assertTrue(request.headerValue("Authorization").contains("x-mine"), "the edited header is signed");
        assertFalse(request.hasHeader("X-Inject"));
    }
}
