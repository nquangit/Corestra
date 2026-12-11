package dev.nquangit.corestra.session;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStep.StepErrorStrategy;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.transform.JwtExpiry;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionManagerTest {

    @AfterEach
    void resetJwtExpiry() {
        JwtExpiry.reset();
    }

    @Test
    void selectsMultiHostProfileOnlyWithTheRequiredPortProtocolAndUserHeader() {
        var rules = List.of(
                new SessionScopeRule("API", List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "^api\\.example$"))),
                new SessionScopeRule("Admin", List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "", "^admin\\.example$"))));
        var scope = new SessionScope(SessionScopeMode.CUSTOM, List.of(
                new SessionScopeCriterion(SessionCriterionType.PORT, "", "^8443$"),
                new SessionScopeCriterion(SessionCriterionType.PROTOCOL, "", "^https$"),
                new SessionScopeCriterion(SessionCriterionType.HEADER, "X-User", "^Alice$")), rules);
        var manager = managerWithProfiles(List.of(profile("alice", "Alice", scope)));
        for (String host : List.of("api.example", "admin.example")) {
            var context = new SessionTrafficContext("PROXY", false, "GET", host, "/", List.of("X-User: Alice"), "", "https", 8443);
            assertEquals("alice", manager.selectProfile(context).profile().orElseThrow().id());
            assertTrue(manager.selectProfile(new SessionTrafficContext("PROXY", false, "GET", host, "/",
                    List.of("X-User: Bob"), "", "https", 8443)).profile().isEmpty());
            assertTrue(manager.selectProfile(new SessionTrafficContext("PROXY", false, "GET", host, "/",
                    List.of("X-User: Alice"), "", "https", 443)).profile().isEmpty());
        }
    }

    @Test
    void noMatchingProfileFallsBackToGeneralWhenEnabledAndInScope() {
        SessionManager manager = managerWithProfiles(List.of(
                profile("owner", "Owner", SessionScope.custom(List.of(
                        new SessionScopeCriterion(SessionCriterionType.HOST, "", "owner\\.example"))))));

        SessionProfileSelection selection = manager.selectProfile(context("PROXY", true, "api.example"));

        assertEquals(SessionProfile.GENERAL_ID, selection.profile().orElseThrow().id());
    }

    @Test
    void multipleMatchingProfilesUseFirstAndWarn() {
        SessionManager manager = managerWithProfiles(List.of(
                profile("a", "A", SessionScope.custom(List.of(
                        new SessionScopeCriterion(SessionCriterionType.HOST, "", "api\\.example")))),
                profile("b", "B", SessionScope.custom(List.of(
                        new SessionScopeCriterion(SessionCriterionType.HOST, "", "api\\.example"))))));

        SessionProfileSelection selection = manager.selectProfile(context("PROXY", true, "api.example"));

        assertEquals("a", selection.profile().orElseThrow().id());
        assertEquals(1, selection.warnings().size());
    }

    @Test
    void extractionUpdatesGlobalStateAndInjectionUsesLatestValueAcrossTools() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile general = SessionProfile.general().withConfig(
                "General",
                SessionScope.custom(List.of()),
                SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(),
                List.of(new SessionInjectionRule(
                        "inject-1",
                        true,
                        InjectRule.Target.REQUEST_HEADER,
                        "Authorization",
                        "Bearer {{session.accessToken}}",
                        InjectRule.WriteStrategy.OVERWRITE,
                        List.of("REPEATER"))),
                List.of(new SessionExtractionRule(
                        "extract-1",
                        true,
                        ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER,
                        "X-Token",
                        "accessToken",
                        List.of("PROXY"))));
        repository.saveProfile(general);
        SessionManager manager = manager(repository);

        manager.applyExtractionRules(
                general,
                context("PROXY", true, "api.example"),
                requestSnapshot(),
                responseSnapshot("old-token"));
        SessionProfile updated = repository.profile(SessionProfile.GENERAL_ID).orElseThrow();
        assertEquals("old-token", updated.state().values().get("accessToken"));

        manager.applyExtractionRules(
                updated,
                context("PROXY", true, "api.example"),
                requestSnapshot(),
                responseSnapshot("new-token"));
        updated = repository.profile(SessionProfile.GENERAL_ID).orElseThrow();
        assertEquals("new-token", updated.state().values().get("accessToken"));

        manager.applyExtractionRules(
                updated,
                context("PROXY", true, "api.example"),
                requestSnapshot(),
                new HttpMessageSnapshot("HTTP/1.1 200", List.of(), ""));
        updated = repository.profile(SessionProfile.GENERAL_ID).orElseThrow();
        assertEquals("new-token", updated.state().values().get("accessToken"));

        List<InjectRule> repeaterRules = manager.renderedInjectionRules(updated, "REPEATER");
        assertEquals(1, repeaterRules.size());
        assertEquals("Bearer new-token", repeaterRules.getFirst().staticValue());
        assertTrue(manager.renderedInjectionRules(updated, "PROXY").isEmpty());
    }

    @Test
    void extractionStateChangesEmitEventsButEmptyResultsDoNot() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile general = generalWithHeaderExtraction();
        repository.saveProfile(general);
        SessionManager manager = manager(repository);
        ArrayList<SessionProfileChangeEvent> events = new ArrayList<>();
        manager.addProfileChangeListener(events::add);

        SessionProfile updated = manager.applyExtractionRules(
                general,
                context("PROXY", true, "api.example"),
                requestSnapshot(),
                responseSnapshot("old-token"));
        updated = manager.applyExtractionRules(
                updated,
                context("PROXY", true, "api.example"),
                requestSnapshot(),
                responseSnapshot("new-token"));
        manager.applyExtractionRules(
                updated,
                context("PROXY", true, "api.example"),
                requestSnapshot(),
                new HttpMessageSnapshot("HTTP/1.1 200", List.of(), ""));

        assertEquals(2, events.size());
        assertEquals(SessionProfile.GENERAL_ID, events.get(0).profileId());
        assertEquals(SessionProfileChangeType.STATE_UPDATED, events.get(0).type());
        assertEquals(SessionProfileChangeType.STATE_UPDATED, events.get(1).type());
        assertEquals("new-token", repository.profile(SessionProfile.GENERAL_ID).orElseThrow()
                .state().values().get("accessToken"));
    }

    @Test
    void clearStateEmitsStateClearedEvent() {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(SessionProfile.general().withState(
                new SessionState(Map.of("accessToken", "token"), 0L, 0L, 1000L)));
        SessionManager manager = manager(repository);
        ArrayList<SessionProfileChangeEvent> events = new ArrayList<>();
        manager.addProfileChangeListener(events::add);

        manager.clearState(SessionProfile.GENERAL_ID);

        assertEquals(1, events.size());
        assertEquals(SessionProfile.GENERAL_ID, events.getFirst().profileId());
        assertEquals(SessionProfileChangeType.STATE_CLEARED, events.getFirst().type());
        assertTrue(repository.profile(SessionProfile.GENERAL_ID).orElseThrow().state().values().isEmpty());
    }

    @Test
    void duplicateProfileInsertsDisabledStatelessCopyRightAfterSource() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile custom = profile("custom", "Custom", SessionScope.custom(List.of()))
                .withState(new SessionState(Map.of("token", "secret"), 1L, 9_000L, 1L));
        repository.saveProfile(custom);
        repository.saveProfile(profile("other", "Other", SessionScope.custom(List.of())));
        SessionManager manager = manager(repository);
        ArrayList<SessionProfileChangeEvent> events = new ArrayList<>();
        manager.addProfileChangeListener(events::add);

        SessionProfile copy = manager.duplicateProfile("custom");
        SessionProfile second = manager.duplicateProfile("custom");
        SessionProfile generalCopy = manager.duplicateProfile(SessionProfile.GENERAL_ID);

        assertEquals("Custom (copy)", copy.name());
        assertEquals("Custom (copy 2)", second.name());
        assertNotEquals(copy.id(), second.id());
        assertEquals(new SessionProfile(copy.id(), "Custom (copy)", false, false, custom.scope(),
                custom.linkedAuthProfileId(), custom.authConfig(), custom.scheduler(), SessionState.empty(),
                custom.injectionRules(), custom.extractionRules()), copy);
        assertFalse(generalCopy.systemProfile());
        assertEquals(List.of(SessionProfile.GENERAL_ID, generalCopy.id(), "custom", second.id(), copy.id(), "other"),
                manager.profiles().stream().map(SessionProfile::id).toList());
        assertEquals(SessionProfileChangeType.PROFILE_SAVED, events.getFirst().type());
        assertEquals(custom, repository.profile("custom").orElseThrow());
    }

    @Test
    void createLinkedProfileAddsOneDisabledHeaderScopedProfilePerAuthProfile() {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("taken", "Alice", SessionScope.custom(List.of())).withEnabled(false));
        SessionManager manager = manager(repository);
        ArrayList<SessionProfileChangeEvent> events = new ArrayList<>();
        manager.addProfileChangeListener(events::add);

        SessionProfile created = manager.createLinkedProfile("auth-1", "Alice").orElseThrow();

        assertEquals("Alice (2)", created.name());
        assertFalse(created.enabled());
        assertEquals("auth-1", created.linkedAuthProfileId());
        assertEquals(SessionScope.custom(List.of(new SessionScopeCriterion(
                SessionCriterionType.HEADER, "X-Corestra-User", "^Alice \\(2\\)$"))), created.scope());
        assertTrue(created.injectionRules().isEmpty() && created.extractionRules().isEmpty());
        assertEquals(SessionProfileChangeType.PROFILE_SAVED, events.getFirst().type());
        assertTrue(manager.createLinkedProfile("auth-1", "Alice renamed").isEmpty());
        assertEquals(3, manager.profiles().size());

        SessionProfile enabled = manager.saveProfile(created.withEnabled(true));
        SessionTrafficContext alice = new SessionTrafficContext("PROXY", true, "GET", "h", "/", List.of("X-Corestra-User: Alice (2)"), "");
        SessionTrafficContext other = new SessionTrafficContext("PROXY", true, "GET", "h", "/", List.of("X-Corestra-User: Alice"), "");
        assertEquals(enabled.id(), manager.selectProfile(alice).profile().orElseThrow().id());
        assertTrue(manager.selectProfile(other).profile().map(p -> !p.id().equals(enabled.id())).orElse(true));
    }

    @Test
    void renameLinkedProfileFollowsTheAuthProfileWhileNameAndRuleAreGenerated() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionManager manager = manager(repository);
        SessionProfile alice = manager.createLinkedProfile("auth-1", "Alice").orElseThrow();

        assertTrue(manager.renameLinkedProfile("auth-1", "Alice", "Alice Admin"));
        SessionProfile renamed = repository.profile(alice.id()).orElseThrow();
        assertEquals("Alice Admin", renamed.name());
        assertEquals(List.of(new SessionScopeCriterion(SessionCriterionType.HEADER, "X-Corestra-User", "^Alice Admin$")),
                renamed.scope().criteria());

        // User-edited name and rule stay as they are.
        SessionScope custom = SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HEADER, "X-Corestra-User", "^admin$")));
        manager.saveProfile(renamed.withConfig("My session", custom, renamed.authConfig(), renamed.scheduler(), List.of(), List.of()));
        assertFalse(manager.renameLinkedProfile("auth-1", "Alice Admin", "Root"));
        assertEquals("My session", repository.profile(alice.id()).orElseThrow().name());
        assertEquals(custom, repository.profile(alice.id()).orElseThrow().scope());
        assertFalse(manager.renameLinkedProfile("auth-404", "x", "y"));
    }

    @Test
    void anAuthProfileCanBackOnlyOneSessionProfile() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionManager manager = manager(repository);
        SessionProfile alice = manager.createLinkedProfile("auth-1", "Alice").orElseThrow();
        SessionProfile other = profile("other", "Other", SessionScope.custom(List.of()));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> manager.saveProfile(other.withLinkedAuthProfileId("auth-1")));
        assertTrue(error.getMessage().contains("Alice"));
        manager.saveProfile(alice.withEnabled(true)); // re-saving the owner is fine

        SessionProfile copy = manager.duplicateProfile(alice.id());
        assertEquals("", copy.linkedAuthProfileId());
    }

    @Test
    void deleteLinkedProfilesRemovesOnlyProfilesLinkedToTheAuthProfile() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionManager manager = manager(repository);
        SessionProfile alice = manager.createLinkedProfile("auth-1", "Alice").orElseThrow();
        SessionProfile bob = manager.createLinkedProfile("auth-2", "Bob").orElseThrow();
        ArrayList<SessionProfileChangeEvent> events = new ArrayList<>();
        manager.addProfileChangeListener(events::add);

        assertEquals(1, manager.deleteLinkedProfiles(" auth-1 "));

        assertTrue(manager.profiles().stream().noneMatch(p -> p.id().equals(alice.id())));
        assertTrue(manager.profiles().stream().anyMatch(p -> p.id().equals(bob.id())));
        assertEquals(SessionProfileChangeType.PROFILE_DELETED, events.getFirst().type());
        assertEquals(0, manager.deleteLinkedProfiles("auth-1"));
        assertEquals(0, manager.deleteLinkedProfiles(""));
    }

    @Test
    void actorHeaderPatternEscapesRegexMetacharactersAsReversibleLiterals() {
        String name = "a.b (x)+[y]{z}|q?*^$\\ c";
        String pattern = SessionManager.actorHeaderPattern(name);

        assertEquals("^a\\.b \\(x\\)\\+\\[y\\]\\{z\\}\\|q\\?\\*\\^\\$\\\\ c$", pattern);
        assertTrue(java.util.regex.Pattern.compile(pattern).matcher(name).find());
        assertFalse(java.util.regex.Pattern.compile(pattern).matcher("aXb (x)+[y]{z}|q?*^$\\ c").find());
        assertEquals(name, pattern.substring(1, pattern.length() - 1).replaceAll("\\\\(.)", "$1"));
    }

    @Test
    void actorHeaderValueFoldsVietnameseToAsciiSoBurpCanSendIt() {
        assertEquals("Quan tri vien Do", SessionManager.actorHeaderValue(" Quản trị viên Đỗ "));
        assertEquals("a-b", SessionManager.actorHeaderValue("a中b"));
    }

    @Test
    void clearAllProfilesRestoresOnlyFreshGeneralProfile() {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(profile("custom", "Custom", SessionScope.custom(List.of()))
                .withState(new SessionState(Map.of("token", "secret"), 1L, 9_000L, 1L)));
        SessionManager manager = manager(repository);

        manager.clearAllProfiles();

        assertEquals(1, manager.profiles().size());
        assertEquals(SessionProfile.GENERAL_ID, manager.profiles().getFirst().id());
        assertTrue(manager.profiles().getFirst().state().values().isEmpty());
    }

    @Test
    void listenerFailuresDoNotPreventStatePersistence() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile general = generalWithHeaderExtraction();
        repository.saveProfile(general);
        SessionManager manager = manager(repository);
        manager.addProfileChangeListener(event -> {
            throw new IllegalStateException("boom");
        });

        manager.applyExtractionRules(
                general,
                context("PROXY", true, "api.example"),
                requestSnapshot(),
                responseSnapshot("token-after-listener-error"));

        assertEquals("token-after-listener-error", repository.profile(SessionProfile.GENERAL_ID).orElseThrow()
                .state().values().get("accessToken"));
    }

    @Test
    void runAuthFlow_setsSessionGuardDuringFlowExecution() {
        // Capturing HttpClient that records whether SessionGuard is active at send time
        AtomicBoolean guardActiveAtSend = new AtomicBoolean(false);
        HttpClient capturingClient = request -> {
            guardActiveAtSend.set(SessionGuard.isActive());
            return noopResponse();
        };

        // TestFlowEngineFactory creates an engine with an overridden StepExecutor that
        // bypasses the Montoya HttpRequest factory (which needs a real Burp runtime)
        FlowEngine flowEngine = TestFlowEngineFactory.withHttpClient(capturingClient);

        // Create a profile with an auth flow configured
        String authFlowId = "auth-flow-1";
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile profile = new SessionProfile(
                "profile-1",
                "Test Profile",
                true,
                false,
                SessionScope.custom(List.of()),
                new SessionAuthConfig(authFlowId, 3600L, List.of()),
                SessionSchedulerConfig.disabled(),
                SessionState.empty(),
                List.of(),
                List.of());
        repository.saveProfile(profile);

        // Create a flow with one enabled step so the engine actually calls the HTTP client
        StoredRequestTemplate template = new StoredRequestTemplate(
                "GET", "http", "example.com", 80, "/auth", List.of("Host: example.com"), "");
        FlowStep step = new FlowStep(
                "step-1", "Auth Step", true, "", template,
                List.of(), List.of(), List.of(), StepErrorStrategy.FAIL_FLOW);
        FlowDefinition authFlow = new FlowDefinition(
                authFlowId, "Auth Flow", "", true, List.of(step), null, null, null);

        ExtractionService extractionService = new ExtractionService();
        SessionManager manager = new SessionManager(
                repository,
                () -> List.of(authFlow),
                flowEngine,
                extractionService,
                Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));

        // Guard must be inactive before the auth flow runs
        assertFalse(SessionGuard.isActive(), "guard must be inactive before forceAuthenticate");

        manager.forceAuthenticate("profile-1");

        // Guard must have been active when the flow engine sent the HTTP request
        assertTrue(guardActiveAtSend.get(), "SessionGuard.isActive() must be true during flow execution");

        // Guard must be inactive after forceAuthenticate returns
        assertFalse(SessionGuard.isActive(), "guard must be inactive after forceAuthenticate");
    }

    @Test
    void standaloneAuthUsesJwtExpiryWhenTtlIsUnlimited() {
        JwtExpiry.setEnabled(true);
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionManager manager = standaloneAuthManager(repository, 0L, jwt("{\"exp\":121}"));

        manager.forceAuthenticate("standalone");

        assertEquals(97_000L, repository.profile("standalone").orElseThrow()
                .state().expiresAtEpochMillis());
    }

    @Test
    void standaloneAuthKeepsShorterConfiguredTtl() {
        JwtExpiry.setEnabled(true);
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionManager manager = standaloneAuthManager(repository, 30L, jwt("{\"exp\":121}"));

        manager.forceAuthenticate("standalone");

        assertEquals(31_000L, repository.profile("standalone").orElseThrow()
                .state().expiresAtEpochMillis());
    }

    @Test
    void standaloneAuthKeepsUnlimitedExpiryWhenJwtPlanningIsDisabled() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionManager manager = standaloneAuthManager(repository, 0L, jwt("{\"exp\":121}"));

        manager.forceAuthenticate("standalone");

        assertEquals(0L, repository.profile("standalone").orElseThrow()
                .state().expiresAtEpochMillis());
    }

    @Test
    void staleResponseMergesIntoLatestStateWithoutUndoingProfileEdits() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile stale = generalWithHeaderExtraction();
        repository.saveProfile(stale);
        SessionManager manager = manager(repository);
        SessionProfile latest = stale.withEnabled(false).withState(
                new SessionState(Map.of("refreshToken", "new-refresh"), 900L, 9000L, 900L));
        repository.saveProfile(latest);

        manager.applyExtractionRules(stale, context("PROXY", true, "api.example"),
                requestSnapshot(), responseSnapshot("new-access"));

        SessionProfile saved = repository.profile(stale.id()).orElseThrow();
        assertFalse(saved.enabled());
        assertEquals("new-refresh", saved.state().values().get("refreshToken"));
        assertEquals("new-access", saved.state().values().get("accessToken"));
        assertEquals(900L, saved.state().lastAuthenticatedAtEpochMillis());
        assertEquals(9000L, saved.state().expiresAtEpochMillis());
    }

    @Test
    void lateResponseDoesNotRecreateDeletedProfile() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionProfile base = generalWithHeaderExtraction();
        SessionProfile profile = new SessionProfile("custom", "Custom", true, false,
                base.scope(), base.authConfig(), base.scheduler(), base.state(),
                base.injectionRules(), base.extractionRules());
        repository.saveProfile(profile);
        SessionManager manager = manager(repository);
        repository.deleteProfile(profile.id());

        manager.applyExtractionRules(profile, context("PROXY", true, "api.example"),
                requestSnapshot(), responseSnapshot("late-token"));

        assertTrue(repository.profile(profile.id()).isEmpty());
    }

    @Test
    void responseFromPreviousAuthenticationGenerationCannotOverwriteFreshState() {
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionState oldState = new SessionState(
                Map.of("accessToken", "old-token"), 900L, 9_000L, 900L);
        SessionProfile profile = SessionProfile.general().withConfig(
                "General",
                SessionScope.custom(List.of()),
                new SessionAuthConfig("login", 180L, List.of()),
                SessionSchedulerConfig.disabled(),
                List.of(new SessionInjectionRule(
                        "inject-token", true, InjectRule.Target.REQUEST_HEADER,
                        "Authorization", "Bearer {{session.accessToken}}",
                        InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY"))),
                List.of(new SessionExtractionRule(
                        "extract-token", true, ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER, "X-Token", "accessToken",
                        List.of("PROXY")))).withState(oldState);
        repository.saveProfile(profile);

        FlowStep loginStep = new FlowStep(
                "login-step", "Login", true, "",
                new StoredRequestTemplate("POST", "https", "example.com", 443,
                        "/login", List.of("Host: example.com"), "deviceid=fixed"),
                List.of(), List.of(), List.of(), StepErrorStrategy.FAIL_FLOW);
        FlowDefinition login = new FlowDefinition(
                "login", "Login", "", true, List.of(loginStep), null, null, null);
        ExtractionService extractionService = new ExtractionService();
        SessionManager manager = new SessionManager(
                repository,
                () -> List.of(login),
                TestFlowEngineFactory.withHttpClient(request -> noopResponse()),
                extractionService,
                Clock.fixed(Instant.ofEpochMilli(1_000L), ZoneOffset.UTC));

        SessionInjectionPlan oldPlan = manager.prepareInjectionRules(
                repository.profile(SessionProfile.GENERAL_ID).orElseThrow(),
                context("PROXY", true, "api.example"));
        assertEquals(0L, oldPlan.authenticationGeneration());

        manager.forceAuthenticate(SessionProfile.GENERAL_ID);
        manager.applyExtractionRulesIfCurrent(
                oldPlan.profileId(), oldPlan.authenticationGeneration(),
                context("PROXY", true, "api.example"),
                requestSnapshot(), responseSnapshot("stale-token"));

        assertEquals("old-token", repository.profile(SessionProfile.GENERAL_ID).orElseThrow()
                .state().values().get("accessToken"));
    }

    private static SessionManager managerWithProfiles(List<SessionProfile> profiles) {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfiles(profiles);
        return manager(repository);
    }

    private static SessionManager manager(SessionProfileRepository repository) {
        ExtractionService extractionService = new ExtractionService();
        InjectionService injectionService = new InjectionService();
        FlowEngine flowEngine = new FlowEngine(extractionService, injectionService, new NoopHttpClient());
        return new SessionManager(
                repository,
                List::of,
                flowEngine,
                extractionService,
                Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));
    }

    @Test
    void standaloneAuthIgnoresJwtThatNoInjectionRuleUses() {
        JwtExpiry.setEnabled(true);
        SessionProfileRepository repository = new SessionProfileRepository();
        SessionManager manager = standaloneAuthManager(repository, 0L, jwt("{\"exp\":121}"), "csrf");

        manager.forceAuthenticate("standalone");

        assertEquals(0L, repository.profile("standalone").orElseThrow()
                .state().expiresAtEpochMillis());
    }

    private static SessionManager standaloneAuthManager(
            SessionProfileRepository repository, long ttlSeconds, String token) {
        return standaloneAuthManager(repository, ttlSeconds, token, "accessToken");
    }

    private static SessionManager standaloneAuthManager(
            SessionProfileRepository repository, long ttlSeconds, String token, String injectedKey) {
        String flowId = "auth-flow";
        repository.saveProfile(new SessionProfile(
                "standalone", "Standalone", true, false, SessionScope.custom(List.of()),
                new SessionAuthConfig(flowId, ttlSeconds, List.of()), SessionSchedulerConfig.disabled(),
                SessionState.empty(), List.of(new SessionInjectionRule("inject-1", true,
                        InjectRule.Target.REQUEST_HEADER, "Authorization", "Bearer {{session." + injectedKey + "}}",
                        InjectRule.WriteStrategy.OVERWRITE, List.of("REPEATER"))), List.of()));
        ExtractRule extractToken = new ExtractRule(
                "token", "Token", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH, "accessToken", "session.accessToken", List.of());
        FlowStep step = new FlowStep(
                "login", "Login", true, "",
                new StoredRequestTemplate("POST", "https", "example.com", 443,
                        "/login", List.of("Host: example.com"), ""),
                List.of(extractToken), List.of(), List.of(), StepErrorStrategy.FAIL_FLOW);
        FlowDefinition flow = new FlowDefinition(
                flowId, "Auth", "", true, List.of(step), null, null, null);
        ExtractionService extractionService = new ExtractionService();
        FlowEngine flowEngine = TestFlowEngineFactory.withHttpClient(request ->
                ManualTestMessages.response("{\"accessToken\":\"" + token + "\"}"));
        return new SessionManager(
                repository, () -> List.of(flow), flowEngine, extractionService,
                Clock.fixed(Instant.ofEpochMilli(1_000L), ZoneOffset.UTC));
    }

    private static String jwt(String payload) {
        return encode("{\"alg\":\"HS256\",\"typ\":\"JWT\"}") + "." + encode(payload) + ".sig";
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static SessionProfile profile(String id, String name, SessionScope scope) {
        return new SessionProfile(
                id,
                name,
                true,
                false,
                scope,
                SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(),
                SessionState.empty(),
                List.of(),
                List.of());
    }

    private static SessionProfile generalWithHeaderExtraction() {
        return SessionProfile.general().withConfig(
                "General",
                SessionScope.custom(List.of()),
                SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(),
                List.of(),
                List.of(new SessionExtractionRule(
                        "extract-1",
                        true,
                        ExtractRule.SourceSide.RESPONSE,
                        ExtractRule.ExtractorType.HEADER,
                        "X-Token",
                        "accessToken",
                        List.of("PROXY"))));
    }

    private static SessionTrafficContext context(String tool, boolean inScope, String host) {
        return new SessionTrafficContext(tool, inScope, "GET", host, "/api", List.of(), "");
    }

    private static HttpMessageSnapshot requestSnapshot() {
        return new HttpMessageSnapshot("GET /api HTTP/1.1", List.of("Host: api.example"), "");
    }

    private static HttpMessageSnapshot responseSnapshot(String token) {
        return new HttpMessageSnapshot("HTTP/1.1 200", List.of("X-Token: " + token), "");
    }

    private static HttpResponse noopResponse() {
        return (HttpResponse) Proxy.newProxyInstance(
                HttpResponse.class.getClassLoader(),
                new Class<?>[]{HttpResponse.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> (short) 200;
                    case "reasonPhrase" -> "OK";
                    case "httpVersion" -> "HTTP/1.1";
                    case "headers" -> List.of();
                    case "bodyToString" -> "";
                    case "toString" -> "NoopResponse";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class NoopHttpClient implements HttpClient {
        @Override
        public HttpResponse send(HttpRequest request) {
            return (HttpResponse) Proxy.newProxyInstance(
                    HttpResponse.class.getClassLoader(),
                    new Class<?>[]{HttpResponse.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "statusCode" -> (short) 200;
                        case "bodyToString" -> "";
                        case "toString" -> "NoopResponse";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }

    @Test
    void sessionTemplatesRenderTotpCodesFromStoredSecretsAtTheManagerClock() {
        SessionManager manager = manager(new SessionProfileRepository());
        String uri = "otpauth://totp/x?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&digits=8";
        SessionState state = new SessionState(Map.of("otp", uri, "token", "t"), 0L, 0L, 0L);

        // Clock is fixed at 1000 ms: RFC 6238 SHA1 counter 0 → 84755224.
        assertEquals(java.util.Optional.of("t:84755224"),
                manager.renderSessionTemplate("{{session.token}}:{{totp:session.otp}}", state));
        assertEquals(java.util.Optional.empty(), manager.renderSessionTemplate("{{totp:session.token}}", state));
    }
}
