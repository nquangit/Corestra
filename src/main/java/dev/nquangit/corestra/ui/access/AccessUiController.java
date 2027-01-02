package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.util.Groups;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.dependency.SetupSuggestionEngine;
import dev.nquangit.corestra.access.dependency.SetupSuggestionResult;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.flow.AccessTargetType;
import dev.nquangit.corestra.access.flow.FlowMatrixRowsFromFlowRequest;
import dev.nquangit.corestra.access.flow.FlowMatrixRowsFromFlowResult;
import dev.nquangit.corestra.access.flow.FlowInjectionOverride;
import dev.nquangit.corestra.access.flow.FlowStepMatrixSelection;
import dev.nquangit.corestra.access.flow.FlowTargetHasher;
import dev.nquangit.corestra.access.flow.FlowTargetRunMode;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.id.UuidAccessIdGenerator;
import dev.nquangit.corestra.access.importer.AccessTemplateImportService;
import dev.nquangit.corestra.access.importer.ImportOptions;
import dev.nquangit.corestra.access.importer.ImportResult;
import dev.nquangit.corestra.access.importer.ImportSource;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.MatrixGenerationRequest;
import dev.nquangit.corestra.access.matrix.MatrixGenerationResult;
import dev.nquangit.corestra.access.matrix.MatrixGenerator;
import dev.nquangit.corestra.access.matrix.MatrixGenerationStrategy;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.matrix.SetupConfig;
import dev.nquangit.corestra.access.matrix.SetupMode;
import dev.nquangit.corestra.access.postcheck.PostCheckRequest;
import dev.nquangit.corestra.access.race.RaceRunConfig;
import dev.nquangit.corestra.access.race.RaceRunResult;
import dev.nquangit.corestra.access.race.RaceRunner;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.report.FindingDraft;
import dev.nquangit.corestra.access.report.FindingDraftBuilder;
import dev.nquangit.corestra.access.report.SavedFindingDraft;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.retest.RetestEntry;
import dev.nquangit.corestra.access.evaluate.OwnerDiff;
import dev.nquangit.corestra.http.answer.AnswerRules;
import dev.nquangit.corestra.http.diff.DiffIgnoreRules;
import dev.nquangit.corestra.http.diff.IgnoredEverywhere;
import dev.nquangit.corestra.http.diff.ResponseDiff;
import dev.nquangit.corestra.http.diff.RawHttpMessage;
import dev.nquangit.corestra.access.scenario.ScenarioInstance;
import dev.nquangit.corestra.access.runner.AccessPlanListener;
import dev.nquangit.corestra.access.runner.AccessPlanPreview;
import dev.nquangit.corestra.access.runner.AccessPlanRunConfig;
import dev.nquangit.corestra.access.runner.AccessPlanRunner;
import dev.nquangit.corestra.access.runner.AccessPlanSummary;
import dev.nquangit.corestra.access.runner.AccessRunResult;
import dev.nquangit.corestra.access.runner.PlanSafetySummary;
import dev.nquangit.corestra.access.runner.PlanValidationIssue;
import dev.nquangit.corestra.access.runner.PlanValidationSeverity;
import dev.nquangit.corestra.access.runner.SingleAccessTestRunner;
import dev.nquangit.corestra.access.template.AccessRequestTemplateAnalyzer;
import dev.nquangit.corestra.access.template.AccessRequestTemplateFactory;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.access.template.OperationType;
import dev.nquangit.corestra.access.template.RequestTemplateHasher;
import dev.nquangit.corestra.access.template.RenderedAccessRequest;
import dev.nquangit.corestra.access.teardown.TeardownMode;
import dev.nquangit.corestra.access.validation.AccessProjectValidator;
import dev.nquangit.corestra.access.validation.AccessValidationReport;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.ScopedVariableRef;
import dev.nquangit.corestra.variable.ScopedVariableStore;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.variable.VariableScope;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.util.Duplicates;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Coordinates the minimal Access Testing UI with the in-memory access repository.
 */
public final class AccessUiController {
    private final InMemoryAccessRepository repository;
    private final AccessIdGenerator idGenerator;
    private final AccessRequestTemplateRenderer templateRenderer;
    private final AccessScopedVariableStoreFactory storeFactory;
    private final SingleAccessTestRunner runner;
    private final AccessPlanRunner planRunner;
    private final MatrixGenerator matrixGenerator;
    private final SetupSuggestionEngine setupSuggestionEngine;
    private final FindingDraftBuilder findingDraftBuilder;
    private final AccessProjectValidator validator;
    private final RaceRunner raceRunner;
    private final AccessTemplateImportService importService;
    private final Supplier<List<FlowDefinition>> flowSupplier;
    private final Consumer<FlowDefinition> flowUpdater;
    private volatile Consumer<List<FlowDefinition>> flowAdder;
    private volatile AnswerRules.Store answerRules;
    private volatile IgnoredEverywhere ignoredEverywhere = new IgnoredEverywhere(null);
    private volatile java.util.function.Function<String, String> urlFetcher;
    private final FlowTargetHasher flowTargetHasher = new FlowTargetHasher();
    private volatile Consumer<AuthProfile> authProfileCreatedListener = ignored -> { };
    private volatile java.util.function.BiConsumer<AuthProfile, AuthProfile> authProfileEditedListener = (before, after) -> { };
    private volatile Consumer<String> authProfileDeletedListener = ignored -> { };

    /**
     * Creates an access UI controller with default rendering services.
     *
     * @param repository in-memory access repository
     */
    public AccessUiController(InMemoryAccessRepository repository) {
        this(
                repository,
                new UuidAccessIdGenerator(),
                new AccessRequestTemplateRenderer(new TemplateRenderer(
                        new VariableResolver(new DefaultRuntimeValueProvider()))),
                new AccessScopedVariableStoreFactory(),
                null,
                null);
    }

    /**
     * Creates an access UI controller.
     *
     * @param repository in-memory access repository
     * @param idGenerator identifier generator
     * @param templateRenderer access template renderer
     * @param storeFactory scoped variable store factory
     */
    public AccessUiController(
            InMemoryAccessRepository repository,
            AccessIdGenerator idGenerator,
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory) {
        this(repository, idGenerator, templateRenderer, storeFactory, null, null);
    }

    /**
     * Creates an access UI controller.
     *
     * @param repository in-memory access repository
     * @param idGenerator identifier generator
     * @param templateRenderer access template renderer
     * @param storeFactory scoped variable store factory
     * @param runner manual single test runner
     */
    public AccessUiController(
            InMemoryAccessRepository repository,
            AccessIdGenerator idGenerator,
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            SingleAccessTestRunner runner) {
        this(repository, idGenerator, templateRenderer, storeFactory, runner, null);
    }

    /**
     * Creates an access UI controller.
     *
     * @param repository in-memory access repository
     * @param idGenerator identifier generator
     * @param templateRenderer access template renderer
     * @param storeFactory scoped variable store factory
     * @param runner manual single test runner
     * @param planRunner sequential plan runner
     */
    public AccessUiController(
            InMemoryAccessRepository repository,
            AccessIdGenerator idGenerator,
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            SingleAccessTestRunner runner,
            AccessPlanRunner planRunner) {
        this(repository, idGenerator, templateRenderer, storeFactory, runner, planRunner, () -> List.of(), null, null);
    }

    /**
     * Creates an access UI controller.
     *
     * @param repository in-memory access repository
     * @param idGenerator identifier generator
     * @param templateRenderer access template renderer
     * @param storeFactory scoped variable store factory
     * @param runner manual single test runner
     * @param planRunner sequential plan runner
     * @param flowSupplier supplier for persisted flow definitions
     */
    public AccessUiController(
            InMemoryAccessRepository repository,
            AccessIdGenerator idGenerator,
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            SingleAccessTestRunner runner,
            AccessPlanRunner planRunner,
            Supplier<List<FlowDefinition>> flowSupplier) {
        this(repository, idGenerator, templateRenderer, storeFactory, runner, planRunner, flowSupplier, null, null);
    }

    /**
     * Creates an access UI controller.
     *
     * @param repository in-memory access repository
     * @param idGenerator identifier generator
     * @param templateRenderer access template renderer
     * @param storeFactory scoped variable store factory
     * @param runner manual single test runner
     * @param planRunner sequential plan runner
     * @param flowSupplier supplier for persisted flow definitions
     * @param raceRunner explicit race runner
     */
    public AccessUiController(
            InMemoryAccessRepository repository,
            AccessIdGenerator idGenerator,
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            SingleAccessTestRunner runner,
            AccessPlanRunner planRunner,
            Supplier<List<FlowDefinition>> flowSupplier,
            RaceRunner raceRunner) {
        this(repository, idGenerator, templateRenderer, storeFactory, runner, planRunner,
                flowSupplier, raceRunner, null);
    }

    /**
     * Creates an access UI controller with read/write Flowise integration.
     *
     * @param repository in-memory access repository
     * @param idGenerator identifier generator
     * @param templateRenderer access template renderer
     * @param storeFactory scoped variable store factory
     * @param runner manual single test runner
     * @param planRunner sequential plan runner
     * @param flowSupplier supplier for persisted flow definitions
     * @param raceRunner explicit race runner
     * @param flowUpdater callback used for explicit flow migrations, or {@code null} when read-only
     */
    public AccessUiController(
            InMemoryAccessRepository repository,
            AccessIdGenerator idGenerator,
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            SingleAccessTestRunner runner,
            AccessPlanRunner planRunner,
            Supplier<List<FlowDefinition>> flowSupplier,
            RaceRunner raceRunner,
            Consumer<FlowDefinition> flowUpdater) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.templateRenderer = Objects.requireNonNull(templateRenderer, "templateRenderer");
        this.storeFactory = Objects.requireNonNull(storeFactory, "storeFactory");
        this.runner = runner;
        this.planRunner = planRunner;
        this.matrixGenerator = new MatrixGenerator(idGenerator);
        this.setupSuggestionEngine = new SetupSuggestionEngine();
        this.findingDraftBuilder = new FindingDraftBuilder();
        this.validator = new AccessProjectValidator();
        this.raceRunner = raceRunner;
        this.importService = new AccessTemplateImportService(idGenerator);
        this.flowSupplier = Objects.requireNonNull(flowSupplier, "flowSupplier");
        this.flowUpdater = flowUpdater;
    }

    /**
     * Returns auth providers in UI order.
     *
     * @return auth providers
     */
    public List<AuthProvider> authProviders() {
        return repository.authProviders();
    }

    /** Auth Providers a picker offers: without the archived ones. */
    public List<AuthProvider> activeAuthProviders() {
        return repository.authProviders().stream().filter(provider -> !provider.archived()).toList();
    }

    /** Provider choices of a profile form; an archived provider only when it is {@code currentId}. */
    List<AuthProviderOption> authProviderOptions(String currentId) {
        java.util.ArrayList<AuthProviderOption> options = new java.util.ArrayList<>();
        options.add(AuthProviderOption.manual());
        repository.authProviders().stream().filter(provider -> !provider.archived() || provider.id().equals(currentId))
                .forEach(provider -> options.add(AuthProviderOption.from(provider)));
        return List.copyOf(options);
    }

    /**
     * Returns auth profiles in UI order.
     *
     * @return auth profiles
     */
    public List<AuthProfile> authProfiles() {
        return repository.authProfiles();
    }

    /** Auth Profiles a picker offers, group by group: without the archived ones (archived themselves or with their Auth Provider). */
    public List<AuthProfile> activeAuthProfiles() {
        return Groups.ordered(repository.authProfiles().stream().filter(profile -> !archived(profile)).toList(), AuthProfile::group);
    }

    /** {@link #activeAuthProfiles}, plus the archived {@code selectedId} a form already uses. */
    public List<AuthProfile> activeAuthProfiles(String selectedId) {
        return Groups.ordered(repository.authProfiles().stream()
                .filter(profile -> !archived(profile) || profile.id().equals(selectedId)).toList(), AuthProfile::group);
    }

    /** Whether the profile, or its Auth Provider, is archived. */
    public boolean archived(AuthProfile profile) {
        return !repository.archivedReason(profile).isEmpty();
    }

    /** The profile's name with its group, and "(archived)" when it is out of use. */
    public String label(AuthProfile profile) {
        return profile.label() + (archived(profile) ? " (archived)" : "");
    }

    /** The group (company) of who owns the data, "" without an owner or group. */
    public String group(DataProfile data) {
        return authProfile(data.ownerAuthProfileId()).map(AuthProfile::group).orElse("");
    }

    /** The data profile's name with the group of its owner: two companies may both have "Accounts". */
    public String label(DataProfile data) {
        return AuthProfile.label(data.name(), group(data));
    }

    /** The groups (companies) the Auth Profiles are in, in alphabetical order. */
    public List<String> authProfileGroups() {
        java.util.TreeSet<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        repository.authProfiles().stream().map(AuthProfile::group).filter(group -> !group.isEmpty()).forEach(names::add);
        return List.copyOf(names);
    }

    /** The stored spelling of a typed group name: "acme corp" joins an existing "ACME Corp" that another profile is in. */
    private String groupAsStored(String typed, String exceptProfileId) {
        String name = AuthProfile.groupName(typed);
        return repository.authProfiles().stream().filter(profile -> !profile.id().equals(exceptProfileId))
                .map(AuthProfile::group).filter(name::equalsIgnoreCase).findFirst().orElse(name);
    }

    /** Puts Auth Profiles in a group ("" = in none). Display only: names, sessions and the order of both lists stay. */
    public void setAuthProfileGroup(java.util.Collection<String> profileIds, String group) {
        ensureEditable();
        String name = groupAsStored(group, "");
        changeGroup(profile -> profileIds.contains(profile.id()), name);
    }

    /** Renames a group for everyone in it; a name that another group has joins the two. */
    public void renameAuthProfileGroup(String from, String to) {
        ensureEditable();
        String name = normalizeRequiredText(AuthProfile.groupName(to), "group name");
        // only its own members have it: a change of upper and lower case is a rename too
        String joined = repository.authProfiles().stream().map(AuthProfile::group)
                .filter(group -> !group.equalsIgnoreCase(from) && group.equalsIgnoreCase(name)).findFirst().orElse(name);
        changeGroup(profile -> profile.group().equalsIgnoreCase(from), joined);
    }

    private void changeGroup(java.util.function.Predicate<AuthProfile> whose, String group) {
        List<AuthProfile> changed = repository.authProfiles().stream()
                .filter(profile -> !profile.anonymous() && whose.test(profile) && !profile.group().equals(group)).toList();
        if (changed.isEmpty()) return;
        changed.forEach(profile -> repository.saveAuthProfile(profile.withGroup(group)));
        archiveListener.run();
    }

    private Runnable archiveListener = () -> { };

    /** Sets the callback run after an Auth Provider or Auth Profile was archived, restored or moved to another group. */
    public void setArchiveListener(Runnable listener) {
        archiveListener = Objects.requireNonNull(listener, "listener");
    }

    /** Archives or restores an Auth Provider; its Auth Profiles follow without being changed. */
    public void setAuthProviderArchived(String id, boolean archived) {
        ensureEditable();
        AuthProvider provider = repository.authProvider(id)
                .orElseThrow(() -> new IllegalArgumentException("Auth provider not found: " + id));
        repository.saveAuthProvider(provider.withArchived(archived));
        archiveChanged("Auth Provider", provider.name(), archived);
    }

    /** Archives or restores one Auth Profile; its linked Session profile follows without being changed. */
    public void setAuthProfileArchived(String id, boolean archived) {
        ensureEditable();
        AuthProfile profile = repository.authProfile(id)
                .orElseThrow(() -> new IllegalArgumentException("Auth profile not found: " + id));
        requireNotAnonymous(profile, "archived on its own");
        repository.saveAuthProfile(profile.withArchived(archived));
        archiveChanged("Auth Profile", profile.name(), archived);
    }

    private void archiveChanged(String kind, String name, boolean archived) {
        dev.nquangit.corestra.diagnostics.CorestraLog.info(dev.nquangit.corestra.diagnostics.CorestraLog.Area.AUTH, kind,
                (archived ? "Archived " : "Restored ") + kind + " '" + name + "'", null);
        archiveListener.run();
    }

    /**
     * Returns data profiles in UI order.
     *
     * @return data profiles
     */
    public List<DataProfile> dataProfiles() {
        return repository.dataProfiles();
    }

    /** Returns a consistent profile-only snapshot for input selection and validation. */
    public AccessWorkspace profileSnapshot() { return repository.profileSnapshot(); }

    /**
     * Returns access templates in UI order.
     *
     * @return access templates
     */
    public List<AccessRequestTemplate> templates() {
        return repository.templates();
    }

    /**
     * Returns access flow targets in UI order.
     *
     * @return access flow targets
     */
    public List<AccessFlowTarget> flowTargets() {
        return repository.flowTargets();
    }

    /**
     * Returns matrix test cases in UI order.
     *
     * @return access test cases
     */
    public List<AccessTestCase> testCases() {
        return repository.testCases();
    }

    /**
     * Returns access test results in UI order.
     *
     * @return access test results
     */
    public List<AccessTestResult> results() {
        return repository.results();
    }

    /**
     * Returns the kept runs of one matrix row, newest first.
     *
     * @param testCaseId matrix row id
     * @return kept results, newest first
     */
    public List<AccessTestResult> resultHistory(String testCaseId) {
        return repository.resultHistory(testCaseId);
    }

    /**
     * Returns the latest saved plan summary.
     *
     * @return latest plan summary, or empty
     */
    public Optional<AccessPlanSummary> latestPlanSummary() {
        return repository.latestSummary();
    }

    /**
     * Returns scenario instances in UI order.
     *
     * @return scenario instances
     */
    public List<ScenarioInstance> scenarios() {
        return repository.scenarios();
    }

    /**
     * Returns evaluation profiles in UI order.
     *
     * @return evaluation profiles
     */
    public List<EvaluationProfile> evaluationProfiles() {
        return repository.evaluationProfiles();
    }

    /**
     * Validates the current access workspace snapshot without mutating it.
     *
     * @return validation report
     */
    public AccessValidationReport validateAccessWorkspace() {
        return validator.validate(repository.snapshot(), flows());
    }

    /**
     * Returns flow definitions available for setup suggestions.
     *
     * @return flow definitions
     */
    public List<FlowDefinition> flows() {
        return List.copyOf(flowSupplier.get());
    }

    /** The credentials a user of an Auth Provider has to bring (key → TOTP secret or not); none for Manual or a deleted one. */
    java.util.Map<String, Boolean> credentialInputs(String providerId) {
        return repository.authProvider(providerId)
                .map(provider -> dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.credentialInputs(provider, flows()))
                .orElse(java.util.Map.of());
    }

    /** Returns whether this controller can persist an explicit Flowise migration. */
    public boolean canUpdateFlows() {
        return flowUpdater != null;
    }

    /** Whether whoami checks can be sent from here (a runner is wired). */
    public boolean canCheckWhoami() {
        return runner != null;
    }

    /** Logs {@code profileId} in when needed and sends {@code provider}'s whoami request as it. Call off the EDT. */
    public dev.nquangit.corestra.access.runner.SingleAccessTestRunner.WhoamiResult checkWhoami(String profileId, AuthProvider provider) {
        if (runner == null) throw new IllegalStateException("Whoami checks are not available in this UI context");
        return runner.checkWhoami(profileId, provider, repository.snapshot(), Map.of());
    }

    /** Installs how new Flowise flows are added, all or none (bootstrap: the Flowise controller); null = templates unavailable. */
    public void setFlowAdder(Consumer<List<FlowDefinition>> adder) {
        this.flowAdder = adder;
    }

    /** Whether new Flowise flows can be added from here (Auth Provider templates). */
    public boolean canAddFlows() {
        return flowAdder != null;
    }

    /** Adds new flows to Flowise in one save. */
    public void addFlows(List<FlowDefinition> flows) {
        ensureEditable();
        if (flowAdder == null) throw new IllegalStateException("Flowise is not available in this UI context");
        flowAdder.accept(List.copyOf(flows));
    }

    /** Installs the one-shot GET used by OIDC discovery (url → response body); null = discovery unavailable. */
    public void setUrlFetcher(java.util.function.Function<String, String> fetcher) {
        this.urlFetcher = fetcher;
    }

    /** The OIDC discovery fetcher, or null. Call it off the EDT. */
    public java.util.function.Function<String, String> urlFetcher() {
        return urlFetcher;
    }

    /** Persists a replacement flow through the authoritative Flowise controller. */
    public void updateFlow(FlowDefinition flow) {
        ensureEditable();
        if (flowUpdater == null) {
            throw new IllegalStateException("Flow updates are not available in this UI context");
        }
        flowUpdater.accept(Objects.requireNonNull(flow, "flow"));
    }

    /**
     * Finds evidence by result id.
     *
     * @param resultId result id
     * @return matching evidence
     */
    public Optional<AccessEvidence> evidenceByResultId(String resultId) {
        if (resultId == null || resultId.isBlank()) {
            return Optional.empty();
        }
        return repository.evidenceByResultId(resultId);
    }

    private volatile dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer requestPreparer;

    /** Wires the render-only preparer (no fresh-TOTP wait) used by "Send to Repeater as …" (bootstrap). */
    public void setRequestPreparer(dev.nquangit.corestra.access.runner.AccessTargetRequestPreparer preparer) {
        requestPreparer = preparer;
    }

    /**
     * Renders a request-template row's request as another actor, with that actor's current auth state, its provider's
     * injection and signing and the row's Data Profile. Nothing is sent and no login runs.
     *
     * @throws IllegalArgumentException when the row is not a request-template row or a part is missing
     */
    public dev.nquangit.corestra.access.runner.PreparedAccessRequest renderRowAs(String testCaseId, String authProfileId) {
        var preparer = requestPreparer;
        if (preparer == null) throw new IllegalStateException("Request rendering is not configured");
        AccessTestCase row = repository.testCase(testCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Matrix row not found"));
        if (row.targetType() != AccessTargetType.REQUEST_TEMPLATE) {
            throw new IllegalArgumentException("Only request-template rows can be rendered as another actor;"
                    + " flow-target rows run several steps");
        }
        AccessRequestTemplate template = repository.template(row.templateId())
                .orElseThrow(() -> new IllegalArgumentException("The row's template was deleted"));
        AuthProfile actor = repository.authProfile(authProfileId)
                .orElseThrow(() -> new IllegalArgumentException("Auth Profile not found"));
        AuthProvider provider = actor.anonymous() ? repository.authProvider(actor.anonymousOf()).orElse(null)
                : actor.manualAuth() ? null : repository.authProvider(actor.providerId()).orElse(null);
        DataProfile data = repository.dataProfile(row.target().dataProfileId()).orElse(null);
        return preparer.prepare(template, actor, provider, data, Map.of(), Map.of(), Map.of(), RenderMode.STRICT, List.of());
    }

    /** The stored request of a row's target (its template, or the flow target's target step), for host/port/scheme. */
    public Optional<StoredRequestTemplate> targetRequest(String testCaseId) {
        AccessTestCase row = repository.testCase(testCaseId).orElse(null);
        if (row == null) return Optional.empty();
        if (row.targetType() == AccessTargetType.REQUEST_TEMPLATE) {
            return repository.template(row.templateId()).map(AccessRequestTemplate::baseRequest);
        }
        String stepId = row.targetStepId();
        List<FlowStep> steps = repository.flowTarget(row.flowTargetId())
                .map(target -> target.flowSnapshot().steps())
                .orElseGet(() -> flowSupplier.get().stream().filter(flow -> flow.id().equals(row.flowId()))
                        .findFirst().map(FlowDefinition::steps).orElse(List.of()));
        String target = stepId == null || stepId.isBlank()
                ? repository.flowTarget(row.flowTargetId()).map(AccessFlowTarget::targetStepId).orElse("") : stepId;
        return steps.stream().filter(step -> step.id().equals(target)).findFirst().map(FlowStep::requestTemplate);
    }

    /**
     * Builds a finding draft for one access test result using redacted evidence.
     *
     * @param resultId result id
     * @return generated finding draft
     */
    public FindingDraft createFindingDraft(String resultId) {
        AccessTestResult result = repository.result(resultId)
                .orElseThrow(() -> new IllegalArgumentException("Result not found"));
        return findingDraftBuilder.build(result, repository.evidenceByResultId(result.id()), repository.snapshot());
    }

    /**
     * Finds a saved Markdown finding draft for a result.
     *
     * @param resultId result id
     * @return saved finding draft, or empty
     */
    public Optional<SavedFindingDraft> savedFindingDraft(String resultId) {
        if (resultId == null || resultId.isBlank()) {
            return Optional.empty();
        }
        return repository.result(resultId)
                .flatMap(result -> repository.reportDraft(result.testCaseId()))
                .filter(draft -> draft.resultId().equals(resultId));
    }

    /**
     * Saves edited Markdown for a finding draft.
     *
     * @param resultId result id
     * @param markdown edited Markdown
     * @return saved finding draft
     */
    public SavedFindingDraft saveFindingDraft(String resultId, String markdown) {
        AccessTestResult result = repository.result(resultId)
                .orElseThrow(() -> new IllegalArgumentException("Result not found"));
        SavedFindingDraft draft = new SavedFindingDraft(
                result.testCaseId(),
                result.id(),
                markdown,
                System.currentTimeMillis());
        repository.saveReportDraft(draft);
        return draft;
    }

    /**
     * Saves an auth provider from a form model.
     *
     * @param existingId existing provider id, or empty to create a new id
     * @param form form model
     * @return saved auth provider
     */
    public AuthProvider saveAuthProvider(String existingId, AuthProviderFormModel form) {
        ensureEditable();
        Objects.requireNonNull(form, "form");
        requireStored(existingId, repository::authProvider, "Auth Provider");
        String id = normalizeExistingOrNew(existingId, "provider");
        AuthProvider provider = form.toAuthProvider(id)
                .withArchived(repository.authProvider(id).map(AuthProvider::archived).orElse(false)); // not a form field
        repository.saveAuthProvider(provider);
        ensureAnonymousProfile(provider);
        return provider;
    }

    /**
     * Gives an Auth Provider without failure rules the usual "session lost" rules (status 401, status 403), as offered by
     * "Use for live traffic…"; a provider that has rules is returned unchanged.
     */
    public AuthProvider addDefaultFailureRules(String providerId) {
        ensureEditable();
        AuthProvider provider = repository.authProvider(providerId == null ? "" : providerId.strip())
                .orElseThrow(() -> new IllegalArgumentException("Auth Provider not found"));
        if (!provider.failureRules().isEmpty()) return provider;
        AuthProvider updated = provider.withFailureRules(dev.nquangit.corestra.auth.AuthFailureRule.defaultSessionLost());
        repository.saveAuthProvider(updated);
        return updated;
    }

    /** Name of an Auth Provider's Anonymous profile. */
    public static String anonymousName(String providerName) {
        return "Anonymous - " + providerName.strip();
    }

    /**
     * Gives every Auth Provider its Anonymous profile (created enabled, named after the provider); run at load so
     * projects made before Anonymous profiles get theirs. Returns how many were created or renamed.
     */
    public int ensureAnonymousProfiles() {
        int changed = 0;
        for (AuthProvider provider : repository.authProviders()) if (ensureAnonymousProfile(provider)) changed++;
        return changed;
    }

    /** Creates {@code provider}'s Anonymous profile, or renames it after the provider; true when something changed. */
    private boolean ensureAnonymousProfile(AuthProvider provider) {
        AuthProfile existing = repository.authProfiles().stream()
                .filter(profile -> profile.anonymous() && profile.anonymousOf().equals(provider.id())).findFirst().orElse(null);
        List<String> taken = repository.authProfiles().stream().filter(profile -> profile != existing)
                .map(AuthProfile::name).toList();
        String base = anonymousName(provider.name());
        String name = base;
        for (int n = 2; taken.contains(name); n++) name = base + " (" + n + ")";
        if (existing == null) {
            AuthProfile created = AuthProfile.anonymous(idGenerator.newId("auth"), name, provider.id());
            repository.saveAuthProfile(created);
            notifyAuthProfileCreated(created);
            return true;
        }
        if (existing.name().equals(name)) return false;
        AuthProfile renamed = existing.withName(name);
        repository.saveAuthProfile(renamed);
        try {
            authProfileEditedListener.accept(existing, renamed);
        } catch (RuntimeException ignored) {
            // The rename is saved; a failing follow-up must not report the save as failed.
        }
        return true;
    }

    /** Refuses an edit of a managed Anonymous profile. */
    private static void requireNotAnonymous(AuthProfile profile, String action) {
        if (profile.anonymous()) {
            throw new IllegalArgumentException("'" + profile.name() + "' is managed by its Auth Provider: it cannot be "
                    + action + ". Delete the provider to remove it.");
        }
    }

    /**
     * Deletes an auth provider.
     *
     * @param id provider id
     * @return true when deleted
     */
    public boolean deleteAuthProvider(String id) {
        ensureEditable();
        boolean deleted = repository.deleteAuthProvider(id);
        if (deleted) {
            String providerId = id.strip();
            repository.authProfiles().stream()
                    .filter(profile -> profile.anonymous() && profile.anonymousOf().equals(providerId))
                    .map(AuthProfile::id).toList()
                    .forEach(this::removeAuthProfile); // its Anonymous profile goes with it
        }
        return deleted;
    }

    /**
     * Saves an auth profile from a form model.
     *
     * @param existingId existing profile id, or empty to create a new id
     * @param form form model
     * @return saved auth profile
     */
    public AuthProfile saveAuthProfile(String existingId, AuthProfileFormModel form) {
        ensureEditable();
        Objects.requireNonNull(form, "form");
        requireStored(existingId, repository::authProfile, "Auth Profile");
        String id = normalizeExistingOrNew(existingId, "auth");
        Optional<AuthProfile> previous = repository.authProfile(id);
        previous.ifPresent(profile -> requireNotAnonymous(profile, "edited"));
        AuthProfile typed = form.toAuthProfile(id)
                .withArchived(previous.map(AuthProfile::archived).orElse(false)) // not a form field
                .withGroup(groupAsStored(form.group(), id));
        AuthProfile profile = previous.isPresent() || typed.state().expiresAtEpochMillis() == 0L
                ? withExpiryOfItsValues(previous.map(AuthProfile::state).orElse(AuthState.empty()), typed) : typed;
        repository.saveAuthProfile(profile);
        boolean newValues = previous.isEmpty() || !sameValues(previous.get().state(), profile.state());
        if (newValues) AuthManager.warnEndedJwt(profile.name(), profile.state(), repository.authProvider(profile.providerId()).orElse(null), System.currentTimeMillis());
        if (previous.isPresent() && !previous.get().group().equals(profile.group())) archiveListener.run();
        if (previous.isEmpty()) notifyAuthProfileCreated(profile);
        else if (newValues || !previous.get().name().equals(profile.name())) {
            try {
                authProfileEditedListener.accept(previous.get(), profile);
            } catch (RuntimeException ignored) {
                // The Auth Profile is already saved; a failing follow-up must not report the save as failed.
            }
        }
        return profile;
    }

    /** {@link AuthManager#endedJwtNote} for a stored profile. */
    Optional<String> endedJwtNote(AuthProfile profile) {
        return AuthManager.endedJwtNote(profile.state(), repository.authProvider(profile.providerId()).orElse(null), System.currentTimeMillis());
    }

    private static boolean sameValues(AuthState a, AuthState b) {
        return a.variables().equals(b.variables()) && a.headers().equals(b.headers()) && a.cookies().equals(b.cookies());
    }

    /** The form shows no expiry, so the one it carries is never the user's choice. */
    private AuthProfile withExpiryOfItsValues(AuthState old, AuthProfile typed) {
        AuthState state = typed.state();
        long expiry = AuthManager.editedExpiry(old, state, repository.authProvider(typed.providerId()).orElse(null), System.currentTimeMillis());
        return expiry == state.expiresAtEpochMillis() ? typed : typed.withState(
                new AuthState(state.variables(), state.headers(), state.cookies(), expiry, state.lastUpdatedAtEpochMillis()));
    }

    /**
     * Sets the callback run after the user creates a new Auth Profile (form, Flowise credential editor,
     * duplicate or blank template). Imports, edits and runtime state updates do not trigger it.
     */
    public void setAuthProfileCreatedListener(Consumer<AuthProfile> listener) {
        authProfileCreatedListener = Objects.requireNonNull(listener, "listener");
    }

    /** Sets the callback run after a form save renames an existing Auth Profile or changes its session values (before, after). */
    public void setAuthProfileEditedListener(java.util.function.BiConsumer<AuthProfile, AuthProfile> listener) {
        authProfileEditedListener = Objects.requireNonNull(listener, "listener");
    }

    private void notifyAuthProfileCreated(AuthProfile profile) {
        try {
            authProfileCreatedListener.accept(profile);
        } catch (RuntimeException ignored) {
            // The Auth Profile is already saved; a failing follow-up must not report the save as failed.
        }
    }

    /**
     * Adds or replaces one credential on an existing profile, or creates a new profile.
     * This is the narrow integration used by the Flowise injection editor.
     */
    public AuthProfile saveCredentialValue(
            String existingId,
            String newProfileName,
            String role,
            String providerId,
            String credentialKey,
            String value) {
        ensureEditable();
        String key = normalizeScopedKey(credentialKey, "credentials.", "credential");
        AuthProfile current = existingId == null || existingId.isBlank()
                ? null
                : repository.authProfile(existingId.strip()).orElseThrow(
                        () -> new IllegalArgumentException("Auth profile not found: " + existingId));
        if (current != null) requireNotAnonymous(current, "given credentials");
        LinkedHashMap<String, String> credentials = new LinkedHashMap<>(
                current == null ? Map.of() : current.credentials());
        credentials.put(key, Objects.requireNonNullElse(value, ""));
        AuthProfile saved = current == null
                ? new AuthProfile(
                        normalizeExistingOrNew("", "auth"),
                        normalizeRequiredText(newProfileName, "profile name"),
                        role,
                        normalizeProviderForSave(providerId),
                        credentials,
                        AuthState.empty(),
                        true)
                : current.withCredentials(credentials);
        repository.saveAuthProfile(saved);
        if (current == null) notifyAuthProfileCreated(saved);
        return saved;
    }

    /** Clears cached tokens, headers, cookies, and expiry while preserving actor credentials. */
    public AuthProfile clearAuthProfileState(String id) {
        ensureEditable();
        String normalizedId = id == null ? "" : id.strip();
        if (normalizedId.isEmpty()) {
            throw new IllegalArgumentException("authProfileId must not be blank");
        }
        AuthProfile current = repository.authProfile(normalizedId)
                .orElseThrow(() -> new IllegalArgumentException("Auth profile not found: " + id));
        if (current.anonymous()) return current; // keeps no state
        SessionActions actions = sessionActions;
        if (actions != null) {
            // Through Session Handler: actor lock, new generation, change event (a direct write skipped all three).
            var result = actions.run(normalizedId, dev.nquangit.corestra.session.SessionAction.CLEAR);
            if (result.succeeded()) return repository.authProfile(normalizedId).orElse(current);
        }
        AuthProfile cleared = current.withState(AuthState.empty());
        repository.saveAuthProfile(cleared);
        return cleared;
    }

    /**
     * Deletes an auth profile.
     *
     * @param id profile id
     * @return true when deleted
     */
    public boolean deleteAuthProfile(String id) {
        ensureEditable();
        AuthProfile existing = repository.authProfile(id == null ? "" : id.strip()).orElse(null);
        if (existing != null && existing.anonymous() && repository.authProvider(existing.anonymousOf()).isPresent()) {
            requireNotAnonymous(existing, "deleted on its own");
        }
        return removeAuthProfile(id);
    }

    private boolean removeAuthProfile(String id) {
        boolean deleted = repository.deleteAuthProfile(id);
        if (deleted) {
            try {
                authProfileDeletedListener.accept(id.strip());
            } catch (RuntimeException ignored) {
                // The Auth Profile is already gone; a failing follow-up must not report the delete as failed.
            }
        }
        return deleted;
    }

    /** Sets the callback run with the id of each Auth Profile the user deletes (row delete or Clear all). */
    public void setAuthProfileDeletedListener(Consumer<String> listener) {
        authProfileDeletedListener = Objects.requireNonNull(listener, "listener");
    }

    /** On-demand session actions for one Auth Profile (installed by bootstrap from {@code SessionManager}). */
    public interface SessionActions {
        java.util.Map<dev.nquangit.corestra.session.SessionAction, String> problems(String authProfileId);

        dev.nquangit.corestra.session.SessionAuthenticationResult run(String authProfileId,
                                                                      dev.nquangit.corestra.session.SessionAction action);
    }

    private volatile SessionActions sessionActions;

    /** Installs the session actions the Auth Profiles table offers. */
    public void setSessionActions(SessionActions actions) {
        sessionActions = Objects.requireNonNull(actions, "actions");
    }

    private volatile java.util.function.Function<String, List<String>> sessionFlowUsers = ignored -> List.of();

    /** Installs the lookup: flow id → the standalone Session profiles that log in with it. */
    public void setSessionFlowUsers(java.util.function.Function<String, List<String>> lookup) {
        sessionFlowUsers = Objects.requireNonNull(lookup, "lookup");
    }

    /** Standalone Session profiles that log in with flow {@code flowId}. */
    public List<String> sessionFlowUsers(String flowId) {
        return sessionFlowUsers.apply(flowId);
    }

    private volatile java.util.function.Function<DataProfile, DataProfileUsers> dataProfileUsers = ignored -> DataProfileUsers.NONE;

    /** Installs the lookup: Data Profile → the triggers, flows and Manual Testing actors that read it. */
    public void setDataProfileUsers(java.util.function.Function<DataProfile, DataProfileUsers> lookup) {
        dataProfileUsers = Objects.requireNonNull(lookup, "lookup");
    }

    /** What reads {@code profile} outside Access Testing. */
    public DataProfileUsers dataProfileUsers(DataProfile profile) {
        return dataProfileUsers.apply(profile);
    }

    private volatile java.util.function.Function<String, List<String>> linkedSessionNames = ignored -> List.of();

    /** Installs the lookup: Auth Profile id → names of the enabled Session Handler profiles linked to it. */
    public void setLinkedSessionNames(java.util.function.Function<String, List<String>> lookup) {
        linkedSessionNames = Objects.requireNonNull(lookup, "lookup");
    }

    /** Names of the enabled Session Handler profiles linked to {@code authProfileId} (empty before bootstrap). */
    public List<String> linkedSessionNames(String authProfileId) {
        return linkedSessionNames.apply(authProfileId);
    }

    /** The installed session actions, or empty before bootstrap installs them. */
    public java.util.Optional<SessionActions> sessionActions() {
        return java.util.Optional.ofNullable(sessionActions);
    }

    /**
     * Saves a data profile from a form model.
     *
     * @param existingId existing profile id, or empty to create a new id
     * @param form form model
     * @return saved data profile
     */
    public DataProfile saveDataProfile(String existingId, DataProfileFormModel form) {
        ensureEditable();
        Objects.requireNonNull(form, "form");
        String id = normalizeExistingOrNew(existingId, "data");
        DataProfile profile = form.toDataProfile(id);
        repository.saveDataProfile(profile);
        return profile;
    }

    /** Adds or replaces one value on an existing data profile, or creates a new profile. */
    public DataProfile saveDataValue(
            String existingId,
            String newProfileName,
            String ownerAuthProfileId,
            String dataKey,
            String value) {
        ensureEditable();
        String key = normalizeScopedKey(dataKey, "data.", "data");
        DataProfile current = existingId == null || existingId.isBlank()
                ? null
                : repository.dataProfile(existingId.strip()).orElseThrow(
                        () -> new IllegalArgumentException("Data profile not found: " + existingId));
        LinkedHashMap<String, String> values = new LinkedHashMap<>(
                current == null ? Map.of() : current.values());
        values.put(key, Objects.requireNonNullElse(value, ""));
        DataProfile saved = current == null
                ? new DataProfile(
                        normalizeExistingOrNew("", "data"),
                        normalizeRequiredText(newProfileName, "profile name"),
                        normalizeOwnerProfileId(ownerAuthProfileId),
                        values,
                        true)
                : new DataProfile(
                        current.id(), current.name(), current.ownerAuthProfileId(), values, current.enabled());
        repository.saveDataProfile(saved);
        return saved;
    }

    /**
     * Deletes a data profile.
     *
     * @param id profile id
     * @return true when deleted
     */
    public boolean deleteDataProfile(String id) {
        ensureEditable();
        return repository.deleteDataProfile(id);
    }

    /**
     * Saves an evaluation profile from a form model.
     *
     * @param existingId existing profile id, or empty to create a new id
     * @param form form model
     * @return saved evaluation profile
     */
    public EvaluationProfile saveEvaluationProfile(String existingId, EvaluationProfileFormModel form) {
        ensureEditable();
        Objects.requireNonNull(form, "form");
        String id = normalizeExistingOrNew(existingId, "eval");
        EvaluationProfile profile = form.toEvaluationProfile(id);
        repository.saveEvaluationProfile(profile);
        return profile;
    }

    /**
     * Deletes an evaluation profile.
     *
     * @param id profile id
     * @return true when deleted
     */
    public boolean deleteEvaluationProfile(String id) {
        ensureEditable();
        return repository.deleteEvaluationProfile(id);
    }

    /**
     * Saves a manually entered access request template.
     *
     * @param name display name
     * @param request stored request template
     * @param metadata operation metadata
     * @return saved access request template
     */
    public AccessRequestTemplate saveManualTemplate(String name, StoredRequestTemplate request, OperationMetadata metadata) {
        ensureEditable();
        Objects.requireNonNull(request, "request");
        AccessRequestTemplate template = templateFactory().fromStoredRequest(name, request, metadata);
        repository.saveTemplate(template);
        return template;
    }

    /**
     * Replaces an existing template's name, request and operation metadata, keeping its id, source
     * flow/step, source hash and enabled state. Placeholders are recomputed from the new request.
     *
     * @param id existing template id
     * @param name display name
     * @param request stored request template
     * @param metadata operation metadata
     * @return updated template
     */
    public AccessRequestTemplate updateTemplate(
            String id,
            String name,
            StoredRequestTemplate request,
            OperationMetadata metadata) {
        ensureEditable();
        AccessRequestTemplate original = repository.template(id)
                .orElseThrow(() -> new IllegalArgumentException("Template not found: " + id));
        AccessRequestTemplate fresh = templateFactory().fromStoredRequest(name, Objects.requireNonNull(request, "request"),
                metadata);
        AccessRequestTemplate updated = new AccessRequestTemplate(
                original.id(), fresh.name(), fresh.baseRequest(), fresh.placeholders(), fresh.operationMetadata(),
                original.sourceFlowId(), original.sourceStepId(), original.sourceRequestHash(), original.enabled());
        repository.saveTemplate(updated);
        return updated;
    }

    /**
     * Saves a disabled Access Template from a captured request without modifying any Flowise flow.
     *
     * @param name display name
     * @param request captured request
     * @param metadata operation metadata
     * @return saved disabled access request template
     */
    public AccessRequestTemplate saveCapturedRequestTemplate(
            String name,
            StoredRequestTemplate request,
            OperationMetadata metadata) {
        ensureEditable();
        Objects.requireNonNull(request, "request");
        AccessRequestTemplate template = disabled(templateFactory().fromStoredRequest(name, request, metadata));
        repository.saveTemplate(template);
        return template;
    }

    /**
     * Scores every template for access-control risk and recommends strategies, highest risk first.
     * Captured responses of the template's source flow step are used for sensitive-field hints.
     *
     * @return template insights
     */
    public List<dev.nquangit.corestra.intel.access.AccessInsight> templateInsights() {
        return new dev.nquangit.corestra.intel.access.AccessInsightService()
                .analyzeAll(repository.snapshot(), this::capturedResponse);
    }

    /**
     * Replaces a template's operation metadata with the inferred one.
     *
     * @param templateId template id
     * @return updated template
     */
    public AccessRequestTemplate applyInferredOperation(String templateId) {
        ensureEditable();
        AccessRequestTemplate original = repository.template(templateId)
                .orElseThrow(() -> new IllegalArgumentException("Template not found: " + templateId));
        OperationMetadata inferred = new dev.nquangit.corestra.intel.access.OperationClassifier()
                .classify(original.baseRequest()).metadata();
        AccessRequestTemplate updated = new AccessRequestTemplate(
                original.id(), original.name(), original.baseRequest(), original.placeholders(), inferred,
                original.sourceFlowId(), original.sourceStepId(), original.sourceRequestHash(), original.enabled());
        repository.saveTemplate(updated);
        return updated;
    }

    /**
     * Replaces literal object identifiers in a template with {@code {{data.*}}} placeholders and stores
     * the original values in a Data Profile owned by the given actor.
     *
     * @param templateId template id
     * @param ownerAuthProfileId actor that owns the captured object
     * @param existingDataProfileId Data Profile to add values to, or blank to create a new one
     * @return updated template, data profile and identifiers that could not be replaced
     */
    public TemplateParameterization parameterizeTemplate(
            String templateId,
            String ownerAuthProfileId,
            String existingDataProfileId) {
        ensureEditable();
        AccessRequestTemplate original = repository.template(templateId)
                .orElseThrow(() -> new IllegalArgumentException("Template not found: " + templateId));
        var identifiers = new dev.nquangit.corestra.intel.access.ObjectIdentifierDetector()
                .detect(original.baseRequest());
        String targetDataId = existingDataProfileId == null ? "" : existingDataProfileId.strip();
        Map<String, String> existingValues = targetDataId.isEmpty() ? Map.of() : repository.dataProfile(targetDataId)
                .orElseThrow(() -> new IllegalArgumentException("Data profile not found: " + targetDataId))
                .values();
        var result = new dev.nquangit.corestra.intel.access.TemplateParameterizer()
                .parameterize(original.baseRequest(), identifiers, existingValues);
        if (result.dataValues().isEmpty()) {
            throw new IllegalArgumentException("No literal object identifiers to parameterize in " + original.name());
        }
        java.util.LinkedHashSet<dev.nquangit.corestra.variable.ScopedVariableRef> placeholders =
                new java.util.LinkedHashSet<>(original.placeholders());
        placeholders.addAll(result.addedPlaceholders());
        DataProfile data = null;
        String dataId = targetDataId;
        for (Map.Entry<String, String> value : result.dataValues().entrySet()) {
            data = saveDataValue(dataId, "Data: " + original.name(), ownerAuthProfileId,
                    "data." + value.getKey(), value.getValue());
            dataId = data.id();
        }
        AccessRequestTemplate updated = new AccessRequestTemplate(
                original.id(), original.name(), result.request(), placeholders, original.operationMetadata(),
                original.sourceFlowId(), original.sourceStepId(), original.sourceRequestHash(), original.enabled());
        repository.saveTemplate(updated);
        return new TemplateParameterization(updated, data, result.skipped());
    }

    /**
     * Result of {@link #parameterizeTemplate(String, String, String)}.
     *
     * @param template updated template
     * @param dataProfile data profile holding the original values
     * @param skipped identifiers that could not be replaced
     */
    public record TemplateParameterization(AccessRequestTemplate template, DataProfile dataProfile, List<String> skipped) {
    }

    private Optional<dev.nquangit.corestra.http.extract.HttpMessageSnapshot> capturedResponse(
            AccessRequestTemplate template) {
        if (template.sourceFlowId().isBlank() || template.sourceStepId().isBlank()) {
            return Optional.empty();
        }
        try {
            for (FlowDefinition flow : flowSupplier.get()) {
                if (!flow.id().equals(template.sourceFlowId())) {
                    continue;
                }
                for (FlowStep step : flow.steps()) {
                    if (step.id().equals(template.sourceStepId())) {
                        return dev.nquangit.corestra.intel.RawHttpMessages.responseFromBase64(step.lastResponseRaw());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Insights are advisory; a failing flow lookup only removes the sensitive-field hints.
        }
        return Optional.empty();
    }

    /**
     * Enables or disables templates, for example captured templates that are saved disabled for review.
     *
     * @param ids template ids to update; unknown ids are ignored
     * @param enabled new enabled state
     * @return number of templates whose state changed
     */
    public int setTemplatesEnabled(java.util.Collection<String> ids, boolean enabled) {
        ensureEditable();
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        int changed = 0;
        for (String id : new java.util.LinkedHashSet<>(ids)) {
            if (id == null || id.isBlank()) {
                continue;
            }
            Optional<AccessRequestTemplate> current = repository.template(id);
            if (current.isEmpty() || current.get().enabled() == enabled) {
                continue;
            }
            AccessRequestTemplate original = current.get();
            repository.saveTemplate(new AccessRequestTemplate(
                    original.id(),
                    original.name(),
                    original.baseRequest(),
                    original.placeholders(),
                    original.operationMetadata(),
                    original.sourceFlowId(),
                    original.sourceStepId(),
                    original.sourceRequestHash(),
                    enabled));
            changed++;
        }
        return changed;
    }

    /**
     * Imports templates for preview without saving them.
     *
     * @param source import source
     * @param options import options
     * @return imported template preview and diagnostics
     */
    public ImportResult previewImportedTemplates(ImportSource source, ImportOptions options) {
        return importService.importTemplates(source, options);
    }

    /**
     * Saves confirmed imported templates.
     *
     * @param templates templates selected in the import preview
     * @return saved templates and diagnostics
     */
    public ImportResult saveImportedTemplates(List<AccessRequestTemplate> templates) {
        ensureEditable();
        if (templates == null || templates.isEmpty()) {
            return new ImportResult(List.of(), List.of(), List.of(), 0);
        }
        java.util.ArrayList<AccessRequestTemplate> saved = new java.util.ArrayList<>();
        for (AccessRequestTemplate template : templates) {
            repository.saveTemplate(Objects.requireNonNull(template, "template"));
            saved.add(template);
        }
        return new ImportResult(saved, List.of(), List.of(), 0);
    }

    /**
     * Creates a disabled access template from an existing flow step.
     *
     * @param flow source flow
     * @param step source step
     * @param metadata operation metadata, or null for unknown metadata
     * @return saved disabled access request template
     */
    public AccessRequestTemplate createTemplateFromFlowStep(
            FlowDefinition flow,
            FlowStep step,
            OperationMetadata metadata) {
        ensureEditable();
        Objects.requireNonNull(flow, "flow");
        Objects.requireNonNull(step, "step");
        AccessRequestTemplate template = disabled(templateFactory().fromFlowStep(flow, step, metadata));
        repository.saveTemplate(template);
        return template;
    }

    /**
     * Adds a disabled matrix target row for an existing flow step.
     *
     * <p>If the flow step was not previously converted to an access template, this method creates
     * a disabled template first. No request is sent.</p>
     *
     * @param flow source flow
     * @param step source step
     * @param targetAuthProfileId target auth profile id
     * @param dataProfileId data profile id, or empty
     * @param expected expected result
     * @return saved disabled access test case
     */
    public AccessTestCase addFlowStepAsMatrixTarget(
            FlowDefinition flow,
            FlowStep step,
            String targetAuthProfileId,
            String dataProfileId,
            ExpectedResult expected) {
        ensureEditable();
        Objects.requireNonNull(flow, "flow");
        Objects.requireNonNull(step, "step");
        AccessRequestTemplate template = templateForFlowStep(flow.id(), step.id())
                .orElseGet(() -> createTemplateFromFlowStep(flow, step, OperationMetadata.unknown()));
        return saveTestCase("", new MatrixRowFormModel(
                "Target: " + step.name(),
                template.id(),
                targetAuthProfileId,
                dataProfileId,
                "",
                Objects.requireNonNullElse(expected, ExpectedResult.REVIEW),
                false));
    }

    /**
     * Creates a disabled Access flow target from a Flowise flow snapshot.
     *
     * @param flow source flow
     * @param targetStepId selected target step id, or blank to use the last enabled step
     * @param overrides injection overrides to apply during execution
     * @return saved disabled flow target
     */
    public AccessFlowTarget createFlowTargetFromFlow(
            FlowDefinition flow,
            String targetStepId,
            List<FlowInjectionOverride> overrides) {
        ensureEditable();
        Objects.requireNonNull(flow, "flow");
        String resolvedStepId = resolveFlowTargetStepId(flow, targetStepId);
        AccessFlowTarget target = newFlowTarget(flow, resolvedStepId, FlowTargetRunMode.STOP_AT_STEP, overrides);
        repository.saveFlowTarget(target);
        return target;
    }

    private AccessFlowTarget newFlowTarget(
            FlowDefinition flow,
            String resolvedStepId,
            FlowTargetRunMode runMode,
            List<FlowInjectionOverride> overrides) {
        return new AccessFlowTarget(
                idGenerator.newId("flowtarget"),
                "Flow Target: " + flow.name() + " / " + stepName(flow, resolvedStepId),
                flow,
                flow.id(),
                flow.name(),
                flowTargetHasher.hash(flow),
                resolvedStepId,
                Objects.requireNonNullElse(runMode, FlowTargetRunMode.STOP_AT_STEP),
                false,
                overrides == null ? List.of() : overrides);
    }

    /**
     * Creates disabled Access Templates from every enabled step in a flow.
     *
     * @param flow source flow
     * @return saved templates
     */
    public List<AccessRequestTemplate> createTemplatesFromFlowSteps(FlowDefinition flow) {
        ensureEditable();
        Objects.requireNonNull(flow, "flow");
        java.util.ArrayList<AccessRequestTemplate> saved = new java.util.ArrayList<>();
        for (FlowStep step : flow.steps()) {
            if (!step.enabled()) {
                continue;
            }
            AccessRequestTemplate template = templateForFlowStep(flow.id(), step.id())
                    .orElseGet(() -> createTemplateFromFlowStep(flow, step, OperationMetadata.unknown()));
            saved.add(template);
        }
        return List.copyOf(saved);
    }

    /**
     * Adds a disabled matrix row for a saved Access flow target.
     *
     * @param flowTarget flow target
     * @param targetAuthProfileId target auth profile id
     * @param dataProfileId data profile id, or empty
     * @param expected expected result
     * @return saved disabled access test case
     */
    public AccessTestCase addFlowTargetAsMatrixTarget(
            AccessFlowTarget flowTarget,
            String targetAuthProfileId,
            String dataProfileId,
            ExpectedResult expected) {
        Objects.requireNonNull(flowTarget, "flowTarget");
        return addFlowTargetAsMatrixTarget(flowTarget, targetAuthProfileId, dataProfileId, expected,
                "Flow Target: " + flowTarget.name());
    }

    /**
     * Adds a disabled matrix row with a chosen name for a saved Access flow target.
     *
     * @param flowTarget flow target
     * @param targetAuthProfileId target auth profile id
     * @param dataProfileId data profile id, or empty
     * @param expected expected result
     * @param rowName matrix row name
     * @return saved disabled access test case
     */
    public AccessTestCase addFlowTargetAsMatrixTarget(
            AccessFlowTarget flowTarget,
            String targetAuthProfileId,
            String dataProfileId,
            ExpectedResult expected,
            String rowName) {
        ensureEditable();
        Objects.requireNonNull(flowTarget, "flowTarget");
        if (repository.flowTarget(flowTarget.id()).isEmpty()) {
            repository.saveFlowTarget(flowTarget);
        }
        return saveTestCase("", new MatrixRowFormModel(
                AccessTargetType.FLOW_TARGET,
                flowTarget.id(),
                rowName,
                "",
                targetAuthProfileId,
                dataProfileId,
                "",
                SetupMode.NONE,
                "",
                "",
                dev.nquangit.corestra.access.matrix.SetupAuthBinding.DATA_OWNER,
                "",
                dev.nquangit.corestra.access.matrix.ScenarioPolicy.REUSE_EXISTING,
                "",
                Objects.requireNonNullElse(expected, ExpectedResult.REVIEW),
                "",
                List.of(),
                dev.nquangit.corestra.access.teardown.TeardownConfig.none(),
                false));
    }

    /**
     * Creates disabled Matrix rows from selected enabled steps in one Flowise flow.
     *
     * @param request selected flow-step generation request
     * @return saved rows, duplicate count, and warnings
     */
    public FlowMatrixRowsFromFlowResult createMatrixRowsFromFlow(FlowMatrixRowsFromFlowRequest request) {
        ensureEditable();
        Objects.requireNonNull(request, "request");
        FlowDefinition flow = flows().stream()
                .filter(candidate -> candidate.id().equals(request.flowId()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Flow is required"));
        if (repository.authProfile(request.targetAuthProfileId()).isEmpty()) {
            throw new IllegalArgumentException("Target auth profile is required");
        }
        if (!request.dataProfileId().isBlank() && repository.dataProfile(request.dataProfileId()).isEmpty()) {
            throw new IllegalArgumentException("Data profile was not found");
        }

        java.util.ArrayList<AccessTestCase> savedRows = new java.util.ArrayList<>();
        java.util.ArrayList<String> warnings = new java.util.ArrayList<>();
        int duplicates = 0;
        String flowHash = flowTargetHasher.hash(flow);

        for (FlowStepMatrixSelection selection : request.selections()) {
            if (!selection.selected()) {
                continue;
            }
            FlowStep step = flow.steps().stream()
                    .filter(candidate -> candidate.id().equals(selection.stepId()))
                    .findFirst()
                    .orElse(null);
            if (step == null) {
                warnings.add("Selected step was not found: " + selection.stepId());
                continue;
            }
            if (!step.enabled()) {
                warnings.add("Selected step is disabled and was skipped: " + step.name());
                continue;
            }

            AccessFlowTarget flowTarget = equivalentFlowTarget(flow.id(), flowHash, step.id(), selection.runMode())
                    .orElseGet(() -> {
                        AccessFlowTarget created = newFlowTarget(flow, step.id(), selection.runMode(), List.of());
                        repository.saveFlowTarget(created);
                        return created;
                    });
            AccessTestCase row = flowStepMatrixRow(flow, step, flowTarget, request, selection);
            if (matrixGenerator.isDuplicate(row, repository.testCases())) {
                duplicates++;
                continue;
            }
            repository.saveTestCase(row);
            savedRows.add(row);
        }

        if (savedRows.isEmpty() && duplicates == 0 && warnings.isEmpty()) {
            warnings.add("No flow steps were selected.");
        }
        return new FlowMatrixRowsFromFlowResult(savedRows, duplicates, warnings);
    }

    private AccessTestCase flowStepMatrixRow(
            FlowDefinition flow,
            FlowStep step,
            AccessFlowTarget flowTarget,
            FlowMatrixRowsFromFlowRequest request,
            FlowStepMatrixSelection selection) {
        MatrixRowFormModel form = new MatrixRowFormModel(
                AccessTargetType.FLOW_TARGET,
                flowTarget.id(),
                flow.name() + " / " + step.name(),
                "",
                request.targetAuthProfileId(),
                request.dataProfileId(),
                "",
                SetupMode.NONE,
                "",
                "",
                dev.nquangit.corestra.access.matrix.SetupAuthBinding.DATA_OWNER,
                "",
                dev.nquangit.corestra.access.matrix.ScenarioPolicy.REUSE_EXISTING,
                "",
                selection.expected(),
                "",
                List.of(),
                dev.nquangit.corestra.access.teardown.TeardownConfig.none(),
                !request.createDisabledRows());
        return form.toTestCase(idGenerator.newId("case"), flow.id(), step.id(), RunStatus.PENDING, 0L);
    }

    private Optional<AccessFlowTarget> equivalentFlowTarget(
            String sourceFlowId,
            String sourceFlowHash,
            String targetStepId,
            FlowTargetRunMode runMode) {
        return repository.flowTargets().stream()
                .filter(target -> target.sourceFlowId().equals(sourceFlowId))
                .filter(target -> target.sourceFlowHash().equals(sourceFlowHash))
                .filter(target -> target.targetStepId().equals(targetStepId))
                .filter(target -> target.runMode() == Objects.requireNonNullElse(runMode, FlowTargetRunMode.STOP_AT_STEP))
                .filter(target -> target.injectionOverrides().isEmpty())
                .findFirst();
    }

    /**
     * Deletes an access request template.
     *
     * @param id template id
     * @return true when deleted
     */
    public boolean deleteTemplate(String id) {
        ensureEditable();
        return repository.deleteTemplate(id);
    }

    /**
     * Saves an Access flow target.
     *
     * @param flowTarget flow target to save
     * @return saved flow target
     */
    public AccessFlowTarget saveFlowTarget(AccessFlowTarget flowTarget) {
        ensureEditable();
        repository.saveFlowTarget(Objects.requireNonNull(flowTarget, "flowTarget"));
        return flowTarget;
    }

    /**
     * Deletes an Access flow target.
     *
     * @param id flow target id
     * @return true when deleted
     */
    public boolean deleteFlowTarget(String id) {
        ensureEditable();
        return repository.deleteFlowTarget(id);
    }

    /**
     * Saves a matrix row from a form model.
     *
     * @param existingId existing test case id, or empty to create a new id
     * @param form form model
     * @return saved access test case
     */
    public AccessTestCase saveTestCase(String existingId, MatrixRowFormModel form) {
        ensureEditable();
        Objects.requireNonNull(form, "form");
        if (form.targetAuthProfileId().isBlank()) {
            throw new IllegalArgumentException("Target auth profile is required");
        }
        AccessRequestTemplate template = null;
        AccessFlowTarget flowTarget = null;
        if (form.targetType() == AccessTargetType.FLOW_TARGET) {
            if (form.flowTargetId().isBlank()) {
                throw new IllegalArgumentException("Flow target is required");
            }
            flowTarget = repository.flowTarget(form.flowTargetId())
                    .orElseThrow(() -> new IllegalArgumentException("Flow target is required"));
        } else {
            if (form.templateId().isBlank()) {
                throw new IllegalArgumentException("Template is required");
            }
            template = repository.template(form.templateId())
                    .orElseThrow(() -> new IllegalArgumentException("Template is required"));
            if (templateUsesData(template) && form.dataProfileId().isBlank()) {
                throw new IllegalArgumentException("Data profile is required for templates using data.* placeholders");
            }
        }
        if (repository.authProfile(form.targetAuthProfileId()).isEmpty()) {
            throw new IllegalArgumentException("Target auth profile is required");
        }
        if (!form.dataProfileId().isBlank() && repository.dataProfile(form.dataProfileId()).isEmpty()) {
            throw new IllegalArgumentException("Data profile was not found");
        }

        String id = normalizeExistingOrNew(existingId, "case");
        RunStatus status = repository.testCase(id).map(AccessTestCase::status).orElse(RunStatus.PENDING);
        long lastRunAt = repository.testCase(id).map(AccessTestCase::lastRunAtEpochMillis).orElse(0L);
        String flowId = flowTarget == null ? template.sourceFlowId() : flowTarget.sourceFlowId();
        String targetStepId = flowTarget == null ? template.sourceStepId() : flowTarget.targetStepId();
        AccessTestCase testCase = form.toTestCase(id, flowId, targetStepId, status, lastRunAt);
        repository.saveTestCase(testCase);
        return testCase;
    }

    /**
     * Deletes a matrix row.
     *
     * @param id test case id
     * @return true when deleted
     */
    public boolean deleteTestCase(String id) {
        ensureEditable();
        return repository.deleteTestCase(id);
    }

    /**
     * Undo of a deletion: stores the same records again, each at the place it had in {@code before} (the list before
     * the deletion). Changes nothing when one of the ids exists again.
     */
    void restoreDeleted(List<?> before, List<?> deleted) {
        ensureEditable();
        List<String> stored = sameKind(deleted.getFirst()).stream().map(AccessUiController::recordId).toList();
        if (deleted.stream().map(AccessUiController::recordId).anyMatch(stored::contains)) {
            throw new IllegalArgumentException("it exists again; nothing was changed");
        }
        String previous = ""; // "" = first
        for (Object record : before) {
            String id = recordId(record);
            if (deleted.contains(record)) {
                switch (record) {
                    case DataProfile d -> repository.insertDataProfileAfter(previous, d);
                    case EvaluationProfile e -> repository.insertEvaluationProfileAfter(previous, e);
                    case AccessRequestTemplate t -> repository.insertTemplateAfter(previous, t);
                    case AccessFlowTarget f -> repository.insertFlowTargetAfter(previous, f);
                    default -> repository.insertTestCaseAfter(previous, (AccessTestCase) record);
                }
                previous = id;
            } else if (stored.contains(id)) {
                previous = id;
            }
        }
    }

    /** The stored list {@code record} belongs to. */
    List<?> sameKind(Object record) {
        return switch (record) {
            case DataProfile d -> dataProfiles();
            case EvaluationProfile e -> evaluationProfiles();
            case AccessRequestTemplate t -> templates();
            case AccessFlowTarget f -> flowTargets();
            default -> testCases();
        };
    }

    static String recordId(Object record) {
        return switch (record) {
            case DataProfile d -> d.id();
            case EvaluationProfile e -> e.id();
            case AccessRequestTemplate t -> t.id();
            case AccessFlowTarget f -> f.id();
            default -> ((AccessTestCase) record).id();
        };
    }

    /**
     * Deletes a scenario instance.
     *
     * @param id scenario id
     * @return true when deleted
     */
    public boolean deleteScenario(String id) {
        ensureEditable();
        return repository.deleteScenario(id);
    }

    /**
     * Duplicates an existing matrix row.
     *
     * @param id source test case id
     * @return duplicated test case
     */
    public AccessTestCase duplicateTestCase(String id) {
        ensureEditable();
        AccessTestCase original = repository.testCase(id)
                .orElseThrow(() -> new IllegalArgumentException("Test case not found"));
        MatrixRowFormModel form = MatrixRowFormModel.from(original);
        AccessTestCase duplicated = form.toTestCase(
                idGenerator.newId("case"),
                original.flowId(),
                original.targetStepId(),
                RunStatus.PENDING,
                0L);
        repository.insertTestCaseAfter(original.id(), duplicated);
        return duplicated;
    }

    /** Copies a provider under a new id and a unique "(copy)" name, right after the source. */
    public AuthProvider duplicateAuthProvider(String id) {
        ensureEditable();
        AuthProvider p = repository.authProvider(id)
                .orElseThrow(() -> new IllegalArgumentException("Auth provider not found: " + id));
        AuthProvider copy = new AuthProvider(idGenerator.newId("provider"),
                Duplicates.copyName(p.name(), repository.authProviders().stream().map(AuthProvider::name).toList()),
                p.description(), p.enabled(), p.loginFlowId(), p.refreshFlowId(), p.validateFlowId(),
                p.injectionRules(), p.successRules(), p.failureRules(), p.fallbackPolicy(), p.targetRetryPolicy(),
                p.stateTtlSeconds(), p.keepAlive(), p.liveExtractRules(), p.liveResend(), p.whoami()).withCsrf(p.csrf());
        repository.insertAuthProviderAfter(p.id(), copy);
        ensureAnonymousProfile(copy);
        return copy;
    }

    /**
     * Copies an auth profile right after the source. With {@code blankValues} the copy is a template for a
     * new actor: same provider, role and credential keys, every value empty, no cached auth state, and
     * disabled until the user fills it in (so matrix generation and plan runs skip it meanwhile).
     */
    public AuthProfile duplicateAuthProfile(String id, boolean blankValues) {
        ensureEditable();
        AuthProfile p = repository.authProfile(id)
                .orElseThrow(() -> new IllegalArgumentException("Auth profile not found: " + id));
        requireNotAnonymous(p, "duplicated");
        String name = Duplicates.copyName(p.name(), repository.authProfiles().stream().map(AuthProfile::name).toList());
        AuthProfile copy = blankValues
                ? new AuthProfile(idGenerator.newId("auth"), name, p.role(), p.providerId(), blankCredentials(p.credentials()),
                        AuthProfile.MANUAL_PROVIDER_ID.equals(p.providerId())
                                // manual profiles keep their header/cookie/variable names as user data
                                ? new AuthState(blank(p.state().variables()), blank(p.state().headers()),
                                        blank(p.state().cookies()), 0L, 0L)
                                : AuthState.empty(),
                        false,
                        p.totpReuse())
                // provider tokens stay with the source (manual profiles' state is user data and is kept);
                // disabled so the same account isn't a second matrix actor
                : new AuthProfile(idGenerator.newId("auth"), name, p.role(), p.providerId(), p.credentials(),
                        AuthProfile.MANUAL_PROVIDER_ID.equals(p.providerId()) ? p.state() : AuthState.empty(), false,
                        p.totpReuse());
        copy = copy.withGroup(p.group());
        repository.insertAuthProfileAfter(p.id(), copy);
        notifyAuthProfileCreated(copy);
        return copy;
    }

    /**
     * Copies a data profile right after the source. With {@code blankValues} the keys are kept, every value
     * is empty, the owner is cleared (a template is for another actor) and the copy is disabled until filled in.
     */
    public DataProfile duplicateDataProfile(String id, boolean blankValues) {
        ensureEditable();
        DataProfile p = repository.dataProfile(id)
                .orElseThrow(() -> new IllegalArgumentException("Data profile not found: " + id));
        DataProfile copy = new DataProfile(idGenerator.newId("data"),
                Duplicates.copyName(p.name(), repository.dataProfiles().stream().map(DataProfile::name).toList()),
                blankValues ? "" : p.ownerAuthProfileId(), blankValues ? blank(p.values()) : p.values(), !blankValues && p.enabled());
        repository.insertDataProfileAfter(p.id(), copy);
        return copy;
    }

    /** Copies an evaluation profile under a new id and a unique "(copy)" name, right after the source. */
    public EvaluationProfile duplicateEvaluationProfile(String id) {
        ensureEditable();
        EvaluationProfile p = repository.evaluationProfile(id)
                .orElseThrow(() -> new IllegalArgumentException("Evaluation profile not found: " + id));
        EvaluationProfile copy = new EvaluationProfile(idGenerator.newId("eval"),
                Duplicates.copyName(p.name(),
                        repository.evaluationProfiles().stream().map(EvaluationProfile::name).toList()),
                p.enabled(), p.allowIndicators(), p.denyIndicators(), p.sensitiveFieldRules(), p.maskedFieldRules());
        repository.insertEvaluationProfileAfter(p.id(), copy);
        return copy;
    }

    /** Copies an access template under a new id and a unique "(copy)" name, right after the source. */
    public AccessRequestTemplate duplicateTemplate(String id) {
        ensureEditable();
        AccessRequestTemplate t = repository.template(id)
                .orElseThrow(() -> new IllegalArgumentException("Template not found: " + id));
        AccessRequestTemplate copy = new AccessRequestTemplate(idGenerator.newId("tmpl"),
                Duplicates.copyName(t.name(), repository.templates().stream().map(AccessRequestTemplate::name).toList()),
                t.baseRequest(), t.placeholders(), t.operationMetadata(), t.sourceFlowId(), t.sourceStepId(),
                t.sourceRequestHash(), t.enabled());
        repository.insertTemplateAfter(t.id(), copy);
        return copy;
    }

    /** Splits a GraphQL batch template into one template per operation, inserted after it in batch order. */
    public List<AccessRequestTemplate> splitGraphQlBatch(String templateId) {
        ensureEditable();
        AccessRequestTemplate t = repository.template(templateId)
                .orElseThrow(() -> new IllegalArgumentException("Template not found: " + templateId));
        var parts = dev.nquangit.corestra.access.template.GraphQlTemplates.split(t.baseRequest());
        if (parts.isEmpty()) throw new IllegalArgumentException("'" + t.name() + "' is not a GraphQL batch of 2+ operations");
        List<AccessRequestTemplate> added = new java.util.ArrayList<>();
        String after = t.id();
        for (var part : parts) {
            AccessRequestTemplate derived = insertDerived(t, after, t.name() + " · " + part.label(), part.request());
            added.add(derived);
            after = derived.id();
        }
        return List.copyOf(added);
    }

    /** Adds a template whose root field is repeated under aliases with {@code values} (one per alias), after the source. */
    public AccessRequestTemplate addGraphQlAliasVariants(String templateId, int fieldIndex, String argument, List<String> values) {
        ensureEditable();
        AccessRequestTemplate t = repository.template(templateId)
                .orElseThrow(() -> new IllegalArgumentException("Template not found: " + templateId));
        StoredRequestTemplate request = dev.nquangit.corestra.access.template.GraphQlTemplates
                .aliasVariants(t.baseRequest(), fieldIndex, argument, values);
        String field = dev.nquangit.corestra.access.template.GraphQlTemplates.fieldNames(t.baseRequest()).get(fieldIndex);
        return insertDerived(t, t.id(), t.name() + " · " + values.size() + " aliases of " + field, request);
    }

    private AccessRequestTemplate insertDerived(AccessRequestTemplate source, String afterId, String name, StoredRequestTemplate request) {
        OperationMetadata metadata = new dev.nquangit.corestra.intel.access.OperationClassifier().classify(request).metadata();
        AccessRequestTemplate fresh = templateFactory().fromStoredRequest(name, request, metadata);
        List<String> taken = repository.templates().stream().map(AccessRequestTemplate::name).toList();
        AccessRequestTemplate derived = new AccessRequestTemplate(idGenerator.newId("tmpl"),
                taken.contains(name) ? Duplicates.copyName(name, taken) : name,
                fresh.baseRequest(), fresh.placeholders(), metadata, source.sourceFlowId(), source.sourceStepId(), "",
                source.enabled());
        repository.insertTemplateAfter(afterId, derived);
        return derived;
    }

    /** Copies a flow target under a new id and a unique "(copy)" name, right after the source. */
    public AccessFlowTarget duplicateFlowTarget(String id) {
        ensureEditable();
        AccessFlowTarget t = repository.flowTarget(id)
                .orElseThrow(() -> new IllegalArgumentException("Flow target not found: " + id));
        AccessFlowTarget copy = new AccessFlowTarget(idGenerator.newId("flowtarget"),
                Duplicates.copyName(t.name(), repository.flowTargets().stream().map(AccessFlowTarget::name).toList()),
                t.flowSnapshot(), t.sourceFlowId(), t.sourceFlowName(), t.sourceFlowHash(), t.targetStepId(),
                t.runMode(), t.enabled(), t.injectionOverrides(), t.inlineTemplates());
        repository.insertFlowTargetAfter(t.id(), copy);
        return copy;
    }

    private static Map<String, String> blank(Map<String, String> values) {
        LinkedHashMap<String, String> blanked = new LinkedHashMap<>();
        values.keySet().forEach(key -> blanked.put(key, ""));
        return blanked;
    }

    private static Map<String, String> blankCredentials(Map<String, String> values) {
        LinkedHashMap<String, String> blanked = new LinkedHashMap<>();
        values.forEach((key, value) -> blanked.put(key, Totp.isUri(value) ? Totp.EMPTY_URI : ""));
        return blanked;
    }

    /**
     * Generates suggested matrix rows without saving or running them.
     *
     * @param request generation request
     * @return generated matrix rows and diagnostics
     */
    public MatrixGenerationResult generateMatrix(MatrixGenerationRequest request) {
        return matrixGenerator.generate(request, repository.snapshot());
    }

    /**
     * Saves confirmed generated matrix rows, skipping rows that have become duplicates.
     *
     * @param rows generated rows to save
     * @return saved rows and duplicate diagnostics
     */
    public MatrixGenerationResult saveGeneratedMatrixRows(List<AccessTestCase> rows) {
        ensureEditable();
        if (rows == null || rows.isEmpty()) {
            return new MatrixGenerationResult(List.of(), 0, List.of());
        }
        java.util.ArrayList<AccessTestCase> saved = new java.util.ArrayList<>();
        int duplicates = 0;
        for (AccessTestCase row : rows) {
            if (matrixGenerator.isDuplicate(row, repository.testCases())) {
                duplicates++;
                continue;
            }
            repository.saveTestCase(row);
            saved.add(row);
        }
        return new MatrixGenerationResult(saved, duplicates, List.of());
    }

    /**
     * Rows of a "Test this request as other actors" run, owner (ALLOW baseline) first.
     *
     * @param template the reused or created template (enabled)
     * @param data the owner's Data Profile the rows use
     * @param rows matrix rows to run, owner first, then the other actors in profile order
     * @param notes what was reused, created or skipped, for the drawer and the log
     */
    public record ActorTestPlan(AccessRequestTemplate template, DataProfile data, List<AccessTestCase> rows,
                                List<String> notes) {
    }

    /** Header carrying the actor a request was sent as ({@code session.SessionManager.ACTOR_HEADER}). */
    private static final String ACTOR_HEADER = "X-Corestra-User";

    /** The Auth Profile a captured request was sent as: its {@code X-Corestra-User} header names it, else empty. */
    public Optional<AuthProfile> capturingActor(StoredRequestTemplate request) {
        for (String line : request.headerLines()) {
            int colon = line.indexOf(':');
            if (colon <= 0 || !line.substring(0, colon).strip().equalsIgnoreCase(ACTOR_HEADER)) continue;
            String user = line.substring(colon + 1).strip();
            return repository.snapshot().authProfiles().values().stream()
                    .filter(profile -> !profile.anonymous() && profile.name().strip().equalsIgnoreCase(user)).findFirst();
        }
        return Optional.empty();
    }

    /**
     * Prepares "Test this request as other actors": reuses the template captured from the same request (same source
     * hash) or creates one, enables it, replaces literal object ids with {@code {{data.*}}} values owned by
     * {@code ownerId}, and generates OWNER_VS_OTHERS rows (enabled) for the owner and {@code actorIds}. Nothing is sent.
     *
     * @param captured captured request (ignored when {@code templateId} is set)
     * @param templateId existing template to test, or blank to use {@code captured}
     * @param ownerId Auth Profile the request belongs to (the ALLOW baseline)
     * @param actorIds other actors (Auth Profiles, Anonymous included)
     */
    public ActorTestPlan prepareActorTest(StoredRequestTemplate captured, String templateId, String ownerId,
                                          java.util.Collection<String> actorIds) {
        ensureEditable();
        AuthProfile owner = repository.authProfile(ownerId)
                .filter(profile -> !profile.anonymous())
                .orElseThrow(() -> new IllegalArgumentException("Choose the actor who owns the request"));
        List<String> notes = new java.util.ArrayList<>();
        AccessRequestTemplate template;
        if (templateId != null && !templateId.isBlank()) {
            template = repository.template(templateId)
                    .orElseThrow(() -> new IllegalArgumentException("Template not found"));
        } else {
            StoredRequestTemplate request = Objects.requireNonNull(captured, "captured");
            request = request.with(request.method(), request.scheme(), request.host(), request.port(),
                    request.pathAndQuery(), request.headerLines().stream()
                            .filter(line -> !line.regionMatches(true, 0, ACTOR_HEADER + ":", 0, ACTOR_HEADER.length() + 1))
                            .toList(), request.body());
            String hash = new RequestTemplateHasher().hash(request);
            Optional<AccessRequestTemplate> same = repository.snapshot().templates().values().stream()
                    .filter(existing -> hash.equals(existing.sourceRequestHash())).findFirst();
            if (same.isPresent()) {
                template = same.get();
                notes.add("Reused template \"" + template.name() + "\" (captured from the same request)");
            } else {
                String name = request.method() + " " + request.pathAndQuery();
                template = saveCapturedRequestTemplate(name.length() > 80 ? name.substring(0, 79) + "…" : name, request,
                        new dev.nquangit.corestra.intel.access.OperationClassifier().classify(request).metadata());
                notes.add("Created template \"" + template.name() + "\"");
            }
        }
        if (!template.enabled()) setTemplatesEnabled(Set.of(template.id()), true);
        DataProfile data = actorTestData(template, owner, notes);
        template = repository.template(template.id()).orElseThrow();

        java.util.LinkedHashSet<String> actors = new java.util.LinkedHashSet<>();
        actors.add(owner.id());
        if (actorIds != null) actorIds.forEach(actors::add);
        MatrixGenerationResult generated = generateMatrix(new MatrixGenerationRequest(
                MatrixGenerationStrategy.OWNER_VS_OTHERS, Set.of(template.id()), Set.of(data.id()), actors,
                "tenantId", "branchId", "MAKER", "CHECKER", "ADMIN", ExpectedResult.REVIEW, ExpectedResult.REVIEW,
                ExpectedResult.DENY, ExpectedResult.DENY, ExpectedResult.DENY, ExpectedResult.REVIEW,
                ExpectedResult.REVIEW, true, false, false, false, false, true));
        MatrixGenerationResult saved = saveGeneratedMatrixRows(generated.rows());
        notes.addAll(generated.warnings());
        if (!saved.rows().isEmpty()) notes.add("Added " + saved.rows().size() + " Matrix row(s)");
        String templateKey = template.id();
        List<String> order = List.copyOf(actors);
        List<AccessTestCase> rows = repository.snapshot().testCases().values().stream()
                .filter(row -> row.targetType() == AccessTargetType.REQUEST_TEMPLATE
                        && templateKey.equals(row.templateId())
                        && data.id().equals(row.target().dataProfileId())
                        && order.contains(row.target().targetAuthProfileId()))
                .sorted(java.util.Comparator.comparingInt(row -> order.indexOf(row.target().targetAuthProfileId())))
                .toList();
        return new ActorTestPlan(template, data, rows, List.copyOf(notes));
    }

    /** The owner's Data Profile for the template: existing values, ids parameterized now, or an empty profile. */
    private DataProfile actorTestData(AccessRequestTemplate template, AuthProfile owner, List<String> notes) {
        Set<String> keys = template.placeholders().stream()
                .filter(ref -> ref.scope() == VariableScope.DATA).map(ScopedVariableRef::key)
                .collect(java.util.stream.Collectors.toSet());
        if (!keys.isEmpty()) {
            return repository.snapshot().dataProfiles().values().stream()
                    .filter(profile -> owner.id().equals(profile.ownerAuthProfileId()) && profile.enabled()
                            && profile.values().keySet().containsAll(keys))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Template \"" + template.name() + "\" needs "
                            + keys.stream().sorted().map(key -> "data." + key).toList() + "; no enabled Data Profile of "
                            + owner.name() + " has them"));
        }
        try {
            TemplateParameterization parameterized = parameterizeTemplate(template.id(), owner.id(), "");
            notes.add("Replaced " + parameterized.dataProfile().values().size() + " object id(s) with data.* values of "
                    + owner.name() + (parameterized.skipped().isEmpty() ? "" : "; kept " + parameterized.skipped()));
            return parameterized.dataProfile();
        } catch (IllegalArgumentException noIdentifiers) {
            String name = "Data: " + template.name();
            return repository.snapshot().dataProfiles().values().stream()
                    .filter(profile -> owner.id().equals(profile.ownerAuthProfileId()) && profile.name().equals(name))
                    .findFirst()
                    .orElseGet(() -> {
                        notes.add("No object id in the request: every actor sends it as is");
                        return saveDataProfile("", new DataProfileFormModel(name, owner.id(), true, Map.of()));
                    });
        }
    }

    /**
     * Generates and saves disabled owner-vs-others matrix rows for one selected template.
     *
     * @param templateId selected template id
     * @param adminExpectedResult expected admin row outcome
     * @return saved rows and duplicate diagnostics
     */
    public MatrixGenerationResult createOwnerVsOthersRowsForTemplate(
            String templateId,
            ExpectedResult adminExpectedResult) {
        ensureEditable();
        if (templateId == null || templateId.isBlank() || repository.template(templateId).isEmpty()) {
            throw new IllegalArgumentException("Template is required");
        }
        MatrixGenerationResult generated = generateMatrix(new MatrixGenerationRequest(
                MatrixGenerationStrategy.OWNER_VS_OTHERS,
                Set.of(templateId.strip()),
                Set.of(),
                Objects.requireNonNullElse(adminExpectedResult, ExpectedResult.REVIEW),
                ExpectedResult.REVIEW,
                false));
        MatrixGenerationResult saved = saveGeneratedMatrixRows(generated.rows());
        return new MatrixGenerationResult(saved.rows(), saved.duplicateCount() + generated.duplicateCount(),
                generated.warnings());
    }

    /**
     * Suggests setup configuration for a target step in a flow.
     *
     * @param flowId flow identifier
     * @param targetStepId target step identifier
     * @param mode render mode
     * @return setup suggestion result
     */
    public SetupSuggestionResult suggestSetupFromFlow(
            String flowId,
            String targetStepId,
            RenderMode mode) {
        Optional<FlowDefinition> flow = flows().stream()
                .filter(candidate -> candidate.id().equals(flowId == null ? "" : flowId.strip()))
                .findFirst();
        if (flow.isEmpty()) {
            return new SetupSuggestionResult(
                    false,
                    SetupConfig.none(),
                    java.util.Set.of(),
                    Map.of(),
                    List.of("Flow not found: " + Objects.requireNonNullElse(flowId, "")),
                    "Flow not found");
        }
        return setupSuggestionEngine.suggestForTargetStep(
                flow.get(),
                targetStepId,
                Objects.requireNonNullElse(mode, RenderMode.STRICT),
                repository.templates());
    }

    /**
     * Applies a confirmed setup suggestion to an existing matrix row.
     *
     * @param testCaseId test case id
     * @param suggestion confirmed setup suggestion
     * @return updated test case
     */
    public AccessTestCase applySetupSuggestion(String testCaseId, SetupSuggestionResult suggestion) {
        Objects.requireNonNull(suggestion, "suggestion");
        return applySetupConfig(testCaseId, suggestion.suggestedSetup());
    }

    /**
     * Applies a confirmed setup configuration to an existing matrix row.
     *
     * @param testCaseId test case id
     * @param setup setup configuration
     * @return updated test case
     */
    public AccessTestCase applySetupConfig(String testCaseId, SetupConfig setup) {
        ensureEditable();
        AccessTestCase original = repository.testCase(testCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Test case not found"));
        AccessTestCase updated = new AccessTestCase(
                original.id(),
                original.name(),
                original.targetType(),
                original.templateId(),
                original.flowTargetId(),
                original.flowId(),
                original.targetStepId(),
                setup == null ? SetupConfig.none() : setup,
                original.target(),
                original.expected(),
                original.evaluationProfileId(),
                original.assertions(),
                original.postChecks(),
                original.teardown(),
                original.enabled(),
                original.status(),
                original.lastRunAtEpochMillis());
        repository.saveTestCase(updated);
        return updated;
    }

    /**
     * Runs one selected access test case.
     *
     * @param testCaseId test case id
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param mode render mode
     * @return saved access test result
     */
    public AccessTestResult runTestCase(
            String testCaseId,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode) {
        return runTestCase(testCaseId, env, scenario, legacy, mode, false);
    }

    /**
     * Runs one selected access test case or renders it without sending HTTP.
     *
     * @param testCaseId test case id
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param mode render mode
     * @param dryRun true to render and validate without sending HTTP
     * @return saved access test result
     */
    public AccessTestResult runTestCase(
            String testCaseId,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            boolean dryRun) {
        if (runner == null) {
            throw new IllegalStateException("Manual access test runner is not configured");
        }
        AccessTestCase original = repository.testCase(testCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Test case not found"));
        repository.saveTestCase(copyWithStatus(original, RunStatus.RUNNING, original.lastRunAtEpochMillis()));
        AccessWorkspace snapshot = repository.snapshot();
        Map<String, String> safeEnv = Objects.requireNonNullElse(env, Map.of());
        Map<String, String> safeScenario = Objects.requireNonNullElse(scenario, Map.of());
        Map<String, String> safeLegacy = Objects.requireNonNullElse(legacy, Map.of());
        RenderMode safeMode = Objects.requireNonNullElse(mode, RenderMode.STRICT);
        AccessRunResult runResult = dryRun
                ? runner.dryRun(original, snapshot, safeEnv, safeScenario, safeLegacy, safeMode)
                : runner.run(original, snapshot, safeEnv, safeScenario, safeLegacy, safeMode);
        repository.saveResult(runResult.result());
        runResult.evidence().ifPresent(repository::saveEvidence);
        // Re-read: the row may have been edited (or deleted) while it ran; only its status is ours to set.
        repository.testCase(testCaseId).ifPresent(current -> repository.saveTestCase(copyWithStatus(
                current, runResult.result().runStatus(), runResult.result().finishedAtEpochMillis())));
        return runResult.result();
    }

    /**
     * Applies {@link dev.nquangit.corestra.access.runner.BaselineVerdictReconciler} to rows run one by one (outside a
     * plan), as the plan runner does after its batch: a DENY row marked OK whose ALLOW baseline failed in the same
     * batch becomes REVIEW. Adjusted results replace the saved ones.
     *
     * @param resultsByRowId results of this batch by row id, in run order
     * @return the adjusted results by row id (rows needing no change are absent)
     */
    public Map<String, AccessTestResult> reconcileBaselines(Map<String, AccessTestResult> resultsByRowId) {
        List<AccessTestCase> rows = resultsByRowId.keySet().stream()
                .map(repository::testCase).flatMap(Optional::stream).toList();
        Map<String, AccessTestResult> adjusted = new dev.nquangit.corestra.access.runner.BaselineVerdictReconciler()
                .reconcile(rows, resultsByRowId);
        adjusted.values().forEach(result -> {
            Optional<AccessEvidence> evidence = repository.evidenceByResultId(result.id());
            repository.saveResult(result);
            evidence.ifPresent(repository::saveEvidence);
        });
        return adjusted;
    }

    /**
     * Returns the evidence of a row's newest kept run that has a response.
     *
     * @param testCaseId row id
     * @return evidence with a response, or empty
     */
    public Optional<AccessEvidence> latestResponseEvidence(String testCaseId) {
        for (AccessTestResult result : resultHistory(testCaseId)) {
            Optional<AccessEvidence> evidence = evidenceByResultId(result.id()).filter(e -> !e.responseRaw().isBlank());
            if (evidence.isPresent()) {
                return evidence;
            }
        }
        return Optional.empty();
    }

    /**
     * Captures one result for a retest baseline: verdict, response status and the Vs owner summary against the
     * owner's newest response.
     *
     * @param result kept result
     * @param rules owner diff ignore rules
     * @return the entry
     */
    public RetestEntry retestEntry(
            AccessTestResult result, DiffIgnoreRules rules) {
        List<AccessTestCase> rows = testCases();
        AccessTestCase row = rows.stream().filter(r -> r.id().equals(result.testCaseId())).findFirst().orElse(null);
        String response = evidenceByResultId(result.id()).map(AccessEvidence::responseRaw).orElse("");
        int status = response.isBlank() ? -1 : RawHttpMessage.parse(
                response.getBytes(StandardCharsets.UTF_8)).status();
        ResponseDiff.Result diff = row == null || response.isBlank() ? null : OwnerDiff.ownerRow(row, rows)
                .flatMap(o -> latestResponseEvidence(o.id()))
                .map(o -> OwnerDiff.diff(o.responseRaw(), response, rules))
                .orElse(null);
        // shortcut: the rule as it is now, only for a result one judged; keep it with the result if edits between run and baseline matter
        String rule = answerRules == null || !result.reason().contains(AnswerRules.WHY) ? "" : evidenceByResultId(result.id()).map(AccessEvidence::renderedRequestRaw)
                .flatMap(request -> answerRules.rules().covering(AnswerRules.host(request), AnswerRules.path(request)))
                .map(AnswerRules.Rule::fingerprint).orElse("");
        return new RetestEntry(result.testCaseId(), row == null ? "" : row.name(),
                result.id(), result.verdict(), status, diff == null ? "" : OwnerDiff.summary(diff), rule,
                diff == null ? "" : diff.leftOut(true).toString());
    }

    /** The project's list "Ignored in every comparison"; empty and unsaved until set. */
    public void setIgnoredEverywhere(IgnoredEverywhere list) { ignoredEverywhere = list; }

    IgnoredEverywhere ignoredEverywhere() { return ignoredEverywhere; }

    /** What the answers of each host mean; Results lets the user add a rule. */
    public void setAnswerRules(AnswerRules.Store store) { answerRules = store; }

    AnswerRules.Store answerRules() { return answerRules; }

    /**
     * Captures the newest result of each row that has one, in matrix order.
     *
     * @param rules owner diff ignore rules
     * @return entries of rows that ran
     */
    public List<RetestEntry> retestEntries(
            DiffIgnoreRules rules) {
        java.util.ArrayList<RetestEntry> entries = new java.util.ArrayList<>();
        for (AccessTestCase row : testCases()) {
            List<AccessTestResult> history = resultHistory(row.id());
            if (!history.isEmpty()) {
                entries.add(retestEntry(history.getFirst(), rules));
            }
        }
        return List.copyOf(entries);
    }

    /**
     * Sends a row's request {@code count} more times without keeping the results (owner diff noise learning).
     *
     * @param testCaseId row id
     * @param count how many sends
     * @return raw responses of the sends that got one
     */
    public List<String> sampleResponses(String testCaseId, int count) {
        if (runner == null) {
            throw new IllegalStateException("Manual access test runner is not configured");
        }
        AccessTestCase row = repository.testCase(testCaseId)
                .orElseThrow(() -> new IllegalArgumentException("Test case not found"));
        java.util.ArrayList<String> responses = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            runner.run(row, repository.snapshot(), Map.of(), Map.of(), Map.of(), RenderMode.STRICT).evidence()
                    .map(AccessEvidence::responseRaw).filter(raw -> !raw.isBlank()).ifPresent(responses::add);
        }
        return List.copyOf(responses);
    }

    /**
     * Runs one explicitly selected race configuration.
     *
     * @param config race configuration
     * @return race run result
     */
    public RaceRunResult runRace(RaceRunConfig config) {
        if (raceRunner == null) {
            throw new IllegalStateException("Race runner is not configured");
        }
        return raceRunner.run(config, Map.of(), Map.of(), RenderMode.STRICT);
    }

    /**
     * Runs the enabled matrix rows sequentially.
     *
     * @param config plan run config
     * @param listener plan listener
     * @return plan summary
     */
    public AccessPlanSummary runPlan(AccessPlanRunConfig config, AccessPlanListener listener) {
        if (planRunner == null) {
            throw new IllegalStateException("Access plan runner is not configured");
        }
        AccessPlanSummary summary = planRunner.run(config, listener);
        repository.saveLatestSummary(summary);
        return summary;
    }

    /**
     * Builds a pre-run safety summary and diagnostics from a stable workspace snapshot.
     *
     * @param config plan run config
     * @return immutable plan preview
     */
    public AccessPlanPreview previewPlan(AccessPlanRunConfig config) {
        AccessPlanRunConfig runConfig = config == null ? AccessPlanRunConfig.defaults() : config;
        AccessWorkspace snapshot = repository.snapshot();
        List<AccessTestCase> rows = snapshot.testCases().values().stream()
                .filter(row -> runConfig.includeDisabledRows() || row.enabled())
                .toList();
        int setupRows = 0;
        int postCheckRows = 0;
        int stateChangingOrConsumableRows = 0;
        java.util.ArrayList<PlanValidationIssue> issues = new java.util.ArrayList<>();
        for (AccessTestCase row : rows) {
            if (row.setup().mode() != SetupMode.NONE) {
                setupRows++;
            }
            if (row.postChecks().stream().anyMatch(PostCheckRequest::enabled)) {
                postCheckRows++;
            }
            AccessRequestTemplate template = row.targetType() == AccessTargetType.REQUEST_TEMPLATE
                    ? snapshot.templates().get(row.templateId())
                    : null;
            AccessFlowTarget flowTarget = row.targetType() == AccessTargetType.FLOW_TARGET
                    ? snapshot.flowTargets().get(row.flowTargetId())
                    : null;
            if ((template != null && safetySensitive(template))
                    || (flowTarget != null && safetySensitive(flowTarget))) {
                stateChangingOrConsumableRows++;
            }
            validatePlanRow(row, snapshot, runConfig, issues);
        }
        return new AccessPlanPreview(
                new PlanSafetySummary(rows.size(), setupRows, postCheckRows, stateChangingOrConsumableRows),
                issues);
    }

    /**
     * Requests the active plan to stop before the next row starts.
     */
    public void requestStopPlan() {
        if (planRunner != null) {
            planRunner.requestStop();
        }
    }

    /** Call when the user starts a plan, before its worker runs: a stop meant for the last plan must not end this one. */
    public void clearPlanStop() {
        if (planRunner != null) {
            planRunner.clearStopRequest();
        }
    }

    /**
     * Returns whether a plan is currently running.
     *
     * @return true when running
     */
    public boolean isPlanRunning() {
        return planRunner != null && planRunner.isRunning();
    }

    private volatile java.util.function.Supplier<String> throttleStatus = () -> "";
    private volatile java.util.function.Supplier<dev.nquangit.corestra.http.ThrottleLimits> projectThrottle =
            () -> dev.nquangit.corestra.http.ThrottleLimits.NONE;

    /** Wires the request throttle (bootstrap): its "throttled: N waiting" status and the project limits. */
    public void setThrottle(java.util.function.Supplier<String> status,
                            java.util.function.Supplier<dev.nquangit.corestra.http.ThrottleLimits> projectLimits) {
        throttleStatus = status == null ? () -> "" : status;
        projectThrottle = projectLimits == null ? () -> dev.nquangit.corestra.http.ThrottleLimits.NONE : projectLimits;
    }

    /** "throttled: N waiting" while requests wait for the per-host throttle, else empty. */
    public String throttleStatus() {
        return throttleStatus.get();
    }

    /** The project's per-host request limits (default of a plan run's throttle). */
    public dev.nquangit.corestra.http.ThrottleLimits projectThrottle() {
        return projectThrottle.get();
    }

    /**
     * Renders a template preview using selected auth and data profiles.
     *
     * @param templateId template id
     * @param authProfileId auth profile id
     * @param dataProfileId data profile id
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param mode render mode
     * @return rendered preview
     */
    public AccessPreview preview(
            String templateId,
            String authProfileId,
            String dataProfileId,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode) {
        AccessRequestTemplate template = repository.template(templateId)
                .orElseThrow(() -> new IllegalArgumentException("Template is required"));
        AuthProfile authProfile = repository.authProfile(authProfileId)
                .orElseThrow(() -> new IllegalArgumentException("Auth profile is required"));
        DataProfile dataProfile = dataProfileId == null || dataProfileId.isBlank()
                ? null
                : repository.dataProfile(dataProfileId)
                .orElseThrow(() -> new IllegalArgumentException("Data profile was not found"));

        ScopedVariableStore store = storeFactory.from(env, authProfile.state(), dataProfile, scenario, legacy);
        RenderedAccessRequest rendered = templateRenderer.render(
                template,
                store,
                Objects.requireNonNullElse(mode, RenderMode.STRICT));
        return new AccessPreview(
                rendered,
                requestSummary(template.baseRequest()),
                requestSummary(rendered.renderedRequest()));
    }

    /**
     * Looks up an auth profile by id.
     *
     * @param id profile id
     * @return matching profile
     */
    public Optional<AuthProfile> authProfile(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return repository.authProfile(id);
    }

    /**
     * Looks up an auth provider by id.
     *
     * @param id provider id
     * @return matching provider
     */
    public Optional<AuthProvider> authProvider(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return repository.authProvider(id);
    }

    /**
     * Looks up a data profile by id.
     *
     * @param id profile id
     * @return matching profile
     */
    public Optional<DataProfile> dataProfile(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return repository.dataProfile(id);
    }

    /**
     * Looks up a scenario by id.
     *
     * @param id scenario id
     * @return matching scenario
     */
    public Optional<ScenarioInstance> scenario(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return repository.scenario(id);
    }

    /**
     * Looks up an evaluation profile by id.
     *
     * @param id profile id
     * @return matching profile
     */
    public Optional<EvaluationProfile> evaluationProfile(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return repository.evaluationProfile(id);
    }

    private void validatePlanRow(
            AccessTestCase row,
            AccessWorkspace snapshot,
            AccessPlanRunConfig runConfig,
            List<PlanValidationIssue> issues) {
        AccessRequestTemplate template = row.targetType() == AccessTargetType.REQUEST_TEMPLATE
                ? snapshot.templates().get(row.templateId())
                : null;
        AccessFlowTarget flowTarget = row.targetType() == AccessTargetType.FLOW_TARGET
                ? snapshot.flowTargets().get(row.flowTargetId())
                : null;
        AuthProfile authProfile = snapshot.authProfiles().get(row.target().targetAuthProfileId());
        DataProfile dataProfile = resolveDataProfile(row.target().dataProfileId(), snapshot, row, issues);

        if (row.targetType() == AccessTargetType.FLOW_TARGET) {
            if (flowTarget == null) {
                issue(row, issues, PlanValidationSeverity.ERROR, "Flow Target",
                        "Missing flow target: " + row.flowTargetId());
            }
        } else if (template == null) {
            issue(row, issues, PlanValidationSeverity.ERROR, "Template",
                    "Missing template: " + row.templateId());
        }
        if (authProfile == null) {
            issue(row, issues, PlanValidationSeverity.ERROR, "Auth",
                    "Missing target auth profile: " + row.target().targetAuthProfileId());
        } else if (!isManual(authProfile) && snapshot.authProviders().get(authProfile.providerId()) == null) {
            issue(row, issues, PlanValidationSeverity.WARNING, "Auth",
                    "Auth provider is missing for target profile: " + authProfile.providerId());
        }
        if (row.targetType() == AccessTargetType.REQUEST_TEMPLATE
                && template != null
                && templateUsesData(template)
                && row.target().dataProfileId().isBlank()) {
            issue(row, issues, PlanValidationSeverity.ERROR, "Data",
                    "Missing data profile for template data.* placeholders");
        }
        validateSetup(row, snapshot, issues);
        validateTeardown(row, snapshot, authProfile, dataProfile, issues);
        if (!row.evaluationProfileId().isBlank()
                && !snapshot.evaluationProfiles().containsKey(row.evaluationProfileId())) {
            issue(row, issues, PlanValidationSeverity.WARNING, "Evaluation",
                    "Evaluation profile is missing: " + row.evaluationProfileId());
        }

        if (template != null && authProfile != null && (row.target().dataProfileId().isBlank() || dataProfile != null)) {
            Map<String, String> scenario = validationScenario(row, snapshot, runConfig.scenario())
                    .orElse(runConfig.scenario());
            validateRender(row, "Target", template, authProfile, dataProfile, runConfig.env(), scenario,
                    runConfig.legacy(), runConfig.renderMode(), issues);
        } else if (flowTarget != null && authProfile != null) {
            validateFlowTarget(row, flowTarget, authProfile, dataProfile, runConfig, issues);
        }
        validatePostChecks(row, snapshot, authProfile, dataProfile, runConfig, issues);
    }

    private void validateFlowTarget(
            AccessTestCase row,
            AccessFlowTarget flowTarget,
            AuthProfile authProfile,
            DataProfile dataProfile,
            AccessPlanRunConfig runConfig,
            List<PlanValidationIssue> issues) {
        ScopedVariableStore store = storeFactory.from(
                runConfig.env(),
                authProfile.state(),
                dataProfile,
                runConfig.scenario(),
                runConfig.legacy());
        TemplateRenderer renderer = new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider()));
        for (FlowInjectionOverride override : flowTarget.injectionOverrides()) {
            if (!override.enabled()) {
                continue;
            }
            dev.nquangit.corestra.variable.RenderResult rendered = renderer.render(
                    override.valueTemplate(),
                    store,
                    runConfig.renderMode());
            if (rendered.hasUnresolvedVariables()) {
                String unresolved = String.join("; ", rendered.unresolvedVariables().stream()
                        .map(item -> item.placeholder() + " " + item.errorType())
                        .distinct()
                        .toList());
                issue(row, issues, PlanValidationSeverity.ERROR, "Unresolved",
                        "Flow override '" + override.name() + "' has unresolved placeholders: "
                                + (unresolved.isBlank() ? "unknown" : unresolved));
            }
            rendered.warnings().forEach(warning ->
                    issue(row, issues, PlanValidationSeverity.WARNING, "Render",
                            "Flow override '" + override.name() + "': " + warning));
        }
    }

    private DataProfile resolveDataProfile(
            String dataProfileId,
            AccessWorkspace snapshot,
            AccessTestCase row,
            List<PlanValidationIssue> issues) {
        if (dataProfileId == null || dataProfileId.isBlank()) {
            return null;
        }
        DataProfile dataProfile = snapshot.dataProfiles().get(dataProfileId);
        if (dataProfile == null) {
            issue(row, issues, PlanValidationSeverity.ERROR, "Data", "Missing data profile: " + dataProfileId);
        }
        return dataProfile;
    }

    private void validateSetup(AccessTestCase row, AccessWorkspace snapshot, List<PlanValidationIssue> issues) {
        switch (row.setup().mode()) {
            case NONE -> {
                if (!row.target().scenarioInstanceId().isBlank()
                        && !snapshot.scenarios().containsKey(row.target().scenarioInstanceId())) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Scenario",
                            "Missing scenario: " + row.target().scenarioInstanceId());
                }
            }
            case REUSE_SCENARIO -> {
                if (row.target().scenarioInstanceId().isBlank()) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Scenario",
                            "REUSE_SCENARIO requires a scenario id");
                } else if (!snapshot.scenarios().containsKey(row.target().scenarioInstanceId())) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Scenario",
                            "Missing scenario: " + row.target().scenarioInstanceId());
                }
            }
            case RUN_PREFIX -> {
                if (row.setup().setupFlowId().isBlank()) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Setup",
                            "RUN_PREFIX requires a setup flow id");
                }
                if (row.setup().untilBeforeStepId().isBlank()) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Setup",
                            "RUN_PREFIX requires untilBeforeStepId");
                }
            }
            case RUN_SETUP_FLOW -> {
                if (row.setup().setupFlowId().isBlank()) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Setup",
                            "RUN_SETUP_FLOW requires a setup flow id");
                }
            }
        }
    }

    private Optional<Map<String, String>> validationScenario(
            AccessTestCase row,
            AccessWorkspace snapshot,
            Map<String, String> scenario) {
        if (row.target().scenarioInstanceId().isBlank()) {
            return Optional.of(Objects.requireNonNullElse(scenario, Map.of()));
        }
        ScenarioInstance instance = snapshot.scenarios().get(row.target().scenarioInstanceId());
        if (instance == null) {
            return Optional.empty();
        }
        java.util.LinkedHashMap<String, String> merged =
                new java.util.LinkedHashMap<>(Objects.requireNonNullElse(scenario, Map.of()));
        merged.putAll(instance.toVariableMap());
        return Optional.of(Map.copyOf(merged));
    }

    private void validateRender(
            AccessTestCase row,
            String label,
            AccessRequestTemplate template,
            AuthProfile authProfile,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            List<PlanValidationIssue> issues) {
        ScopedVariableStore store = storeFactory.from(env, authProfile.state(), dataProfile, scenario, legacy);
        RenderedAccessRequest rendered = templateRenderer.render(template, store, mode);
        if (!rendered.success()) {
            String unresolved = String.join("; ", rendered.unresolvedVariables().stream()
                    .map(item -> item.placeholder() + " " + item.errorType())
                    .distinct()
                    .toList());
            issue(row, issues, PlanValidationSeverity.ERROR, "Unresolved",
                    label + " has unresolved placeholders: " + (unresolved.isBlank() ? "unknown" : unresolved));
        }
        rendered.warnings().forEach(warning ->
                issue(row, issues, PlanValidationSeverity.WARNING, "Render", label + ": " + warning));
    }

    private void validatePostChecks(
            AccessTestCase row,
            AccessWorkspace snapshot,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            AccessPlanRunConfig runConfig,
            List<PlanValidationIssue> issues) {
        for (PostCheckRequest postCheck : row.postChecks()) {
            if (!postCheck.enabled()) {
                continue;
            }
            AccessRequestTemplate template = snapshot.templates().get(postCheck.templateId());
            if (template == null) {
                issue(row, issues, PlanValidationSeverity.ERROR, "Post-check",
                        "Post-check '" + postCheck.name() + "' missing template: " + postCheck.templateId());
                continue;
            }
            DataProfile dataProfile = !postCheck.dataProfileId().isBlank()
                    ? snapshot.dataProfiles().get(postCheck.dataProfileId())
                    : targetDataProfile;
            if (!postCheck.dataProfileId().isBlank() && dataProfile == null) {
                issue(row, issues, PlanValidationSeverity.ERROR, "Post-check",
                        "Post-check '" + postCheck.name() + "' missing data profile: " + postCheck.dataProfileId());
            }
            AuthProfile authProfile = resolvePostCheckAuthProfile(postCheck, targetAuthProfile, dataProfile, snapshot)
                    .orElse(null);
            if (authProfile == null) {
                issue(row, issues, PlanValidationSeverity.ERROR, "Post-check",
                        "Post-check '" + postCheck.name() + "' auth profile could not be resolved");
            } else if (!isManual(authProfile) && snapshot.authProviders().get(authProfile.providerId()) == null) {
                issue(row, issues, PlanValidationSeverity.WARNING, "Post-check",
                        "Post-check '" + postCheck.name() + "' auth provider is missing: " + authProfile.providerId());
            }
            if (templateUsesData(template) && dataProfile == null) {
                issue(row, issues, PlanValidationSeverity.ERROR, "Post-check",
                        "Post-check '" + postCheck.name() + "' requires a data profile");
            }
            Optional<Map<String, String>> scenario = postCheckScenario(postCheck, runConfig.scenario(), snapshot);
            if (scenario.isEmpty()) {
                issue(row, issues, PlanValidationSeverity.ERROR, "Post-check",
                        "Post-check '" + postCheck.name() + "' missing scenario: " + postCheck.scenarioInstanceId());
            }
            if (authProfile != null && (!templateUsesData(template) || dataProfile != null) && scenario.isPresent()) {
                validateRender(row, "Post-check '" + postCheck.name() + "'", template, authProfile, dataProfile,
                        runConfig.env(), scenario.orElseThrow(), runConfig.legacy(), runConfig.renderMode(), issues);
            }
        }
    }

    private void validateTeardown(
            AccessTestCase row,
            AccessWorkspace snapshot,
            AuthProfile targetAuthProfile,
            DataProfile targetDataProfile,
            List<PlanValidationIssue> issues) {
        if (row.teardown().mode() == TeardownMode.NONE) {
            return;
        }
        if (row.teardown().teardownFlowId().isBlank()) {
            issue(row, issues, PlanValidationSeverity.ERROR, "Teardown", "Teardown flow id is required");
        } else {
            Optional<FlowDefinition> flow = flows().stream()
                    .filter(candidate -> candidate.id().equals(row.teardown().teardownFlowId()))
                    .findFirst();
            if (flow.isEmpty()) {
                issue(row, issues, PlanValidationSeverity.ERROR, "Teardown",
                        "Teardown flow not found: " + row.teardown().teardownFlowId());
            } else {
                if (!flow.get().enabled()) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Teardown",
                            "Teardown flow is disabled: " + flow.get().id());
                }
                if (flow.get().steps().stream().noneMatch(dev.nquangit.corestra.flow.FlowStep::enabled)) {
                    issue(row, issues, PlanValidationSeverity.ERROR, "Teardown",
                            "Teardown flow has no enabled steps: " + flow.get().id());
                }
            }
        }
        AuthProfile teardownAuth = switch (row.teardown().authBinding()) {
            case TARGET_ACTOR -> targetAuthProfile;
            case DATA_OWNER -> targetDataProfile == null || targetDataProfile.ownerAuthProfileId().isBlank()
                    ? null
                    : snapshot.authProfiles().get(targetDataProfile.ownerAuthProfileId());
            case FIXED_PROFILE -> row.teardown().teardownAuthProfileId().isBlank()
                    ? null
                    : snapshot.authProfiles().get(row.teardown().teardownAuthProfileId());
        };
        if (teardownAuth == null) {
            issue(row, issues, PlanValidationSeverity.ERROR, "Teardown",
                    "Teardown auth profile could not be resolved");
        }
    }

    private Optional<AuthProfile> resolvePostCheckAuthProfile(
            PostCheckRequest postCheck,
            AuthProfile targetAuthProfile,
            DataProfile dataProfile,
            AccessWorkspace snapshot) {
        return switch (postCheck.authBinding()) {
            case TARGET_ACTOR -> Optional.ofNullable(targetAuthProfile);
            case DATA_OWNER -> dataProfile == null || dataProfile.ownerAuthProfileId().isBlank()
                    ? Optional.empty()
                    : Optional.ofNullable(snapshot.authProfiles().get(dataProfile.ownerAuthProfileId()));
            case FIXED_PROFILE -> postCheck.authProfileId().isBlank()
                    ? Optional.empty()
                    : Optional.ofNullable(snapshot.authProfiles().get(postCheck.authProfileId()));
        };
    }

    private Optional<Map<String, String>> postCheckScenario(
            PostCheckRequest postCheck,
            Map<String, String> scenario,
            AccessWorkspace snapshot) {
        if (postCheck.scenarioInstanceId().isBlank()) {
            return Optional.of(Objects.requireNonNullElse(scenario, Map.of()));
        }
        ScenarioInstance instance = snapshot.scenarios().get(postCheck.scenarioInstanceId());
        if (instance == null) {
            return Optional.empty();
        }
        java.util.LinkedHashMap<String, String> merged =
                new java.util.LinkedHashMap<>(Objects.requireNonNullElse(scenario, Map.of()));
        merged.putAll(instance.toVariableMap());
        return Optional.of(Map.copyOf(merged));
    }

    private void issue(
            AccessTestCase row,
            List<PlanValidationIssue> issues,
            PlanValidationSeverity severity,
            String category,
            String message) {
        issues.add(new PlanValidationIssue(row.id(), row.name(), severity, category, message));
    }

    private boolean safetySensitive(AccessRequestTemplate template) {
        OperationMetadata metadata = template.operationMetadata();
        return metadata.stateChanging()
                || metadata.consumable()
                || metadata.operationType() == OperationType.STATE_CHANGING
                || metadata.operationType() == OperationType.CONSUMABLE;
    }

    private boolean safetySensitive(AccessFlowTarget flowTarget) {
        return flowTarget.flowSnapshot().steps().stream()
                .filter(FlowStep::enabled)
                .anyMatch(step -> switch (step.requestTemplate().method().toUpperCase(java.util.Locale.ROOT)) {
                    case "GET", "HEAD", "OPTIONS" -> false;
                    default -> true;
                });
    }

    private static boolean isManual(AuthProfile profile) {
        return profile.manualAuth(); // manual and Anonymous profiles never log in
    }

    private void ensureEditable() {
        if (isPlanRunning()) {
            throw new IllegalStateException("Access plan is running; configuration editing is disabled");
        }
    }

    private boolean templateUsesData(AccessRequestTemplate template) {
        return template.placeholders().stream().map(ScopedVariableRef::scope).anyMatch(VariableScope.DATA::equals);
    }

    private Optional<AccessRequestTemplate> templateForFlowStep(String flowId, String stepId) {
        String normalizedFlowId = flowId == null ? "" : flowId.strip();
        String normalizedStepId = stepId == null ? "" : stepId.strip();
        return repository.templates().stream()
                .filter(template -> template.sourceFlowId().equals(normalizedFlowId))
                .filter(template -> template.sourceStepId().equals(normalizedStepId))
                .findFirst();
    }

    private String resolveFlowTargetStepId(FlowDefinition flow, String targetStepId) {
        if (targetStepId != null && !targetStepId.isBlank()) {
            String normalized = targetStepId.strip();
            if (!flow.hasStep(normalized)) {
                throw new IllegalArgumentException("Target step is not part of the selected flow");
            }
            return normalized;
        }
        for (int index = flow.steps().size() - 1; index >= 0; index--) {
            FlowStep step = flow.steps().get(index);
            if (step.enabled()) {
                return step.id();
            }
        }
        throw new IllegalArgumentException("Flow has no enabled steps to target");
    }

    private String stepName(FlowDefinition flow, String stepId) {
        return flow.steps().stream()
                .filter(step -> step.id().equals(stepId))
                .map(FlowStep::name)
                .findFirst()
                .orElse(stepId);
    }

    private AccessRequestTemplateFactory templateFactory() {
        return new AccessRequestTemplateFactory(
                idGenerator,
                new AccessRequestTemplateAnalyzer(new TemplateRenderer(
                        new VariableResolver(new DefaultRuntimeValueProvider()))),
                new RequestTemplateHasher(),
                RenderMode.STRICT);
    }

    private AccessRequestTemplate disabled(AccessRequestTemplate template) {
        return new AccessRequestTemplate(
                template.id(),
                template.name(),
                template.baseRequest(),
                template.placeholders(),
                template.operationMetadata(),
                template.sourceFlowId(),
                template.sourceStepId(),
                template.sourceRequestHash(),
                false);
    }

    private AccessTestCase copyWithStatus(AccessTestCase original, RunStatus status, long lastRunAtEpochMillis) {
        return new AccessTestCase(
                original.id(),
                original.name(),
                original.targetType(),
                original.templateId(),
                original.flowTargetId(),
                original.flowId(),
                original.targetStepId(),
                original.setup(),
                original.target(),
                original.expected(),
                original.evaluationProfileId(),
                original.assertions(),
                original.postChecks(),
                original.teardown(),
                original.enabled(),
                status,
                lastRunAtEpochMillis);
    }

    /** An edit of a record deleted meanwhile must not store it again under its old id. */
    private static void requireStored(String existingId, java.util.function.Function<String, ? extends Optional<?>> find, String kind) {
        if (existingId != null && !existingId.isBlank() && find.apply(existingId.strip()).isEmpty()) {
            throw new IllegalArgumentException("This " + kind + " was deleted");
        }
    }

    private String normalizeExistingOrNew(String existingId, String prefix) {
        if (existingId == null || existingId.isBlank()) {
            return idGenerator.newId(prefix);
        }
        return existingId.strip();
    }

    private static String normalizeScopedKey(String value, String prefix, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " key must not be blank");
        }
        String key = value.strip();
        if (!key.startsWith(prefix)) {
            throw new IllegalArgumentException(label + " key must start with " + prefix);
        }
        key = key.substring(prefix.length()).strip();
        if (key.isEmpty() || key.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(
                    label + " key must not contain whitespace");
        }
        return key;
    }

    private static String normalizeRequiredText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.strip();
    }

    private String normalizeProviderForSave(String providerId) {
        String normalized = providerId == null || providerId.isBlank()
                ? AuthProfile.MANUAL_PROVIDER_ID
                : providerId.strip();
        if (!AuthProfile.MANUAL_PROVIDER_ID.equals(normalized)
                && repository.authProvider(normalized).isEmpty()) {
            throw new IllegalArgumentException("Auth provider not found: " + normalized);
        }
        return normalized;
    }

    private String normalizeOwnerProfileId(String authProfileId) {
        if (authProfileId == null || authProfileId.isBlank()) {
            return "";
        }
        String normalized = authProfileId.strip();
        if (repository.authProfile(normalized).isEmpty()) {
            throw new IllegalArgumentException("Owner auth profile not found: " + normalized);
        }
        return normalized;
    }

    private static String requestSummary(StoredRequestTemplate request) {
        StringBuilder summary = new StringBuilder();
        summary.append(request.method()).append(' ')
                .append(request.scheme()).append("://")
                .append(request.host()).append(':')
                .append(request.port())
                .append(request.pathAndQuery())
                .append('\n');
        for (String header : request.headerLines()) {
            summary.append(header).append('\n');
        }
        if (!request.body().isEmpty()) {
            summary.append('\n').append(request.body());
        }
        return summary.toString();
    }
}
