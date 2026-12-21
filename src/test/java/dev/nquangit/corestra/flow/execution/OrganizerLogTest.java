package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.OrganizerLogMode;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class OrganizerLogTest {
    private record Sent(HttpRequest request, String notes, boolean omitBody) { }

    private final List<Sent> sent = new ArrayList<>();
    private final AtomicBoolean projectOn = new AtomicBoolean(true);

    @AfterEach
    void reset() {
        OrganizerLog.reset();
    }

    @Test
    void flowKeyDependsOnAreaAndFlowIdOnly() {
        String key = OrganizerLog.flowKey(OrganizerLog.FLOWISE, "f1");
        assertTrue(key.matches("[0-9a-f]{8}"), key);
        assertEquals(key, OrganizerLog.flowKey("flowise", "f1"), "case of the area does not matter");
        assertNotEquals(key, OrganizerLog.flowKey(OrganizerLog.FLOWISE, "f2"), "a duplicate (new id) gets another key");
        assertNotEquals(key, OrganizerLog.flowKey(OrganizerLog.MANUAL, "f1"), "Flowise and Manual never share a key");
    }

    @Test
    void userRunsCopyEachSentRequestWithTaggedNotes() {
        install();
        FlowDefinition flow = flow(FlowRuleSet.empty(), step("login"), step("orders"));

        run(flow, Map.of(OrganizerLog.AREA, OrganizerLog.FLOWISE));

        assertEquals(2, sent.size());
        String tag = "[Corestra Flowise #" + OrganizerLog.flowKey("Flowise", "flow-1") + "] Checkout · orders · run abcdef12";
        assertEquals(tag, sent.get(1).notes());
        assertEquals("/orders", sent.get(1).request().path());
        assertFalse(sent.get(1).omitBody());
    }

    @Test
    void anExplicitCopyIsSentEvenWithTheProjectSwitchOff() {
        assertFalse(OrganizerLog.copy(proxy(HttpRequest.class), null, "n"), "no sink installed");
        install();
        projectOn.set(false);
        HttpRequest request = proxy(HttpRequest.class);

        assertTrue(OrganizerLog.copy(request, null, "[Corestra Access #12345678] row · Bob · run 1"));

        assertEquals(1, sent.size());
        assertEquals("[Corestra Access #12345678] row · Bob · run 1", sent.getFirst().notes());
        assertFalse(sent.getFirst().omitBody());
    }

    private static <T> T proxy(Class<T> type) {
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (instance, method, arguments) -> null));
    }

    @Test
    void runsWithoutAnAreaAreNeverCopied() {
        install();
        run(flow(FlowRuleSet.empty(), step("login")), Map.of());
        assertTrue(sent.isEmpty(), "auth, setup, session-rule and Auto Trigger runs carry no area");
    }

    @Test
    void projectSwitchTurnsEverythingOff() {
        install();
        projectOn.set(false);
        run(flow(FlowRuleSet.empty(), step("login")), Map.of(OrganizerLog.AREA, OrganizerLog.MANUAL));
        assertTrue(sent.isEmpty());
    }

    @Test
    void stepModeWinsOverFlowMode() {
        install();
        FlowDefinition flow = flow(FlowRuleSet.empty().withOrganizerLog(OrganizerLogMode.NO_RESPONSE_BODY),
                step("login").withOrganizerLog(OrganizerLogMode.OFF), step("image"),
                step("full").withOrganizerLog(OrganizerLogMode.FULL));

        run(flow, Map.of(OrganizerLog.AREA, OrganizerLog.MANUAL));

        assertEquals(2, sent.size(), "the Off step is not copied");
        assertTrue(sent.get(0).omitBody());
        assertTrue(sent.get(0).notes().startsWith("[Corestra Manual #"), sent.get(0).notes());
        assertTrue(sent.get(0).notes().endsWith("\n[response body omitted: 2.0 KB image/png]"), sent.get(0).notes());
        assertFalse(sent.get(1).omitBody());
    }

    @Test
    void sinkFailureNeverBreaksTheRun() {
        OrganizerLog.install((request, response, notes, omit) -> { throw new IllegalStateException("Organizer closed"); },
                () -> true);
        ExecutionResult result = run(flow(FlowRuleSet.empty(), step("login")), Map.of(OrganizerLog.AREA, OrganizerLog.FLOWISE));
        assertTrue(result.success(), result.failureMessage());
    }

    private void install() {
        OrganizerLog.install((request, response, notes, omit) -> sent.add(new Sent(request, notes, omit)), projectOn::get);
    }

    private static ExecutionResult run(FlowDefinition flow, Map<String, String> metadata) {
        StepExecutor executor = new StepExecutor(new ExtractionService(), new InjectionService()) {
            @Override
            HttpRequest buildMontoyaRequest(StoredRequestTemplate template, String line, List<String> headers, String body) {
                return TestFlowEngineFactory.storedRequest(template, line, headers, body);
            }
        };
        FlowEngine engine = new FlowEngine(executor, request -> response());
        return engine.execute(flow, ExecutionContext.start("abcdef12-3456", flow.id(), metadata, 0));
    }

    private static FlowDefinition flow(FlowRuleSet rules, FlowStep... steps) {
        return new FlowDefinition("flow-1", "Checkout", "", true, List.of(steps), rules, null, null);
    }

    private static FlowStep step(String id) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate("GET", "https", "example.test", 443,
                "/" + id, List.of(), ""), List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    private static HttpResponse response() {
        ByteArray body = proxy(ByteArray.class, method -> switch (method) {
            case "length" -> 2048;
            case "getBytes" -> new byte[2048];
            default -> null;
        });
        return proxy(HttpResponse.class, method -> switch (method) {
            case "statusCode" -> (short) 200;
            case "httpVersion" -> "HTTP/1.1";
            case "reasonPhrase" -> "OK";
            case "headers" -> List.of();
            case "headerValue" -> "image/png; charset=binary";
            case "body" -> body;
            case "bodyToString" -> "";
            case "toString" -> "HTTP/1.1 200 OK\r\n\r\n";
            default -> null;
        });
    }

    private static <T> T proxy(Class<T> type, java.util.function.Function<String, Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (object, method, arguments) -> answer.apply(method.getName())));
    }
}
