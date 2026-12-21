package dev.nquangit.corestra.manual;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.session.*;
import dev.nquangit.corestra.watch.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
class ManualWatchHookTest {
    private MontoyaObjectFactory old;
    private final List<String> events = new CopyOnWriteArrayList<>();
    private final List<ManualWatchHook.Result> results = new CopyOnWriteArrayList<>();
    private final FakeEngine engine = new FakeEngine();
    private ManualWatchHook hook;

    @BeforeEach void setUp() {
        old = ObjectFactoryLocator.FACTORY; ObjectFactoryLocator.FACTORY = ManualTestMessages.factory();
        hook = new ManualWatchHook(() -> List.of(definition()), engine, new ExtractionService());
        hook.addListener(results::add);
    }
    @AfterEach void restore() { ObjectFactoryLocator.FACTORY = old; dev.nquangit.corestra.diagnostics.CorestraLog.install(null); }

    @Test void manualSendProbesAreLogged() {
        var log = new dev.nquangit.corestra.diagnostics.CorestraLog();
        dev.nquangit.corestra.diagnostics.CorestraLog.install(log);
        hook.setEnabled(true);
        send("run-1", transfer("alice-cookie"));
        List<String> messages = log.snapshot().reversed().stream().map(entry -> entry.message()).toList();
        assertEquals(2, messages.size(), messages.toString());
        assertTrue(messages.get(0).startsWith("BEFORE probe"), messages.toString());
        assertTrue(messages.get(1).startsWith("AFTER probe: FAIL"), messages.toString());
    }

    @Test void disabledHookAddsNoTraffic() {
        send("run-1", transfer("alice-cookie"));
        assertEquals(List.of("SEND"), events);
        assertTrue(results.isEmpty());
    }

    @Test void enabledHookWrapsMatchingSendOnly() {
        hook.setEnabled(true);
        hook.setLaneResolver(runId -> runId.equals("run-1") ? "alice" : null);
        send("run-1", ManualTestMessages.request(ManualTestMessages.service("bank.test", 443, true), "GET", "/accounts", List.of(), ""));
        assertEquals(List.of("SEND"), events, "out of scope: no probe");
        events.clear();
        var response = send("run-1", transfer("alice-cookie"));
        assertEquals("{}", response.bodyToString());
        assertEquals(List.of("BEFORE", "SEND", "AFTER"), events);
        assertEquals(Map.of("amount", "500"), engine.variables);
        assertEquals(List.of("Cookie: alice-cookie"), engine.inherited);
        assertEquals(1, results.size());
        assertEquals("run-1", results.getFirst().runId());
        assertEquals("alice", results.getFirst().laneKey());
        assertEquals(WatchResult.Status.FAIL, results.getFirst().result().status());
    }

    @Test void probeAsOwnerLaneUsesThatLanesLastHeadersForTheSameOrigin() {
        hook.setEnabled(true);
        send("alice", transfer("alice-cookie"));
        hook.setProbeAs("alice");
        events.clear(); results.clear();
        send("bob", transfer("bob-cookie"));
        assertEquals(List.of("Cookie: alice-cookie"), engine.inherited);
        assertTrue(results.getFirst().result().notes().stream().anyMatch(n -> n.contains("owner lane 'alice'")));
        assertEquals(Set.of("alice", "bob"), hook.knownLanes());
    }

    @Test void resultsCarryTheSentRequestAndSettingChangesNotifyViews() {
        List<String> changes = new ArrayList<>();
        hook.addSettingsListener(() -> changes.add(hook.isEnabled() + "/" + hook.probeAs()));
        hook.setEnabled(true);
        hook.setEnabled(true);
        hook.setProbeAs("alice");
        assertEquals(List.of("true/", "true/alice"), changes, "only real changes notify");
        hook.setProbeAs("");
        HttpRequest request = transfer("alice-cookie");
        send("alice", request);
        assertSame(request, results.getFirst().request());
        assertEquals(Map.of("amount", "500"), results.getFirst().variables());
        assertEquals(List.of("Cookie: alice-cookie"), hook.lastHeaders("alice", "https://bank.test:443").stream()
                .filter(line -> line.startsWith("Cookie")).toList());
        assertEquals(List.of(), hook.lastHeaders("bob", "https://bank.test:443"));
    }

    @Test void probeAsUnknownOwnerFallsBackToCurrentLaneWithNote() {
        hook.setEnabled(true);
        hook.setProbeAs("carol");
        send("bob", transfer("bob-cookie"));
        assertEquals(List.of("Cookie: bob-cookie"), engine.inherited);
        assertTrue(results.getFirst().result().notes().stream().anyMatch(n -> n.contains("has not sent a request")));
    }

    @Test void matchedSendIsRememberedForTestProbe() {
        var contexts = new WatchProbeContexts();
        hook.setProbeContexts(contexts);
        hook.setEnabled(true);
        send("run-1", transfer("alice-cookie"));
        var context = contexts.lookup("w1").orElseThrow();
        assertEquals(Map.of("amount", "500"), context.variables());
        assertTrue(context.headerLines().contains("Cookie: alice-cookie"), context.headerLines().toString());
        assertEquals("Manual Testing", context.source());
    }

    @Test void probeErrorsBecomeNotesAndNeverBlockTheRequest() {
        hook.setEnabled(true);
        engine.failCapture = true; engine.failComplete = true;
        var response = send("run-1", transfer("c"));
        assertEquals("{}", response.bodyToString());
        assertTrue(events.contains("SEND"));
        var result = results.getFirst().result();
        assertEquals(WatchResult.Status.ERROR, result.status());
        assertTrue(result.notes().stream().anyMatch(n -> n.startsWith("BEFORE failed")), result.notes().toString());
        assertTrue(result.notes().stream().anyMatch(n -> n.startsWith("AFTER failed")), result.notes().toString());
    }

    @Test void manualTransportRunsTheHookAroundTheFinalSend() {
        var extraction = new ExtractionService(); var injection = new InjectionService();
        var manager = new SessionManager(new SessionProfileRepository(), List::of, new FlowEngine(extraction, injection, r -> null), extraction, Clock.systemUTC());
        var transport = new ManualSessionHttpClient(request -> { events.add("SEND"); return ManualTestMessages.response("{}"); }, manager,
                new SessionSelectionService(manager, SessionSelectionConfig::disabled, (c, o, t) -> Optional.empty()), injection);
        transport.setWatchHook(hook);
        hook.setEnabled(true);
        try (var run = transport.begin("run-9", new ManualRunOptions(ManualRunOptions.Mode.NONE, "", "REPEATER", List.of()), Map.of(), new AtomicBoolean())) {
            transport.send(transfer("c"), HttpSendMode.STANDARD, ExecutionContext.start("run-9", "flow", Map.of(), 0));
        }
        assertEquals(List.of("BEFORE", "SEND", "AFTER"), events);
        assertEquals("run-9", results.getFirst().laneKey(), "default lane key is the run id");
    }

    @Test void parallelLanesNeverOverlapWatchedSends() throws Exception {
        hook.setEnabled(true);
        var inSend = new java.util.concurrent.CountDownLatch(1);
        Thread first = new Thread(() -> hook.around("a", transfer("a"), () -> {
            events.add("SEND a"); inSend.countDown();
            try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return ManualTestMessages.response("{}");
        }));
        first.start();
        assertTrue(inSend.await(5, java.util.concurrent.TimeUnit.SECONDS));
        send("b", transfer("b"));
        first.join(5_000);
        assertEquals(List.of("BEFORE", "SEND a", "AFTER", "BEFORE", "SEND", "AFTER"), events,
                "the second lane's BEFORE waits for the first lane's AFTER, so each delta is that lane's own");
    }

    @Test void theLanesAuthProfileIsTheTriggeringAccount() {
        hook = new ManualWatchHook(() -> List.of(definition().withActors(List.of("auth-alice", "auth-bob"))), engine, new ExtractionService());
        hook.setEnabled(true);
        hook.setTriggering((watch, lines, messageId) -> "auth-alice");
        hook.setAccountResolver(runId -> runId.equals("bob-run") ? "auth-bob" : "auth-carol");
        send("bob-run", transfer("c"));
        assertEquals("auth-bob", engine.account, "the lane's Auth Profile, not header detection");
        send("carol-run", transfer("c"));
        assertEquals("auth-alice", engine.account, "an account the watch does not probe falls back to detection");
    }

    private burp.api.montoya.http.message.responses.HttpResponse send(String runId, HttpRequest request) {
        return hook.around(runId, request, () -> { events.add("SEND"); return ManualTestMessages.response("{}"); });
    }

    private static HttpRequest transfer(String cookie) {
        return ManualTestMessages.request(ManualTestMessages.service("bank.test", 443, true), "POST", "/transfer",
                List.of(ManualTestMessages.header("Cookie", cookie), ManualTestMessages.header("X-Amount", "500"),
                        ManualTestMessages.header("X-Other", "x")), "{}");
    }

    private static WatchDefinition definition() {
        var probe = new WatchProbe(new StoredRequestTemplate("GET", "https", "bank.test", 443, "/accounts", List.of(), ""), List.of("Cookie"));
        var amount = new ExtractRule("a", "amount", true, ExtractRule.SourceSide.REQUEST, ExtractRule.ExtractorType.HEADER,
                "X-Amount", "amount", List.of());
        return new WatchDefinition("w1", "Transfer", true, new WatchScope(List.of("POST"), "bank\\.test", "^/transfer"),
                probe, List.of(amount), List.of(), List.of(), null, null);
    }

    private final class FakeEngine implements WatchEngine {
        volatile boolean failCapture, failComplete;
        volatile Map<String, String> variables;
        volatile List<String> inherited;
        volatile String account;

        @Override public WatchSnapshot capture(WatchDefinition definition, Map<String, String> vars, List<String> headers, String triggering) {
            account = triggering;
            return capture(definition, vars, headers);
        }

        @Override public WatchSnapshot capture(WatchDefinition definition, Map<String, String> vars, List<String> headers) {
            variables = Map.copyOf(vars); inherited = List.copyOf(headers);
            if (failCapture) throw new IllegalStateException("probe exploded");
            events.add("BEFORE");
            return new WatchSnapshot(1L, 200, Map.of("balance", new WatchSnapshot.Value("100", new BigDecimal("100"))), List.of());
        }
        @Override public WatchResult complete(WatchDefinition definition, Map<String, String> vars, List<String> headers,
                                              WatchSnapshot before, List<String> notes) {
            if (failComplete) throw new IllegalStateException("after exploded");
            events.add("AFTER");
            return new WatchResult(definition.id(), definition.name(), WatchResult.Status.FAIL,
                    List.of(new WatchResult.Row("balance", "100", "50", new BigDecimal("-50"), true, WatchResult.Verdict.FAIL, "expected -40")),
                    true, 0, before, before, notes);
        }
        @Override public WatchResult evaluate(WatchDefinition d, Map<String, String> v, WatchSnapshot b, WatchSnapshot a,
                                              boolean settled, long ms, List<String> notes) { throw new UnsupportedOperationException(); }
    }
}
