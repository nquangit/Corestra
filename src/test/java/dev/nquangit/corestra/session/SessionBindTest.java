package dev.nquangit.corestra.session;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.auth.AuthState;
import dev.nquangit.corestra.access.auth.runtime.AuthFlowRunResult;
import dev.nquangit.corestra.access.auth.runtime.AuthManager;
import dev.nquangit.corestra.access.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.nquangit.corestra.session.LinkedSessionAuthTest.context;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionBindTest {
    private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC);
    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final SessionProfileRepository sessions = new SessionProfileRepository();
    private final List<String> logins = new ArrayList<>();
    private final SessionManager manager;

    SessionBindTest() {
        access.saveAuthProvider(LinkedSessionAuthTest.provider());
        access.saveAuthProfile(actor("admin", "Admin", "admin-token"));
        access.saveAuthProfile(actor("alice", "Alice", "alice-token"));
        access.saveAuthProfile(actor("bob", "Bob", ""));
        AuthManager auth = new AuthManager(access, (flowId, profile, provider, env, purpose, mode) -> {
            logins.add(profile.id());
            return AuthFlowRunResult.executed(true, "ok", 200, Map.of("accessToken", "fresh-" + profile.id()), "", List.of());
        }, new AuthRuleEvaluator(), clock);
        sessions.saveProfile(linked(SessionProfile.GENERAL_ID, "General", "admin", true));
        sessions.saveProfile(linked("s-alice", "Alice", "alice", false));
        sessions.saveProfile(linked("s-bob", "Bob", "bob", false));
        sessions.saveProfile(new SessionProfile("s-legacy", "Legacy", true, false, SessionScope.custom(List.of()),
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        manager = LinkedSessionAuthTest.manager(sessions, access, auth, clock);
    }

    private static AuthProfile actor(String id, String name, String token) {
        AuthState state = token.isEmpty() ? AuthState.empty()
                : new AuthState(Map.of("accessToken", token), Map.of(), Map.of(), 10_000, 500);
        return new AuthProfile(id, name, "USER", "provider", Map.of("username", id), state, true);
    }

    private static SessionProfile linked(String id, String name, String authProfileId, boolean enabled) {
        return new SessionProfile(id, name, enabled, false, SessionScope.custom(List.of()), authProfileId,
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                new SessionState(Map.of(), 500, 10_000, 500), List.of(), List.of());
    }

    private SessionProfile general() {
        return sessions.profile(SessionProfile.GENERAL_ID).orElseThrow();
    }

    private static String authorization(SessionInjectionPlan plan) {
        return plan.rules().stream().filter(r -> r.target() == InjectRule.Target.REQUEST_HEADER)
                .map(InjectRule::staticValue).findFirst().orElse("");
    }

    @Test
    void boundProfileSendsTargetSessionAndUnbindRestoresItsOwn() {
        assertEquals("Bearer admin-token", authorization(manager.prepareInjectionRules(general(), context())));

        manager.bind(SessionProfile.GENERAL_ID, "s-alice");
        SessionInjectionPlan bound = manager.prepareInjectionRules(general(), context());
        assertEquals("s-alice", bound.profileId(), "extraction and re-login follow the plan's profile");
        assertEquals("Bearer alice-token", authorization(bound));
        assertEquals("alice", manager.requestTemplateValues(SessionProfile.GENERAL_ID).get("credentials.username"));
        assertEquals("→ Alice", manager.bindingNote(SessionProfile.GENERAL_ID));
        assertEquals("", manager.bindingNote("s-alice"), "a target carries no note outside its own bind strip");
        assertEquals(List.of(), logins);

        assertTrue(manager.unbind(SessionProfile.GENERAL_ID));
        assertFalse(manager.unbind(SessionProfile.GENERAL_ID));
        assertEquals("Bearer admin-token", authorization(manager.prepareInjectionRules(general(), context())));
        assertEquals("", manager.bindingNote("s-alice"));
        assertEquals("admin-token", access.authProfile("admin").orElseThrow().state().variables().get("accessToken"));
    }

    @Test
    void onDemandLoginRunsForTheTargetOnly() {
        manager.bind(SessionProfile.GENERAL_ID, "s-bob");
        assertEquals("Bearer fresh-bob", authorization(manager.prepareInjectionRules(general(), context())));
        assertEquals(List.of("bob"), logins);
        assertEquals("admin-token", access.authProfile("admin").orElseThrow().state().variables().get("accessToken"));
    }

    @Test
    void disabledTargetIsUsableOnlyWhileAnEnabledProfileIsBoundToIt() {
        assertThrows(SessionBindingException.class, () -> manager.prepareBoundSession("s-alice", context()));
        manager.bind(SessionProfile.GENERAL_ID, "s-alice");
        assertEquals("s-alice", manager.prepareBoundSession(SessionProfile.GENERAL_ID, context()).profileId());
        assertEquals("s-alice", manager.prepareBoundSession("s-alice", context()).profileId(), "a pinned plan keeps working");
        assertEquals("s-alice", manager.prepareExistingSession(SessionProfile.GENERAL_ID, context()).profileId());
        SessionChoice choice = manager.enabledSessionChoices(context()).stream()
                .filter(c -> c.profileId().equals(SessionProfile.GENERAL_ID)).findFirst().orElseThrow();
        assertTrue(choice.label().startsWith("General → Alice — Alice"), choice.label());
        manager.unbind(SessionProfile.GENERAL_ID);
        assertThrows(SessionBindingException.class, () -> manager.prepareBoundSession("s-alice", context()));
    }

    @Test
    void onlyLinkedProfilesOneHopNoCycles() {
        assertTrue(manager.bindProblem(SessionProfile.GENERAL_ID, "s-legacy").isPresent());
        assertTrue(manager.bindProblem("s-legacy", "s-alice").isPresent());
        assertTrue(manager.bindProblem("s-alice", "s-alice").isPresent());
        assertTrue(manager.bindProblem("s-alice", "missing").isPresent());
        manager.bind(SessionProfile.GENERAL_ID, "s-alice");
        assertThrows(IllegalArgumentException.class, () -> manager.bind("s-alice", SessionProfile.GENERAL_ID));
        assertThrows(IllegalArgumentException.class, () -> manager.bind("s-alice", "s-bob"));
        assertThrows(IllegalArgumentException.class, () -> manager.bind("s-bob", SessionProfile.GENERAL_ID));
        manager.bind("s-bob", "s-alice");
        assertEquals("→ Alice", manager.bindingNote("s-bob"));
        manager.bind(SessionProfile.GENERAL_ID, "s-alice"); // rebinding to the same target is a no-op
        assertEquals(Map.of(SessionProfile.GENERAL_ID, "s-alice", "s-bob", "s-alice"), manager.bindings());
    }

    @Test
    void bindsArePrunedWhenTargetIsDeletedOrSourceStopsBeingLinked() {
        List<SessionProfileChangeType> events = new ArrayList<>();
        manager.addProfileChangeListener(e -> events.add(e.type()));
        manager.bind(SessionProfile.GENERAL_ID, "s-alice");
        assertTrue(events.contains(SessionProfileChangeType.BINDING_CHANGED));
        manager.deleteProfile("s-alice");
        assertTrue(manager.bindings().isEmpty());
        assertEquals("", manager.bindingNote(SessionProfile.GENERAL_ID));

        manager.bind("s-bob", SessionProfile.GENERAL_ID);
        manager.saveProfile(sessions.profile("s-bob").orElseThrow().withLinkedAuthProfileId(""));
        assertTrue(manager.bindings().isEmpty());
    }

    @Test
    void disabledBoundSourceIsNotOfferedOrUsedExplicitly() {
        sessions.saveProfile(linked("s-carol", "Carol", "admin", false));
        manager.bind("s-carol", "s-alice");
        assertThrows(SessionBindingException.class, () -> manager.prepareBoundSession("s-carol", context()));
        assertThrows(RuntimeException.class, () -> manager.prepareExistingSession("s-carol", context()));
        assertTrue(manager.existingSessionChoices(context()).stream().noneMatch(c -> c.profileId().equals("s-carol")));
    }

    @Test
    void bindMadeInvalidByDirectRepositoryWriteIsDroppedNotFollowed() {
        manager.bind(SessionProfile.GENERAL_ID, "s-alice");
        // Project import writes the repository without SessionManager.
        sessions.saveProfile(sessions.profile("s-alice").orElseThrow().withLinkedAuthProfileId(""));
        assertEquals(SessionProfile.GENERAL_ID, manager.prepareInjectionRules(general(), context()).profileId());
        assertTrue(manager.bindings().isEmpty());
    }

    @Test
    void idleLinkedSlotDoesNothingUntilBoundAndIsNeverATarget() {
        sessions.saveProfile(new SessionProfile(SessionProfile.GENERAL_ID, "General", true, true,
                SessionScope.custom(List.of()), SessionAuthSource.LINKED, "", SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        assertTrue(general().idleLinked());
        SessionInjectionPlan idle = manager.prepareInjectionRules(general(), context());
        assertTrue(idle.rules().isEmpty());
        assertEquals(List.of(), logins);
        assertEquals("General (no user)", general().displayName());
        assertTrue(manager.bindProblem("s-alice", SessionProfile.GENERAL_ID).isPresent(), "an idle slot has no session");

        manager.bind(SessionProfile.GENERAL_ID, "s-alice");
        assertEquals("Bearer alice-token", authorization(manager.prepareInjectionRules(general(), context())));
        manager.unbind(SessionProfile.GENERAL_ID);
        assertTrue(manager.prepareInjectionRules(general(), context()).rules().isEmpty());
    }

    @Test
    void idleSlotWithALeftoverStandaloneFlowNeverLogsIn() {
        sessions.saveProfile(new SessionProfile("slot", "Slot", true, false, SessionScope.custom(List.of()),
                SessionAuthSource.LINKED, "", new SessionAuthConfig("login-flow", 60, List.of()), new SessionSchedulerConfig(true, 60, true),
                SessionState.empty(), List.of(), List.of()));
        SessionProfile slot = sessions.profile("slot").orElseThrow();
        assertFalse(manager.hasAuthentication(slot));
        assertFalse(manager.forceAuthenticateWithResult("slot").succeeded());
        assertTrue(manager.prepareInjectionRules(slot, context()).rules().isEmpty());
        var refused = assertThrows(SessionBindingException.class, () -> manager.prepareBoundSession("slot", context()));
        assertTrue(refused.getMessage().contains("no user"), refused.getMessage());
        assertEquals(List.of(), logins);
    }

    @Test
    void moveProfileReordersPriorityAndKeepsGeneralFirst() {
        sessions.saveProfile(sessions.profile("s-alice").orElseThrow().withEnabled(true));
        sessions.saveProfile(sessions.profile("s-bob").orElseThrow().withEnabled(true));
        assertEquals("s-alice", manager.selectProfile(context()).profile().orElseThrow().id());
        manager.moveProfile("s-bob", 1);
        assertEquals(List.of(SessionProfile.GENERAL_ID, "s-bob", "s-alice", "s-legacy"),
                manager.profiles().stream().map(SessionProfile::id).toList());
        assertEquals("s-bob", manager.selectProfile(context()).profile().orElseThrow().id());
        manager.moveProfile("s-bob", 0);
        assertEquals("s-bob", manager.profiles().get(1).id(), "nothing moves above General");
        manager.moveProfile(SessionProfile.GENERAL_ID, 3);
        assertEquals(SessionProfile.GENERAL_ID, manager.profiles().getFirst().id());
        manager.moveProfile("s-bob", 99);
        assertEquals("s-bob", manager.profiles().getLast().id());
    }

    @Test
    void linkedProfilesNeverKeepLocalRules() {
        SessionInjectionRule header = new SessionInjectionRule("h", true, InjectRule.Target.REQUEST_HEADER, "X-Tenant",
                "t1", InjectRule.WriteStrategy.OVERWRITE, List.of(), List.of());
        SessionExtractionRule extract = new SessionExtractionRule("e", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.HEADER, "X-Token", "accessToken", List.of());
        SessionProfile standalone = new SessionProfile("p", "P", true, false, SessionScope.custom(List.of()), "",
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(),
                List.of(header), List.of(extract));
        assertEquals(1, standalone.injectionRules().size());
        SessionProfile linked = standalone.withLinkedAuthProfileId("alice");
        assertTrue(linked.injectionRules().isEmpty());
        assertTrue(linked.extractionRules().isEmpty());
    }
}
