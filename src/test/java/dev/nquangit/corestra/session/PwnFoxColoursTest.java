package dev.nquangit.corestra.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PwnFoxColoursTest {
    private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository sessions = new SessionProfileRepository();
    private final SessionManager manager;

    PwnFoxColoursTest() {
        access.saveAuthProvider(LinkedSessionAuthTest.provider());
        access.saveAuthProfile(new AuthProfile("admin", "admin", "ADMIN", "provider", Map.of(), AuthState.empty(), true));
        AuthManager auth = new AuthManager(access, (flowId, profile, p, env, purpose, mode) -> null, new AuthRuleEvaluator(), clock);
        manager = LinkedSessionAuthTest.manager(sessions, access, auth, clock);
        // A Session profile already named "admin" takes the name: the linked one becomes "admin (2)".
        sessions.saveProfile(new SessionProfile("other", "admin", true, false, SessionScope.custom(List.of(new SessionScopeCriterion(
                SessionCriterionType.HOST, "", "^nowhere$"))), "", SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                SessionState.empty(), List.of(), List.of()));
        manager.setPwnFoxColours(() -> Map.of("green", "admin"));
    }

    private static SessionTrafficContext request(String host, boolean inBurpScope, String... headers) {
        return new SessionTrafficContext("PROXY", inBurpScope, "GET", host, "/api", List.of(headers), "", "https", 443);
    }

    private SessionProfile linked() {
        SessionProfile created = manager.createLinkedProfile("admin", "admin", true).orElseThrow();
        assertEquals("admin (2)", created.name());
        return created;
    }

    @Test
    void mappedColourSelectsTheLinkedSessionProfileByIdWhateverItsName() {
        SessionProfile linked = linked();
        SessionManager.PwnFoxChoice choice = manager.pwnFox(request("app.example", true, "Host: app.example", "X-PwnFox-Color: Green"));
        assertEquals(SessionManager.PwnFoxKind.USE, choice.kind());
        assertEquals(linked.id(), choice.profile().id());
        assertEquals("green", choice.colour());
        assertEquals(List.of("Host: app.example"), choice.context().headers());
    }

    @Test
    void colourOutsideBurpScopeAndTheProfilesOwnHostsIsNeverMapped() {
        linked(); // header-scoped by default: no host of its own
        SessionManager.PwnFoxChoice thirdParty = manager.pwnFox(request("cdn.thirdparty", false, "X-PwnFox-Color: green"));
        assertEquals(SessionManager.PwnFoxKind.OUT_OF_SCOPE, thirdParty.kind());
        assertEquals(List.of(), thirdParty.context().headers());
        assertEquals(List.of("cdn.thirdparty"), manager.pwnFoxSkippedHosts("green"), "the dialog names the hosts that got no session");

        SessionProfile hostScoped = manager.useForLiveTraffic("admin", LiveTrafficScope.LOGIN_FLOW_HOSTS, List.of("app.example"));
        SessionManager.PwnFoxChoice ownHost = manager.pwnFox(request("app.example", false, "X-PwnFox-Color: green"));
        assertEquals(SessionManager.PwnFoxKind.USE, ownHost.kind());
        assertEquals(hostScoped.id(), ownHost.profile().id());
    }

    @Test
    void disabledOrMissingSessionStopsTheRequestAndAnExplicitActorHeaderWins() {
        assertEquals(SessionManager.PwnFoxKind.STOP, manager.pwnFox(request("a", true, "X-PwnFox-Color: green")).kind());
        SessionProfile linked = linked();
        manager.saveProfile(linked.withEnabled(false));
        SessionManager.PwnFoxChoice off = manager.pwnFox(request("a", true, "X-PwnFox-Color: green"));
        assertEquals(SessionManager.PwnFoxKind.STOP, off.kind());
        assertTrue(off.problem().contains("is off"), off.problem());

        SessionManager.PwnFoxChoice explicit = manager.pwnFox(request("a", true, "X-PwnFox-Color: green", "X-Corestra-User: Bob"));
        assertEquals(SessionManager.PwnFoxKind.NONE, explicit.kind());
        assertEquals(List.of("X-Corestra-User: Bob"), explicit.context().headers());
        assertNull(explicit.profile());
    }

    @Test
    void unmappedColourOnlyLosesTheHeaderAndNoColourKeepsTheContext() {
        SessionManager.PwnFoxChoice red = manager.pwnFox(request("a", true, "Host: a", "x-pwnfox-color: red"));
        assertEquals(SessionManager.PwnFoxKind.NONE, red.kind());
        assertEquals(List.of("Host: a"), red.context().headers());
        SessionTrafficContext plain = request("a", true, "Host: a");
        assertSame(plain, manager.pwnFox(plain).context());
    }

    @Test
    void coloursRoundTripInTheSelectionSettingsAndOldJsonHasNone() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        SessionSelectionConfig config = SessionSelectionConfig.disabled().withPwnFoxColours(Map.of("Blue", "alice", "red", ""));
        assertEquals(Map.of("blue", "alice"), config.pwnFoxColours());
        assertEquals(config, mapper.readValue(mapper.writeValueAsString(config), SessionSelectionConfig.class));
        assertEquals(Map.of(), mapper.readValue("{\"enabled\":false,\"toolTypes\":[\"REPEATER\"],\"timeoutSeconds\":300,"
                + "\"stripHeader\":\"X-User-Selection\"}", SessionSelectionConfig.class).pwnFoxColours());
    }
}
