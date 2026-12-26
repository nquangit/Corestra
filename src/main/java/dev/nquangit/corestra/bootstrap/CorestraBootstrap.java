package dev.nquangit.corestra.bootstrap;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.integration.SessionFlowBindingService;
import dev.nquangit.corestra.integration.CorestraTrafficOrigin;
import dev.nquangit.corestra.integration.GlobalRetryHttpHandler;
import dev.nquangit.corestra.interaction.InteractionAbortedException;
import dev.nquangit.corestra.session.SessionSelectionService;
import dev.nquangit.corestra.ui.interaction.SwingPromptService;
import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.actions.CorestraContextMenuProvider;
import dev.nquangit.corestra.actions.RunFlowAction;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.flow.execution.ThreadSleeper;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.transform.TransformGroups;
import dev.nquangit.corestra.integration.AutoTriggerHttpHandler;
import dev.nquangit.corestra.integration.watch.MontoyaWatchProbeClient;
import dev.nquangit.corestra.integration.watch.RepeaterWatchHttpHandler;
import dev.nquangit.corestra.ui.watch.WatchPanel;
import dev.nquangit.corestra.watch.WatchEngine;
import dev.nquangit.corestra.watch.WatchRepository;
import dev.nquangit.corestra.watch.engine.DefaultWatchEngine;
import dev.nquangit.corestra.integration.ActorIsolatedHttpClient;
import dev.nquangit.corestra.integration.CorestraSessionHttpHandler;
import dev.nquangit.corestra.integration.CorestraSessionHandlingAction;
import dev.nquangit.corestra.integration.HttpClient;
import dev.nquangit.corestra.integration.MontoyaHttpClient;
import dev.nquangit.corestra.integration.ProxyPipelineHttpClient;
import dev.nquangit.corestra.integration.RoutingHttpClient;
import dev.nquangit.corestra.integration.SessionAwareHttpClient;
import dev.nquangit.corestra.integration.SessionHandlingFlowMapper;
import dev.nquangit.corestra.persistence.FlowRepository;
import dev.nquangit.corestra.persistence.FlowSerializer;
import dev.nquangit.corestra.persistence.PersistenceMigrationService;
import dev.nquangit.corestra.persistence.ProjectMetadataRepository;
import dev.nquangit.corestra.persistence.ProjectDataMaintenanceService;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerService;
import dev.nquangit.corestra.auth.runtime.AuthFlowExecutor;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.auth.TotpReuse;
import dev.nquangit.corestra.access.evaluate.BasicResultEvaluator;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceProjectRepository;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer;
import dev.nquangit.corestra.access.runner.ManualAuthApplier;
import dev.nquangit.corestra.access.runner.AccessPlanRunner;
import dev.nquangit.corestra.access.runner.SingleAccessTestRunner;
import dev.nquangit.corestra.access.runner.StoredRequestHttpRequestAdapter;
import dev.nquangit.corestra.access.race.RaceRunner;
import dev.nquangit.corestra.access.scenario.ScenarioManager;
import dev.nquangit.corestra.access.scenario.ScenarioSetupFlowRunner;
import dev.nquangit.corestra.access.security.RedactionService;
import dev.nquangit.corestra.access.teardown.TeardownFlowRunner;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.ui.CorestraRootPanel;
import dev.nquangit.corestra.ui.access.AccessTestingPanel;
import dev.nquangit.corestra.ui.access.AuthenticationPanel;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.ui.flowise.FlowisePanel;
import dev.nquangit.corestra.ui.project.ProjectPanel;
import dev.nquangit.corestra.ui.session.SessionHandlerPanel;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Creates the shared runtime wiring for the Corestra extension and registers the root Burp tab.
 */
public final class CorestraBootstrap {

    /**
     * Initializes shared runtime services, builds the UI, and registers the Corestra tab in
     * the Burp Suite window.
     *
     * @param api the Montoya API provided by Burp Suite
     * @return the shared service registry for the running extension instance
     */
    public ServiceRegistry initialize(MontoyaApi api) {
        // Runtime log of every feature (in memory only); installed first so storage recovery is logged.
        CorestraLog errorLog = new CorestraLog();
        String logLevelPref = dev.nquangit.corestra.config.CorestraSettingsKeys.LOG_LEVEL_PREFERENCE;
        errorLog.setRecordLevel(recordLevel(api.persistence().preferences().getString(logLevelPref)));
        CorestraLog.install(errorLog);
        dev.nquangit.corestra.ui.ThemeCoordinator.loadUiClasses(); // before any Corestra component is built
        // Persistence layer
        FlowSerializer serializer = new FlowSerializer();
        PersistenceMigrationService migration = new PersistenceMigrationService();
        FlowRepository flowRepository = new FlowRepository(api.persistence(), serializer, migration);

        // Flow execution engine wired to the Montoya HTTP transport.
        ExtractionService extractionService = new ExtractionService();
        AtomicReference<java.awt.Component> promptOwner = new AtomicReference<>();
        SwingPromptService prompts =
                new SwingPromptService(promptOwner::get);
        InjectionService injectionService = new InjectionService(prompts);
        ProjectSettingsRepository settingsRepo = new ProjectSettingsRepository(api.persistence());
        String freshCodesPref = "corestra.totp.freshCodes";
        Boolean storedFreshCodes = api.persistence().preferences().getBoolean(freshCodesPref);
        boolean freshCodes = storedFreshCodes == null || storedFreshCodes;
        dev.nquangit.corestra.http.transform.TotpReplayGuard.setEnabled(freshCodes);
        dev.nquangit.corestra.http.transform.TotpReplayGuard.setNotice(errorLog.sink(CorestraLog.Area.AUTH, CorestraLog.Level.INFO));
        String totpOffsetPref = "corestra.totp.clockOffsetSeconds";
        Integer storedTotpOffset = api.persistence().preferences().getInteger(totpOffsetPref);
        int totpOffset = storedTotpOffset == null ? 0 : Math.max(-dev.nquangit.corestra.http.transform.Totp.MAX_CLOCK_OFFSET_SECONDS,
                Math.min(dev.nquangit.corestra.http.transform.Totp.MAX_CLOCK_OFFSET_SECONDS, storedTotpOffset));
        dev.nquangit.corestra.http.transform.Totp.setClockOffsetSeconds(totpOffset);
        String jwtExpiryPref = "corestra.jwt.expiryPlanning";
        Boolean storedJwtExpiry = api.persistence().preferences().getBoolean(jwtExpiryPref);
        boolean jwtExpiry = storedJwtExpiry == null || storedJwtExpiry;
        dev.nquangit.corestra.http.transform.JwtExpiry.setEnabled(jwtExpiry);
        String debugHeadersPref = dev.nquangit.corestra.integration.ResponseDebugHeaders.PREFERENCE;
        boolean debugHeaders = Boolean.TRUE.equals(api.persistence().preferences().getBoolean(debugHeadersPref));
        dev.nquangit.corestra.integration.ResponseDebugHeaders.setEnabled(debugHeaders);
        dev.nquangit.corestra.http.inject.AwsSigV4Signer.useBurpEncoding(
                text -> burp.api.montoya.core.ByteArray.byteArray(text).getBytes());
        dev.nquangit.corestra.flow.FlowGroups.install(() -> settingsRepo.load().flowGroups());
        TransformGroups.install(() -> settingsRepo.load().transformGroups(),
                groups -> settingsRepo.save(settingsRepo.load().withTransformGroups(groups)));
        var trafficOrigin = new CorestraTrafficOrigin();
        api.http().registerHttpHandler(trafficOrigin);
        trafficOrigin.activate();
        // Global retry runs first among Corestra's live handlers: host cooldown waits happen before
        // session injection, and Session Handler / Auto Trigger / Watch see the final response.
        var retryGate = new dev.nquangit.corestra.http.retry.HostCooldownGate(Clock.systemUTC());
        var retryWaiter = new dev.nquangit.corestra.http.retry.ClosableRetryWaiter();
        GlobalRetryHttpHandler globalRetryHandler = new GlobalRetryHttpHandler(
                () -> settingsRepo.load().retry(),
                new dev.nquangit.corestra.http.retry.LiveRetryEngine(Clock.systemUTC(), retryWaiter, retryGate),
                retryGate, retryWaiter, trafficOrigin);
        globalRetryHandler.setSender(new MontoyaHttpClient(api, trafficOrigin));
        api.http().registerHttpHandler(globalRetryHandler);
        HttpClient routingHttpClient = new RoutingHttpClient(
                settingsRepo::load,
                new MontoyaHttpClient(api, trafficOrigin),
                new ProxyPipelineHttpClient(settingsRepo::load));

        // Break the circular dependency (FlowEngine ↔ SessionManager) via a late-bound ref.
        AtomicReference<SessionManager> sessionManagerRef = new AtomicReference<>();
        AtomicReference<SessionFlowBindingService> bindingRef = new AtomicReference<>();
        SessionAwareHttpClient sessionAwareHttpClient = new SessionAwareHttpClient(
                routingHttpClient, sessionManagerRef::get, injectionService, bindingRef::get);
        HttpClient actorIsolatedHttpClient = new ActorIsolatedHttpClient(routingHttpClient);
        // Per-host request throttle (Project > Sending & evidence): Access rows, races (no delay) and Manual Testing sends.
        dev.nquangit.corestra.http.HostThrottle hostThrottle = new dev.nquangit.corestra.http.HostThrottle(() -> settingsRepo.load().throttle());
        HttpClient throttledAccessHttpClient = new ActorIsolatedHttpClient(
                new dev.nquangit.corestra.integration.ThrottledHttpClient(routingHttpClient, hostThrottle, true));
        HttpClient throttledRaceHttpClient = new ActorIsolatedHttpClient(
                new dev.nquangit.corestra.integration.ThrottledHttpClient(routingHttpClient, hostThrottle, false));

        dev.nquangit.corestra.flow.execution.FlowDefinitionResolver flowLookup = flowId ->
                flowRepository.loadAll().stream().filter(flow -> flow.id().equals(flowId)).findFirst();
        FlowEngine flowEngine = new FlowEngine(
                extractionService,
                injectionService,
                sessionAwareHttpClient,
                flowLookup,
                new ThreadSleeper());

        // Access Testing owns actor authentication and must never inherit the project-wide
        // Session Handler profile. Use the undecorated transport for its auth/setup/target/
        // teardown paths so an overlapping session scope cannot overwrite the selected actor.
        FlowEngine accessFlowEngine = new FlowEngine(
                extractionService,
                injectionService,
                actorIsolatedHttpClient,
                flowLookup,
                new ThreadSleeper());
        accessFlowEngine.setLogArea(CorestraLog.Area.AUTH);
        FlowExecutionLog executionLog = new FlowExecutionLog();
        flowEngine.addExecutionListener(executionLog::record);
        accessFlowEngine.addExecutionListener(executionLog::record);
        flowEngine.addExecutionListener(failedRuns(errorLog, CorestraLog.Area.FLOWISE, flowLookup));
        // Access engine runs auth-provider login flows and scenario setup flows.
        accessFlowEngine.addExecutionListener(failedRuns(errorLog, CorestraLog.Area.AUTH, flowLookup));

        ServiceRegistry registry = new ServiceRegistry(api, flowRepository, flowEngine);
        registry.registerCloseable(() -> CorestraLog.install(null));
        // Large documents: memory at once, the project file at most 1 s later. Registered early = closed late, so unload
        // writes what is pending after everything that might still save.
        var flowSaves = flowRepository.saveInBackground(1_000L);
        registry.registerCloseable(flowSaves);
        registry.registerCloseable(TransformGroups::reset);
        registry.registerCloseable(dev.nquangit.corestra.http.transform.ProfileValues::reset);
        registry.registerCloseable(dev.nquangit.corestra.ui.component.PopOutWindow::disposeAll);
        registry.registerCloseable(dev.nquangit.corestra.http.transform.TotpReplayGuard::reset);
        registry.registerCloseable(() -> dev.nquangit.corestra.http.transform.Totp.setClockOffsetSeconds(0));
        registry.registerCloseable(() -> dev.nquangit.corestra.integration.ResponseDebugHeaders.setEnabled(false));
        // Dialog sizes the user chose, per dialog kind, shared by every project (Burp user preferences).
        dev.nquangit.corestra.ui.component.FormDialogs.installSizeStore(api.persistence().preferences()::getString,
                api.persistence().preferences()::setString);
        registry.registerCloseable(() -> dev.nquangit.corestra.ui.component.FormDialogs.installSizeStore(null, null));
        registry.registerCloseable(dev.nquangit.corestra.http.transform.JwtExpiry::reset);
        // Evidence of user-started Flowise/Manual runs: Organizer Inbox, Notes tagged per flow (no collection API in Montoya).
        dev.nquangit.corestra.flow.execution.OrganizerLog.install((request, response, notes, omitBody) ->
                api.organizer().sendToOrganizer(burp.api.montoya.http.message.HttpRequestResponse.httpRequestResponse(
                        request, omitBody ? response.withBody("") : response,
                        burp.api.montoya.core.Annotations.annotations(notes))), () -> settingsRepo.load().organizerLog());
        registry.registerCloseable(dev.nquangit.corestra.flow.execution.OrganizerLog::reset);
        registry.registerCloseable(globalRetryHandler);
        registry.registerCloseable(trafficOrigin);

        // UI
        FlowWorkspaceController controller = new FlowWorkspaceController(flowRepository, flowEngine);
        seedDefaultFlow(controller);

        ProjectMetadataRepository metadataRepo = new ProjectMetadataRepository(api.persistence());
        ProjectSerializer projectSerializer = new ProjectSerializer(serializer);
        AccessWorkspaceProjectRepository accessProjectRepository = new AccessWorkspaceProjectRepository(api.persistence());
        // Plans and races save many times: write the Access document once per burst, off the repository lock.
        // Registered here so unload closes (= writes what is pending) after everything that might still save.
        var accessSaves = new dev.nquangit.corestra.persistence.BackgroundSave<>("Authentication and Access Testing",
                accessProjectRepository::save, 1_000L);
        registry.registerCloseable(accessSaves);
        InMemoryAccessRepository accessRepository = new InMemoryAccessRepository(
                accessProjectRepository.load(),
                accessSaves);
        dev.nquangit.corestra.http.transform.TotpReplayGuard.setPolicy(secret -> {
            TotpReuse selected = TotpReuse.PROJECT_DEFAULT;
            for (var profile : accessRepository.authProfiles()) {
                if (!profile.credentials().containsValue(secret)) continue;
                if (profile.totpReuse() == TotpReuse.WAIT_FOR_FRESH) return TotpReuse.WAIT_FOR_FRESH;
                if (profile.totpReuse() == TotpReuse.ALLOW_REUSE) selected = TotpReuse.ALLOW_REUSE;
            }
            return selected;
        });
        Clock authClock = Clock.systemUTC();
        AuthManager authManager = new AuthManager(
                accessRepository,
                new AuthFlowExecutor(flowRepository, accessFlowEngine, authClock),
                new AuthRuleEvaluator(),
                authClock);
        SessionProfileRepository sessionProfileRepository = new SessionProfileRepository(api.persistence());
        SessionManager sessionManager = new SessionManager(
                sessionProfileRepository,
                flowRepository::loadAll,
                flowEngine,
                extractionService,
                Clock.systemUTC(),
                accessRepository,
                authManager,
                new AuthInjectionRuleRenderer());
        // {{profile.<name>.<key>}}: Flowise and Manual Testing always, live traffic by Project > Variables.
        dev.nquangit.corestra.http.transform.ProfileValues.install(() -> dev.nquangit.corestra.integration.ProfileVariableSource.of(
                accessRepository.authProfiles(), accessRepository.dataProfiles(), sessionManager.profiles(),
                profile -> !accessRepository.archivedReason(profile).isEmpty()));
        flowEngine.setProfileVariables(true);
        sessionManagerRef.set(sessionManager);  // close the loop — SessionAwareHttpClient can now resolve the manager
        SessionProfile.installBindingNotes(sessionManager::bindingNote);
        registry.registerCloseable(() -> SessionProfile.installBindingNotes(null));
        SessionSchedulerService sessionSchedulerService = new SessionSchedulerService(sessionManager, Clock.systemUTC());
        registry.registerCloseable(sessionSchedulerService);
        api.extension().registerUnloadingHandler(registry::close);
        sessionSchedulerService.start();
        TemplateRenderer accessTemplateRenderer = new TemplateRenderer(
                new VariableResolver(new DefaultRuntimeValueProvider()));
        AccessRequestTemplateRenderer accessRequestTemplateRenderer = new AccessRequestTemplateRenderer(accessTemplateRenderer);
        AccessScopedVariableStoreFactory accessStoreFactory = new AccessScopedVariableStoreFactory();
        ScenarioManager scenarioManager = new ScenarioManager(
                accessRepository,
                flowRepository,
                new ScenarioSetupFlowRunner(accessFlowEngine, authClock),
                authManager,
                new dev.nquangit.corestra.access.id.UuidAccessIdGenerator(),
                authClock);
        RedactionService redactionService = new RedactionService();
        StoredRequestHttpRequestAdapter requestAdapter = new StoredRequestHttpRequestAdapter();
        TeardownFlowRunner teardownFlowRunner = new TeardownFlowRunner(
                flowRepository::loadAll,
                extractionService,
                injectionService,
                throttledAccessHttpClient,
                requestAdapter,
                redactionService,
                authClock,
                authManager);
        // Race requests and UI previews must not wait for or reserve fresh TOTP codes.
        TemplateRenderer raceTemplateRenderer = new TemplateRenderer(
                new VariableResolver(new DefaultRuntimeValueProvider(), false));
        AccessTargetRequestPreparer raceRequestPreparer = new AccessTargetRequestPreparer(
                new AccessRequestTemplateRenderer(raceTemplateRenderer),
                accessStoreFactory,
                new ManualAuthApplier(raceTemplateRenderer),
                requestAdapter);
        SingleAccessTestRunner accessRunner = new SingleAccessTestRunner(
                accessRequestTemplateRenderer,
                accessStoreFactory,
                throttledAccessHttpClient,
                new BasicResultEvaluator(),
                redactionService,
                new ManualAuthApplier(accessTemplateRenderer),
                requestAdapter,
                new dev.nquangit.corestra.access.id.UuidAccessIdGenerator(),
                authManager,
                scenarioManager,
                teardownFlowRunner);
        AccessPlanRunner accessPlanRunner = new AccessPlanRunner(accessRepository, accessRunner);
        RaceRunner raceRunner = new RaceRunner(
                accessRepository,
                raceRequestPreparer,
                requestAdapter,
                throttledRaceHttpClient,
                new BasicResultEvaluator(),
                redactionService,
                new dev.nquangit.corestra.access.id.UuidAccessIdGenerator(),
                accessRunner,
                authManager,
                scenarioManager,
                authClock,
                java.util.concurrent.Executors.newFixedThreadPool(
                        dev.nquangit.corestra.access.race.RaceRunConfig.MAX_CONCURRENCY));
        registry.registerCloseable(raceRunner);
        // Same-host races go out as one parallel batch (single packet on HTTP/2), marked as Corestra traffic.
        raceRunner.useBatchSender(new dev.nquangit.corestra.access.race.MontoyaRaceBatchSender(
                api::http, trafficOrigin, () -> settingsRepo.load().sendMode()));
        raceRunner.useThrottle(() -> hostThrottle.limits().maxConcurrent());
        AccessUiController accessUiController = new AccessUiController(
                accessRepository,
                new dev.nquangit.corestra.access.id.UuidAccessIdGenerator(),
                new AccessRequestTemplateRenderer(raceTemplateRenderer), // preview/validation must not reserve TOTP codes
                accessStoreFactory,
                accessRunner,
                accessPlanRunner,
                flowRepository::loadAll,
                raceRunner,
                controller::updateFlow);
        accessUiController.setRequestPreparer(raceRequestPreparer); // Send to Repeater as …: render only, no TOTP wait
        accessUiController.setThrottle(hostThrottle::status, () -> settingsRepo.load().throttle());
        accessUiController.setFlowAdder(controller::addFlows); // Auth Provider templates add their flows to Flowise
        MontoyaHttpClient discoveryClient = new MontoyaHttpClient(api, trafficOrigin);
        accessUiController.setUrlFetcher(url -> {
            var response = discoveryClient.send(burp.api.montoya.http.message.requests.HttpRequest.httpRequestFromUrl(url));
            if (response == null) throw new IllegalStateException("no response from " + url);
            return response.bodyToString();
        });
        AccessTestingPanel accessTestingPanel = new AccessTestingPanel(accessUiController, api);
        AuthenticationPanel authenticationPanel = new AuthenticationPanel(accessUiController);
        FlowisePanel flowisePanel = new FlowisePanel(controller, api, accessUiController, executionLog);
        SessionHandlerPanel sessionHandlerPanel = new SessionHandlerPanel(sessionManager, flowRepository::loadAll, settingsRepo);
        sessionHandlerPanel.setAuthProviderOpener(providerId -> dev.nquangit.corestra.ui.access.AuthProviderEditor
                .open(sessionHandlerPanel, accessUiController, providerId));
        sessionHandlerPanel.setSchedulerSnapshot(sessionSchedulerService::snapshot);
        registry.registerCloseable(sessionHandlerPanel::logUnsavedOnUnload);
        // Authentication: Auth Profiles layout/folds remembered per user; Auth Profile <-> Session profile links.
        authenticationPanel.usePreferences(api.persistence().preferences()::getString,
                api.persistence().preferences()::setString);
        sessionHandlerPanel.setAuthProfileOpener(authenticationPanel::showAuthProfile);
        // Live logins and expiries write the linked Auth Profile in the background: keep its card in step with Sessions.
        sessionManager.addProfileChangeListener(event -> authenticationPanel.authStateChanged());
        authenticationPanel.setSessionOpener(authProfileId -> sessionManager.profiles().stream()
                .filter(profile -> authProfileId.equals(profile.linkedAuthProfileId())).findFirst()
                .ifPresentOrElse(profile -> {
                    authenticationPanel.showSubTab("Session Handler");
                    sessionHandlerPanel.selectProfile(profile.id());
                }, () -> dev.nquangit.corestra.ui.component.Toast.show(authenticationPanel,
                        "This Auth Profile has no Session profile")));
        // Every new actor gets a Session Handler profile selected by its X-Corestra-User header: disabled, except an
        // Auth Provider's Anonymous profile (it only removes auth, so it starts on).
        accessUiController.setAuthProfileCreatedListener(profile -> sessionManager
                .createLinkedProfile(profile.id(), profile.name(), profile.anonymous())
                .ifPresent(created -> javax.swing.SwingUtilities.invokeLater(sessionHandlerPanel::refreshProfiles)));
        // Renaming the actor renames its linked Session profile and X-Corestra-User rule while they are still generated.
        // Values typed in the drawer are another session, as in Session Handler > State.
        accessUiController.setAuthProfileEditedListener((before, after) -> {
            if (!before.state().equals(after.state())) sessionManager.linkedStateEdited(after.id());
            if (sessionManager.renameLinkedProfile(after.id(), before.name(), after.name())) {
                javax.swing.SwingUtilities.invokeLater(sessionHandlerPanel::refreshProfiles);
            }
        });
        accessUiController.setSessionActions(new dev.nquangit.corestra.ui.access.AccessUiController.SessionActions() {
            @Override
            public java.util.Map<dev.nquangit.corestra.session.SessionAction, String> problems(String authProfileId) {
                return sessionManager.authProfileActionProblems(authProfileId);
            }

            @Override
            public dev.nquangit.corestra.session.SessionAuthenticationResult run(
                    String authProfileId, dev.nquangit.corestra.session.SessionAction action) {
                return sessionManager.runForAuthProfile(authProfileId, action);
            }
        });
        accessUiController.setLinkedSessionNames(authProfileId -> sessionManager.profiles().stream()
                .filter(profile -> profile.enabled() && authProfileId.equals(profile.linkedAuthProfileId()))
                .map(dev.nquangit.corestra.session.SessionProfile::displayName).toList());
        accessUiController.setSessionFlowUsers(flowId -> sessionManager.profiles().stream()
                .filter(profile -> !profile.linkedMode() && flowId.equals(profile.authConfig().mainAuthFlowId()))
                .map(profile -> "Session profile \"" + profile.name() + "\" (login)").toList());
        // Archiving changes no Session profile: matching, lists and pickers read the flag through its Auth Profile.
        accessUiController.setArchiveListener(() -> {
            sessionManager.archiveChanged();
            javax.swing.SwingUtilities.invokeLater(sessionHandlerPanel::refreshProfiles);
        });
        // Deleting the actor removes its linked Session Handler profile(s) too.
        accessUiController.setAuthProfileDeletedListener(id -> {
            if (sessionManager.deleteLinkedProfiles(id) > 0) {
                javax.swing.SwingUtilities.invokeLater(sessionHandlerPanel::refreshProfiles);
            }
        });
        // Projects made before Anonymous profiles: every Auth Provider gets its own now (idempotent).
        try {
            int anonymous = accessUiController.ensureAnonymousProfiles();
            sessionManager.enableAnonymousProfiles();
            if (anonymous > 0) dev.nquangit.corestra.diagnostics.CorestraLog.info(dev.nquangit.corestra.diagnostics.CorestraLog.Area.AUTH, "Anonymous profiles",
                    "Created or renamed " + anonymous + " Anonymous profile(s) of Auth Providers", null);
        } catch (RuntimeException failure) {
            dev.nquangit.corestra.diagnostics.CorestraLog.warn(dev.nquangit.corestra.diagnostics.CorestraLog.Area.AUTH, "Anonymous profiles", "Could not create Anonymous profiles",
                    dev.nquangit.corestra.diagnostics.CorestraLog.describe(failure));
        }
        FlowRepository manualRepository = new FlowRepository(api.persistence(), serializer, migration,
                dev.nquangit.corestra.config.CorestraSettingsKeys.MANUAL_FLOWS_DOCUMENT);
        var manualSaves = manualRepository.saveInBackground(1_000L);
        registry.registerCloseable(manualSaves);
        var manualTransport = new dev.nquangit.corestra.manual.ManualSessionHttpClient(
                new dev.nquangit.corestra.integration.ThrottledHttpClient(routingHttpClient, hostThrottle, true), sessionManager,
                new SessionSelectionService(sessionManager, () -> settingsRepo.load().sessionSelection(), prompts), injectionService);
        dev.nquangit.corestra.flow.execution.FlowDefinitionResolver manualLookup =
                id -> manualRepository.loadAll().stream().filter(f -> f.id().equals(id)).findFirst();
        FlowEngine manualEngine = new FlowEngine(extractionService, injectionService, manualTransport,
                manualLookup, new ThreadSleeper());
        manualEngine.setProfileVariables(true);
        manualEngine.setLogArea(CorestraLog.Area.MANUAL_TESTING);
        FlowExecutionLog manualLog = new FlowExecutionLog(); manualEngine.addExecutionListener(manualLog::record);
        manualEngine.addExecutionListener(failedRuns(errorLog, CorestraLog.Area.MANUAL_TESTING, manualLookup));
        FlowWorkspaceController manualController = new FlowWorkspaceController(manualRepository, manualEngine);
        var manualPanel = new dev.nquangit.corestra.ui.manual.ManualTestingPanel(manualController, controller,
                new dev.nquangit.corestra.manual.ManualTestRunner(manualEngine, manualTransport), sessionManager, accessUiController, manualLog, api,
                responses -> api.comparer().sendToComparer(responses.stream()
                        .map(burp.api.montoya.core.ByteArray::byteArray).toArray(burp.api.montoya.core.ByteArray[]::new)));
        manualPanel.setThrottleStatus(hostThrottle::status);
        sessionManager.addProfileChangeListener(event -> manualPanel.authStateChanged());
        registry.registerCloseable(manualPanel);
        var globalRetryPanel = new dev.nquangit.corestra.ui.retry.GlobalRetryPanel(settingsRepo);
        ProjectDataMaintenanceService projectData = new ProjectDataMaintenanceService(api.persistence());
        projectData.setPendingSaves(() -> {
            flowSaves.flush();
            manualSaves.flush();
            accessSaves.flush();
        });
        ProjectPanel projectPanel = new ProjectPanel(controller, metadataRepo, projectSerializer,
                settingsRepo, accessRepository, sessionProfileRepository, () -> {
                    accessUiController.ensureAnonymousProfiles(); // an imported provider may come without its own
                    sessionManager.enableAnonymousProfiles();
                    accessTestingPanel.refreshUi();
                    authenticationPanel.refreshUi();
                    sessionHandlerPanel.refreshProfiles();
                    globalRetryPanel.reloadIfChanged();
                }, projectData, () -> {
                    if (accessUiController.isPlanRunning()) {
                        throw new IllegalStateException("Stop the active Access Testing plan before cleaning project data");
                    }
                    manualPanel.assertIdle();
                    sessionHandlerPanel.requireSaved();
                }, sessionSchedulerService);
        projectPanel.configureCleanup(sessionManager::clearAllProfiles, manualPanel::clearWorkspace);
        projectPanel.configureManualWorkspace(manualController, () -> {
            if (accessUiController.isPlanRunning()) {
                throw new IllegalStateException("Stop the active Access Testing plan before importing project data");
            }
            manualPanel.assertIdle();
            sessionHandlerPanel.requireSaved();
        }, manualPanel::resetRuntimeExcept);
        registry.registerCloseable(projectPanel);
        CorestraRootPanel rootPanel = new CorestraRootPanel(
                flowisePanel, projectPanel, authenticationPanel, sessionHandlerPanel, accessTestingPanel, api);

        flowSaves.setProblemListener(reason -> rootPanel.showSaveProblem("Flowise flows", reason, flowSaves::retry));
        manualSaves.setProblemListener(reason -> rootPanel.showSaveProblem("Manual Testing flows", reason, manualSaves::retry));
        accessSaves.setProblemListener(reason -> rootPanel.showSaveProblem("Authentication and Access Testing", reason, accessSaves::retry));
        registry.registerCloseable(rootPanel::closeDrawers); // no drawer (or its timers, forms) outlives unload
        // "Test this request as other actors…" (Burp context menu, palette): rows, runs and a results drawer in Access.
        var actorTests = new dev.nquangit.corestra.ui.access.ActorTestShortcut(accessUiController, accessTestingPanel, () -> {
            dev.nquangit.corestra.ui.access.ActorTestShortcut.bringToFront(rootPanel);
            rootPanel.showTab("Access Testing");
        });
        rootPanel.installManualTesting(manualPanel, api);

        // Watch: before/after state probes around Repeater requests, configured in its own tab.
        WatchRepository watchRepository = new WatchRepository(api.persistence());
        MontoyaWatchProbeClient watchProbeClient = new MontoyaWatchProbeClient(api, trafficOrigin);
        registry.registerCloseable(watchProbeClient);
        DefaultWatchEngine watchEngine = new DefaultWatchEngine(watchProbeClient);
        // Multi-account watches: names from the Auth Profiles, sessions applied like a FIXED Manual Testing lane.
        java.util.function.Function<String, String> watchAccountNames = id -> accessRepository.authProfile(id)
                .map(dev.nquangit.corestra.auth.AuthProfile::name).orElse(null);
        watchEngine.setActorNames(watchAccountNames);
        var watchAccounts = new dev.nquangit.corestra.integration.watch.WatchAccounts(sessionManager, injectionService, watchAccountNames);
        watchProbeClient.setAccountSession(watchAccounts);
        // "Test probe" reuses the variables/headers of the last live request each watch matched (memory only).
        var watchProbeContexts = new dev.nquangit.corestra.watch.WatchProbeContexts();
        WatchPanel watchPanel = new WatchPanel(watchRepository, api,
                definition -> watchProbeContexts.test(watchEngine, definition), watchEngine);
        registry.registerCloseable(watchPanel);
        watchPanel.setAccounts(() -> dev.nquangit.corestra.auth.AuthProfile.anonymousLast(accessRepository.authProfiles()).stream()
                .map(profile -> new WatchPanel.Account(profile.id(), profile.name(), accessUiController.archived(profile))).toList());
        // Manual Testing is built earlier; its transport late-binds the Watch hook (off until the user enables it).
        var manualWatch = new dev.nquangit.corestra.manual.ManualWatchHook(watchRepository::load, watchEngine, extractionService);
        manualWatch.setProbeContexts(watchProbeContexts);
        manualWatch.setTriggering((watch, lines, messageId) -> watchAccounts.triggering(watch, lines, -1, null));
        manualTransport.setWatchHook(manualWatch);
        manualPanel.installWatch(manualWatch);
        manualWatch.addListener(result -> javax.swing.SwingUtilities.invokeLater(() -> watchPanel.showResult(
                result.result(), "Manual · " + manualPanel.watchLaneLabel(result.laneKey()),
                new dev.nquangit.corestra.ui.watch.WatchResultHistory.Trigger(
                        dev.nquangit.corestra.integration.RequestLogText.of(result.request()), result.request(), result.variables()))));
        // Watch console: context picker + the manual-send toggle / "Probe as" (manual results land in its Results list).
        watchPanel.setContextSources(watchProbeContexts, manualWatch, manualPanel::watchLaneLabel);
        projectPanel.configureWatches(watchRepository);
        rootPanel.installWatch(watchPanel, api);
        watchPanel.setPollingListener(note -> rootPanel.viewRail().setAlert("Watch", note));
        rootPanel.installGlobalRetry(globalRetryPanel, api);
        var logPanel = new dev.nquangit.corestra.ui.log.LogPanel(errorLog,
                level -> api.persistence().preferences().setString(logLevelPref, level.name()));
        registry.registerCloseable(logPanel);
        rootPanel.installLog(logPanel, api);
        // Sessions (rail): quick switches over Session Handler; "Open" selects the profile in the root tab.
        var sessionsPanel = new dev.nquangit.corestra.ui.session.SessionQuickPanel(sessionManager, settingsRepo, id -> {
            if (rootPanel.viewRail().shown("Sessions")) rootPanel.viewRail().toggle("Sessions");
            rootPanel.showTab("Session Handler");
            sessionHandlerPanel.selectProfile(id);
        });
        // "Why this session": the last live requests' session decisions (runtime only), filled by the live handler below.
        var sessionDecisions = new dev.nquangit.corestra.integration.SessionDecisions();
        sessionsPanel.addDecisionsView(new dev.nquangit.corestra.ui.session.SessionDecisionsPanel(sessionDecisions, api));
        registry.registerCloseable(sessionsPanel);
        rootPanel.installSessions(sessionsPanel, api);
        rootPanel.viewRail().usePreferences(api.persistence().preferences()::getString,
                api.persistence().preferences()::setString);
        // Command palette (Ctrl+Alt+K inside the Corestra tab): providers read the current flows/profiles on open.
        var commandPalette = new dev.nquangit.corestra.ui.palette.CommandRegistry();
        dev.nquangit.corestra.ui.palette.PaletteCommands.install(commandPalette, rootPanel, controller, manualController,
                manualPanel, sessionManager, accessUiController, projectPanel);
        commandPalette.register(() -> List.of(new dev.nquangit.corestra.ui.palette.CommandRegistry.Command(
                dev.nquangit.corestra.ui.palette.CommandRegistry.ACTIONS, "Test a template as other actors…",
                accessUiController.templates().isEmpty() ? "No Access templates yet" : "Access Testing", null,
                accessUiController.templates().stream().map(template -> new dev.nquangit.corestra.ui.palette.CommandRegistry.Command(
                        dev.nquangit.corestra.ui.palette.CommandRegistry.ACTIONS, template.name(), "Access template",
                        () -> actorTests.testTemplate(template.id(), rootPanel))).toList())));
        rootPanel.installCommandPalette(commandPalette);
        dev.nquangit.corestra.ui.onboarding.Onboarding.install(rootPanel, commandPalette, controller, accessUiController,
                sessionManager, api);
        flowisePanel.setManualTestingAction(flow -> {
            try { manualPanel.copyFrom(flow); rootPanel.showManualTesting(); }
            catch (RuntimeException exception) {
                dev.nquangit.corestra.ui.component.MessageDialogs.showMessageDialog(rootPanel, exception.getMessage(), "Manual Testing", javax.swing.JOptionPane.ERROR_MESSAGE);
            }
        });
        flowisePanel.setManualGroupAction((group, members) -> {
            try { manualPanel.copyGroupFrom(group, members); rootPanel.showManualTesting(); }
            catch (RuntimeException exception) {
                dev.nquangit.corestra.ui.component.MessageDialogs.showMessageDialog(rootPanel, exception.getMessage(), "Manual Testing", javax.swing.JOptionPane.ERROR_MESSAGE);
            }
        });

        promptOwner.set(rootPanel);
        api.userInterface().registerSuiteTab("Corestra", rootPanel);
        String loaded = "Corestra " + dev.nquangit.corestra.update.UpdateChecker.currentVersion() + " loaded";
        errorLog.log(CorestraLog.Level.INFO, CorestraLog.Area.EXTENSION, "", loaded, "");
        // The one line in Burp's Extensions > Output: which build is loaded, visible without opening Corestra.
        try { api.logging().logToOutput(loaded); } catch (RuntimeException ignored) { /* Output is optional. */ }
        // Burp user preferences (not project data): off by default, shared by every project.
        String updatePref = dev.nquangit.corestra.update.UpdateChecker.ENABLED_PREFERENCE;
        boolean checkUpdates = Boolean.TRUE.equals(api.persistence().preferences().getBoolean(updatePref));
        javax.swing.JCheckBox updateToggle = new dev.nquangit.corestra.ui.component.SwitchBox(
                "Check for Corestra updates on startup (one request to github.com)", checkUpdates);
        updateToggle.addActionListener(e -> api.persistence().preferences().setBoolean(updatePref, updateToggle.isSelected()));
        javax.swing.JCheckBox freshCodesToggle = new dev.nquangit.corestra.ui.component.SwitchBox(
                "TOTP: wait for a fresh code instead of resending one already used (servers reject reused codes)",
                freshCodes);
        freshCodesToggle.addActionListener(e -> {
            boolean selected = freshCodesToggle.isSelected();
            api.persistence().preferences().setBoolean(freshCodesPref, selected);
            dev.nquangit.corestra.http.transform.TotpReplayGuard.setEnabled(selected);
        });
        int maxOffset = dev.nquangit.corestra.http.transform.Totp.MAX_CLOCK_OFFSET_SECONDS;
        javax.swing.JSpinner totpOffsetSpinner = new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(totpOffset, -maxOffset, maxOffset, 1));
        totpOffsetSpinner.addChangeListener(e -> {
            int seconds = (Integer) totpOffsetSpinner.getValue();
            api.persistence().preferences().setInteger(totpOffsetPref, seconds);
            dev.nquangit.corestra.http.transform.Totp.setClockOffsetSeconds(seconds);
        });
        javax.swing.JPanel totpOffsetRow = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
        totpOffsetRow.add(new javax.swing.JLabel("TOTP clock offset (seconds added to system time; 0 = use system time):"));
        totpOffsetRow.add(totpOffsetSpinner);
        javax.swing.JCheckBox jwtExpiryToggle = new dev.nquangit.corestra.ui.component.SwitchBox(
                "Re-authenticate shortly before an extracted JWT expires (exp claim; never later than the configured TTL)",
                jwtExpiry);
        jwtExpiryToggle.addActionListener(e -> {
            boolean selected = jwtExpiryToggle.isSelected();
            api.persistence().preferences().setBoolean(jwtExpiryPref, selected);
            dev.nquangit.corestra.http.transform.JwtExpiry.setEnabled(selected);
        });
        javax.swing.JCheckBox debugHeadersToggle = new dev.nquangit.corestra.ui.component.SwitchBox(
                "Debug: add X-Corestra-Session headers to live responses (profile used, bind, rules, re-login)",
                debugHeaders);
        debugHeadersToggle.addActionListener(e -> {
            boolean selected = debugHeadersToggle.isSelected();
            api.persistence().preferences().setBoolean(debugHeadersPref, selected);
            dev.nquangit.corestra.integration.ResponseDebugHeaders.setEnabled(selected);
            errorLog.log(CorestraLog.Level.INFO, CorestraLog.Area.SESSION, "Session Handler",
                    "Debug response headers " + (selected ? "on" : "off"), "");
        });
        // Hotkeys + context menu share one send path; hotkeys live in Burp preferences (all projects).
        var flowSender = new dev.nquangit.corestra.actions.FlowSender(controller, manualController,
                manualPanel::assertIdle, rootPanel::showManualTesting, () -> settingsRepo.load().manualFlowGroups(),
                groups -> settingsRepo.save(settingsRepo.load().withManualFlowGroups(groups)), () -> api.proxy().history());
        java.util.function.Supplier<java.util.List<dev.nquangit.corestra.session.SessionHeaderChoice>> sessionHeaders =
                () -> dev.nquangit.corestra.session.SessionHeaderChoices.from(
                        settingsRepo.load().sessionSelection(), sessionManager.profilesAnonymousLast());
        var hotkeys = new dev.nquangit.corestra.actions.CorestraHotkeyRegistrar(api.userInterface(), flowSender,
                sessionHeaders, sessionManager::profilesAnonymousLast, sessionManager::authProfilesInUse,
                sessionManager::requestTemplateValues, errorLog.sink(CorestraLog.Area.HOTKEYS));
        // One registry for Burp-wide and in-tab hotkeys; saving re-binds tab keys and re-registers Burp ones.
        dev.nquangit.corestra.actions.Hotkeys.install(
                dev.nquangit.corestra.actions.Hotkeys.load(api.persistence().preferences()));
        hotkeys.apply(dev.nquangit.corestra.actions.CorestraHotkeys.current());
        Runnable reapplyHotkeys = () -> hotkeys.apply(dev.nquangit.corestra.actions.CorestraHotkeys.current());
        dev.nquangit.corestra.actions.Hotkeys.addListener(reapplyHotkeys);
        registry.registerCloseable(() -> dev.nquangit.corestra.actions.Hotkeys.removeListener(reapplyHotkeys));
        registry.registerCloseable(hotkeys);
        javax.swing.JPanel extensionSettings = new javax.swing.JPanel();
        extensionSettings.setLayout(new javax.swing.BoxLayout(extensionSettings, javax.swing.BoxLayout.Y_AXIS));
        updateToggle.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        extensionSettings.add(updateToggle);
        freshCodesToggle.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        extensionSettings.add(freshCodesToggle);
        totpOffsetRow.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        totpOffsetRow.setMaximumSize(totpOffsetRow.getPreferredSize());
        extensionSettings.add(totpOffsetRow);
        jwtExpiryToggle.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        extensionSettings.add(jwtExpiryToggle);
        debugHeadersToggle.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        extensionSettings.add(debugHeadersToggle);
        var hotkeyPanel = new dev.nquangit.corestra.ui.project.HotkeySettingsPanel(
                dev.nquangit.corestra.actions.Hotkeys.current(), updated -> {
                    dev.nquangit.corestra.actions.Hotkeys.save(api.persistence().preferences(), updated);
                    dev.nquangit.corestra.actions.Hotkeys.install(updated);
                    errorLog.log(CorestraLog.Level.INFO, CorestraLog.Area.HOTKEYS, "Hotkeys", "Hotkeys saved", "");
                });
        projectPanel.addExtensionPage("General", "Saved in Burp: applies to every project", extensionSettings, false);
        projectPanel.addExtensionPage("Hotkeys", "Saved in Burp: applies to every project", hotkeyPanel, true);
        if (checkUpdates) {
            dev.nquangit.corestra.update.UpdateChecker.checkAsync(update -> {
                errorLog.log(CorestraLog.Level.INFO, CorestraLog.Area.EXTENSION, "",
                        "Corestra " + update.latest() + " is available: " + update.url(), "");
                javax.swing.SwingUtilities.invokeLater(
                        () -> rootPanel.showUpdateNotice(update.current(), update.latest(), update.url()));
            }, errorLog.sink(CorestraLog.Area.EXTENSION, CorestraLog.Level.WARN));
        }
        CorestraContextMenuProvider contextMenu = new CorestraContextMenuProvider(controller, accessUiController, flowSender,
                hotkeys::current, sessionHeaders, sessionManager::profilesAnonymousLast, sessionManager::authProfilesInUse,
                sessionManager::requestTemplateValues);
        contextMenu.setActorTests(actorTests);
        contextMenu.setTakeSession(new dev.nquangit.corestra.ui.session.TakeSessionDialog(sessionManager, authManager,
                accessUiController::activeAuthProfiles, accessUiController::authProvider, controller::flows,
                authenticationPanel::authStateChanged));
        api.userInterface().registerContextMenuItemsProvider(contextMenu);

        // Session-handling integration: run opted-in prerequisite flows before Burp's request.
        RunFlowAction runFlowAction = new RunFlowAction(flowEngine);
        // The Sessions view's "Live session handling" switch (project setting) pauses both live session paths.
        java.util.function.BooleanSupplier liveSessionsPaused = () -> !settingsRepo.load().liveSessions();
        sessionManager.setPwnFoxColours(() -> settingsRepo.load().sessionSelection().pwnFoxColours());
        CorestraSessionHandlingAction sessionRuleAction = new CorestraSessionHandlingAction(
                controller::flows, flow -> {
                    var result = runFlowAction.run(flow);
                    if (InteractionAbortedException.isAborted(result.failureMessage())) {
                        throw new InteractionAbortedException("Prerequisite interaction aborted");
                    }
                }, new SessionHandlingFlowMapper(), trafficOrigin);
        sessionRuleAction.setLivePaused(liveSessionsPaused);
        api.http().registerSessionHandlingAction(sessionRuleAction);

        // Project-level Session Handler: scoped extraction/injection for live Burp/Corestra traffic.
        CorestraSessionHttpHandler sessionHttpHandler = new CorestraSessionHttpHandler(sessionManager, injectionService,
                new SessionSelectionService(sessionManager,
                        () -> settingsRepo.load().sessionSelection(), prompts),
                errorLog.sink(CorestraLog.Area.SESSION), traffic -> controller.flows().stream().filter(FlowDefinition::enabled)
                        .flatMap(flow -> flow.steps().stream()).filter(FlowStep::enabled).map(FlowStep::triggerRule)
                        .anyMatch(rule -> rule.enabled() && rule.inheritsProfileSession() && rule.matchesRequest(traffic.toolTypeName(),
                                traffic.method(), traffic.host(), traffic.path(), null, traffic.headers(), traffic.body())), trafficOrigin); // query unknown here: query-based criteria pass, so capture stays permissive
        // Resend a live request once after the user's "session lost" conditions trigger re-auth.
        // Corestra-origin sends are skipped by this handler and Auto Trigger, so there is no loop.
        sessionHttpHandler.setRetrySender(new MontoyaHttpClient(api, trafficOrigin));
        sessionHttpHandler.setLivePaused(liveSessionsPaused);
        sessionHttpHandler.setDecisions(sessionDecisions);
        var profileVariables = new dev.nquangit.corestra.integration.ProfileVariableFill(() -> settingsRepo.load().profileVariables());
        sessionHttpHandler.setProfileVariables(profileVariables);
        sessionsPanel.setProfileVariables(profileVariables, () -> {
            if (rootPanel.viewRail().shown("Sessions")) rootPanel.viewRail().toggle("Sessions");
            rootPanel.showTab("Project");
            projectPanel.showPage("Variables");
        }, projectPanel::reloadVariables);
        projectPanel.setVariablesListener(sessionsPanel::refresh);
        // "Use for live traffic…" (Auth Profile menu/drawer, Sessions view rows): enable, scope, default 401/403, test send.
        var liveTrafficDialog = new dev.nquangit.corestra.ui.session.LiveTrafficDialog(sessionManager,
                accessUiController::authProvider, accessUiController::addDefaultFailureRules,
                flowId -> controller.flows().stream().filter(flow -> flow.id().equals(flowId))
                        .flatMap(flow -> flow.steps().stream()).map(step -> step.requestTemplate().host())
                        .filter(host -> host != null && !host.isBlank()).distinct().toList(),
                sessionHttpHandler, api);
        authenticationPanel.setLiveTrafficAction(liveTrafficDialog::open);
        sessionsPanel.setLiveTrafficAction(liveTrafficDialog::open);
        // Without an Auto Trigger that inherits the session, requests skip the per-request capture test.
        sessionHttpHandler.setInheritingTriggers(() -> controller.flows().stream().filter(FlowDefinition::enabled)
                .flatMap(flow -> flow.steps().stream()).filter(FlowStep::enabled).map(FlowStep::triggerRule)
                .anyMatch(rule -> rule.enabled() && rule.inheritsProfileSession()));
        registry.registerCloseable(sessionHttpHandler);
        api.http().registerHttpHandler(sessionHttpHandler);

        var sessionBindings = new SessionFlowBindingService(
                sessionManager, injectionService, sessionHttpHandler::takeSessionForRequest);
        bindingRef.set(sessionBindings);

        // Auto-trigger: per-step trigger rules inject flow context into matching live requests.
        AutoTriggerHttpHandler autoTriggerHttpHandler = new AutoTriggerHttpHandler(
                controller::flows, flowEngine, extractionService, injectionService, sessionBindings,
                new dev.nquangit.corestra.integration.TriggerInputService(accessRepository::profileSnapshot, Clock.systemUTC()),
                ignored -> { }, trafficOrigin); // Auto Trigger reports to CorestraLog itself
        autoTriggerHttpHandler.setSessionHandler(sessionHttpHandler);
        registry.registerCloseable(autoTriggerHttpHandler);
        // The Watch coordinator wraps Auto Trigger (never register both): BEFORE runs ahead of
        // trigger prerequisites and AFTER runs once downstream steps and aggregation are done.
        RepeaterWatchHttpHandler repeaterWatchHttpHandler = new RepeaterWatchHttpHandler(
                watchRepository::load, watchEngine, extractionService, autoTriggerHttpHandler,
                trafficOrigin, watchPanel::showResult, errorLog.sink(CorestraLog.Area.WATCH, CorestraLog.Level.WARN));
        repeaterWatchHttpHandler.setProbeContexts(watchProbeContexts);
        repeaterWatchHttpHandler.setTriggering((watch, lines, messageId) ->
                watchAccounts.triggering(watch, lines, messageId, sessionHttpHandler::sessionProfileId));
        repeaterWatchHttpHandler.setDeliveryListener(delivery -> watchPanel.showResult(delivery.result(), "Repeater",
                new dev.nquangit.corestra.ui.watch.WatchResultHistory.Trigger(
                        dev.nquangit.corestra.integration.RequestLogText.of(delivery.request()), delivery.request(), delivery.variables())));
        registry.registerCloseable(repeaterWatchHttpHandler);
        api.http().registerHttpHandler(repeaterWatchHttpHandler);

        // Shadow replay: registered after every other live handler, so it reads the final exchange and only queues it.
        // Replays go straight to Burp (never the proxy pipeline) through the actor-isolated client, marked as Corestra
        // traffic: no Session Handler, Auto Trigger, Watch or Shadow pass over them.
        var shadowStore = new dev.nquangit.corestra.shadow.ShadowStore();
        java.util.function.Supplier<dev.nquangit.corestra.shadow.ShadowConfig> shadowConfig = () -> settingsRepo.load().shadow();
        var actorPreparer = new dev.nquangit.corestra.shadow.ShadowPreparer(accessRepository, id -> authManager.ensureAuth(id, "",
                java.util.Map.of(), dev.nquangit.corestra.variable.RenderMode.STRICT), injectionService,
                new AuthInjectionRuleRenderer());
        // "Open this WebSocket as actors…": the upgrade request rendered per actor like a Shadow replay, sockets via Burp.
        var webSocketConnector = new dev.nquangit.corestra.websocket.MontoyaSocketConnector(api, trafficOrigin);
        // Sockets still open at unload (a drawer left open, a Connect in flight) are closed with the extension.
        java.util.Set<dev.nquangit.corestra.websocket.ActorSockets> liveSockets = java.util.concurrent.ConcurrentHashMap.newKeySet();
        registry.registerCloseable(() -> liveSockets.forEach(dev.nquangit.corestra.websocket.ActorSockets::close));
        contextMenu.setWebSocketActors((upgrade, anchor) -> javax.swing.SwingUtilities.invokeLater(() -> {
            var sockets = new dev.nquangit.corestra.websocket.ActorSockets(actorPreparer, webSocketConnector,
                    new dev.nquangit.corestra.websocket.ActorMessages(accessRepository, Clock.systemUTC()),
                    id -> accessRepository.authProfile(id).map(dev.nquangit.corestra.auth.AuthProfile::name).orElse(null),
                    Clock.systemUTC());
            var service = upgrade.httpService();
            var request = dev.nquangit.corestra.shadow.ShadowRequest.parse(service.secure(), service.host(), service.port(),
                    upgrade.toByteArray().getBytes());
            dev.nquangit.corestra.ui.access.ActorTestShortcut.bringToFront(rootPanel);
            liveSockets.add(sockets);
            dev.nquangit.corestra.ui.websocket.WebSocketActorsView.open(rootPanel.drawerAnchor(), sockets, request, accessUiController::activeAuthProfiles,
                    () -> liveSockets.remove(sockets));
        }));
        var shadowEngine = new dev.nquangit.corestra.shadow.ShadowEngine(shadowConfig, actorPreparer,
                dev.nquangit.corestra.shadow.ShadowHttpHandler.sender(
                        new ActorIsolatedHttpClient(new MontoyaHttpClient(api, trafficOrigin))),
                shadowStore, id -> accessRepository.authProfile(id).map(dev.nquangit.corestra.auth.AuthProfile::name).orElse(null),
                Clock.systemUTC(), Thread::sleep);
        registry.registerCloseable(shadowEngine);
        api.http().registerHttpHandler(new dev.nquangit.corestra.shadow.ShadowHttpHandler(shadowConfig,
                url -> api.scope().isInScope(url), trafficOrigin, shadowEngine,
                new dev.nquangit.corestra.shadow.ShadowDecider.Deduper(), Clock.systemUTC()));
        var shadowPanel = new dev.nquangit.corestra.ui.shadow.ShadowPanel(shadowStore, shadowEngine, shadowConfig,
                config -> settingsRepo.save(settingsRepo.load().withShadow(config)), () -> {
                    return dev.nquangit.corestra.auth.AuthProfile.anonymousLast(accessRepository.authProfiles()).stream()
                            .filter(profile -> !accessUiController.archived(profile)
                                    || shadowConfig.get().actors().contains(profile.id())).map(profile ->
                            new dev.nquangit.corestra.ui.shadow.ShadowSettingsForm.Actor(profile.id(), accessUiController.label(profile),
                                    profile.role(), profile.enabled(), profile.anonymous())).toList();
                }, api, new dev.nquangit.corestra.ui.shadow.ShadowPanel.Destinations() {
                    @Override
                    public void repeater(dev.nquangit.corestra.shadow.ShadowStore.Row row, byte[] request, String tabName) {
                        api.repeater().sendToRepeater(shadowRequest(row, request), tabName);
                    }

                    @Override
                    public void manualTesting(dev.nquangit.corestra.shadow.ShadowStore.Row row, java.awt.Component anchor) {
                        flowSender.choose(flowSender.manual(), List.of(burp.api.montoya.http.message.HttpRequestResponse
                                .httpRequestResponse(shadowRequest(row, row.original().request()),
                                        burp.api.montoya.http.message.responses.HttpResponse.httpResponse(
                                                burp.api.montoya.core.ByteArray.byteArray(row.original().response())))), anchor);
                    }
                });
        registry.registerCloseable(shadowPanel);
        rootPanel.installShadow(shadowPanel, api);

        registry.registerCloseable(prompts);
        registry.registerCloseable(dev.nquangit.corestra.diagnostics.UiWatchdog.start());
        return registry;
    }

    /** A stored Shadow request as a Burp request to its row's service. */
    private static burp.api.montoya.http.message.requests.HttpRequest shadowRequest(
            dev.nquangit.corestra.shadow.ShadowStore.Row row, byte[] raw) {
        return burp.api.montoya.http.message.requests.HttpRequest.httpRequest(
                burp.api.montoya.http.HttpService.httpService(row.host(), row.port(), row.secure()),
                burp.api.montoya.core.ByteArray.byteArray(raw));
    }

    /** The stored Log record level; missing or invalid values fall back to the default (INFO). */
    static CorestraLog.Level recordLevel(String stored) {
        if (stored != null) {
            for (CorestraLog.Level level : CorestraLog.Level.values()) {
                if (level.name().equalsIgnoreCase(stored.strip())) return level;
            }
        }
        return CorestraLog.DEFAULT_RECORD_LEVEL;
    }

    /**
     * Records failed flow runs (not user-cancelled prompts) as ERRORs in the Log tab, with the run id, failed step
     * (position and name), HTTP status and failure type when known. Runs on the flow's thread, so the entry carries
     * the run's trace.
     */
    static java.util.function.Consumer<dev.nquangit.corestra.flow.execution.ExecutionResult> failedRuns(
            CorestraLog log, CorestraLog.Area area,
            dev.nquangit.corestra.flow.execution.FlowDefinitionResolver flows) {
        return result -> {
            if (result.success() || InteractionAbortedException.isAborted(result.failureMessage())) return;
            if (result.stepRecords().stream().anyMatch(record ->
                    record.failureType() == dev.nquangit.corestra.flow.execution.ExecutionFailureType.RENDERED)) return; // Render, not a failure
            var failed = result.stepRecords().stream().filter(record -> !record.success()).reduce((a, b) -> b).orElse(null);
            String step = null;
            Integer status = null;
            String failure = null;
            if (failed != null) {
                step = "(deleted step)";
                List<FlowStep> steps = flows.resolve(result.flowId()).map(FlowDefinition::steps).orElse(List.of());
                for (int i = 0; i < steps.size(); i++) {
                    if (steps.get(i).id().equals(failed.stepId())) step = "#" + (i + 1) + " " + steps.get(i).name();
                }
                status = failed.responseStatusCode() > 0 ? failed.responseStatusCode() : null;
                var type = failed.failureType();
                failure = type == dev.nquangit.corestra.flow.execution.ExecutionFailureType.UNKNOWN ? null : type.name();
            }
            boolean stoppedByUser = "Run stopped".equals(result.failureMessage()); // FlowEngine, after Stop
            log.log(stoppedByUser ? CorestraLog.Level.INFO : CorestraLog.Level.ERROR, area, result.flowName(), result.failureMessage(), CorestraLog.details(
                    "run", result.finalContext().map(context -> context.runId()).orElse(null),
                    "step", step, "status", status, "failure", failure));
        };
    }

    private static void seedDefaultFlow(FlowWorkspaceController controller) {
        if (!controller.flows().isEmpty()) {
            return;
        }
        FlowDefinition defaultFlow = new FlowDefinition(
                UUID.randomUUID().toString(),
                "New Flow",
                "",
                true,
                List.of(),
                FlowRuleSet.empty(),
                AggregationPlan.disabled(),
                FlowTriggerConfig.none());
        controller.addFlow(defaultFlow);
        controller.setActiveFlow(defaultFlow);
    }
}
