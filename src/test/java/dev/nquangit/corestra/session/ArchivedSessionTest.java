package dev.nquangit.corestra.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An archived Auth Profile or Auth Provider takes its Session profile out of use until it is restored. */
class ArchivedSessionTest {
    private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository sessions = new SessionProfileRepository();
    private final AtomicInteger logins = new AtomicInteger();
    private final AuthManager auth;
    private final SessionManager manager;
    private final SessionProfile alice;

    ArchivedSessionTest() {
        access.saveAuthProvider(LinkedSessionAuthTest.provider());
        access.saveAuthProfile(new AuthProfile("alice", "alice", "user", "provider", Map.of("username", "alice"), AuthState.empty(), true));
        auth = new AuthManager(access, (flowId, profile, p, env, purpose, mode) -> {
            logins.incrementAndGet();
            return AuthFlowRunResult.executed(true, "ok", 200, Map.of("accessToken", "t"), "", List.of());
        }, new AuthRuleEvaluator(), clock);
        manager = LinkedSessionAuthTest.manager(sessions, access, auth, clock);
        alice = manager.createLinkedProfile("alice", "alice", true).orElseThrow();
        manager.setPwnFoxColours(() -> Map.of("green", "alice"));
    }

    private void archiveProvider(boolean archived) {
        access.saveAuthProvider(access.authProvider("provider").orElseThrow().withArchived(archived));
    }

    private void archiveProfile(boolean archived) {
        access.saveAuthProfile(access.authProfile("alice").orElseThrow().withArchived(archived));
    }

    private static SessionTrafficContext asAlice() {
        return new SessionTrafficContext("PROXY", true, "GET", "example.com", "/api", List.of("X-Corestra-User: alice"), "");
    }

    private boolean listed() {
        return manager.listedProfiles().stream().anyMatch(p -> p.id().equals(alice.id()));
    }

    @Test
    void aProviderHidesItsProfilesAndRestoreBringsEverySwitchBack() {
        assertEquals(alice.id(), manager.selectProfile(asAlice()).profile().orElseThrow().id());
        archiveProvider(true);

        assertTrue(manager.archived(alice));
        assertFalse(listed());
        assertEquals(1, manager.hiddenByArchive());
        assertTrue(manager.selectProfile(asAlice()).profile().isEmpty(), "never falls back to another identity");
        assertTrue(manager.unmatchedActorProblem(asAlice()).orElse("").contains("archived"));
        assertTrue(sessions.profile(alice.id()).orElseThrow().enabled(), "the stored switch is untouched");
        assertFalse(access.authProfile("alice").orElseThrow().archived(), "only the provider carries the flag");

        archiveProvider(false);
        assertTrue(listed());
        assertEquals(alice.id(), manager.selectProfile(asAlice()).profile().orElseThrow().id());
    }

    @Test
    void aProfileArchivedOnItsOwnStaysArchivedWhenItsProviderIsRestored() {
        archiveProfile(true);
        archiveProvider(true);
        archiveProvider(false);
        assertTrue(manager.archived(alice));
        archiveProfile(false);
        assertFalse(manager.archived(alice));
    }

    @Test
    void aMappedPwnFoxColourStopsWithTheReason() {
        archiveProfile(true);
        SessionManager.PwnFoxChoice choice = manager.pwnFox(new SessionTrafficContext("PROXY", true, "GET", "example.com", "/api",
                List.of("X-PwnFox-Color: green"), ""));
        assertEquals(SessionManager.PwnFoxKind.STOP, choice.kind());
        assertTrue(choice.toString().contains("archived"), choice.toString());
    }

    @Test
    void nothingLogsInWhileArchivedEvenByHand() {
        archiveProvider(true);
        for (SessionAction action : List.of(SessionAction.LOGIN, SessionAction.REFRESH, SessionAction.AUTO)) {
            assertTrue(manager.actionProblems(alice.id()).get(action).contains("archived"), action.name());
        }
        assertThrows(RuntimeException.class, () -> manager.useForLiveTraffic("alice", LiveTrafficScope.BURP_TARGET_SCOPE, List.of()));
        try {
            auth.ensureAuth("alice", "", Map.of(), dev.nquangit.corestra.variable.RenderMode.values()[0]);
        } catch (RuntimeException refused) {
            assertTrue(refused.getMessage().contains("archived"), refused.getMessage());
        }
        assertEquals(0, logins.get());
        assertTrue(manager.authProfilesInUse().isEmpty());
    }

    @Test
    void theFlagIsStoredOnlyWhenSetAndOldDocumentsLoadInUse() throws Exception {
        ObjectMapper json = new ObjectMapper();
        AuthProvider provider = access.authProvider("provider").orElseThrow();
        AuthProfile profile = access.authProfile("alice").orElseThrow();
        assertFalse(json.writeValueAsString(provider).contains("archived"));
        assertFalse(json.writeValueAsString(profile).contains("archived"));
        assertFalse(json.readValue(json.writeValueAsString(profile), AuthProfile.class).archived());
        assertTrue(json.readValue(json.writeValueAsString(provider.withArchived(true)), AuthProvider.class).archived());
        assertEquals(profile.withArchived(true), json.readValue(json.writeValueAsString(profile.withArchived(true)), AuthProfile.class));
    }
}
