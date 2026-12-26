package dev.nquangit.corestra.manual;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.session.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** "Strip captured identity" on a Manual Testing actor: the capturer's cookies / Authorization never reach the target. */
@ResourceLock("MontoyaObjectFactory")
class ManualStripIdentityTest {
    private MontoyaObjectFactory old;
    private final List<HttpRequest> sent = new ArrayList<>();
    private ManualLaneRunner lanes;

    @BeforeEach void setup() {
        old = ObjectFactoryLocator.FACTORY; ObjectFactoryLocator.FACTORY = ManualTestMessages.factory();
        var extraction = new ExtractionService(); var injection = new InjectionService();
        var sessions = new SessionProfileRepository();
        sessions.saveProfile(SessionProfile.general().withEnabled(false));
        sessions.saveProfile(new SessionProfile("bob", "bob", true, false, SessionScope.custom(List.of()), SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), new SessionState(Map.of(), 1_000, 0, 1_000),
                List.of(new SessionInjectionRule("actor", true, InjectRule.Target.REQUEST_HEADER, "X-Actor", "bob",
                        InjectRule.WriteStrategy.OVERWRITE, List.of("REPEATER"))), List.of()));
        var manager = new SessionManager(sessions, List::of, new FlowEngine(extraction, injection, r -> null), extraction, Clock.systemUTC());
        var selector = new SessionSelectionService(manager, SessionSelectionConfig::disabled, (c, o, t) -> Optional.empty());
        var transport = new ManualSessionHttpClient(request -> { sent.add(request); return ManualTestMessages.response("{}"); }, manager, selector, injection);
        lanes = new ManualLaneRunner(new ManualTestRunner(new FlowEngine(extraction, injection, transport), transport));
    }
    @AfterEach void restore() { ObjectFactoryLocator.FACTORY = old; }

    private static final FlowDefinition FLOW = new FlowDefinition("flow", "Flow", "", true, List.of(new FlowStep("one", "one", true, "",
            new StoredRequestTemplate("GET", "https", "api.test", 443, "/orders/7?access_token=capturer&x=1",
                    List.of("Cookie: session=capturer; theme=dark", "Authorization: Bearer capturer"), ""),
            List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)), null, null, null);

    private HttpRequest run(ManualLane lane) {
        sent.clear();
        lanes.run(FLOW, 0, 0, true, List.of(new ManualLaneRunner.Lane(lane.id(), Map.of(), ManualTestRunner.State.empty(),
                lane.options(ManualRunOptions.defaults()))), ManualLaneRunner.Order.ONE_AFTER_ANOTHER, new AtomicBoolean(), e -> { });
        assertEquals(1, sent.size());
        return sent.getFirst();
    }

    @Test void strippedActorsSendNoCapturedIdentityThenTheirOwnSession() {
        var bob = new ManualLane("b", "Bob", "", "", ManualRunOptions.Mode.FIXED, "bob");
        var kept = run(bob);
        assertEquals("Bearer capturer", kept.headerValue("Authorization"), "off by default: the captured request is kept");

        var stripped = run(bob.withStripIdentity(true));
        assertNull(stripped.headerValue("Authorization"));
        assertEquals("theme=dark", stripped.headerValue("Cookie"), "only identity cookies are removed");
        assertEquals("/orders/7?x=1", stripped.path());
        assertEquals("bob", stripped.headerValue("X-Actor"), "the actor's own session is applied after");

        var anonymous = run(new ManualLane("n", "Nobody", "", "", ManualRunOptions.Mode.NONE, "").withStripIdentity(true));
        assertNull(anonymous.headerValue("Authorization"), "no session at all: still stripped");
    }

    @Test void aBodyTokenThisRunObtainedIsKeptAndACapturedOneIsRemoved() {
        sent.clear();
        var headers = List.of("Content-Type: application/json");
        var flow = new FlowDefinition("flow", "Flow", "", true, List.of(new FlowStep("one", "one", true, "",
                new StoredRequestTemplate("POST", "https", "api.test", 443, "/confirm", headers, "{\"token\":\"{{payToken}}\",\"refresh_token\":\"capturer\"}"),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW)), null, null, null);
        var bob = new ManualLane("b", "Bob", "", "", ManualRunOptions.Mode.FIXED, "bob").withStripIdentity(true);
        lanes.run(flow, 0, 0, true, List.of(new ManualLaneRunner.Lane("b", Map.of("payToken", "tok-9"), ManualTestRunner.State.empty(),
                bob.options(ManualRunOptions.defaults()))), ManualLaneRunner.Order.ONE_AFTER_ANOTHER, new AtomicBoolean(), e -> { });
        assertEquals("{\"token\":\"tok-9\"}", sent.getFirst().bodyToString());
    }

    @Test void storedLanesWithoutTheFlagKeepTheCapturedIdentity() throws Exception {
        var lane = new com.fasterxml.jackson.databind.ObjectMapper().readValue("{\"id\":\"a\",\"name\":\"A\"}", ManualLane.class);
        assertFalse(lane.stripIdentity());
        assertTrue(lane.withStripIdentity(true).options(ManualRunOptions.defaults()).stripIdentity());
    }
}
