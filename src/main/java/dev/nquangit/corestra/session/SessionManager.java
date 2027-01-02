package dev.nquangit.corestra.session;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.http.cookie.CookieJar;
import dev.nquangit.corestra.interaction.InteractionAbortedException;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer;
import dev.nquangit.corestra.auth.runtime.AuthEnsureResult;
import dev.nquangit.corestra.auth.runtime.AuthEnsureStatus;
import dev.nquangit.corestra.auth.runtime.AuthFlowPurpose;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.AuthStore;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.transform.JwtExpiry;
import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import dev.nquangit.corestra.util.Duplicates;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Coordinates project-level session profile selection, state updates, and auth refresh.
 */
public final class SessionManager {
    private static final Pattern SESSION_OR_AUTH_PLACEHOLDER =
            Pattern.compile("\\{\\{\\s*(totp:)?(session|auth|credentials)\\.([A-Za-z0-9_.-]+)\\s*}}");

    private final SessionProfileRepository repository;
    private final Supplier<List<FlowDefinition>> flowsSupplier;
    private final FlowEngine flowEngine;
    private final ExtractionService extractionService;
    private final Clock clock;
    private final AuthStore accessRepository;
    private final AuthManager authManager;
    private final AuthInjectionRuleRenderer authInjectionRuleRenderer;
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> authenticationGenerations = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<SessionProfileChangeEvent>> profileChangeListeners =
            new CopyOnWriteArrayList<>();
    /** Failed or useless logins per profile: backoff and auto-pause shared by every automatic login. */
    private final SessionHealth health = new SessionHealth();
    /** Match lists already warned about (several profiles matching one request): in live traffic, and by the latest runs. */
    private final java.util.Set<String> warnedMultipleMatches = ConcurrentHashMap.newKeySet();
    private final java.util.Set<String> warnedMultipleMatchesOfRuns = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) { return size() > 200; }
    }));
    /** Provider rules (provider id, rule id) already warned about as not applied to live traffic. */
    private final java.util.Set<String> warnedAccessOnlyRules = ConcurrentHashMap.newKeySet();
    /** Session profile id → generation already warned about as refused by the target with nothing to log it in again. */
    private final ConcurrentHashMap<String, Long> warnedLost = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> requestedWhileOff = new ConcurrentHashMap<>();
    private final dev.nquangit.corestra.auth.runtime.TargetAuthFailureDetector failureDetector =
            new dev.nquangit.corestra.auth.runtime.TargetAuthFailureDetector();
    /** Runtime-only binds, source profile id → target profile id; never persisted (lost on unload). */
    private final ConcurrentHashMap<String, String> bindings = new ConcurrentHashMap<>();
    /** Why each profile's authentication last changed; runtime only. */
    private final ConcurrentHashMap<String, AuthChangeCause> authChanges = new ConcurrentHashMap<>();
    /** Outer cause (e.g. a live re-login) that nested generation changes on this thread report instead of their own. */
    private final ThreadLocal<String> pendingCause = new ThreadLocal<>();

    /**
     * Creates a session manager.
     *
     * @param repository session profile repository
     * @param flowsSupplier current Flowise flows
     * @param flowEngine flow execution engine used for auth flows
     * @param extractionService extractor used by response-side session rules
     * @param clock runtime clock
     */
    public SessionManager(
            SessionProfileRepository repository,
            Supplier<List<FlowDefinition>> flowsSupplier,
            FlowEngine flowEngine,
            ExtractionService extractionService,
            Clock clock) {
        this(repository, flowsSupplier, flowEngine, extractionService, clock, null, null,
                new AuthInjectionRuleRenderer());
    }

    /**
     * Creates a session manager that can reuse shared Access Auth Profiles.
     *
     * @param repository session profile repository
     * @param flowsSupplier current Flowise flows
     * @param flowEngine flow execution engine used for standalone auth flows
     * @param extractionService extractor used by response-side session rules
     * @param clock runtime clock
     * @param accessRepository shared Access Testing repository
     * @param authManager shared authentication runtime
     * @param authInjectionRuleRenderer renderer for linked provider injection rules
     */
    public SessionManager(
            SessionProfileRepository repository,
            Supplier<List<FlowDefinition>> flowsSupplier,
            FlowEngine flowEngine,
            ExtractionService extractionService,
            Clock clock,
            AuthStore accessRepository,
            AuthManager authManager,
            AuthInjectionRuleRenderer authInjectionRuleRenderer) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.flowsSupplier = Objects.requireNonNull(flowsSupplier, "flowsSupplier");
        this.flowEngine = Objects.requireNonNull(flowEngine, "flowEngine");
        this.extractionService = Objects.requireNonNull(extractionService, "extractionService");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.accessRepository = accessRepository;
        this.authManager = authManager;
        this.authInjectionRuleRenderer = Objects.requireNonNull(authInjectionRuleRenderer,
                "authInjectionRuleRenderer");
    }

    /** Returns enabled and disabled shared Auth Profiles available for Session bindings. */
    public List<AuthProfile> linkedAuthProfiles() {
        return accessRepository == null ? List.of() : accessRepository.authProfiles();
    }

    /** The shared Auth Profiles in use: without the archived ones (pickers). */
    public List<AuthProfile> authProfilesInUse() {
        return linkedAuthProfiles().stream().filter(actor -> accessRepository.archivedReason(actor).isEmpty()).toList();
    }

    /** Returns the name of the Auth Provider behind a shared Auth Profile, or empty when unknown or manual. */
    public String linkedAuthProviderName(String authProfileId) {
        if (accessRepository == null || authProfileId == null || authProfileId.isBlank()) return "";
        return accessRepository.authProfile(authProfileId)
                .flatMap(actor -> accessRepository.authProvider(actor.anonymous() ? actor.anonymousOf() : actor.providerId()))
                .map(AuthProvider::name).orElse(""); // an Anonymous profile names the provider it belongs to
    }

    /** Returns whether this runtime was wired with shared authentication support. */
    public boolean linkedAuthAvailable() {
        return accessRepository != null && authManager != null;
    }

    /** Returns whether a profile has either linked or standalone authentication configured. */
    public boolean hasAuthentication(SessionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (profile.idleLinked()) return false; // a leftover standalone flow must never log in an idle slot
        return profile.usesLinkedAuthProfile() || !profile.authConfig().mainAuthFlowId().isBlank();
    }

    /**
     * Loads session profiles.
     *
     * @return immutable profiles
     */
    public List<SessionProfile> profiles() {
        return repository.loadProfiles();
    }

    Optional<SessionProfile> profile(String profileId) {
        return repository.profile(profileId);
    }

    /**
     * Temporarily binds a linked profile to another linked profile's session. The source keeps its scope;
     * every request it handles then uses the target (injection, templates, login, re-login, extraction).
     * Runtime only, one hop: a target cannot itself be bound and a source cannot be a target.
     *
     * @throws IllegalArgumentException with a user-facing reason when the bind is not allowed
     */
    public synchronized void bind(String sourceId, String targetId) {
        Optional<String> problem = bindProblem(sourceId, targetId);
        if (problem.isPresent()) throw new IllegalArgumentException(problem.get());
        String previous = bindings.put(sourceId, targetId);
        recordAuthChange(sourceId, "bound to '" + repository.profile(targetId).map(SessionProfile::name).orElse("(missing)") + "'");
        notifyBinding(sourceId, targetId);
        if (previous != null && !previous.equals(targetId)) notifyBinding(previous);
    }

    /** Removes the bind of {@code sourceId}; returns false when it was not bound. */
    public synchronized boolean unbind(String sourceId) {
        String target = sourceId == null ? null : bindings.remove(sourceId);
        if (target == null) return false;
        recordAuthChange(sourceId, "unbound from '" + repository.profile(target).map(SessionProfile::name).orElse("(missing)") + "'");
        notifyBinding(sourceId, target);
        return true;
    }

    /**
     * Moves a profile to list position {@code index}. The list order is the match priority (the first enabled
     * profile whose scope matches wins); General is only the fallback and stays first.
     */
    public void moveProfile(String id, int index) {
        synchronized (repository) {
            List<SessionProfile> profiles = new ArrayList<>(repository.loadProfiles());
            SessionProfile moving = profiles.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
            if (moving == null || moving.isGeneral()) return;
            profiles.remove(moving);
            profiles.add(Math.max(1, Math.min(index, profiles.size())), moving);
            repository.saveProfiles(profiles);
        }
        notifyProfileChanged(new SessionProfileChangeEvent(id, SessionProfileChangeType.PROFILE_SAVED));
    }

    /** Moves {@code id} right before or after {@code otherId}: the list shown leaves some profiles out, so its indexes differ. */
    public void moveProfileNextTo(String id, String otherId, boolean after) {
        List<String> others = profiles().stream().map(SessionProfile::id).filter(other -> !other.equals(id)).toList();
        int index = others.indexOf(otherId);
        if (index >= 0) moveProfile(id, index + (after ? 1 : 0));
    }

    /** Why {@code sourceId} cannot be bound to {@code targetId}, or empty when it can. */
    public Optional<String> bindProblem(String sourceId, String targetId) {
        SessionProfile source = sourceId == null ? null : repository.profile(sourceId).orElse(null);
        SessionProfile target = targetId == null ? null : repository.profile(targetId).orElse(null);
        if (source == null || target == null) return Optional.of("Session Profile not found");
        if (source.id().equals(target.id())) return Optional.of("A profile cannot be bound to itself");
        if (!source.linkedMode()) return Optional.of("Only profiles in Linked Auth Profile mode can be bound");
        if (!target.usesLinkedAuthProfile()) return Optional.of("'" + target.name() + "' has no Auth Profile");
        if (bindings.containsKey(target.id())) return Optional.of("'" + target.name() + "' is bound itself (one hop only)");
        if (bindings.containsValue(source.id())) {
            return Optional.of("'" + source.name() + "' is the target of another bind (one hop only)");
        }
        return Optional.empty();
    }

    /** The profile {@code sourceId} is bound to, if any. */
    public Optional<SessionProfile> boundTarget(String sourceId) {
        String target = sourceId == null ? null : bindings.get(sourceId);
        return target == null ? Optional.empty() : repository.profile(target);
    }

    /** Current binds, source id → target id. */
    public Map<String, String> bindings() {
        return Map.copyOf(bindings);
    }

    /**
     * Note shown after a profile name: "→ Alice" for a bound source, else empty. A target gets no note;
     * only its own bind strip lists the profiles that use it. An archived profile gets "(archived)".
     */
    public String bindingNote(String profileId) {
        if (profileId == null) return "";
        String target = bindings.get(profileId);
        if (target != null) return "→ " + repository.profile(target).map(SessionProfile::name).orElse("(missing)");
        return repository.profile(profileId).filter(this::archived).isPresent() ? "(archived)" : "";
    }

    /** The id a request for {@code profileId} actually uses. */
    private String resolve(String profileId) {
        String target = profileId == null ? null : bindings.get(profileId);
        if (target == null) return profileId;
        // Project import writes the repository directly; drop a bind it made invalid instead of following it.
        if (repository.profile(profileId).filter(SessionProfile::linkedMode).isEmpty()
                || repository.profile(target).filter(SessionProfile::usesLinkedAuthProfile).isEmpty()) {
            pruneBindings();
            return profileId;
        }
        return target;
    }

    /** Refuses an explicitly chosen profile that is off while bound (it must not keep sending as its target). */
    private void requireEnabledSource(String chosenId, String resolvedId, RuntimeException refusal) {
        if (!chosenId.equals(resolvedId) && repository.profile(chosenId).map(p -> !p.enabled() || archived(p)).orElse(true)) throw refusal;
    }

    /**
     * A bind target counts as enabled while an enabled profile is bound to it (linked profiles start disabled). An
     * archived profile never does, neither as target nor as source.
     */
    public boolean effectivelyEnabled(SessionProfile profile) {
        return !archived(profile) && (profile.enabled() || bindings.entrySet().stream().anyMatch(e -> e.getValue().equals(profile.id())
                && repository.profile(e.getKey()).map(source -> source.enabled() && !archived(source)).orElse(false)));
    }

    /** Why a linked profile is out of use: its Auth Profile, or that one's Auth Provider, is archived. Blank = in use. */
    public String archivedReason(SessionProfile profile) {
        if (accessRepository == null || !profile.usesLinkedAuthProfile()) return "";
        return accessRepository.authProfile(profile.linkedAuthProfileId()).map(accessRepository::archivedReason).orElse("");
    }

    public boolean archived(SessionProfile profile) {
        return !archivedReason(profile).isEmpty();
    }

    /** The group (company) of the Auth Profile a Session profile is linked to, "" without one. Display only. */
    public String groupOf(SessionProfile profile) {
        return profile == null || !profile.usesLinkedAuthProfile() ? "" : groupOfAuthProfile(profile.linkedAuthProfileId());
    }

    private String groupOfAuthProfile(String authProfileId) {
        return accessRepository == null ? "" : accessRepository.authProfile(authProfileId).map(AuthProfile::group).orElse("");
    }

    /** A Session profile's name for places without a group heading: "maker · GLOBEX Ltd". */
    public String label(SessionProfile profile) {
        return AuthProfile.label(profile.displayName(), groupOf(profile));
    }

    /**
     * Moves everyone of a group right below its first one, in the order they have: this changes which profile is tried
     * first for a request.
     *
     * @return whether anything moved
     */
    public boolean bringGroupTogether(String group) {
        String first;
        synchronized (repository) {
            List<SessionProfile> profiles = repository.loadProfiles();
            List<SessionProfile> members = profiles.stream().filter(p -> !p.isGeneral() && groupOf(p).equalsIgnoreCase(group)).toList();
            if (group.isBlank() || members.size() < 2) return false;
            List<SessionProfile> ordered = new ArrayList<>(profiles);
            ordered.removeAll(members);
            ordered.addAll(profiles.indexOf(members.get(0)), members); // nobody of the group stands above its first one
            if (ordered.equals(profiles)) return false;
            repository.saveProfiles(ordered);
            first = members.get(0).id();
        }
        notifyProfileChanged(new SessionProfileChangeEvent(first, SessionProfileChangeType.PROFILE_SAVED));
        return true;
    }

    /** An Auth Profile or Auth Provider was archived, restored or moved to another group: every view re-reads its linked profiles. */
    public void archiveChanged() {
        repository.loadProfiles().stream().filter(SessionProfile::usesLinkedAuthProfile).map(SessionProfile::id)
                .forEach(this::notifyBinding);
    }

    /** Drops binds whose source or target was deleted or is no longer linked to an Auth Profile. */
    private void pruneBindings() {
        List<String> gone = new ArrayList<>();
        synchronized (this) {
            bindings.forEach((source, target) -> {
                boolean valid = repository.profile(source).filter(SessionProfile::linkedMode).isPresent()
                        && repository.profile(target).filter(SessionProfile::usesLinkedAuthProfile).isPresent();
                if (!valid && bindings.remove(source, target)) { gone.add(source); gone.add(target); }
            });
        }
        gone.forEach(this::notifyBinding);
    }

    private void notifyBinding(String... ids) {
        for (String id : ids) notifyProfileChanged(new SessionProfileChangeEvent(id, SessionProfileChangeType.BINDING_CHANGED));
    }

    ScheduledAuthInfo scheduledAuthInfo(SessionProfile profile) {
        if (!profile.usesLinkedAuthProfile() || accessRepository == null) {
            return new ScheduledAuthInfo("Standalone", "Authentication", profile.authConfig().mainAuthFlowId(),
                    profile.state(), 0L);
        }
        AuthProfile actor = accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        AuthProvider provider = actor == null ? null : accessRepository.authProvider(actor.providerId()).orElse(null);
        boolean keepAlive = provider != null && provider.keepAlive().enabled();
        return new ScheduledAuthInfo(actor == null ? profile.linkedAuthProfileId() : actor.name(),
                keepAlive ? "Keep-alive" : "Authentication",
                provider == null ? "" : keepAlive ? provider.keepAlive().flowId() : provider.loginFlowId(),
                keepAlive && actor != null ? linkedState(actor) : profile.state(),
                authManager == null ? 0L : authManager.maintenanceRetryAtEpochMillis(profile.linkedAuthProfileId()));
    }

    record ScheduledAuthInfo(String actorName, String mode, String flowId, SessionState state, long retryAt) { }

    /**
     * Adds a listener for profile and state changes.
     *
     * @param listener listener to add
     */
    public void addProfileChangeListener(Consumer<SessionProfileChangeEvent> listener) {
        profileChangeListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Removes a previously registered profile change listener.
     *
     * @param listener listener to remove
     */
    public void removeProfileChangeListener(Consumer<SessionProfileChangeEvent> listener) {
        profileChangeListeners.remove(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Saves one profile.
     *
     * @param requested profile to save
     * @return saved profile
     */
    public SessionProfile saveProfile(SessionProfile requested) {
        SessionProfile stored = repository.loadProfiles().stream().filter(p -> p.id().equals(requested.id())).findFirst().orElse(null);
        SessionProfile profile = stored != null && anonymousManaged(stored)
                ? stored.withEnabled(true) : requested; // Anonymous: nothing to edit, always on
        String link = profile.linkedAuthProfileId();
        if (!link.isBlank()) {
            repository.loadProfiles().stream()
                    .filter(other -> !other.id().equals(profile.id()) && other.linkedAuthProfileId().equals(link))
                    .findFirst().ifPresent(other -> {
                        throw new IllegalArgumentException("this Auth Profile is already used by Session profile \""
                                + other.name() + "\" (one Session profile per Auth Profile)");
                    });
        }
        SessionProfile saved;
        synchronized (repository) {
            // A form or switch holds a copy read earlier: never write its state over a token stored since.
            SessionProfile latest = repository.profile(profile.id()).orElse(null);
            saved = repository.saveProfile(latest == null ? profile : profile.withState(latest.state()));
        }
        if (health.reset(saved.id())) notifyHealth(saved.id()); // new settings deserve a fresh attempt
        notifyProfileChanged(new SessionProfileChangeEvent(saved.id(), SessionProfileChangeType.PROFILE_SAVED));
        pruneBindings();
        return saved;
    }

    /**
     * Copies a profile right after the source under a new id and a unique "(copy)" name. The copy is
     * disabled (a live copy would inject into the same traffic), never a system profile, and starts with
     * empty session state; scope, linked actor, auth, scheduler and rules are kept.
     *
     * @param id source profile id
     * @return saved copy
     */
    public SessionProfile duplicateProfile(String id) {
        repository.loadProfiles().stream().filter(p -> p.id().equals(id)).findFirst().filter(this::anonymousManaged)
                .ifPresent(p -> {
                    throw new IllegalArgumentException("\"" + p.name() + "\" is managed by its Auth Provider and cannot be duplicated");
                });
        SessionProfile copy;
        synchronized (repository) { // load+save as one step so a concurrent token refresh is not overwritten
        List<SessionProfile> profiles = repository.loadProfiles();
        int index = -1;
        for (int i = 0; i < profiles.size() && index < 0; i++) {
            if (profiles.get(i).id().equals(id)) index = i;
        }
        if (index < 0) throw new IllegalArgumentException("Session profile not found (deleted)");
        SessionProfile source = profiles.get(index);
        copy = new SessionProfile(UUID.randomUUID().toString(),
                Duplicates.copyName(source.name(), profiles.stream().map(SessionProfile::name).toList()),
                // One Session profile per Auth Profile: a linked copy starts as an idle slot.
                false, false, source.scope(), source.authSource(), "", source.authConfig(), source.scheduler(),
                SessionState.empty(), source.injectionRules(), source.extractionRules());
        repository.saveProfiles(Duplicates.insertAfter(profiles, index, copy));
        }
        notifyProfileChanged(new SessionProfileChangeEvent(copy.id(), SessionProfileChangeType.PROFILE_SAVED));
        return copy;
    }

    /** Request header whose value selects the Session Handler profile created for an Auth Profile. */
    public static final String ACTOR_HEADER = "X-Corestra-User";

    /**
     * Returns the scope regex created for an Auth Profile name: {@code ^name$} where each regex
     * metacharacter {@code \ ^ $ . | ? * + ( ) [ ] { }} is preceded by one backslash. Removing the anchors
     * and every escaping backslash gives back the literal header value.
     */
    public static String actorHeaderPattern(String authProfileName) {
        StringBuilder pattern = new StringBuilder("^");
        for (char c : authProfileName.strip().toCharArray()) {
            if ("\\^$.|?*+()[]{}".indexOf(c) >= 0) pattern.append('\\');
            pattern.append(c);
        }
        return pattern.append('$').toString();
    }

    /**
     * Creates a disabled Session Handler profile linked to a newly created Auth Profile, scoped to requests
     * whose {@link #ACTOR_HEADER} equals the Auth Profile name. Does nothing when a profile already links it.
     *
     * @return created profile, or empty when one already existed
     */
    /**
     * Header value for an actor name: diacritics folded to ASCII (Burp sends header bytes as Latin-1, so
     * "Quản trị" would not round-trip) and any remaining non-printable-ASCII character replaced by '-'.
     */
    public static String actorHeaderValue(String name) {
        String folded = java.text.Normalizer.normalize(name.strip().replace('đ', 'd').replace('Đ', 'D'), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        StringBuilder out = new StringBuilder();
        folded.chars().forEach(c -> out.append(c >= 0x20 && c < 0x7f ? (char) c : '-'));
        return out.toString();
    }

    /**
     * Whether {@code profile} is the Session profile of an Auth Provider's Anonymous profile: read-only, always on
     * and not listed (only a ⇄ bind target), deleted only with its Auth Profile.
     */
    public boolean anonymousManaged(SessionProfile profile) {
        if (profile == null || accessRepository == null || profile.linkedAuthProfileId().isBlank()) return false;
        return accessRepository.authProfile(profile.linkedAuthProfileId()).map(AuthProfile::anonymous).orElse(false);
    }

    /** Turns on the Anonymous Session profiles an older version or an imported file left off. */
    public void enableAnonymousProfiles() {
        profiles().stream().filter(profile -> !profile.enabled() && anonymousManaged(profile)).forEach(this::saveProfile);
    }

    /** The profiles the user manages: without the Anonymous and the archived ones (General is always there). */
    public List<SessionProfile> listedProfiles() {
        return profiles().stream().filter(profile -> !anonymousManaged(profile) && !hidden(profile)).toList();
    }

    private boolean hidden(SessionProfile profile) {
        return !profile.isGeneral() && archived(profile);
    }

    /** How many profiles {@link #listedProfiles} leaves out because their Auth Profile or Auth Provider is archived. */
    public int hiddenByArchive() {
        return (int) profiles().stream().filter(profile -> !anonymousManaged(profile) && hidden(profile)).count();
    }

    /** All profiles in use, the Anonymous ones last (pickers). */
    public List<SessionProfile> profilesAnonymousLast() {
        return profiles().stream().filter(profile -> !hidden(profile)).sorted(java.util.Comparator.comparing(this::anonymousManaged)).toList();
    }

    public Optional<SessionProfile> createLinkedProfile(String authProfileId, String authProfileName) {
        return createLinkedProfile(authProfileId, authProfileName, false);
    }

    /** The Session profile linked to an Auth Profile, if any. */
    public Optional<SessionProfile> linkedProfileOf(String authProfileId) {
        String id = authProfileId == null ? "" : authProfileId.strip();
        return repository.loadProfiles().stream().filter(p -> !id.isEmpty() && p.linkedAuthProfileId().equals(id)).findFirst();
    }

    /**
     * "Use for live traffic…": the Auth Profile's linked Session profile (created when missing), enabled, with the chosen
     * scope; its "Requests from" sources are kept. {@code hosts} feed {@link LiveTrafficScope#LOGIN_FLOW_HOSTS}.
     */
    public SessionProfile useForLiveTraffic(String authProfileId, LiveTrafficScope choice, List<String> hosts) {
        AuthProfile actor = accessRepository == null ? null : accessRepository.authProfile(authProfileId).orElse(null);
        if (actor == null) throw new IllegalArgumentException("Auth Profile not found");
        if (actor.anonymous()) throw new IllegalArgumentException("'" + actor.name() + "' is managed by its Auth Provider");
        String archived = accessRepository.archivedReason(actor);
        if (!archived.isEmpty()) throw new IllegalArgumentException(archived + RESTORE_HINT);
        SessionProfile profile = linkedProfileOf(actor.id())
                .or(() -> createLinkedProfile(actor.id(), actor.name())).orElseThrow();
        SessionToolSources tools = profile.scope().tools();
        SessionScope scope = switch (choice) {
            case BURP_TARGET_SCOPE -> new SessionScope(SessionScopeMode.BURP_TARGET_SCOPE, List.of(), List.of(), tools);
            case LOGIN_FLOW_HOSTS -> {
                List<String> named = hosts == null ? List.of() : hosts.stream().filter(h -> h != null && !h.isBlank())
                        .map(String::strip).distinct().toList();
                if (named.isEmpty()) throw new IllegalArgumentException("The login flow names no host");
                String alternatives = named.stream().map(h -> actorHeaderPattern(h).substring(1, actorHeaderPattern(h).length() - 1))
                        .collect(java.util.stream.Collectors.joining("|"));
                yield new SessionScope(SessionScopeMode.CUSTOM, List.of(new SessionScopeCriterion(SessionCriterionType.HOST, "",
                        "(?i)^(?:" + alternatives + ")$")), List.of(), tools);
            }
            case ACTOR_HEADER -> new SessionScope(SessionScopeMode.CUSTOM, List.of(new SessionScopeCriterion(
                    SessionCriterionType.HEADER, ACTOR_HEADER, actorHeaderPattern(actorHeaderValue(profile.name())))), List.of(), tools);
        };
        SessionProfile saved = saveProfile(profile.withConfig(profile.name(), scope, profile.authConfig(), profile.scheduler(),
                profile.injectionRules(), profile.extractionRules()).withEnabled(true));
        log(CorestraLog.Level.INFO, saved.name(), "Session '" + saved.name() + "' now handles live traffic: "
                + saved.scope().matchReason(new SessionTrafficContext("", true, "", "", "", List.of(), "")), () -> "");
        return saved;
    }

    /** Creates the linked Session profile of an Auth Profile, {@code enabled} or not (an Anonymous profile's starts on). */
    public Optional<SessionProfile> createLinkedProfile(String authProfileId, String authProfileName, boolean enabled) {
        SessionProfile created;
        synchronized (repository) {
            List<SessionProfile> profiles = repository.loadProfiles();
            if (profiles.stream().anyMatch(p -> p.linkedAuthProfileId().equals(authProfileId.strip()))) {
                return Optional.empty();
            }
            List<String> names = profiles.stream().map(SessionProfile::name).toList();
            String name = freeName(authProfileName.strip(), groupOfAuthProfile(authProfileId.strip()), names);
            created = repository.saveProfile(new SessionProfile(UUID.randomUUID().toString(), name, enabled, false,
                    SessionScope.custom(List.of(new SessionScopeCriterion(SessionCriterionType.HEADER, ACTOR_HEADER,
                            actorHeaderPattern(actorHeaderValue(name))))),
                    authProfileId, SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(),
                    SessionState.empty(), List.of(), List.of()));
        }
        notifyProfileChanged(new SessionProfileChangeEvent(created.id(), SessionProfileChangeType.PROFILE_SAVED));
        return Optional.of(created);
    }

    /**
     * Follows an Auth Profile rename in its linked Session profile: the name changes when it is still the
     * generated one (the old Auth Profile name, optionally with a " (n)" suffix), and the generated
     * {@value #ACTOR_HEADER} scope criterion is rewritten when it still holds the generated pattern. Values the
     * user edited are left alone.
     *
     * @return true when the Session profile changed
     */
    public boolean renameLinkedProfile(String authProfileId, String oldName, String newName) {
        return renameLinkedProfile(authProfileId, oldName, "", newName);
    }

    /** {@code name}, else "name group", else "name (2)": what a generated Session profile is called when the name is taken. */
    private static String freeName(String name, String group, List<String> taken) {
        if (!taken.contains(name)) return name;
        String base = group.isEmpty() ? name : name + " " + group;
        String free = base;
        for (int n = 2; taken.contains(free); n++) free = base + " (" + n + ")";
        return free;
    }

    /** As above, for a profile that was in {@code oldGroup}: "maker GLOBEX Ltd" is a generated name too. */
    public boolean renameLinkedProfile(String authProfileId, String oldName, String oldGroup, String newName) {
        String id = authProfileId == null ? "" : authProfileId.strip();
        String before = oldName == null ? "" : oldName.strip();
        String after = newName == null ? "" : newName.strip();
        if (id.isEmpty() || after.isEmpty() || before.equals(after)) return false;
        SessionProfile updated;
        synchronized (repository) {
            List<SessionProfile> profiles = repository.loadProfiles();
            SessionProfile linked = profiles.stream().filter(p -> p.linkedAuthProfileId().equals(id)).findFirst().orElse(null);
            if (linked == null) return false;
            String group = groupOfAuthProfile(id);
            boolean generatedName = java.util.stream.Stream.of("", oldGroup, group)
                    .map(of -> java.util.regex.Pattern.quote(of.isEmpty() ? before : before + " " + of))
                    .anyMatch(generated -> linked.name().matches(generated + "( \\(\\d+\\))?"))
                    // named after a group that was renamed since: its generated criterion still says the whole name
                    || linked.name().startsWith(before + " ") && linked.scope().criteria().stream().anyMatch(c -> c.type() == SessionCriterionType.HEADER
                    && c.selector().equalsIgnoreCase(ACTOR_HEADER) && c.pattern().equals(actorHeaderPattern(actorHeaderValue(linked.name()))));
            String name = linked.name();
            if (generatedName) {
                List<String> taken = profiles.stream().filter(p -> !p.id().equals(linked.id())).map(SessionProfile::name).toList();
                name = freeName(after, group, taken);
            }
            List<String> generatedPatterns = List.of(
                    actorHeaderPattern(actorHeaderValue(before)), actorHeaderPattern(actorHeaderValue(linked.name())));
            String newPattern = actorHeaderPattern(actorHeaderValue(name));
            List<SessionScopeCriterion> criteria = linked.scope().criteria().stream()
                    .map(c -> c.type() == SessionCriterionType.HEADER && c.selector().equalsIgnoreCase(ACTOR_HEADER)
                            && generatedPatterns.contains(c.pattern())
                            ? new SessionScopeCriterion(SessionCriterionType.HEADER, c.selector(), newPattern) : c)
                    .toList();
            SessionScope scope = new SessionScope(linked.scope().mode(), criteria, linked.scope().rules(), linked.scope().tools());
            if (name.equals(linked.name()) && scope.equals(linked.scope())) return false;
            updated = repository.saveProfile(linked.withConfig(name, scope, linked.authConfig(), linked.scheduler(),
                    linked.injectionRules(), linked.extractionRules()));
        }
        notifyProfileChanged(new SessionProfileChangeEvent(updated.id(), SessionProfileChangeType.PROFILE_SAVED));
        return true;
    }

    /** Deletes every Session Handler profile linked to the Auth Profile; returns how many were removed. */
    public int deleteLinkedProfiles(String authProfileId) {
        String id = authProfileId == null ? "" : authProfileId.strip();
        if (id.isEmpty()) return 0;
        List<String> linked = repository.loadProfiles().stream()
                .filter(p -> p.linkedAuthProfileId().equals(id)).map(SessionProfile::id).toList();
        return (int) linked.stream().filter(this::deleteProfile).count();
    }

    /**
     * Deletes a non-system profile.
     *
     * @param id profile id
     * @return true when deleted
     */
    public boolean deleteProfile(String id) {
        repository.loadProfiles().stream().filter(p -> p.id().equals(id)).findFirst().filter(this::anonymousManaged)
                .ifPresent(p -> {
                    throw new IllegalArgumentException("\"" + p.name() + "\" belongs to an Auth Provider's Anonymous profile; "
                            + "delete the Auth Provider to remove it");
                });
        boolean deleted = repository.deleteProfile(id);
        if (deleted) {
            notifyProfileChanged(new SessionProfileChangeEvent(id, SessionProfileChangeType.PROFILE_DELETED));
            pruneBindings();
        }
        return deleted;
    }

    /**
     * Clears every Session Handler profile while waiting for in-flight authentication runs.
     * The repository exposes a fresh, non-persisted General profile afterwards.
     */
    public void clearAllProfiles() {
        List<String> ids = repository.loadProfiles().stream().map(SessionProfile::id).sorted().toList();
        List<ReentrantLock> acquired = new ArrayList<>();
        try {
            for (String id : ids) {
                ReentrantLock lock = locks.computeIfAbsent(id, ignored -> new ReentrantLock());
                // Called from the UI: a login holding the lock (network, TOTP wait) must not freeze Burp.
                if (!lock.tryLock(3, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("A login is running for Session profile '"
                            + repository.profile(id).map(SessionProfile::name).orElse(id) + "'; try again when it finishes");
                }
                acquired.add(lock);
            }
            repository.clear();
            bindings.clear();
            ids.forEach(id -> notifyProfileChanged(
                    new SessionProfileChangeEvent(id, SessionProfileChangeType.PROFILE_DELETED)));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for running logins", interrupted);
        } finally {
            for (int index = acquired.size() - 1; index >= 0; index--) {
                acquired.get(index).unlock();
            }
        }
    }

    /**
     * Clears one profile's state.
     *
     * @param profileId profile id
     * @return updated profile when present
     */
    public Optional<SessionProfile> clearState(String profileId) {
        ReentrantLock lock = lockFor(profileId);
        lock.lock();
        try {
            Optional<SessionProfile> current = repository.profile(profileId);
            current.filter(SessionProfile::usesLinkedAuthProfile).ifPresent(this::clearLinkedAuthState);
            Optional<SessionProfile> updated = repository.updateState(profileId, ignored -> SessionState.empty());
            updated.ifPresent(saved -> {
                advanceAuthenticationGeneration(saved.id(), "session state cleared");
                notifyProfileChanged(new SessionProfileChangeEvent(
                        saved.id(), SessionProfileChangeType.STATE_CLEARED));
            });
            return updated;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Selects a profile for the supplied traffic context.
     *
     * @param context traffic context
     * @return selected profile and warnings
     */
    public SessionProfileSelection selectProfile(SessionTrafficContext context) {
        return select(context, false);
    }

    /**
     * Selects a profile for live Burp traffic: like {@link #selectProfile} but a profile also needs its scope's
     * request sources ({@link SessionScope#tools()}) to allow the request's tool. Corestra's own sends use
     * {@link #selectProfile}, which ignores the sources.
     */
    public SessionProfileSelection selectLiveProfile(SessionTrafficContext context) {
        return select(context, true);
    }

    private SessionProfileSelection select(SessionTrafficContext context, boolean live) {
        Objects.requireNonNull(context, "context");
        // A request naming a user is served only by that user's profile, never by another one whose scope also matches.
        Optional<String> named = actorHeader(context);
        List<SessionProfile> profiles = repository.loadProfiles();
        SessionProfile general = null;
        List<SessionProfile> matches = new ArrayList<>();
        for (SessionProfile profile : profiles) {
            if (live && !profile.scope().tools().allows(context.toolTypeName())) continue;
            if (profile.isGeneral()) {
                general = profile;
                continue;
            }
            if (profile.matches(context) && (named.isEmpty() || servesActor(profile, named.get())) && !archived(profile)) {
                matches.add(profile);
            }
        }
        // The profile called exactly that beats one whose loose pattern also matches, also when it is off: then nobody is sent.
        if (named.isPresent() && (matches.stream().anyMatch(profile -> !isExactly(profile, named.get())))) {
            List<SessionProfile> exact = profiles.stream().filter(profile -> !profile.isGeneral() && isExactly(profile, named.get())
                    && profile.withEnabled(true).matches(context)).toList();
            if (!exact.isEmpty()) matches.retainAll(exact);
        }
        if (!matches.isEmpty()) {
            ArrayList<String> warnings = new ArrayList<>();
            if (matches.size() > 1) {
                String names = matches.stream().map(p -> "'" + p.name() + "'").collect(java.util.stream.Collectors.joining(", "));
                warnings.add("Multiple session profiles matched; using first profile '" + matches.getFirst().name() + "'.");
                String trace = dev.nquangit.corestra.diagnostics.LogTrace.current();
                String run = named.isEmpty() || trace.startsWith("L-") ? "" : trace;
                // live traffic: once per set, as it fires on every request in that scope; a run naming a person: once per run
                if (run.isEmpty() ? warnedMultipleMatches.add(names) : warnedMultipleMatchesOfRuns.add(run + " " + names)) {
                    log(CorestraLog.Level.WARN, matches.getFirst().name(), "Several session profiles match "
                            + context.toolTypeName() + " " + context.method() + " " + context.path() + ": " + names
                            + "; '" + matches.getFirst().name() + "' is used (first in the Session Handler list)",
                            () -> "Narrow the scopes or reorder the profiles; this warning is shown once per set of profiles"
                                    + (run.isEmpty() ? "." : " and run."));
                }
            }
            return SessionProfileSelection.of(matches.getFirst(), warnings);
        }
        if (named.isPresent()) {
            // The request asked for a user: never send it as General's user instead.
            return SessionProfileSelection.none();
        }
        if (general != null && general.matches(context) && !archived(general)) {
            return SessionProfileSelection.of(general, List.of());
        }
        return SessionProfileSelection.none();
    }

    /** The {@value #ACTOR_HEADER} value of a request, if it has one. */
    public static Optional<String> actorHeader(SessionTrafficContext context) {
        return headerValue(context.headers(), ACTOR_HEADER);
    }

    private static Optional<String> headerValue(List<String> headers, String name) {
        String prefix = name.toLowerCase(java.util.Locale.ROOT) + ":";
        return headers.stream()
                .filter(line -> line.toLowerCase(java.util.Locale.ROOT).startsWith(prefix))
                .map(line -> line.substring(prefix.length()).strip()).findFirst();
    }

    /**
     * The user a request asks for ({@value #ACTOR_HEADER}, else a mapped PwnFox colour) when that is not
     * {@code authProfileId}: "'Bob' (X-Corestra-User)". Corestra replaces such a request's session only when it is sent,
     * so what an editor shows belongs to whoever was logged in when it was captured.
     */
    public Optional<String> otherUserNamed(String authProfileId, List<String> headers) {
        Optional<String> named = headerValue(headers, ACTOR_HEADER);
        if (named.isPresent()) {
            List<String> own = new ArrayList<>();
            if (accessRepository != null) accessRepository.authProfile(authProfileId).ifPresent(actor -> own.add(actorHeaderValue(actor.name())));
            linkedProfileOf(authProfileId).ifPresent(profile -> own.add(actorHeaderValue(profile.name())));
            return named.filter(name -> !own.contains(name)).map(name -> "'" + name + "' (" + ACTOR_HEADER + ")");
        }
        return headerValue(headers, PWNFOX_HEADER).map(colour -> colour.toLowerCase(java.util.Locale.ROOT))
                .flatMap(colour -> Optional.ofNullable(pwnFoxColours.get().get(colour)).filter(id -> !id.equals(authProfileId))
                        .flatMap(id -> accessRepository == null ? Optional.empty() : accessRepository.authProfile(id))
                        .map(actor -> "'" + actor.name() + "' (PwnFox colour " + colour + ")"));
    }

    private static final String RESTORE_HINT = " (restore it in Authentication)";

    /** Header PwnFox adds to every request of a coloured container; never sent to the target. */
    public static final String PWNFOX_HEADER = "X-PwnFox-Color";
    private volatile Supplier<Map<String, String>> pwnFoxColours = Map::of;
    private final java.util.Set<String> warnedPwnFoxColours = ConcurrentHashMap.newKeySet();

    /** Where the PwnFox colour → Auth Profile id mappings come from (project settings, read per request). */
    public void setPwnFoxColours(Supplier<Map<String, String>> colours) {
        pwnFoxColours = Objects.requireNonNull(colours, "colours");
    }

    private static final int MAX_SKIPPED_HOSTS = 50;
    private final Map<String, java.util.Set<String>> pwnFoxSkipped = new ConcurrentHashMap<>();

    /** Hosts a mapped colour's requests went to without its session since the extension loaded (at most 50). */
    public List<String> pwnFoxSkippedHosts(String colour) {
        return pwnFoxSkipped.getOrDefault(colour, java.util.Set.of()).stream().sorted().toList();
    }

    /** What a request's PwnFox colour decides (see {@link #pwnFox}). */
    public enum PwnFoxKind {
        /** No colour, an unmapped one, or an explicit {@value #ACTOR_HEADER}: the normal selection runs. */
        NONE,
        /** Send with {@link PwnFoxChoice#profile()}, chosen by id. */
        USE,
        /** Mapped, but the host is outside Burp's target scope and the profile's own conditions: no session. */
        OUT_OF_SCOPE,
        /** Mapped, but its session cannot be used (none linked, off, tool not taken): stop the request. */
        STOP
    }

    /**
     * @param context the request as Session Handler sees it: without the {@value #PWNFOX_HEADER} line
     * @param problem why a {@link PwnFoxKind#STOP} request cannot be sent as its user
     */
    public record PwnFoxChoice(PwnFoxKind kind, String colour, SessionProfile profile, String problem,
                               SessionTrafficContext context) { }

    /**
     * A live request's PwnFox colour: a colour mapped to an Auth Profile selects that Auth Profile's linked Session
     * profile by id, but only when the request is in Burp's target scope or matches that profile's own non-header
     * conditions (a container sends its colour to every host, third parties included). An explicit
     * {@value #ACTOR_HEADER} wins; an unmapped colour is warned once. The context never keeps the colour line.
     */
    public PwnFoxChoice pwnFox(SessionTrafficContext raw) {
        String prefix = PWNFOX_HEADER.toLowerCase(java.util.Locale.ROOT) + ":";
        String colour = null;
        List<String> headers = new ArrayList<>();
        for (String line : raw.headers()) {
            if (line.toLowerCase(java.util.Locale.ROOT).startsWith(prefix)) {
                if (colour == null) colour = line.substring(prefix.length()).strip().toLowerCase(java.util.Locale.ROOT);
            } else {
                headers.add(line);
            }
        }
        if (colour == null) return new PwnFoxChoice(PwnFoxKind.NONE, null, null, "", raw);
        SessionTrafficContext context = new SessionTrafficContext(raw.toolTypeName(), raw.burpInScope(), raw.method(),
                raw.host(), raw.path(), headers, raw.body(), raw.scheme(), raw.port());
        if (actorHeader(context).isPresent()) return new PwnFoxChoice(PwnFoxKind.NONE, colour, null, "", context);
        Map<String, String> colours = pwnFoxColours.get();
        AuthProfile actor = accessRepository == null ? null
                : Optional.ofNullable(colours.get(colour)).flatMap(accessRepository::authProfile).orElse(null);
        if (actor == null) {
            if (!colours.isEmpty() && warnedPwnFoxColours.add(colour)) {
                log(CorestraLog.Level.WARN, "PwnFox", "PwnFox colour '" + colour + "' is not mapped to an Auth Profile;"
                        + " its requests use the normal session scope", () -> "Map it in Session Handler > PwnFox colours.");
            }
            return new PwnFoxChoice(PwnFoxKind.NONE, colour, null, "", context);
        }
        SessionProfile profile = linkedProfileOf(actor.id()).orElse(null);
        if (profile == null) {
            return new PwnFoxChoice(PwnFoxKind.STOP, colour, null, "no Session profile is linked to '" + actor.name()
                    + "' (Auth Profiles > Use for live traffic…)", context);
        }
        if (!context.burpInScope() && !profile.scope().matchesIgnoringHeaders(context)) {
            String host = context.host();
            // A container opens many third-party sites, so only the first host of a colour is a warning.
            java.util.Set<String> hosts = pwnFoxSkipped.computeIfAbsent(colour, ignored -> ConcurrentHashMap.newKeySet());
            boolean first = hosts.isEmpty();
            if (hosts.size() < MAX_SKIPPED_HOSTS) hosts.add(host);
            log(first ? CorestraLog.Level.WARN : CorestraLog.Level.DEBUG, profile.name(), "PwnFox " + colour + ": "
                    + host + " got no session of '" + actor.name() + "', it is outside Burp's target scope and the session's own"
                    + " conditions", () -> "If " + host + " is part of the test, add it to Burp's target scope, or give session '"
                    + profile.name() + "' a Host condition. Session Handler > PwnFox colours… lists every such host.");
            return new PwnFoxChoice(PwnFoxKind.OUT_OF_SCOPE, colour, profile, "", context);
        }
        String archived = accessRepository.archivedReason(actor);
        if (!archived.isEmpty()) return new PwnFoxChoice(PwnFoxKind.STOP, colour, profile, archived + RESTORE_HINT, context);
        if (!effectivelyEnabled(profile)) {
            if (requestedWhileOff.put(profile.id(), actor.name()) == null) notifyHealth(profile.id());
            return new PwnFoxChoice(PwnFoxKind.STOP, colour, profile, "session '" + profile.name()
                    + "' is off (enable it in the Sessions view)", context);
        }
        if (!profile.scope().tools().allows(context.toolTypeName())) {
            return new PwnFoxChoice(PwnFoxKind.STOP, colour, profile, "session '" + profile.name() + "' does not take "
                    + context.toolTypeName() + " requests (Session Handler > Scope > Requests from)", context);
        }
        return new PwnFoxChoice(PwnFoxKind.USE, colour, profile, "", context);
    }

    /**
     * Whether {@code profile} is the session of the user a request names in {@value #ACTOR_HEADER}: the value is its
     * name or its linked Auth Profile's (as {@link #actorHeaderValue}), or its own scope tests that header.
     */
    private boolean servesActor(SessionProfile profile, String value) {
        String named = value.strip();
        if (actorHeaderValue(profile.name()).equals(named)) return true;
        SessionScope scope = profile.scope();
        java.util.function.Predicate<SessionScopeCriterion> actorCriterion = c -> c.type() == SessionCriterionType.HEADER
                && c.selector().equalsIgnoreCase(ACTOR_HEADER);
        if (scope.mode() == SessionScopeMode.CUSTOM && (scope.criteria().stream().anyMatch(actorCriterion)
                || (!scope.rules().isEmpty() && scope.rules().stream().allMatch(r -> r.criteria().stream().anyMatch(actorCriterion))))) {
            return true;
        }
        return profile.usesLinkedAuthProfile() && accessRepository != null && accessRepository
                .authProfile(profile.linkedAuthProfileId()).map(a -> actorHeaderValue(a.name()).equals(named)).orElse(false);
    }

    /**
     * What is identity in a request that names a person served by {@code profile}: somebody else's may be left in it, and a
     * server may let that win. Empty for a session without an Auth Profile (its names are not known) and for Anonymous (its own rule does it).
     */
    public Optional<dev.nquangit.corestra.http.inject.IdentityScrubber> othersIdentity(SessionProfile profile) {
        SessionProfile used = boundTarget(profile.id()).orElse(profile);
        AuthProfile actor = !used.usesLinkedAuthProfile() || accessRepository == null ? null : accessRepository.authProfile(used.linkedAuthProfileId()).orElse(null);
        return actor == null || actor.anonymous() ? Optional.empty()
                : Optional.of(AuthInjectionRuleRenderer.identityScrubber(actor, accessRepository.authProvider(actor.providerId()).orElse(null)));
    }

    /** Whether the person a request names in {@value #ACTOR_HEADER} is the one of session {@code profileId}; true when it names nobody. */
    public boolean namesNobodyElse(String profileId, SessionTrafficContext context) {
        String named = actorHeader(context).orElse(null);
        if (named == null) return true;
        List<SessionProfile> profiles = repository.loadProfiles();
        SessionProfile own = profiles.stream().filter(profile -> profile.id().equals(profileId)).findFirst().orElse(null);
        return own != null && (isExactly(own, named) || profiles.stream().noneMatch(other -> isExactly(other, named))
                && servesActor(own, named) && own.withEnabled(true).matches(context));
    }

    /** Whether {@code value} is the very name of {@code profile}, its Auth Profile or its generated condition, not just a text its pattern matches. */
    private boolean isExactly(SessionProfile profile, String value) {
        String named = value.strip(), pattern = actorHeaderPattern(named);
        return actorHeaderValue(profile.name()).equals(named)
                || Stream.concat(profile.scope().criteria().stream(), profile.scope().rules().stream().flatMap(rule -> rule.criteria().stream()))
                        .anyMatch(c -> c.type() == SessionCriterionType.HEADER && c.selector().equalsIgnoreCase(ACTOR_HEADER) && c.pattern().equals(pattern))
                || profile.usesLinkedAuthProfile() && accessRepository != null && accessRepository
                        .authProfile(profile.linkedAuthProfileId()).map(a -> actorHeaderValue(a.name()).equals(named)).orElse(false);
    }

    /**
     * Why a request naming a user in {@value #ACTOR_HEADER} found no session: the profile is off (remembered for the
     * Sessions view's "Enable?" offer), does not take this tool's requests, or none matches. Empty without the header.
     */
    public Optional<String> unmatchedActorProblem(SessionTrafficContext context) {
        String value = actorHeader(context).orElse(null);
        if (value == null) return Optional.empty();
        List<SessionProfile> asked = repository.loadProfiles().stream().sorted(java.util.Comparator.comparing(profile -> !isExactly(profile, value))).toList();
        for (SessionProfile profile : asked) {
            if (profile.isGeneral() || !profile.withEnabled(true).matches(context) || !servesActor(profile, value)) continue;
            String archived = archivedReason(profile);
            if (!archived.isEmpty()) return Optional.of(archived + RESTORE_HINT);
            if (!effectivelyEnabled(profile)) {
                if (requestedWhileOff.put(profile.id(), value) == null) notifyHealth(profile.id());
                return Optional.of("session '" + profile.name() + "' is off (enable it in the Sessions view)");
            }
            if (!profile.scope().tools().allows(context.toolTypeName())) {
                return Optional.of("session '" + profile.name() + "' does not take " + context.toolTypeName()
                        + " requests (Session Handler > Scope > Requests from)");
            }
        }
        return Optional.of("no Session profile matches " + ACTOR_HEADER + ": " + value);
    }

    /**
     * Refuses a Corestra send (Flowise, Manual Testing) that names a user in {@value #ACTOR_HEADER} no enabled profile
     * serves: it would leave as the captured user. Does nothing when the request names nobody.
     */
    public void requireNoUnmatchedActor(SessionTrafficContext context) {
        unmatchedActorProblem(context).ifPresent(problem -> {
            throw new SessionBindingException("no session for " + ACTOR_HEADER + ": " + actorHeader(context).orElse("")
                    + " (" + problem + ")");
        });
    }

    /** Disabled profiles requests asked for by {@value #ACTOR_HEADER}, id → header value; runtime only. */
    public Map<String, String> requestedWhileOff() {
        requestedWhileOff.keySet().removeIf(id -> repository.profile(id).map(p -> archived(p) || effectivelyEnabled(p)).orElse(true));
        return Map.copyOf(requestedWhileOff);
    }

    /** Forgets a "requested while off" note (the user dismissed the offer). */
    public void dismissRequestedWhileOff(String profileId) {
        if (profileId != null && requestedWhileOff.remove(profileId) != null) notifyHealth(profileId);
    }

    /**
     * Runs an auth flow on demand when the selected profile has missing or expired state.
     *
     * @param profile selected profile
     * @param context triggering traffic context
     * @return current profile state after auth attempt
     */
    public SessionProfile ensureAuthenticated(SessionProfile profile, SessionTrafficContext context) {
        return ensure(profile, context).profile();
    }

    /** The profile after an on-demand login, and why its session is not ready (blank = ready). */
    private record Ensured(SessionProfile profile, String notReady) { }

    private Ensured ensure(SessionProfile profile, SessionTrafficContext context) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(context, "context");
        String off = offProblem(profile);
        if (!off.isEmpty()) return new Ensured(profile, off); // no login and no backoff: turning it on works at once
        if (!hasAuthentication(profile)) {
            return new Ensured(profile, "");
        }
        if (!profile.authConfig().matchesTrigger(context)) {
            return new Ensured(profile, "");
        }
        if (!profile.usesLinkedAuthProfile() && !profile.state().missingOrExpired(clock.millis())) {
            return new Ensured(profile, "");
        }
        if (profile.usesLinkedAuthProfile() && authManager != null) {
            Optional<String> ended = authManager.takeAgainProblem(profile.linkedAuthProfileId());
            if (ended.isPresent()) { // nothing to try: no login, no backoff
                return new Ensured(profile, ended.get() + ". If Corestra stops the browser's own requests, pause Live session"
                        + " handling (Sessions view) while you log in");
            }
        }
        Optional<SessionHealth.Status> blocked = health.blocking(profile.id(), clock.millis());
        if (blocked.isPresent()) {
            String label = blocked.get().label(clock.millis());
            log(CorestraLog.Level.DEBUG, profile.name(), "Login on demand skipped for '" + profile.name() + "': "
                    + label, () -> CorestraLog.details("Request", context.toolTypeName()
                    + " " + context.method() + " " + context.path(), "Last problem", blocked.get().lastProblem()));
            // A session still valid by its expiry is used while logins back off (e.g. after a useless re-login).
            return new Ensured(profile, usable(profile) ? "" : label + ": " + blocked.get().lastProblem());
        }
        long before = authenticationGeneration(profile.id());
        boolean markerMissing = profile.state().missingOrExpired(clock.millis());
        SessionAuthenticationResult result = withCause("login on demand (session missing or expired) for "
                + context.toolTypeName() + " " + context.method() + " " + context.path(),
                () -> runAuthFlowLockedWithResult(profile.id(), AuthRunMode.ON_DEMAND));
        String notReady = "";
        if (result.outcome() == SessionAuthenticationResult.Outcome.FAILED) {
            SessionHealth.Status status = recordLoginFailure(profile, result.reason());
            if (!status.paused()) {
                log(CorestraLog.Level.WARN, profile.name(), "Login on demand failed for '" + profile.name() + "' ("
                        + status.failures() + " in a row); next try in " + status.secondsLeft(clock.millis()) + " s: "
                        + result.reason(), () -> "");
            }
            notReady = "login failed: " + result.reason();
        } else if (result.succeeded() && (markerMissing || authenticationGeneration(profile.id()) != before)
                && (linkedProvider(profile).filter(AuthProvider::keepsCookies).isEmpty() || health.blocking(profile.id(), clock.millis()).isEmpty()) // that login may have been one too many
                && health.recovered(profile.id())) {
            notifyHealth(profile.id()); // a login worked, here or elsewhere (then only this profile's marker was missing)
        }
        return new Ensured(result.profile().orElseGet(SessionProfile::general), notReady);
    }

    /** Cookies that end as soon as a login brought them make every request log in again, which no failure rule sees. */
    private void limitLoginsOnDemand(SessionProfile profile) {
        if (linkedProvider(profile).filter(provider -> provider.keepsCookies() && provider.stateTtlSeconds() > 0L).isEmpty() // 0 = a login every time is wanted
                || !health.reloginSucceeded(profile.id(), clock.millis())) return;
        String problem = SessionHealth.MAX_RELOGINS_PER_WINDOW + " logins within a minute: the session cookies end, or the target deletes them, right after each login";
        SessionHealth.Status status = recordLoginFailure(profile, problem);
        log(CorestraLog.Level.WARN, profile.name(), problem + (status.paused() ? "" : " — next login in " + status.secondsLeft(clock.millis()) + " s"), () -> "");
    }

    /** {@link AuthManager#endedJwtNote} for the user {@code profile} is linked to; empty when that user is off, as nothing is sent. */
    public Optional<String> endedJwtNote(SessionProfile profile) {
        return accessRepository == null || !profile.usesLinkedAuthProfile() || !offProblem(profile).isEmpty() ? Optional.empty()
                : accessRepository.authProfile(profile.linkedAuthProfileId()).filter(actor -> actor.manualAuth() || accessRepository.authProvider(actor.providerId()).isPresent())
                        .flatMap(actor -> AuthManager.endedJwtNote(actor.state(),
                        accessRepository.authProvider(actor.providerId()).orElse(null), clock.millis()));
    }

    /** Whether the linked user's session is sent although its stored expiry passed ({@link AuthManager#sentPastExpiry}). */
    public boolean sentPastExpiry(SessionProfile profile) {
        return authManager != null && accessRepository != null && profile.usesLinkedAuthProfile()
                && accessRepository.authProfile(profile.linkedAuthProfileId()).filter(authManager::sentPastExpiry).isPresent();
    }

    /** Why a linked profile's user must not be used: their Auth Profile or its Auth Provider is archived or off. Blank otherwise. */
    public String offProblem(SessionProfile profile) {
        AuthProfile actor = !profile.usesLinkedAuthProfile() || accessRepository == null ? null
                : accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        if (actor == null) return "";
        String archived = accessRepository.archivedReason(actor);
        if (!archived.isEmpty()) return archived;
        if (!actor.enabled()) return "Auth Profile '" + actor.name() + "' is off";
        return actor.manualAuth() ? "" : accessRepository.authProvider(actor.providerId())
                .filter(provider -> !provider.enabled())
                .map(provider -> "Auth Provider '" + provider.name() + "' is off").orElse("");
    }

    /**
     * Whether the stored session may be sent without a login: still valid by its expiry (linked: the actor's; 0 = no
     * expiry says nothing), or one that is used until it is replaced ({@link AuthManager#usedUntilReplaced}).
     */
    private boolean usable(SessionProfile profile) {
        long now = clock.millis();
        if (!profile.usesLinkedAuthProfile()) return !profile.state().missingOrExpired(now);
        AuthProfile actor = accessRepository == null ? null : accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        return actor != null && !lacksCookies(actor) && (actor.manualAuth() || actor.state().expiresAtEpochMillis() > now
                || authManager != null && authManager.usedUntilReplaced(actor));
    }

    private boolean lacksCookies(AuthProfile actor) {
        return authManager != null && authManager.lacksCookies(actor);
    }

    /**
     * Why the rendered rules of a profile that can log in do not carry its whole session: an enabled rule left out
     * because a value is missing. Blank when complete or when the profile has no authentication.
     */
    private String missingRuleProblem(SessionProfile profile, String toolTypeName, List<InjectRule> rendered) {
        if (!hasAuthentication(profile)) return "";
        java.util.Set<String> ids = rendered.stream().map(InjectRule::id).collect(java.util.stream.Collectors.toSet());
        if (profile.usesLinkedAuthProfile()) {
            AuthProfile actor = accessRepository == null ? null : accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
            if (actor == null || actor.manualAuth()) return "";
            AuthProvider provider = accessRepository.authProvider(actor.providerId()).orElse(null);
            if (provider == null || !provider.enabled()) return "";
            if (lacksCookies(actor)) return NO_COOKIES + authManager.takeAgainHint(actor.id()).map(hint -> ". " + hint).orElse("");
            for (var rule : provider.injectionRules()) {
                if (rule.enabled() && liveLocation(rule.location()) && !ids.contains("linked-provider-" + rule.id())) {
                    return "injection rule '" + rule.name() + "' has no value";
                }
            }
            return "";
        }
        for (SessionInjectionRule rule : profile.injectionRules()) {
            if (rule.enabled() && rule.allowsTool(toolTypeName) && !ids.contains(rule.id())) {
                return "injection rule for " + rule.targetSelector() + " has no value (" + rule.valueTemplate() + ")";
            }
        }
        return "";
    }

    private static final String NO_COOKIES = "it has no cookies, or all of them have ended";

    /**
     * Whether {@code rule} reads a value only live extraction can bring (a CSRF token no login or refresh flow returns).
     * Until a response brings it the request goes out without that field (the captured one is removed): stopping the
     * request would stop the value too. A rule that also lacks something the login returns is not waiting, it is broken.
     */
    private boolean awaitsLiveValue(AuthProvider provider, dev.nquangit.corestra.auth.AuthInjectionRule rule, AuthState state) {
        java.util.Set<String> keys = provider.liveExtractKeys();
        if (keys.isEmpty()) return false;
        java.util.Set<String> returned = AuthProviderFlowAnalyzer.loginOutputs(provider, flowsSupplier.get());
        return keys.stream().anyMatch(key -> !returned.contains(key) && references(rule, key))
                && returned.stream().noneMatch(key -> state.variables().getOrDefault(key, "").isBlank() && references(rule, key));
    }

    private static boolean references(dev.nquangit.corestra.auth.AuthInjectionRule rule, String key) {
        return !JwtExpiry.referencedValues(Map.of(key, key), List.of(rule.valueTemplate())).isEmpty();
    }

    /** Provider injection locations that change requests (Body JSON / Form / Path rules of old data do nothing). */
    private static boolean liveLocation(dev.nquangit.corestra.auth.AuthInjectionLocation location) {
        return switch (location) {
            case HEADER, COOKIE, QUERY, AWS_SIGV4, COOKIE_JAR -> true;
            case BODY_JSON, BODY_FORM, PATH -> false;
        };
    }

    /**
     * This profile's login health while automatic logins fail or did not help: backoff, or paused after
     * {@value SessionHealth#PAUSE_AFTER} in a row. Empty when healthy. Runtime only.
     */
    public Optional<SessionHealth.Status> health(String profileId) {
        return health.status(profileId);
    }

    /** Clears the backoff/pause of a profile and runs its login policy now ({@link SessionAction#AUTO}). */
    public SessionAuthenticationResult retryNow(String profileId) {
        if (profileId != null && health.reset(profileId.strip())) notifyHealth(profileId.strip());
        SessionAuthenticationResult result = run(profileId, SessionAction.AUTO);
        if (result.outcome() == SessionAuthenticationResult.Outcome.FAILED && profileId != null) {
            repository.profile(profileId.strip()).ifPresent(profile -> recordLoginFailure(profile, result.reason()));
        }
        return result;
    }

    /** Records a failed or useless automatic login; WARNs once when it pauses the profile. */
    private SessionHealth.Status recordLoginFailure(SessionProfile profile, String problem) {
        SessionHealth.Status status = health.failed(profile.id(), problem, clock.millis());
        if (status.paused() && status.failures() == SessionHealth.PAUSE_AFTER) {
            log(CorestraLog.Level.WARN, profile.name(), "Session '" + profile.name() + "' paused after "
                    + status.failures() + " failed logins: no automatic login until Retry now (Sessions view)",
                    () -> CorestraLog.details("Last problem", problem));
        }
        notifyHealth(profile.id());
        return status;
    }

    private void notifyHealth(String profileId) {
        notifyProfileChanged(new SessionProfileChangeEvent(profileId, SessionProfileChangeType.HEALTH_CHANGED));
    }

    /** Runs {@code work} with {@code cause} as the reason of any generation change it makes, unless an outer cause is set. */
    private <T> T withCause(String cause, Supplier<T> work) {
        if (pendingCause.get() != null) return work.get();
        pendingCause.set(cause);
        try {
            return work.get();
        } finally {
            pendingCause.remove();
        }
    }

    /**
     * Forces a profile's main auth flow to run, used by the scheduler and manual UI actions.
     *
     * @param profileId profile id
     * @return current profile state after auth attempt
     */
    public Optional<SessionProfile> forceAuthenticate(String profileId) {
        if (profileId == null || profileId.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(runAuthFlowLocked(profileId.strip(), AuthRunMode.FORCED));
    }

    /**
     * Forces authentication and preserves the outcome and reason for an interactive caller.
     *
     * @param profileId session profile id
     * @return detailed authentication result
     */
    public SessionAuthenticationResult forceAuthenticateWithResult(String profileId) {
        if (profileId == null || profileId.isBlank()) {
            return SessionAuthenticationResult.failed(
                    "", "Session Profile id is blank.", Optional.empty(), List.of());
        }
        return runAuthFlowLockedWithResult(profileId.strip(), AuthRunMode.FORCED);
    }

    /**
     * Refreshes an enabled scheduled profile if it is still due after acquiring its auth lock.
     *
     * @param profileId profile id
     * @return current profile state after the refresh check
     */
    public SessionProfile refreshScheduledProfile(String profileId) {
        return refreshScheduledProfileWithResult(profileId).profile().orElseGet(SessionProfile::general);
    }

    SessionAuthenticationResult refreshScheduledProfileWithResult(String profileId) {
        return runAuthFlowLockedWithResult(profileId, AuthRunMode.SCHEDULED);
    }

    /** Runs maintenance immediately, preferring a configured keep-alive flow for linked actors. */
    public SessionAuthenticationResult maintainAuthenticationWithResult(String profileId) {
        if (profileId == null || profileId.isBlank()) {
            return SessionAuthenticationResult.failed("", "Session Profile id is blank.", Optional.empty(), List.of());
        }
        return runAuthFlowLockedWithResult(profileId.strip(), AuthRunMode.MAINTENANCE);
    }

    /**
     * Runs one user-requested action on a Session profile: a single auth flow with no fallback (linked profiles; a
     * standalone profile only has its login flow), the provider policy ({@link SessionAction#AUTO}), or a state action.
     * An action listed by {@link #actionProblems} is skipped with that reason and sends nothing.
     */
    public SessionAuthenticationResult run(String profileId, SessionAction action) {
        Objects.requireNonNull(action, "action");
        if (profileId == null || profileId.isBlank()) {
            return SessionAuthenticationResult.failed("", "Session Profile id is blank.", Optional.empty(), List.of());
        }
        String id = profileId.strip();
        SessionProfile profile = repository.profile(id).orElse(null);
        if (profile == null) {
            return SessionAuthenticationResult.failed(id, "Session Profile not found (deleted)", Optional.empty(), List.of());
        }
        String problem = actionProblems(id).get(action);
        if (problem != null) {
            CorestraLog.debug(CorestraLog.Area.SESSION, profile.name(), action.label() + " not run for '"
                    + profile.name() + "'", () -> problem);
            return SessionAuthenticationResult.skipped(profile, problem);
        }
        boolean linked = profile.usesLinkedAuthProfile();
        SessionAuthenticationResult result = withCause("manual " + action.label().toLowerCase(java.util.Locale.ROOT) + " by user", () -> switch (action) {
            case AUTO -> runAuthFlowLockedWithResult(id, AuthRunMode.FORCED);
            case LOGIN -> runAuthFlowLockedWithResult(id, linked ? AuthRunMode.LOGIN_ONLY : AuthRunMode.FORCED);
            case REFRESH -> runAuthFlowLockedWithResult(id, AuthRunMode.REFRESH_ONLY);
            case VALIDATE -> runAuthFlowLockedWithResult(id, AuthRunMode.VALIDATE_ONLY);
            case KEEP_ALIVE -> runAuthFlowLockedWithResult(id, AuthRunMode.KEEP_ALIVE_ONLY);
            case EXPIRE_NOW -> expireNow(id);
            case CLEAR -> clearState(id)
                    .map(saved -> SessionAuthenticationResult.succeeded(saved, "Session state cleared.", List.of()))
                    .orElseGet(() -> SessionAuthenticationResult.failed(id, "Session Profile not found (deleted)",
                            Optional.empty(), List.of()));
        });
        // A login the user ran that worked, or a state they reset, ends the backoff/pause.
        boolean healthy = action.runsFlow() ? result.succeeded() : action == SessionAction.CLEAR || action == SessionAction.EXPIRE_NOW;
        if (healthy && health.reset(id)) notifyHealth(id);
        return result;
    }

    /** The actions {@link #run} cannot run on this profile now, each with the reason; empty when all can run. */
    public Map<SessionAction, String> actionProblems(String profileId) {
        EnumMap<SessionAction, String> problems = new EnumMap<>(SessionAction.class);
        SessionProfile profile = profileId == null ? null : repository.profile(profileId.strip()).orElse(null);
        if (profile == null) {
            for (SessionAction action : SessionAction.values()) problems.put(action, "Session Profile not found (deleted)");
            return problems;
        }
        String flowProblem = archived(profile) ? archivedReason(profile) : !hasAuthentication(profile) ? "No linked Auth Profile or standalone auth flow is configured."
                : profile.usesLinkedAuthProfile() && !linkedAuthAvailable() ? "Shared Authentication runtime is unavailable."
                : null;
        for (SessionAction action : SessionAction.values()) {
            if (!action.runsFlow()) continue;
            if (flowProblem != null) {
                problems.put(action, flowProblem);
            } else if (!profile.usesLinkedAuthProfile()) {
                if (action.purpose() != null && action != SessionAction.LOGIN) {
                    problems.put(action, "A standalone profile only has a login flow: link an Auth Profile to "
                            + action.label().toLowerCase(java.util.Locale.ROOT) + ".");
                }
            } else if (action.purpose() != null) {
                authManager.runProblem(profile.linkedAuthProfileId(), action.purpose())
                        .ifPresent(reason -> problems.put(action, reason));
            }
        }
        return problems;
    }

    /** {@link #run} on the Session profile linked to {@code authProfileId} (one per Auth Profile). */
    public SessionAuthenticationResult runForAuthProfile(String authProfileId, SessionAction action) {
        return linkedProfileFor(authProfileId).map(profile -> run(profile.id(), action))
                .orElseGet(() -> SessionAuthenticationResult.failed("", NO_LINKED_PROFILE, Optional.empty(), List.of()));
    }

    /** {@link #actionProblems} of the Session profile linked to {@code authProfileId}. */
    public Map<SessionAction, String> authProfileActionProblems(String authProfileId) {
        Optional<SessionProfile> linked = linkedProfileFor(authProfileId);
        if (linked.isPresent()) return actionProblems(linked.get().id());
        EnumMap<SessionAction, String> problems = new EnumMap<>(SessionAction.class);
        for (SessionAction action : SessionAction.values()) problems.put(action, NO_LINKED_PROFILE);
        return problems;
    }

    private static final String NO_LINKED_PROFILE = "No Session profile is linked to this Auth Profile.";

    /** The Session profile linked to {@code authProfileId} (one per Auth Profile), if any. */
    public Optional<SessionProfile> linkedProfile(String authProfileId) {
        return linkedProfileFor(authProfileId);
    }

    private Optional<SessionProfile> linkedProfileFor(String authProfileId) {
        if (authProfileId == null || authProfileId.isBlank()) return Optional.empty();
        return repository.loadProfiles().stream()
                .filter(SessionProfile::usesLinkedAuthProfile)
                .filter(profile -> profile.linkedAuthProfileId().equals(authProfileId.strip()))
                .findFirst();
    }

    /** Marks the state expired without touching its values, so the next matching request authenticates again. */
    private SessionAuthenticationResult expireNow(String profileId) {
        ReentrantLock lock = lockFor(profileId);
        lock.lock();
        try {
            long now = clock.millis();
            repository.profile(profileId).filter(SessionProfile::usesLinkedAuthProfile)
                    .ifPresent(profile -> expireLinkedAuthState(profile, now));
            Optional<SessionProfile> updated = repository.updateState(profileId, state -> new SessionState(
                    state.values(), state.lastAuthenticatedAtEpochMillis(), now, now));
            updated.ifPresent(saved -> {
                advanceAuthenticationGeneration(saved.id(), "session expired by user");
                notifyProfileChanged(new SessionProfileChangeEvent(saved.id(), SessionProfileChangeType.STATE_UPDATED));
                CorestraLog.info(CorestraLog.Area.SESSION, saved.name(), "Session '" + saved.name()
                        + "' marked expired by user", "");
            });
            return updated.map(saved -> SessionAuthenticationResult.succeeded(saved,
                            saved.usesLinkedAuthProfile() && authManager != null
                                    && authManager.takeAgainProblem(saved.linkedAuthProfileId()).isPresent()
                                    ? "State marked expired; matching requests stop until a session is taken again or the state is edited."
                                    : saved.usesLinkedAuthProfile() && authManager != null
                                    && accessRepository.authProfile(saved.linkedAuthProfileId()).filter(authManager::usedUntilReplaced).isPresent()
                                    ? "State marked expired, but no flow logs this user in by itself: the session is still sent. Clear the state to stop using it."
                                    : "State marked expired; the next matching request authenticates again.", List.of()))
                    .orElseGet(() -> SessionAuthenticationResult.failed(profileId, "Session Profile not found (deleted)",
                            Optional.empty(), List.of()));
        } finally {
            lock.unlock();
        }
    }

    /**
     * The editable state of a profile: a standalone profile's values, or the linked actor's variables, headers and
     * cookies, each with its bucket.
     */
    public Optional<StateSnapshot> stateSnapshot(String profileId) {
        SessionProfile profile = profileId == null ? null : repository.profile(profileId.strip()).orElse(null);
        if (profile == null) return Optional.empty();
        if (!profile.usesLinkedAuthProfile()) {
            SessionState state = profile.state();
            List<StateEntry> entries = state.values().entrySet().stream()
                    .map(e -> new StateEntry(StateEntry.Bucket.VALUE, e.getKey(), e.getValue())).toList();
            return Optional.of(new StateSnapshot(entries, state.expiresAtEpochMillis(), state.lastUpdatedAtEpochMillis()));
        }
        AuthProfile actor = accessRepository == null ? null
                : accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        if (actor == null) return Optional.empty();
        AuthState state = actor.state();
        List<StateEntry> entries = new ArrayList<>();
        boolean jar = showsCookies(profile);
        state.variables().forEach((k, v) -> {
            if (!jar || !k.equals(CookieJar.KEY)) entries.add(new StateEntry(StateEntry.Bucket.VARIABLE, k, v));
        });
        if (jar) entries.addAll(StateEntry.cookies(state.variables().get(CookieJar.KEY)));
        state.headers().forEach((k, v) -> entries.add(new StateEntry(StateEntry.Bucket.HEADER, k, v)));
        state.cookies().forEach((k, v) -> entries.add(new StateEntry(StateEntry.Bucket.COOKIE, k, v)));
        return Optional.of(new StateSnapshot(entries, state.expiresAtEpochMillis(), state.lastUpdatedAtEpochMillis()));
    }

    /**
     * Replaces a profile's stored values and expiry with a hand-edited set. Refused, changing nothing, when an entry is
     * invalid or the state changed since {@code expectedUpdatedAt} (from {@link #stateSnapshot}). The next login or
     * extraction overwrites edited values as usual.
     *
     * @param expiresAt new expiry, 0 = never; left as it was with other values, it is worked out again when no flow
     *                  renews the session ({@link AuthManager#editedExpiry}): see the returned profile
     */
    public SessionAuthenticationResult replaceState(String profileId, List<StateEntry> entries, long expiresAt,
                                                    long expectedUpdatedAt) {
        Objects.requireNonNull(entries, "entries");
        String id = profileId == null ? "" : profileId.strip();
        ReentrantLock lock = lockFor(id);
        lock.lock();
        try {
            SessionProfile profile = repository.profile(id).orElse(null);
            if (profile == null) {
                return SessionAuthenticationResult.failed(id, "Session Profile not found (deleted)", Optional.empty(), List.of());
            }
            boolean linked = profile.usesLinkedAuthProfile();
            Map<StateEntry.Bucket, LinkedHashMap<String, String>> buckets = new EnumMap<>(StateEntry.Bucket.class);
            List<StateEntry> cookies = new ArrayList<>();
            boolean jar = showsCookies(profile);
            for (StateEntry entry : entries) {
                String problem = entry.key().isBlank() ? "A key is blank."
                        : linked && entry.bucket() == StateEntry.Bucket.JAR_COOKIE ? cookieProblem(cookies, entry)
                        : jar && entry.bucket() == StateEntry.Bucket.VARIABLE && entry.key().equals(CookieJar.KEY)
                        ? "'" + CookieJar.KEY + "' holds the cookies of the session: add each one with the type cookie."
                        : linked == (entry.bucket() == StateEntry.Bucket.VALUE)
                        ? "'" + entry.key() + "' is a " + entry.bucket() + ", which this profile cannot store."
                        : buckets.computeIfAbsent(entry.bucket(), b -> new LinkedHashMap<>())
                        .putIfAbsent(entry.key(), entry.value()) != null
                        ? "Two " + entry.bucket() + "s are named '" + entry.key() + "'." : null;
                if (problem != null) {
                    return SessionAuthenticationResult.failed(id, problem, Optional.of(profile), List.of());
                }
            }
            if (!cookies.isEmpty()) {
                String text = CookieJar.parse(String.join("\n", cookies.stream().map(StateEntry::line).toList())).text();
                if (text.lines().count() != cookies.size()) {
                    return SessionAuthenticationResult.failed(id, "These are more cookies than one session keeps: delete some first.",
                            Optional.of(profile), List.of());
                }
                buckets.computeIfAbsent(StateEntry.Bucket.VARIABLE, b -> new LinkedHashMap<>()).put(CookieJar.KEY, text);
            }
            long now = clock.millis();
            long expiry = Math.max(0L, expiresAt);
            if (linked) {
                if (!linkedAuthAvailable()) {
                    return SessionAuthenticationResult.failed(id, "Shared Authentication runtime is unavailable.",
                            Optional.of(profile), List.of());
                }
                Optional<String> problem = authManager.replaceState(profile.linkedAuthProfileId(), expectedUpdatedAt,
                        new AuthState(bucket(buckets, StateEntry.Bucket.VARIABLE), bucket(buckets, StateEntry.Bucket.HEADER),
                                bucket(buckets, StateEntry.Bucket.COOKIE), expiry, now));
                if (problem.isPresent()) {
                    return SessionAuthenticationResult.failed(id, problem.get(), Optional.of(profile), List.of());
                }
                // an expiry that belonged to the old values was replaced
                expiry = accessRepository.authProfile(profile.linkedAuthProfileId()).map(actor -> actor.state().expiresAtEpochMillis()).orElse(expiry);
            }
            long stored = expiry;
            boolean[] stale = {false};
            Optional<SessionProfile> saved = repository.updateState(id, state -> {
                if (!linked && state.lastUpdatedAtEpochMillis() != expectedUpdatedAt) {
                    stale[0] = true;
                    return state;
                }
                return new SessionState(linked ? state.values() : bucket(buckets, StateEntry.Bucket.VALUE),
                        state.lastAuthenticatedAtEpochMillis(), stored, now);
            });
            if (stale[0]) {
                return SessionAuthenticationResult.failed(id, "The state changed while you were editing it (login or"
                        + " live extract). Reloaded; edit again.", Optional.of(profile), List.of());
            }
            if (saved.isEmpty()) {
                return SessionAuthenticationResult.failed(id, "Session Profile not found (deleted)", Optional.empty(), List.of());
            }
            advanceAuthenticationGeneration(id, "state edited by user");
            if (health.reset(id)) notifyHealth(id);
            notifyProfileChanged(new SessionProfileChangeEvent(id, SessionProfileChangeType.STATE_UPDATED));
            CorestraLog.info(CorestraLog.Area.SESSION, profile.name(), "State of '" + profile.name() + "' edited by user",
                    CorestraLog.details("Keys", entries.stream().map(e -> e.bucket() + " " + e.key()
                                    + (e.bucket() == StateEntry.Bucket.JAR_COOKIE ? " (" + e.place() + ")" : "")).toList(),
                            "Expires", stored == 0L ? "never" : java.time.Instant.ofEpochMilli(stored).toString()));
            return SessionAuthenticationResult.succeeded(saved.get(), "State saved.", List.of());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Stores a session the user logged in elsewhere, read from one of its requests, as the Auth Profile's current one
     * ({@link AuthManager#takeSession}). For its linked Session profile it is a new login: responses to requests sent with
     * the old session are ignored, and a login backoff or pause ends.
     *
     * @param source the request the values were read from
     * @return the Auth Profile after the change
     * @throws IllegalStateException when nothing was stored
     */
    public AuthProfile takeSession(String authProfileId, AuthState taken, String source) {
        if (!linkedAuthAvailable()) throw new IllegalStateException("Shared Authentication runtime is unavailable.");
        SessionProfile linked = linkedProfileFor(authProfileId).orElse(null);
        ReentrantLock lock = linked == null ? new ReentrantLock() : lockFor(linked.id());
        lock.lock();
        try {
            AuthProfile saved = authManager.takeSession(authProfileId, taken, source)
                    .orElseThrow(() -> new IllegalStateException("The Auth Profile no longer exists: nothing was stored"));
            if (linked != null) {
                advanceAuthenticationGeneration(linked.id(), "session taken from " + source);
                repository.profile(linked.id()).ifPresent(current -> synchronizeLinkedStateMarker(current, true));
                if (health.reset(linked.id())) notifyHealth(linked.id());
                notifyProfileChanged(new SessionProfileChangeEvent(linked.id(), SessionProfileChangeType.STATE_UPDATED));
            }
            List<String> keys = new ArrayList<>(AuthState.withoutCookieJar(taken.variables()).keySet().stream().map(key -> "auth." + key).toList());
            if (AuthState.withoutCookieJar(taken.variables()) != taken.variables()) {
                StateEntry.cookies(taken.variables().get(CookieJar.KEY)).stream().filter(cookie -> !cookie.deleted())
                        .forEach(cookie -> keys.add("cookie " + cookie.key() + " (" + cookie.place() + ")"));
            }
            taken.headers().keySet().forEach(key -> keys.add("header " + key));
            taken.cookies().keySet().forEach(key -> keys.add("cookie " + key));
            long expiry = saved.state().expiresAtEpochMillis();
            log(CorestraLog.Level.INFO, saved.name(), "Session of '" + saved.name() + "' taken from " + source,
                    () -> CorestraLog.details("Values", keys, "Expires",
                            expiry == 0L ? "not known" : java.time.Instant.ofEpochMilli(expiry).toString()));
            return saved;
        } finally {
            lock.unlock();
        }
    }

    /** The Auth Profile's values were edited outside this class: its linked profile has another session now. Takes no lock (called on the EDT). */
    public void linkedStateEdited(String authProfileId) {
        linkedProfileFor(authProfileId).ifPresent(linked -> {
            advanceAuthenticationGeneration(linked.id(), "state edited by user");
            if (health.reset(linked.id())) notifyHealth(linked.id());
            notifyProfileChanged(new SessionProfileChangeEvent(linked.id(), SessionProfileChangeType.STATE_UPDATED));
        });
    }

    /** Whether the user's {@link CookieJar} is their session: shown and edited as one cookie a row. */
    public boolean showsCookies(SessionProfile profile) {
        return accessRepository != null && profile.usesLinkedAuthProfile() && !profile.linkedAuthProfileId().isBlank()
                && accessRepository.authProfile(profile.linkedAuthProfileId())
                .flatMap(actor -> accessRepository.authProvider(actor.providerId())).filter(AuthProvider::keepsCookies).isPresent();
    }

    /** Why {@code cookie} cannot join {@code cookies}; null = it was added. */
    private static String cookieProblem(List<StateEntry> cookies, StateEntry cookie) {
        String problem = cookies.stream().anyMatch(cookie::sameCookie)
                ? "Two cookies are named '" + cookie.key() + "' for " + cookie.place() + "." : cookie.cookieProblem();
        if (problem == null) cookies.add(cookie);
        return problem;
    }

    private static Map<String, String> bucket(Map<StateEntry.Bucket, LinkedHashMap<String, String>> buckets,
                                              StateEntry.Bucket bucket) {
        return buckets.getOrDefault(bucket, new LinkedHashMap<>());
    }

    private void expireLinkedAuthState(SessionProfile profile, long now) {
        changeLinkedAuthState(profile, state -> new AuthState(state.variables(), state.headers(), state.cookies(), now, now));
    }

    /**
     * Waits for any in-flight authentication of the selected profile, reloads its latest state,
     * performs an on-demand refresh when required, and renders injection rules atomically.
     *
     * <p>The lock is released before the caller sends the HTTP request. This prevents a request
     * from using a stale pre-refresh snapshot without serializing unrelated network traffic.</p>
     *
     * @param selectedProfile profile selected for the outgoing request
     * @param context outgoing request context
     * @return rules and authentication generation captured from one consistent state
     */
    public SessionInjectionPlan prepareInjectionRules(
            SessionProfile selectedProfile,
            SessionTrafficContext context) {
        Objects.requireNonNull(selectedProfile, "selectedProfile");
        Objects.requireNonNull(context, "context");
        String id = resolve(selectedProfile.id());
        return withReservedTotp(id, () -> {
            ReentrantLock lock = lockFor(id);
            lock.lock();
            try {
                SessionProfile current = repository.profile(id).orElse(null);
                if (current == null) {
                    return new SessionInjectionPlan(id, authenticationGeneration(id), List.of());
                }
                Ensured ensured = ensure(current, context);
                SessionProfile ready = ensured.profile();
                long updates = liveUpdates(ready.id()); // before the values: a cookie learned right now must not look like another session
                List<InjectRule> rules = offProblem(ready).isEmpty()
                        ? renderedInjectionRules(ready, context.toolTypeName()) : List.of();
                String notReady = !ensured.notReady().isEmpty() ? ensured.notReady()
                        : missingRuleProblem(ready, context.toolTypeName(), rules);
                return new SessionInjectionPlan(ready.id(), authenticationGeneration(ready.id()), rules,
                        authenticationRevision(ready), notReady, updates);
            } finally {
                lock.unlock();
            }
        });
    }

    /** Lists currently usable existing sessions; ordinary profile scope is overridden by explicit choice. */
    public List<SessionChoice> existingSessionChoices(SessionTrafficContext context) {
        ArrayList<SessionChoice> choices = new ArrayList<>();
        List<SessionProfile> profiles = repository.loadProfiles();
        // Ordinals come from the full profile list so "Name #2" matches the Session Handler table.
        List<String> names = dev.nquangit.corestra.util.UniqueLabels.of(
                profiles.stream().map(SessionProfile::name).toList());
        for (int i = 0; i < profiles.size(); i++) {
            SessionProfile profile = profiles.get(i);
            String effectiveId = resolve(profile.id());
            if (!effectiveId.equals(profile.id()) && (!profile.enabled() || archived(profile))) continue;
            ReentrantLock lock = lockFor(effectiveId);
            if (!lock.tryLock()) continue;
            try {
                SessionProfile current = repository.profile(effectiveId).orElse(null);
                ExistingSessionSnapshot snapshot = existingUsableState(current, context);
                if (snapshot == null) continue;
                choices.add(new SessionChoice(profile.id(), choiceLabel(names.get(i), profile),
                        snapshot.state().expiresAtEpochMillis()));
            } finally { lock.unlock(); }
        }
        return List.copyOf(choices);
    }

    /** Lists every enabled profile for Ask once, including unavailable choices with a safe status note. */
    public List<SessionChoice> enabledSessionChoices(SessionTrafficContext context) {
        Objects.requireNonNull(context, "context");
        ArrayList<SessionChoice> choices = new ArrayList<>();
        List<SessionProfile> profiles = repository.loadProfiles();
        List<String> names = dev.nquangit.corestra.util.UniqueLabels.of(
                profiles.stream().map(SessionProfile::name).toList());
        for (int i = 0; i < profiles.size(); i++) {
            SessionProfile profile = profiles.get(i);
            if (!profile.enabled() || archived(profile)) continue;
            String effectiveId = resolve(profile.id());
            ReentrantLock lock = lockFor(effectiveId);
            if (!lock.tryLock()) {
                choices.add(new SessionChoice(profile.id(), choiceLabel(names.get(i), profile),
                        profile.state().expiresAtEpochMillis(), "login in progress", false));
                continue;
            }
            try {
                SessionProfile current = repository.profile(effectiveId).orElse(null);
                if (current == null || !effectivelyEnabled(current)) continue;
                AuthProfile actor = current.usesLinkedAuthProfile() && accessRepository != null
                        ? accessRepository.authProfile(current.linkedAuthProfileId()).orElse(null) : null;
                ExistingSessionAssessment assessment = assessExistingSession(
                        current, context, actor, false, true, true);
                choices.add(new SessionChoice(profile.id(), choiceLabel(names.get(i), profile),
                        assessment.state().expiresAtEpochMillis(), assessment.note(), assessment.snapshot() != null));
            } finally { lock.unlock(); }
        }
        return List.copyOf(choices);
    }

    private String choiceLabel(String profileLabel, SessionProfile profile) {
        String note = bindingNote(profile.id());
        String label = note.isEmpty() ? profileLabel : profileLabel + " " + note;
        profile = boundTarget(profile.id()).orElse(profile);
        if (profile.usesLinkedAuthProfile() && accessRepository != null) {
            AuthProfile actor = accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
            if (actor != null) label += " — " + actor.name() + (actor.role().isBlank() ? "" : " / " + actor.role());
        }
        return label;
    }

    /** Revalidates the chosen existing session and captures its rules atomically, without re-login. */
    public SessionInjectionPlan prepareExistingSession(String id, SessionTrafficContext context) {
        return withReservedTotp(resolve(id), () -> prepareExistingSession(id, context, false));
    }

    /** Revalidates an existing session while allowing complete rules rendered from expired last values. */
    public SessionInjectionPlan prepareExistingSessionAllowingExpired(String id, SessionTrafficContext context) {
        return withReservedTotp(resolve(id), () -> prepareExistingSession(id, context, true));
    }

    private SessionInjectionPlan prepareExistingSession(
            String chosenId, SessionTrafficContext context, boolean allowExpiredValues) {
        String id = resolve(chosenId);
        requireEnabledSource(chosenId, id, new InteractionAbortedException("Selected session is disabled, expired, or no longer usable"));
        ReentrantLock lock = lockFor(id);
        if (!lock.tryLock()) throw new InteractionAbortedException("Selected session is being maintained; try again after it finishes");
        try {
            SessionProfile current = repository.profile(id).orElse(null);
            long updates = liveUpdates(id);
            AuthProfile actor = current != null && current.usesLinkedAuthProfile() && accessRepository != null
                    ? accessRepository.authProfile(current.linkedAuthProfileId()).orElse(null) : null;
            ExistingSessionAssessment assessment = assessExistingSession(
                    current, context, actor, false, true, allowExpiredValues);
            ExistingSessionSnapshot snapshot = assessment.snapshot();
            if (snapshot == null) {
                String message = allowExpiredValues ? assessment.note()
                        : "Selected session is disabled, expired, or no longer usable";
                throw new InteractionAbortedException(message);
            }
            return new SessionInjectionPlan(id, authenticationGeneration(id), snapshot.rules(), authenticationRevision(current),
                    "", updates);
        } finally { lock.unlock(); }
    }

    /** Captures an existing session consistently while waiting briefly for harmless keep-alive maintenance. */
    public SessionInjectionPlan prepareBoundSession(String id, SessionTrafficContext context) {
        return withReservedTotp(resolve(id), () -> prepareSessionSnapshot(id, context, true));
    }

    /** Prepares a complete scoped plan, preserving explicit write strategies without binding another request. */
    public SessionInjectionPlan prepareScopedSession(String id, SessionTrafficContext context) {
        return withReservedTotp(resolve(id), () -> prepareSessionSnapshot(id, context, false));
    }

    private SessionInjectionPlan prepareSessionSnapshot(String chosenId, SessionTrafficContext context, boolean binding) {
        String id = resolve(chosenId);
        requireEnabledSource(chosenId, id, new SessionBindingException("Bound Session Profile is disabled or missing"));
        ReentrantLock lock = lockFor(id);
        boolean acquired = false;
        try {
            acquired = lock.tryLock(5, TimeUnit.SECONDS);
            if (!acquired) throw new SessionBindingException("Session maintenance did not finish within five seconds");
            SessionProfile profile = repository.profile(id).orElse(null);
            if (profile == null || !effectivelyEnabled(profile)) throw new SessionBindingException("Bound Session Profile is disabled or missing");
            if (profile.idleLinked()) throw new SessionBindingException("'" + profile.name() + "' has no user; bind it to a session first");
            if (profile.usesLinkedAuthProfile()) {
                if (authManager == null || accessRepository == null) throw new SessionBindingException("Shared authentication is unavailable");
                return authManager.inspectExistingProfile(profile.linkedAuthProfileId(), actor -> boundPlan(profile, context, actor, binding));
            }
            return boundPlan(profile, context, null, binding);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SessionBindingException("Session validation interrupted");
        } finally { if (acquired) lock.unlock(); }
    }

    private SessionInjectionPlan boundPlan(SessionProfile profile, SessionTrafficContext context, AuthProfile actor, boolean binding) {
        if (actor != null) authManager.warnPastExpiry(actor);
        ExistingSessionAssessment assessed = assessExistingSession(profile, context, actor, true, binding, false);
        ExistingSessionSnapshot snapshot = assessed.snapshot();
        if (snapshot == null) {
            throw new SessionBindingException("Session '" + profile.name() + "' cannot be used: " + (actor == null ? assessed.note()
                    : authManager.takeAgainProblem(actor.id()).orElse(assessed.note())));
        }
        if (binding && snapshot.rules().stream().anyMatch(rule -> rule.target() == InjectRule.Target.REQUEST_RAW_BODY_APPEND
                || rule.target() == InjectRule.Target.REQUEST_REGEX_REPLACEMENT
                || rule.target() == InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT
                || rule.target() == InjectRule.Target.REQUEST_REMOVE_HEADER)) {
            throw new SessionBindingException("Session binding requires repeatable injection targets; use Header, Cookie, Query, Form, JSON or Raw Body Replace");
        }
        return new SessionInjectionPlan(profile.id(), authenticationGeneration(profile.id()), snapshot.rules(),
                authenticationRevision(profile), "", liveUpdates(profile.id()));
    }

    private String authenticationRevision(SessionProfile profile) {
        String actorId = profile.linkedAuthProfileId();
        String providerId = actorId.isEmpty() || accessRepository == null ? ""
                : accessRepository.authProfile(actorId).map(AuthProfile::providerId).orElse("");
        return actorId.length() + ":" + actorId + "|" + providerId.length() + ":" + providerId + "|"
                + (actorId.isEmpty() || authManager == null ? 0 : authManager.authenticationEpoch(actorId));
    }

    private ExistingSessionSnapshot existingUsableState(SessionProfile profile, SessionTrafficContext context) {
        AuthProfile actor = profile != null && profile.usesLinkedAuthProfile() && accessRepository != null
                ? accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null) : null;
        return existingUsableState(profile, context, actor, false);
    }

    private ExistingSessionSnapshot existingUsableState(SessionProfile profile, SessionTrafficContext context,
                                                       AuthProfile actor, boolean holdsActorLock) {
        return existingUsableState(profile, context, actor, holdsActorLock, true);
    }

    private ExistingSessionSnapshot existingUsableState(SessionProfile profile, SessionTrafficContext context,
                                                       AuthProfile actor, boolean holdsActorLock, boolean binding) {
        return assessExistingSession(profile, context, actor, holdsActorLock, binding, false).snapshot();
    }

    private ExistingSessionAssessment assessExistingSession(
            SessionProfile profile,
            SessionTrafficContext context,
            AuthProfile actor,
            boolean holdsActorLock,
            boolean binding,
            boolean allowExpiredValues) {
        SessionState state = profile == null ? SessionState.empty() : profile.state();
        if (profile != null && archived(profile)) return ExistingSessionAssessment.unavailable(state, archivedReason(profile));
        if (profile == null || !effectivelyEnabled(profile)) return ExistingSessionAssessment.unavailable(state, "Session Profile disabled");
        AuthProvider provider = null;
        if (profile.usesLinkedAuthProfile()) {
            if (accessRepository == null || actor == null || authManager == null) {
                return ExistingSessionAssessment.unavailable(state, "Auth Profile unavailable");
            }
            state = linkedState(actor);
            if (!actor.enabled()) return ExistingSessionAssessment.unavailable(state, "Auth Profile disabled");
            if (!holdsActorLock && authManager.isAuthenticationInProgress(actor.id())) {
                return ExistingSessionAssessment.unavailable(state, "login in progress");
            }
            if (!actor.manualAuth()) {
                provider = accessRepository.authProvider(actor.providerId()).orElse(null);
                if (provider == null) return ExistingSessionAssessment.unavailable(state, "Auth Provider unavailable");
                if (!provider.enabled()) return ExistingSessionAssessment.unavailable(state, "Auth Provider disabled");
            }
        }
        if (actor != null && lacksCookies(actor)) return ExistingSessionAssessment.unavailable(state, NO_COOKIES);
        long now = clock.millis();
        boolean expired = state.expiresAtEpochMillis() > 0L && state.expiresAtEpochMillis() <= now;
        boolean anonymous = actor != null && actor.anonymous(); // keeps no session: always ready
        boolean stillSent = expired && actor != null && authManager.sentPastExpiry(actor);
        if (!anonymous && !stillSent && state.missingOrExpired(now) && (binding || hasAuthentication(profile) || !state.values().isEmpty())
                && !(allowExpiredValues && expired && !state.values().isEmpty())) {
            return ExistingSessionAssessment.unavailable(state,
                    expired && !state.values().isEmpty() ? "expired" : "not logged in");
        }
        List<InjectRule> rules = renderedInjectionRules(profile, context.toolTypeName(), actor, provider);
        boolean hasConfiguredRule = profile.injectionRules().stream()
                .anyMatch(rule -> rule.enabled() && rule.allowsTool(context.toolTypeName()))
                || provider != null && provider.injectionRules().stream().anyMatch(rule -> rule.enabled() && liveLocation(rule.location()))
                || actor != null && (!actor.state().headers().isEmpty() || !actor.state().cookies().isEmpty());
        if (rules.stream().allMatch(rule -> rule.id().equals(AuthInjectionRuleRenderer.STRIP_CAPTURED_IDENTITY_ID))) {
            boolean onlyOldRules = provider != null && provider.injectionRules().stream().anyMatch(rule -> rule.enabled());
            return ExistingSessionAssessment.unavailable(state, hasConfiguredRule ? "injection rule has no value"
                    : "no injection rule for this tool" + (onlyOldRules ? " (the provider's Body/Path rules are not applied)" : ""));
        }
        if (rules.stream().anyMatch(rule -> rule.staticValue().isBlank())) {
            return ExistingSessionAssessment.unavailable(state, "injection rule has no value");
        }
        if (binding && rules.stream().anyMatch(rule -> rule.writeStrategy() != InjectRule.WriteStrategy.OVERWRITE)) {
            return ExistingSessionAssessment.unavailable(state, "injection rule does not overwrite existing authentication");
        }
        // Reject partial plans rather than retaining one of the original request's auth fields.
        for (SessionInjectionRule local : profile.injectionRules()) {
            if (local.enabled() && local.allowsTool(context.toolTypeName())
                    && rules.stream().noneMatch(rule -> rule.id().equals(local.id()))) {
                return ExistingSessionAssessment.unavailable(state, "injection plan is incomplete");
            }
        }
        if (provider != null) {
            for (var rule : provider.injectionRules()) {
                if (rule.enabled() && liveLocation(rule.location())
                        && rules.stream().noneMatch(rendered -> rendered.id().equals("linked-provider-" + rule.id()))) {
                    return ExistingSessionAssessment.unavailable(state, "injection plan is incomplete");
                }
            }
        }
        return new ExistingSessionAssessment(new ExistingSessionSnapshot(state, rules), state,
                expired ? "expired — sends the last values" : "");
    }

    private record ExistingSessionSnapshot(SessionState state, List<InjectRule> rules) { }

    private record ExistingSessionAssessment(ExistingSessionSnapshot snapshot, SessionState state, String note) {
        private static ExistingSessionAssessment unavailable(SessionState state, String note) {
            return new ExistingSessionAssessment(null, state, note);
        }
    }

    /**
     * Applies response extraction only when the response belongs to the current authentication
     * generation. Responses sent with an older session are ignored after a refresh completes.
     *
     * @param profileId selected profile id captured before sending
     * @param expectedAuthenticationGeneration generation captured before sending
     * @param context request context
     * @param requestSnapshot request snapshot
     * @param responseSnapshot response snapshot
     * @return current or updated profile when it still exists
     */
    public Optional<SessionProfile> applyExtractionRulesIfCurrent(
            String profileId,
            long expectedAuthenticationGeneration,
            SessionTrafficContext context,
            HttpMessageSnapshot requestSnapshot,
            HttpMessageSnapshot responseSnapshot) {
        Objects.requireNonNull(context, "context");
        ReentrantLock lock = lockFor(profileId);
        lock.lock();
        try {
            Optional<SessionProfile> current = repository.profile(profileId);
            if (current.isEmpty()) {
                return Optional.empty();
            }
            if (authenticationGeneration(profileId) != expectedAuthenticationGeneration) {
                return current;
            }
            return Optional.of(applyExtractionRules(
                    current.orElseThrow(), context, requestSnapshot, responseSnapshot));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Checks a live Session Handler response against the user's configured "session lost" conditions and recovers
     * according to the configured policy.
     *
     * <ul>
     *   <li>Linked profiles use the Auth Provider's enabled failure rules, {@code targetRetryPolicy} and
     *       {@link LiveResendPolicy}; standalone profiles use their own.</li>
     *   <li>A request whose path the live resend policy ignores (logout-like) never triggers re-login or a resend.</li>
     *   <li>Re-login may happen for other requests, but the request is resent only when its method is allowed.</li>
     * </ul>
     *
     * <p>Only one re-authentication runs per session generation: a response sent with a session
     * that another request already replaced is resent with the new session (when allowed) without logging in
     * again. A failed re-login, one that did not help ({@link #checkResentResponse}) or too many within a minute back off
     * through {@link SessionHealth} (30 s doubling to 5 min, paused after 5 in a row), so live traffic cannot hammer the
     * login endpoint.</p>
     *
     * @param profileId profile captured when the request was prepared
     * @param expectedAuthenticationGeneration generation captured when the request was prepared
     * @param statusCode live response status code
     * @param rawResponse live response text (status line, headers, blank line, body)
     * @param request the live request (tool, method, path with query, message id)
     * @return what was detected and done; never {@code null}
     */
    public LiveAuthRecovery recoverFromLiveFailure(String profileId, long expectedAuthenticationGeneration,
                                                   int statusCode, String rawResponse, LiveAuthRecovery.Request request) {
        return recoverFromLiveFailure(profileId, expectedAuthenticationGeneration, statusCode, () -> rawResponse, request);
    }

    /** Same, with the response text built only when a failure rule has to read it. */
    public LiveAuthRecovery recoverFromLiveFailure(String profileId, long expectedAuthenticationGeneration,
                                                   int statusCode, Supplier<String> rawResponse, LiveAuthRecovery.Request request) {
        Objects.requireNonNull(request, "request");
        Optional<SessionProfile> stored = repository.profile(profileId);
        if (stored.isEmpty() || !effectivelyEnabled(stored.get()) || !hasAuthentication(stored.get())) {
            return LiveAuthRecovery.notAuthFailure();
        }
        SessionProfile profile = stored.get();
        dev.nquangit.corestra.auth.AuthRetryPolicy policy;
        Optional<String> matched, loginPage = Optional.empty();
        if (profile.usesLinkedAuthProfile()) {
            AuthProvider provider = linkedProvider(profile).orElse(null);
            if (provider == null || !provider.enabled()) return LiveAuthRecovery.notAuthFailure();
            if (!provider.keepsCookies() && provider.failureRules().stream().noneMatch(dev.nquangit.corestra.auth.AuthFailureRule::enabled)) {
                return LiveAuthRecovery.notAuthFailure();
            }
            matched = failureDetector.matchedRule(provider, statusCode, Objects.requireNonNullElse(rawResponse.get(), ""));
            if (matched.isEmpty()) matched = loginPage = loginRedirect(profile, provider, request, statusCode, rawResponse);
            policy = provider.targetRetryPolicy();
        } else {
            if (profile.authConfig().failureRules().stream().noneMatch(dev.nquangit.corestra.auth.AuthFailureRule::enabled)) {
                return LiveAuthRecovery.notAuthFailure();
            }
            matched = failureDetector.matchedRule(profile.authConfig().failureRules(), statusCode,
                    Objects.requireNonNullElse(rawResponse.get(), ""));
            policy = profile.authConfig().retryPolicy();
        }
        if (matched.isEmpty()) return LiveAuthRecovery.notAuthFailure();
        LivePolicy live = liveResendPolicy(profile.id()).orElse(new LivePolicy(LiveResendPolicy.defaults(),
                "Session profile '" + profile.name() + "'", profile.name()));
        String source = profile.name();
        String rule = matched.get();
        boolean redirected = loginPage.isPresent();
        String lost = redirected ? "answered with a redirect to the login page " + rule : "failure rule matched";
        long before = authenticationGeneration(profile.id());
        Supplier<String> details = () -> CorestraLog.details("Request", request.describe(),
                "Message", request.messageId() > 0 ? request.messageId() : null, "Status", statusCode,
                "Profile", profile.name(), "Actor", live.subject().equals(profile.name()) ? null : live.subject(),
                "Policy", live.owner(), "Rule", redirected ? lost : rule, "Retry", policy,
                "Generation", before == authenticationGeneration(profile.id()) ? before
                        : before + " -> " + authenticationGeneration(profile.id()));
        log(CorestraLog.Level.INFO, source, (redirected ? "Session lost: " + lost : "Failure rule '" + rule + "' matched")
                + " (HTTP " + statusCode + ") on " + request.describe(), details);
        if (live.policy().ignores(request.path())) {
            String message = "Ignored: " + request.method() + " " + request.path()
                    + " matched the ignore pattern; no re-login";
            log(CorestraLog.Level.INFO, source, message, details);
            return new LiveAuthRecovery(LiveAuthRecovery.Outcome.IGNORED, false, message);
        }
        if (profile.usesLinkedAuthProfile() && neverHadCookies(profile, request.host())) {
            // A login can only bring the same cookies again, and its "failure" would hold up the hosts where the session is fine.
            String message = "Session '" + profile.name() + "': no login for " + request.host() + ", its login sets no cookie for that host";
            log(CorestraLog.Level.INFO, source, message, details);
            return new LiveAuthRecovery(LiveAuthRecovery.Outcome.POLICY_NO_RETRY, false, message);
        }
        String takeAgain = profile.usesLinkedAuthProfile() && authManager != null
                ? authManager.takeAgainHint(profile.linkedAuthProfileId()).orElse("") : "";
        if (!takeAgain.isEmpty() && before != expectedAuthenticationGeneration) {
            String message = "Session '" + profile.name() + "': the refused request carried an earlier session";
            log(CorestraLog.Level.DEBUG, source, message, details);
            return new LiveAuthRecovery(LiveAuthRecovery.Outcome.POLICY_NO_RETRY, false, message);
        }
        // Without a login or refresh flow there is nothing to retry with, whatever the policy says.
        if (policy == dev.nquangit.corestra.auth.AuthRetryPolicy.NO_RETRY || !takeAgain.isEmpty()) {
            // Nothing else would tell the user; once per session, as every later response matches too.
            boolean tell = !takeAgain.isEmpty() && !Long.valueOf(before).equals(warnedLost.put(profile.id(), before));
            log(tell ? CorestraLog.Level.WARN : CorestraLog.Level.DEBUG, source, tell
                    ? "Session '" + profile.name() + "' looks lost (" + (redirected ? lost : "failure rule '" + rule + "'") + ", HTTP " + statusCode + "). " + takeAgain
                    : "Retry policy is NO_RETRY; response delivered unchanged", details);
            return new LiveAuthRecovery(LiveAuthRecovery.Outcome.POLICY_NO_RETRY, false,
                    "Session '" + profile.name() + "': " + lost + " (HTTP " + statusCode
                            + (takeAgain.isEmpty() ? "); retry policy is NO_RETRY" : "). " + takeAgain));
        }
        boolean resend = live.policy().allowsResend(request.method());
        String again = profile.id() + " " + rule;
        // a request that is resent shows whether a login helps, and one that carried the session before that login says nothing about it
        if (redirected && !resend && before == expectedAuthenticationGeneration && clock.millis() - redirectLogins.getOrDefault(again, Long.MIN_VALUE / 2) < PAGE_OF_THE_APP_MILLIS) {
            String message = "Session '" + profile.name() + "': no other login, the target redirects to " + rule + " right after one too";
            log(CorestraLog.Level.WARN, source, message + ". If that page is part of the app, the session is fine; if not, the login does not help", details);
            return new LiveAuthRecovery(LiveAuthRecovery.Outcome.POLICY_NO_RETRY, false, message);
        }
        String notResent = "not resent: " + request.method() + " is not in the resend methods of " + live.owner();

        ReentrantLock lock = lockFor(profile.id());
        lock.lock();
        try {
            if (authenticationGeneration(profile.id()) != expectedAuthenticationGeneration) {
                log(CorestraLog.Level.INFO, source, "Already re-authenticated by another request; "
                        + (resend ? "resending with the current session" : notResent), details);
                return new LiveAuthRecovery(LiveAuthRecovery.Outcome.ALREADY_REAUTHENTICATED, resend,
                        "Session '" + profile.name() + "': already re-authenticated by another request");
            }
            Optional<SessionHealth.Status> blocked = health.blocking(profile.id(), clock.millis());
            if (blocked.isPresent()) {
                String label = blocked.get().label(clock.millis());
                log(CorestraLog.Level.INFO, source, "Re-login skipped (" + label + "): " + blocked.get().lastProblem(), details);
                return new LiveAuthRecovery(LiveAuthRecovery.Outcome.BACKING_OFF, false,
                        "Session '" + profile.name() + "': " + label);
            }
            String failure = withCause("re-login triggered by " + request.describe(), () -> {
                // Invalidate in-flight responses from the lost session before network I/O.
                advanceAuthenticationGeneration(profile.id(), "");
                log(CorestraLog.Level.INFO, source, "Re-login started (" + policy + ")", details);
                return profile.usesLinkedAuthProfile()
                        ? reauthenticateLinked(profile, policy)
                        : reauthenticateStandalone(profile);
            });
            if (failure != null) {
                SessionHealth.Status status = recordLoginFailure(profile, "re-login failed: " + failure);
                log(CorestraLog.Level.WARN, source, "Re-login failed: " + failure + (status.paused() ? ""
                        : " — next try in " + status.secondsLeft(clock.millis()) + " s"), details);
                return new LiveAuthRecovery(LiveAuthRecovery.Outcome.FAILED, false,
                        "Session '" + profile.name() + "': re-authentication after HTTP " + statusCode
                                + " failed: " + failure);
            }
            log(CorestraLog.Level.INFO, source, "Re-login succeeded", details);
            if (redirected && !resend) redirectLogins.put(again, clock.millis());
            if (health.reloginSucceeded(profile.id(), clock.millis())) {
                String problem = SessionHealth.MAX_RELOGINS_PER_WINDOW + " re-logins within a minute: " + (redirected
                        ? "the target may redirect to " + rule + " although the user is logged in"
                        : "failure rule '" + rule + "' may match responses that do not mean a lost session");
                SessionHealth.Status status = recordLoginFailure(profile, problem);
                log(CorestraLog.Level.WARN, source, problem + (status.paused() ? ""
                        : " — next re-login in " + status.secondsLeft(clock.millis()) + " s"), details);
            }
            if (!resend) log(CorestraLog.Level.INFO, source, "Not " + notResent.substring(4), details);
            return new LiveAuthRecovery(LiveAuthRecovery.Outcome.REAUTHENTICATED, resend,
                    "Session '" + profile.name() + "': " + lost + " (HTTP " + statusCode
                            + "); re-authenticated with " + policy + (resend ? " and resent the request" : ""));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Checks the response of a request resent right after the re-login it triggered: still matching a failure rule means
     * the re-login did not help (e.g. a rule matching an ordinary 403), so further re-logins back off; otherwise the
     * profile's failures are cleared.
     */
    public void checkResentResponse(String profileId, int statusCode, String rawResponse, LiveAuthRecovery.Request request) {
        SessionProfile profile = profileId == null ? null : repository.profile(profileId).orElse(null);
        if (profile == null) return;
        String raw = Objects.requireNonNullElse(rawResponse, "");
        Optional<String> matched;
        if (profile.usesLinkedAuthProfile()) {
            AuthProvider provider = linkedProvider(profile).orElse(null);
            matched = provider == null ? Optional.empty() : failureDetector.matchedRule(provider, statusCode, raw)
                    .map(rule -> "still matched failure rule '" + rule + "'")
                    .or(() -> loginRedirect(profile, provider, request, statusCode, () -> raw)
                            .map(page -> "was still answered with a redirect to the login page " + page));
        } else {
            matched = failureDetector.matchedRule(profile.authConfig().failureRules(), statusCode, raw)
                    .map(rule -> "still matched failure rule '" + rule + "'");
        }
        if (matched.isEmpty()) {
            if (health.recovered(profile.id())) notifyHealth(profile.id());
            return;
        }
        String problem = "re-login did not help: the resent " + request.describe() + " " + matched.get() + " (HTTP " + statusCode + ")";
        SessionHealth.Status status = recordLoginFailure(profile, problem);
        log(CorestraLog.Level.WARN, profile.name(), "Re-login did not help for '" + profile.name() + "': the resent "
                + request.describe() + " " + matched.get() + " (HTTP " + statusCode + ")"
                + (status.paused() ? "" : " — next re-login in " + status.secondsLeft(clock.millis()) + " s"),
                () -> CorestraLog.details("Message", request.messageId() > 0 ? request.messageId() : null));
    }

    /** Whether cookies are all this profile sends and none of them, ended ones included, was ever for {@code host}. */
    private boolean neverHadCookies(SessionProfile profile, String host) {
        AuthProvider provider = linkedProvider(profile).orElse(null);
        if (provider == null || host.isEmpty() || !provider.keepsCookies() || provider.injectionRules().stream().anyMatch(rule -> rule.enabled()
                && rule.location() != dev.nquangit.corestra.auth.AuthInjectionLocation.COOKIE_JAR)) return false;
        CookieJar jar = CookieJar.parse(accessRepository.authProfile(profile.linkedAuthProfileId())
                .map(actor -> actor.state().variables().get(CookieJar.KEY)).orElse(""));
        return !jar.names().isEmpty() && jar.names(host).isEmpty();
    }

    /** When a redirect to a page last caused a login, per profile and page. */
    private final ConcurrentHashMap<String, Long> redirectLogins = new ConcurrentHashMap<>();
    private static final long PAGE_OF_THE_APP_MILLIS = 60_000L;

    /** The login page the target sent this session's request to; empty unless its provider keeps cookies. */
    private Optional<String> loginRedirect(SessionProfile profile, AuthProvider provider, LiveAuthRecovery.Request request, int status,
                                           Supplier<String> raw) {
        return authManager == null || request.host().isEmpty() ? Optional.empty() : accessRepository.authProfile(profile.linkedAuthProfileId())
                .flatMap(actor -> authManager.loginRedirect(actor, provider, request.host(), request.path(), status, Objects.requireNonNullElse(raw.get(), "")));
    }

    /**
     * Keeps the cookies of an answer to a request sent with this session, as a browser would, when its Auth Provider sends a cookie
     * jar ({@link AuthManager#receivedCookies}). Ignored once another login replaced the session.
     *
     * @param generation {@link SessionInjectionPlan#authenticationGeneration} the request was sent with
     * @param login {@link SessionCsrf#epoch} read before it was sent
     * @return what the answer did to the session when the user should know ({@link AuthManager.Received#note}); blank = nothing
     */
    public String receivedCookies(String profileId, long generation, long login, HttpRequest sent, HttpResponse answer) {
        if (authManager == null || sent == null || answer == null) return "";
        List<String> headers = answer.headers().stream().map(header -> header.name() + ": " + header.value()).toList();
        if (!CookieJar.sets(headers)) return "";
        SessionProfile profile = repository.profile(profileId).filter(SessionProfile::usesLinkedAuthProfile).orElse(null);
        if (profile == null || authenticationGeneration(profileId) != generation) return "";
        String named = sent.hasHeader("Host") ? sent.headerValue("Host") : sent.httpService().host();
        String host = authManager.cookieHost(profile.linkedAuthProfileId(), named, sent.httpService().host());
        AuthManager.Received received = authManager.receivedCookies(profile.linkedAuthProfileId(), login, sent.method(), host, sent.path(), answer.statusCode(), headers,
                () -> "HTTP/1.1 " + answer.statusCode() + "\r\n" + String.join("\r\n", headers) + "\r\n\r\n" + answer.bodyToString(),
                late -> cookiesChanged(profile, late));
        cookiesChanged(profile, received);
        return received.note();
    }

    private void cookiesChanged(SessionProfile profile, AuthManager.Received received) {
        if (!received.changed()) return;
        String profileId = profile.id();
        ReentrantLock lock = lockFor(profileId);
        if (lock.tryLock()) { // a login holds it while it runs, and brings the marker up to date itself
            try {
                synchronizeLinkedStateMarker(profile, false);
            } finally {
                lock.unlock();
            }
        }
        notifyProfileChanged(new SessionProfileChangeEvent(profileId, SessionProfileChangeType.STATE_UPDATED));
    }

    /**
     * What an answer to a request of this profile means: a failure rule that matches says the session is lost. One that read
     * nothing but the status does not count when the answer rule of the host decided by the status itself; for a 403, which is
     * also the usual refusal, it leaves a doubt ({@link dev.nquangit.corestra.http.answer.Answer#mayBeLost()}). Without a session
     * (Anonymous) a 401 is a plain refusal. Sends nothing and changes nothing.
     */
    public dev.nquangit.corestra.http.answer.Answer answer(String profileId, dev.nquangit.corestra.http.answer.AnswerRules rules,
                                                           String rawRequest, int status, String rawResponse) {
        var read = rules.read(rawRequest, status, rawResponse);
        SessionProfile profile = profileId == null || profileId.isBlank() ? null : repository.profile(resolve(profileId)).orElse(null);
        if (profile == null || status <= 0) return read;
        var lost = dev.nquangit.corestra.http.answer.Answer.Meaning.SESSION_LOST;
        if (anonymousManaged(profile)) return read.is(lost)
                ? new dev.nquangit.corestra.http.answer.Answer(dev.nquangit.corestra.http.answer.Answer.Meaning.REFUSED, read.shown(), read.why(), read.byStatus()) : read;
        List<dev.nquangit.corestra.auth.AuthFailureRule> failures = profile.usesLinkedAuthProfile()
                ? linkedProvider(profile).map(AuthProvider::failureRules).orElse(List.of()) : profile.authConfig().failureRules();
        String response = Objects.requireNonNullElse(rawResponse, "");
        var matched = failureDetector.matchedRule(failures, status, response);
        if (matched.isEmpty()) return read;
        boolean byUser = !read.byStatus() && (read.is(dev.nquangit.corestra.http.answer.Answer.Meaning.ACCEPTED) || read.is(dev.nquangit.corestra.http.answer.Answer.Meaning.REFUSED))
                && rules.covering(dev.nquangit.corestra.http.answer.AnswerRules.host(rawRequest), dev.nquangit.corestra.http.answer.AnswerRules.path(rawRequest))
                .filter(dev.nquangit.corestra.http.answer.AnswerRules.Rule::namesStatus).isPresent();
        boolean refused = status == 403 && read.is(dev.nquangit.corestra.http.answer.Answer.Meaning.REFUSED);
        if (byUser || refused) {
            var more = failureDetector.matchedRule(dev.nquangit.corestra.auth.runtime.TargetAuthFailureDetector.beyondStatus(failures), status, response);
            if (more.isEmpty()) return byUser ? read : new dev.nquangit.corestra.http.answer.Answer(read.meaning(), read.shown(),
                    dev.nquangit.corestra.http.answer.Answer.DOUBT + "“" + matched.get() + "”", read.byStatus());
            matched = more;
        }
        return new dev.nquangit.corestra.http.answer.Answer(lost, read.shown(), "failure rule “" + matched.get() + "”", false);
    }

    /** Signs the profile (or the one it is bound to) in again; returns why that did not work, or blank. */
    public String signInAgain(String profileId) {
        SessionAuthenticationResult result = run(resolve(profileId), SessionAction.AUTO);
        return result.succeeded() ? "" : result.reason().isBlank() ? "the login did not work" : result.reason();
    }

    /**
     * The live resend policy that governs a profile and who owns it.
     *
     * @param policy the policy
     * @param owner "Auth Provider 'Login'" (linked) or "Session profile 'Admin'" (standalone)
     * @param subject whose session it is: the linked actor's name, or the profile name
     */
    public record LivePolicy(LiveResendPolicy policy, String owner, String subject) { }

    /**
     * The live resend policy of a profile: its Auth Provider's for a linked profile, its own for a standalone one.
     * Empty for a missing profile, an idle linked slot, or a linked profile whose actor/provider is gone.
     */
    public Optional<LivePolicy> liveResendPolicy(String profileId) {
        SessionProfile profile = profileId == null ? null : repository.profile(profileId).orElse(null);
        if (profile == null || profile.idleLinked()) return Optional.empty();
        if (!profile.usesLinkedAuthProfile()) {
            return Optional.of(new LivePolicy(profile.authConfig().liveResend(),
                    "Session profile '" + profile.name() + "'", profile.name()));
        }
        if (accessRepository == null) return Optional.empty();
        return accessRepository.authProfile(profile.linkedAuthProfileId()).flatMap(actor ->
                accessRepository.authProvider(actor.providerId()).map(provider -> new LivePolicy(provider.liveResend(),
                        "Auth Provider '" + provider.name() + "'", actor.name())));
    }

    /**
     * Why this profile's authentication last changed (live re-login, on-demand/forced/scheduled login, keep-alive,
     * cleared state, bind), or the linked actor's own last login/refresh when that is newer and came from elsewhere
     * (e.g. an Access run). Empty when nothing changed since load.
     */
    public Optional<AuthChangeCause> lastAuthChange(String profileId) {
        if (profileId == null) return Optional.empty();
        AuthChangeCause own = authChanges.get(profileId);
        AuthChangeCause actor = authManager == null ? null : repository.profile(profileId)
                .filter(SessionProfile::usesLinkedAuthProfile)
                .flatMap(profile -> authManager.lastAuthentication(profile.linkedAuthProfileId())).orElse(null);
        if (actor != null && (own == null || (actor.atEpochMillis() >= own.atEpochMillis()
                && !actor.trace().equals(own.trace())))) {
            return Optional.of(actor);
        }
        return Optional.ofNullable(own);
    }

    private static void log(CorestraLog.Level level, String source, String message, Supplier<String> details) {
        if (!CorestraLog.isEnabled(level)) return;
        try {
            CorestraLog.report(level, CorestraLog.Area.SESSION, source, message, details.get());
        } catch (RuntimeException ignored) { /* Logging must never change a live request outcome. */ }
    }

    /** Returns null on success, otherwise the failure reason. */
    private String reauthenticateLinked(SessionProfile profile,
                                        dev.nquangit.corestra.auth.AuthRetryPolicy policy) {
        if (!linkedAuthAvailable()) {
            return "Shared Authentication runtime is unavailable.";
        }
        SessionGuard.enter();
        AuthEnsureResult result;
        try {
            result = authManager.retryAuth(profile.linkedAuthProfileId(), "", Map.of(), RenderMode.STRICT, policy);
        } finally {
            SessionGuard.exit();
        }
        if (result.failed()) {
            return result.reason();
        }
        SessionProfile synchronizedProfile = synchronizeLinkedStateMarker(profile, true);
        notifyProfileChanged(new SessionProfileChangeEvent(
                synchronizedProfile.id(), SessionProfileChangeType.STATE_UPDATED));
        return null;
    }

    /** Returns null on success, otherwise the failure reason. */
    private String reauthenticateStandalone(SessionProfile profile) {
        SessionAuthenticationResult result = runAuthFlowLockedWithResult(profile.id(), AuthRunMode.FORCED);
        return result.succeeded() ? null : result.reason();
    }

    private Optional<AuthProvider> linkedProvider(SessionProfile profile) {
        if (accessRepository == null) {
            return Optional.empty();
        }
        return accessRepository.authProfile(profile.linkedAuthProfileId())
                .filter(AuthProfile::enabled)
                .flatMap(actor -> accessRepository.authProvider(actor.providerId()));
    }

    private static String body(String rawResponse) {
        int crlf = rawResponse.indexOf("\r\n\r\n");
        if (crlf >= 0) return rawResponse.substring(crlf + 4);
        int lf = rawResponse.indexOf("\n\n");
        return lf >= 0 ? rawResponse.substring(lf + 2) : "";
    }

    /**
     * Enabled extraction rules for a profile's live responses: its own rules allowed for the tool plus, when it is
     * linked, the Auth Provider's live extract rules.
     */
    public List<ExtractRule> liveExtractionRules(String profileId, String toolTypeName) {
        SessionProfile profile = repository.profile(profileId).orElse(null);
        if (profile == null) return List.of();
        ArrayList<ExtractRule> rules = new ArrayList<>();
        profile.extractionRules().stream().filter(rule -> rule.enabled() && rule.allowsTool(toolTypeName))
                .map(SessionExtractionRule::toExtractRule).forEach(rules::add);
        if (profile.usesLinkedAuthProfile()) {
            linkedProvider(profile).filter(AuthProvider::enabled).ifPresent(provider ->
                    provider.liveExtractRules().stream().filter(ExtractRule::enabled).forEach(rules::add));
        }
        return List.copyOf(rules);
    }

    /**
     * Applies enabled extraction rules and immediately updates the selected profile state.
     *
     * @param profile selected profile
     * @param context traffic context
     * @param requestSnapshot request snapshot
     * @param responseSnapshot response snapshot
     * @return updated profile
     */
    public SessionProfile applyExtractionRules(
            SessionProfile profile,
            SessionTrafficContext context,
            HttpMessageSnapshot requestSnapshot,
            HttpMessageSnapshot responseSnapshot) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(context, "context");
        LinkedHashMap<String, String> updates = new LinkedHashMap<>();
        for (SessionExtractionRule rule : profile.extractionRules()) {
            if (!rule.enabled() || !rule.allowsTool(context.toolTypeName())) {
                continue;
            }
            ExtractionResult result = extractionService.extract(rule.toExtractRule(), requestSnapshot, responseSnapshot);
            if (result.isSuccess() && result.value() != null && !result.value().isEmpty()) {
                updates.put(rule.targetKey(), result.value());
            }
        }
        if (profile.usesLinkedAuthProfile()) {
            // The Auth Provider's live extract rules update the linked user's auth.* state.
            for (ExtractRule rule : linkedProvider(profile).filter(AuthProvider::enabled)
                    .map(AuthProvider::liveExtractRules).orElse(List.of())) {
                if (!rule.enabled()) continue;
                ExtractionResult result = extractionService.extract(rule, requestSnapshot, responseSnapshot);
                String key = rule.targetVariableName().strip();
                if (key.startsWith("auth.")) key = key.substring("auth.".length());
                if (result.isSuccess() && result.value() != null && !result.value().isEmpty() && !key.isEmpty()) {
                    updates.put(key, result.value());
                }
            }
        }
        if (profile.usesLinkedAuthProfile() && accessRepository != null) {
            Optional<AuthProfile> actor = accessRepository.authProfile(profile.linkedAuthProfileId());
            if (actor.isPresent()) {
                Map<String, String> current = actor.get().state().variables();
                updates.entrySet().removeIf(e -> e.getValue().equals(current.get(e.getKey())));
                if (updates.isEmpty()) return profile; // same token again: nothing to write
                liveUpdates.merge(profile.id(), 1L, Long::sum);
                if (updateLinkedAuthState(profile, updates)) {
                    SessionProfile latest = synchronizeLinkedStateMarker(profile, false);
                    notifyProfileChanged(new SessionProfileChangeEvent(latest.id(), SessionProfileChangeType.STATE_UPDATED));
                    return latest;
                }
            }
        }
        Map<String, String> stored = profile.state().values();
        updates.entrySet().removeIf(e -> e.getValue().equals(stored.get(e.getKey())));
        if (updates.isEmpty()) {
            return profile;
        }
        liveUpdates.merge(profile.id(), 1L, Long::sum);
        Optional<SessionProfile> saved = repository.updateState(profile.id(),
                state -> state.withExtractedValues(updates, clock.millis()));
        saved.ifPresent(updated -> notifyProfileChanged(
                new SessionProfileChangeEvent(updated.id(), SessionProfileChangeType.STATE_UPDATED)));
        return saved.orElse(profile);
    }

    /**
     * Creates rendered static Flowise injection rules for one profile and tool.
     *
     * @param profile selected profile
     * @param toolTypeName Montoya tool type name
     * @return injection rules with rendered static values
     */
    public List<InjectRule> renderedInjectionRules(SessionProfile profile, String toolTypeName) {
        Objects.requireNonNull(profile, "profile");
        AuthProfile actor = profile.usesLinkedAuthProfile() && accessRepository != null
                ? accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null) : null;
        AuthProvider provider = actor == null ? null : accessRepository.authProvider(actor.providerId()).orElse(null);
        return renderedInjectionRules(profile, toolTypeName, actor, provider);
    }

    private List<InjectRule> renderedInjectionRules(SessionProfile profile, String toolTypeName,
                                                   AuthProfile actor, AuthProvider provider) {
        ArrayList<InjectRule> rules = new ArrayList<>();
        SessionState selectedTemplateState = profile.state();
        if (actor != null && actor.anonymous() && accessRepository != null) {
            provider = accessRepository.authProvider(actor.anonymousOf()).orElse(null); // whose auth it removes
        }
        if (actor != null) {
            if (!actor.anonymous() && provider != null && provider.enabled()) {
                // A request captured as Alice and sent as Bob must not keep Alice's cookies (false IDOR).
                if (provider.liveResend().stripCapturedIdentity()) {
                    rules.add(AuthInjectionRuleRenderer.stripCapturedIdentityRule(actor, provider));
                }
                warnAccessOnlyRules(provider);
            }
            List<InjectRule> rendered = authInjectionRuleRenderer.render(actor, provider);
            if (!actor.anonymous() && provider != null && provider.enabled()) {
                for (var rule : provider.injectionRules()) {
                    if (rule.enabled() && liveLocation(rule.location())
                            && rendered.stream().noneMatch(done -> done.id().equals("linked-provider-" + rule.id()))
                            && awaitsLiveValue(provider, rule, actor.state())) {
                        rules.add(AuthInjectionRuleRenderer.removeTargetRule(rule));
                    }
                }
            }
            rules.addAll(rendered);
            selectedTemplateState = linkedState(actor);
        }
        SessionState templateState = selectedTemplateState;
        for (SessionInjectionRule rule : profile.injectionRules()) {
            if (!rule.enabled() || !rule.allowsTool(toolTypeName)) {
                continue;
            }
            renderProfileTemplate(rule.valueTemplate(), templateState, profile.usesLinkedAuthProfile(),
                    actor == null ? Map.of() : actor.credentials()).ifPresent(value ->
                    rules.add(rule.toInjectRule(value)));
        }
        return List.copyOf(rules);
    }

    /** WARNs once per provider rule that never changes a request (Body JSON / Form / Path in old data). */
    private void warnAccessOnlyRules(AuthProvider provider) {
        for (var rule : provider.injectionRules()) {
            if (!rule.enabled() || liveLocation(rule.location())) continue;
            if (!warnedAccessOnlyRules.add(provider.id() + "\u0000" + rule.id())) continue;
            log(CorestraLog.Level.WARN, provider.name(), "Auth Provider '" + provider.name() + "' rule '" + rule.name()
                    + "' (" + rule.location() + ") is not applied by Session Handler", () -> "Body JSON, Body form and"
                    + " Path injection are not supported by an Auth Provider, in live traffic or Access Testing: requests go out"
                    + " without this value. Use a Header, Cookie or Query rule, or write {{auth.…}} in the request itself.");
        }
    }

    /**
     * Returns variable templates available to local Session Handler injection rules.
     * Linked profiles use the canonical {@code auth} namespace; standalone profiles use {@code session}.
     */
    public List<String> availableInjectionVariableTemplates(SessionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        LinkedHashMap<String, String> templates = new LinkedHashMap<>();
        if (!profile.usesLinkedAuthProfile() || accessRepository == null) {
            profile.state().values().keySet().forEach(key -> addTemplate(templates, "session", key));
            return List.copyOf(templates.keySet());
        }
        AuthProfile authProfile = accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        if (authProfile == null) {
            return List.of();
        }
        AuthProvider provider = accessRepository.authProvider(authProfile.providerId()).orElse(null);
        if (provider != null) {
            new AuthProviderFlowAnalyzer().analyze(provider, flowsSupplier.get()).outputKeys()
                    .forEach(key -> addTemplate(templates, "auth", key));
        }
        AuthState.withoutCookieJar(authProfile.state().variables()).keySet().forEach(key -> addTemplate(templates, "auth", key));
        authProfile.state().headers().keySet().forEach(key -> addTemplate(templates, "auth", "header." + key));
        authProfile.state().cookies().keySet().forEach(key -> addTemplate(templates, "auth", "cookie." + key));
        return List.copyOf(templates.keySet());
    }

    /**
     * Values a Repeater request template can use when it is sent through {@code profileId}: a linked profile
     * offers its actor's {@code auth.*} state and {@code credentials.*}; a standalone one its {@code session.*}
     * state. Unknown profiles have none.
     */
    public Map<String, String> requestTemplateValues(String profileId) {
        return profileId == null ? Map.of() : repository.profile(profileId).map(this::requestTemplateValues).orElse(Map.of());
    }

    /** Same as {@link #requestTemplateValues(String)} for a profile already at hand. */
    public Map<String, String> requestTemplateValues(SessionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        profile = boundTarget(profile.id()).orElse(profile);
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        if (profile.usesLinkedAuthProfile() && accessRepository != null) {
            values.putAll(displayStateValues(profile));
            if (showsCookies(profile)) values.remove("auth." + CookieJar.KEY);
            accessRepository.authProfile(profile.linkedAuthProfileId()).ifPresent(actor ->
                    actor.credentials().forEach((key, value) -> values.put("credentials." + key, value)));
        } else {
            profile.state().values().forEach((key, value) -> values.put("session." + key, value));
        }
        return java.util.Collections.unmodifiableMap(values); // keep insertion order for pickers
    }

    /** Returns values displayed in the State tab, including shared actor state when linked. */
    public Map<String, String> displayStateValues(SessionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (!profile.usesLinkedAuthProfile() || accessRepository == null) {
            return profile.state().values();
        }
        AuthProfile authProfile = accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        if (authProfile == null) {
            return Map.of();
        }
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        authProfile.state().variables().forEach((key, value) -> values.put("auth." + key, value));
        authProfile.state().headers().forEach((key, value) -> values.put("auth.header." + key, value));
        authProfile.state().cookies().forEach((key, value) -> values.put("auth.cookie." + key, value));
        return Map.copyOf(values);
    }

    /** Returns the state update time displayed by the Session Handler UI. */
    public long displayStateUpdatedAt(SessionProfile profile) {
        if (profile != null && profile.usesLinkedAuthProfile() && accessRepository != null) {
            return accessRepository.authProfile(profile.linkedAuthProfileId())
                    .map(authProfile -> authProfile.state().lastUpdatedAtEpochMillis())
                    .orElse(0L);
        }
        return profile == null ? 0L : profile.state().lastUpdatedAtEpochMillis();
    }

    /**
     * Renders {@code {{session.key}}} placeholders from one profile state.
     *
     * @param template source template
     * @param state session state
     * @return rendered value, or empty when a referenced session key is missing
     */
    public Optional<String> renderSessionTemplate(String template, SessionState state) {
        return renderProfileTemplate(template, state, false, Map.of());
    }

    /** {@code credentials} are the linked actor's ({@code {{credentials.*}}}); empty for standalone profiles. */
    private Optional<String> renderProfileTemplate(String template, SessionState state, boolean allowAuthNamespace,
                                                   Map<String, String> credentials) {
        Objects.requireNonNull(state, "state");
        String source = template == null ? "" : template;
        Matcher matcher = SESSION_OR_AUTH_PLACEHOLDER.matcher(source);
        StringBuilder rendered = new StringBuilder();
        while (matcher.find()) {
            if ("auth".equals(matcher.group(2)) && !allowAuthNamespace) {
                return Optional.empty();
            }
            String key = matcher.group(3);
            String value = "credentials".equals(matcher.group(2)) ? credentials.get(key) : state.values().get(key);
            if (value == null) {
                return Optional.empty();
            }
            if (matcher.group(1) != null) {
                try {
                    // The send paths reserved this secret's window before taking the profile lock (the guard may wait
                    // up to 30 s); anything else (choice lists, checks) renders the current code without using it up.
                    Map<String, Long> reserved = totpReserved.get();
                    Long at = reserved == null ? null : reserved.get(value);
                    value = dev.nquangit.corestra.http.transform.Totp.code(value, at != null ? at : clock.millis());
                } catch (IllegalArgumentException invalidSecret) {
                    return Optional.empty(); // same as a missing key: the rule is skipped, never sent half-rendered
                }
            }
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(rendered);
        return Optional.of(rendered.toString());
    }

    /** TOTP send times reserved by {@link #reserveTotpCodes} for the render on this thread, secret → time. */
    private final ThreadLocal<Map<String, Long>> totpReserved = new ThreadLocal<>();

    /**
     * Reserves the replay-guard window of every {@code {{totp:…}}} secret the profile's own injection rules and its
     * linked Auth Provider's rules use, before the caller takes the profile lock, so waiting for a fresh code never
     * blocks other requests or the UI. The secret is read without the lock.
     */
    private Map<String, Long> reserveTotpCodes(String profileId) {
        SessionProfile profile = repository.profile(profileId).orElse(null);
        if (profile == null) return Map.of();
        AuthProfile actor = profile.usesLinkedAuthProfile() && accessRepository != null
                ? accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null) : null;
        LinkedHashMap<String, Long> reserved = new LinkedHashMap<>();
        if (actor != null && !actor.anonymous()) {
            AuthProvider provider = accessRepository.authProvider(actor.providerId()).orElse(null);
            for (String secret : AuthInjectionRuleRenderer.totpSecrets(actor, provider)) {
                reserved.computeIfAbsent(secret,
                        key -> dev.nquangit.corestra.http.transform.TotpReplayGuard.sendTime(key, clock.millis()));
            }
        }
        if (profile.injectionRules().stream().noneMatch(r -> r.enabled() && r.valueTemplate().contains("totp:"))) {
            return reserved;
        }
        SessionState state = actor != null ? linkedState(actor) : profile.state();
        Map<String, String> credentials = actor == null ? Map.of() : actor.credentials();
        for (SessionInjectionRule rule : profile.injectionRules()) {
            if (!rule.enabled()) continue;
            Matcher matcher = SESSION_OR_AUTH_PLACEHOLDER.matcher(rule.valueTemplate());
            while (matcher.find()) {
                if (matcher.group(1) == null) continue;
                String secret = "credentials".equals(matcher.group(2)) ? credentials.get(matcher.group(3))
                        : state.values().get(matcher.group(3));
                if (secret != null && !reserved.containsKey(secret)) {
                    reserved.put(secret, dev.nquangit.corestra.http.transform.TotpReplayGuard.sendTime(secret, clock.millis()));
                }
            }
        }
        return reserved;
    }

    /** Runs {@code work} (which takes the profile lock) with this profile's TOTP windows reserved beforehand. */
    private <T> T withReservedTotp(String profileId, Supplier<T> work) {
        Map<String, Long> reserved = reserveTotpCodes(profileId);
        totpReserved.set(reserved);
        try {
            return reserved.isEmpty() ? work.get()
                    : dev.nquangit.corestra.http.transform.TotpReplayGuard.withReserved(reserved, work);
        } finally {
            totpReserved.remove();
        }
    }

    private static void addTemplate(Map<String, String> templates, String namespace, String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        String template = "{{" + namespace + "." + key.strip() + "}}";
        templates.put(template, template);
    }

    /** The *_ONLY modes run one flow of a linked actor with no fallback ({@link #run}). */
    private enum AuthRunMode { ON_DEMAND, FORCED, SCHEDULED, MAINTENANCE, LOGIN_ONLY, REFRESH_ONLY, VALIDATE_ONLY, KEEP_ALIVE_ONLY }

    private SessionProfile runAuthFlowLocked(String profileId, AuthRunMode mode) {
        return runAuthFlowLockedWithResult(profileId, mode).profile().orElseGet(SessionProfile::general);
    }

    private SessionAuthenticationResult runAuthFlowLockedWithResult(String profileId, AuthRunMode mode) {
        ReentrantLock lock = lockFor(profileId);
        lock.lock();
        try {
            Optional<SessionProfile> current = repository.profile(profileId);
            if (current.isEmpty()) {
                return SessionAuthenticationResult.failed(profileId,
                        "Session Profile not found (deleted)", Optional.empty(), List.of());
            }
            SessionProfile storedProfile = current.orElseThrow();
            // Another binding for the same actor may already have maintained its state.
            SessionProfile profile = mode == AuthRunMode.SCHEDULED && linkedKeepAliveEnabled(storedProfile)
                    ? synchronizeLinkedStateMarker(storedProfile, false) : storedProfile;
            if (!hasAuthentication(profile)) {
                return SessionAuthenticationResult.skipped(profile,
                        "No linked Auth Profile or standalone auth flow is configured.");
            }
            long now = clock.millis();
            if (mode == AuthRunMode.SCHEDULED) {
                long last = profile.state().lastAuthenticatedAtEpochMillis();
                long intervalMillis = TimeUnit.SECONDS.toMillis(profile.scheduler().intervalSeconds());
                if (!effectivelyEnabled(profile) || !profile.scheduler().enabled()
                        || (last > 0L && now - last < intervalMillis && !profile.state().missingOrExpired(now))) {
                    return SessionAuthenticationResult.skipped(profile,
                            "Scheduled authentication is disabled or is not due yet.");
                }
                String off = offProblem(profile);
                if (!off.isEmpty()) return SessionAuthenticationResult.skipped(profile, off);
                Optional<SessionHealth.Status> blocked = health.blocking(profile.id(), now);
                if (blocked.isPresent()) { // the same backoff as live logins: a wrong password must not lock the account
                    return SessionAuthenticationResult.skipped(profile, blocked.get().label(now) + ": " + blocked.get().lastProblem());
                }
            }
            if (mode == AuthRunMode.ON_DEMAND && !profile.state().missingOrExpired(now)) {
                if (!profile.usesLinkedAuthProfile()) {
                    return SessionAuthenticationResult.skipped(profile, "Session state is still valid.");
                }
            }
            if (profile.usesLinkedAuthProfile()) {
                return runLinkedAuthWithResult(profile, mode);
            }
            if (mode == AuthRunMode.REFRESH_ONLY || mode == AuthRunMode.VALIDATE_ONLY || mode == AuthRunMode.KEEP_ALIVE_ONLY) {
                // The profile was unlinked after actionProblems was read.
                return SessionAuthenticationResult.skipped(profile, "A standalone profile only has a login flow.");
            }
            Optional<FlowDefinition> flow = flowsSupplier.get().stream()
                    .filter(FlowDefinition::enabled)
                    .filter(candidate -> candidate.id().equals(profile.authConfig().mainAuthFlowId()))
                    .findFirst();
            if (flow.isEmpty()) {
                return SessionAuthenticationResult.failed(profile.id(),
                        "Standalone auth flow was not found or is disabled: "
                                + profile.authConfig().mainAuthFlowId(),
                        Optional.of(profile), List.of());
            }
            // Start a new authentication epoch before network I/O. Responses from requests that
            // were already in flight belong to the previous epoch and must not overwrite state
            // produced by this refresh, even when the refresh later fails.
            advanceAuthenticationGeneration(profile.id(), modeReason(mode));
            SessionGuard.enter();
            Optional<Map<String, String>> updates;
            try {
                updates = runAuthFlow(flow.orElseThrow(), profile);
            } finally {
                SessionGuard.exit();
            }
            if (updates.isEmpty()) {
                return SessionAuthenticationResult.failed(profile.id(),
                        "Authentication flow failed or completed without an executable step."
                                + " Check the flow's last run result.",
                        Optional.of(profile), List.of());
            }
            long authenticatedAt = clock.millis();
            long ttlSeconds = profile.authConfig().ttlSeconds();
            long ttlExpiry = ttlSeconds <= 0L ? 0L : authenticatedAt + (ttlSeconds * 1_000L);
            Map<String, String> authenticatedValues = updates.orElseThrow();
            List<String> templates = profile.injectionRules().stream().filter(SessionInjectionRule::enabled)
                    .map(SessionInjectionRule::valueTemplate).toList();
            Optional<SessionProfile> saved = repository.updateState(profile.id(), state -> {
                SessionState next = state.withAuthenticatedValuesExpiringAt(
                        authenticatedValues, authenticatedAt, ttlExpiry);
                if (!JwtExpiry.enabled()) return next;
                // Only the injected (merged) credential plans re-authentication.
                long expiresAt = JwtExpiry.combine(ttlExpiry, JwtExpiry.refreshAt(
                        JwtExpiry.referencedValues(next.values(), templates), authenticatedAt));
                return expiresAt == ttlExpiry ? next
                        : state.withAuthenticatedValuesExpiringAt(authenticatedValues, authenticatedAt, expiresAt);
            });
            saved.ifPresent(updated -> notifyProfileChanged(
                    new SessionProfileChangeEvent(updated.id(), SessionProfileChangeType.STATE_UPDATED)));
            if (saved.isEmpty()) {
                return SessionAuthenticationResult.failed(profile.id(),
                        "Authentication completed, but the Session Profile no longer exists.",
                        Optional.empty(), List.of());
            }
            return SessionAuthenticationResult.succeeded(saved.orElseThrow(),
                    "Standalone auth flow completed successfully.", List.of());
        } finally {
            lock.unlock();
        }
    }

    private SessionAuthenticationResult runLinkedAuthWithResult(SessionProfile profile, AuthRunMode mode) {
        if (!linkedAuthAvailable()) {
            return SessionAuthenticationResult.failed(profile.id(),
                    "Shared Authentication runtime is unavailable.", Optional.of(profile), List.of());
        }
        long now = clock.millis();
        // Keep-alive and validation run on the existing state: the generation advances only if they change it.
        boolean usesKeepAlive = switch (mode) {
            case FORCED, LOGIN_ONLY, REFRESH_ONLY -> false;
            case VALIDATE_ONLY, KEEP_ALIVE_ONLY -> true;
            case ON_DEMAND, SCHEDULED, MAINTENANCE -> linkedKeepAliveEnabled(profile);
        };
        AuthState beforeState = usesKeepAlive
                ? accessRepository.authProfile(profile.linkedAuthProfileId()).map(AuthProfile::state).orElse(null)
                : null;
        boolean byPolicy = mode != AuthRunMode.LOGIN_ONLY && mode != AuthRunMode.REFRESH_ONLY; // the others run one named flow
        boolean startsAuthentication = !usesKeepAlive && !(byPolicy && authManager.policyRunsNothing(profile.linkedAuthProfileId()))
                && (mode != AuthRunMode.ON_DEMAND
                // An empty marker over a valid actor (e.g. after an import) is only synchronized: no login runs.
                || (profile.state().missingOrExpired(now) && !usable(profile)));
        if (startsAuthentication) {
            // Invalidate extraction from requests using the previous auth state before the shared
            // AuthManager starts its refresh/login sequence.
            advanceAuthenticationGeneration(profile.id(), modeReason(mode));
        }
        SessionGuard.enter();
        AuthEnsureResult result;
        try {
            result = switch (mode) {
                case ON_DEMAND -> authManager.ensureAuth(profile.linkedAuthProfileId(), "", Map.of(), RenderMode.STRICT);
                case SCHEDULED, MAINTENANCE -> authManager.maintainAuth(profile.linkedAuthProfileId(), "", Map.of(), RenderMode.STRICT);
                case FORCED -> authManager.forceAuth(profile.linkedAuthProfileId(), "", Map.of(), RenderMode.STRICT);
                case LOGIN_ONLY -> authManager.run(profile.linkedAuthProfileId(), AuthFlowPurpose.LOGIN);
                case REFRESH_ONLY -> authManager.run(profile.linkedAuthProfileId(), AuthFlowPurpose.REFRESH);
                case VALIDATE_ONLY -> authManager.run(profile.linkedAuthProfileId(), AuthFlowPurpose.VALIDATE);
                case KEEP_ALIVE_ONLY -> authManager.run(profile.linkedAuthProfileId(), AuthFlowPurpose.KEEP_ALIVE);
            };
        } finally {
            SessionGuard.exit();
        }
        if (result.failed()) {
            // A failed validation only reports (it never invalidates the session); a failed keep-alive does.
            if (usesKeepAlive && mode != AuthRunMode.VALIDATE_ONLY) {
                advanceAuthenticationGeneration(profile.id(), "keep-alive failed: " + result.reason());
            }
            return SessionAuthenticationResult.failed(profile.id(), result.reason(),
                    Optional.of(profile), result.warnings());
        }
        boolean authValuesChanged = beforeState != null && result.updatedProfile().map(AuthProfile::state)
                .map(after -> !AuthManager.sameValues(beforeState, after)).orElse(false);
        if (!startsAuthentication && (result.status() == AuthEnsureStatus.LOGGED_IN
                || result.status() == AuthEnsureStatus.REFRESHED || authValuesChanged)) {
            // The shared auth state can expire independently of the Session Handler marker.
            advanceAuthenticationGeneration(profile.id(), modeReason(mode) + " (" + result.status() + ")");
        }
        if (mode == AuthRunMode.ON_DEMAND && (result.status() == AuthEnsureStatus.LOGGED_IN || result.status() == AuthEnsureStatus.REFRESHED)) limitLoginsOnDemand(profile);
        if (result.status() == AuthEnsureStatus.DEFERRED) {
            return new SessionAuthenticationResult(profile.id(), SessionAuthenticationResult.Outcome.SKIPPED,
                    result.reason(), Optional.of(profile), result.warnings());
        }
        SessionProfile synchronizedProfile = synchronizeLinkedStateMarker(profile, true);
        if (synchronizedProfile != profile || (result.status() != AuthEnsureStatus.VALID
                && result.status() != AuthEnsureStatus.MANUAL)) { // a still-valid check (every request) changes nothing
            notifyProfileChanged(new SessionProfileChangeEvent(
                    synchronizedProfile.id(), SessionProfileChangeType.STATE_UPDATED));
        }
        if (result.status() == AuthEnsureStatus.MANUAL || result.status() == AuthEnsureStatus.SKIPPED) {
            return new SessionAuthenticationResult(profile.id(), SessionAuthenticationResult.Outcome.SKIPPED,
                    result.reason(), Optional.of(synchronizedProfile), result.warnings());
        }
        return SessionAuthenticationResult.succeeded(synchronizedProfile, result.reason(), result.warnings());
    }

    private boolean linkedKeepAliveEnabled(SessionProfile profile) {
        return profile.usesLinkedAuthProfile() && accessRepository != null
                && accessRepository.authProfile(profile.linkedAuthProfileId())
                .flatMap(actor -> accessRepository.authProvider(actor.providerId()))
                .map(provider -> provider.keepAlive().enabled()).orElse(false);
    }

    private ReentrantLock lockFor(String profileId) {
        String normalizedId = Objects.requireNonNull(profileId, "profileId").strip();
        if (normalizedId.isEmpty()) {
            throw new IllegalArgumentException("profileId must not be blank");
        }
        return locks.computeIfAbsent(normalizedId, ignored -> new ReentrantLock());
    }

    /** Live extractions that replaced values of this profile's session (within or across generations). */
    private final java.util.concurrent.ConcurrentHashMap<String, Long> liveUpdates = new java.util.concurrent.ConcurrentHashMap<>();

    private long liveUpdates(String profileId) {
        String actor = authManager == null ? "" : profileById(profileId).map(SessionProfile::linkedAuthProfileId).orElse("");
        return liveUpdates.getOrDefault(profileId, 0L) + (actor.isEmpty() ? 0L : authManager.cookieUpdates(actor));
    }

    private final SessionCsrf csrf = new SessionCsrf(
            id -> profileById(resolve(id)).filter(SessionProfile::usesLinkedAuthProfile).flatMap(this::linkedProvider).filter(AuthProvider::enabled)
                    .map(AuthProvider::csrf).orElseGet(dev.nquangit.corestra.http.csrf.CsrfFields::disabled),
            this::authenticationGeneration, this::linkedLogin, id -> profileById(id).map(SessionProfile::name).orElse("Session Handler"),
            this::csrfActor, this::sessionReplaced, this::authManager, this::cookiesSent,
            (actor, received) -> linkedProfileOf(actor).ifPresent(profile -> cookiesChanged(profile, received)));

    private AuthManager authManager() {
        return authManager;
    }

    /** Whether answers may change the cookies of this profile's session ({@link AuthProvider#keepsCookies()}). */
    public boolean keepsCookies(String profileId) {
        return profileById(resolve(profileId)).filter(SessionProfile::usesLinkedAuthProfile).flatMap(this::linkedProvider)
                .filter(provider -> provider.enabled() && provider.keepsCookies()).isPresent();
    }

    /** The cookies the jar of {@code profileId}'s session sends with {@code request}; none without a jar. */
    private Map<String, String> cookiesSent(String profileId, dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest request) {
        AuthProfile actor = !keepsCookies(profileId) ? null : profileById(resolve(profileId))
                .flatMap(profile -> accessRepository.authProfile(profile.linkedAuthProfileId())).orElse(null);
        if (actor == null) return Map.of();
        String[] line = request.requestLine().split(" ", 3);
        String host = request.headers().stream().filter(header -> header.regionMatches(true, 0, "Host:", 0, 5)).findFirst()
                .map(header -> header.substring(5).strip()).orElse(Objects.requireNonNullElse(request.defaultAuthority(), ""));
        CookieJar cookies = CookieJar.parse(actor.state().variables().get(CookieJar.KEY));
        return CookieJar.pairs(cookies.apply(cookies.host(host, request.defaultAuthority()), line.length > 1 ? line[1] : "/",
                List.of(), name -> false, java.util.Set.of(), clock.millis()).headers());
    }

    /** Session stored in the Auth Profile behind {@code profileId}; it also changes when Access Testing or Shadow logs that user in. */
    private long linkedLogin(String profileId) {
        String actor = profileById(profileId).map(SessionProfile::linkedAuthProfileId).orElse("");
        return actor.isEmpty() || authManager == null ? 0L : authManager.storedSessions(actor);
    }

    private boolean sessionReplaced(String authProfileId, long updatedAt) {
        return authManager != null && authManager.sessionReplaced(authProfileId, updatedAt);
    }

    private SessionCsrf.Actor csrfActor(String authProfileId) {
        AuthProfile actor = accessRepository == null ? null : accessRepository.authProfile(authProfileId).orElse(null);
        AuthProvider provider = actor == null ? null : accessRepository.authProvider(actor.anonymous() ? actor.anonymousOf() : actor.providerId()).orElse(null);
        if (provider == null || actor.manualAuth()) {
            return new SessionCsrf.Actor("", provider == null ? dev.nquangit.corestra.http.csrf.CsrfFields.disabled() : provider.csrf(), "Corestra keeps no CSRF tokens for " + (actor != null && actor.anonymous() ? "Anonymous" : "a manual user"));
        }
        if (!provider.enabled() || !provider.csrf().enabled()) return new SessionCsrf.Actor("", provider.csrf(), "switch on \"Keep CSRF tokens fresh\" of Auth Provider '"
                + provider.name() + "', then open the page that has the token with this user's session");
        String profile = linkedProfileOf(authProfileId).map(SessionProfile::id).orElse("");
        return new SessionCsrf.Actor(profile, provider.csrf(), profile.isEmpty() ? "this user has no Session profile, where its tokens are kept" : "");
    }

    private Optional<SessionProfile> profileById(String id) {
        return repository.profile(id);
    }

    /** CSRF tokens each session received, for requests sent with it. */
    public SessionCsrf csrf() {
        return csrf;
    }

    long authenticationGeneration(String profileId) {
        AtomicLong generation = authenticationGenerations.get(profileId);
        return generation == null ? 0L : generation.get();
    }

    /** Advances the generation and remembers why: the outer {@link #withCause} reason when set, else {@code reason}. */
    private void advanceAuthenticationGeneration(String profileId, String reason) {
        authenticationGenerations.computeIfAbsent(profileId, ignored -> new AtomicLong()).incrementAndGet();
        recordAuthChange(profileId, reason);
    }

    private void recordAuthChange(String profileId, String reason) {
        String pending = pendingCause.get();
        authChanges.put(profileId, new AuthChangeCause(pending != null ? pending : reason, LogTrace.current(), clock.millis()));
    }

    private static String modeReason(AuthRunMode mode) {
        return switch (mode) {
            case ON_DEMAND -> "login on demand (session missing or expired)";
            case FORCED -> "forced authentication";
            case SCHEDULED -> "scheduled authentication";
            case MAINTENANCE -> "authentication maintenance (keep-alive)";
            case LOGIN_ONLY -> "login (no fallback)";
            case REFRESH_ONLY -> "refresh (no fallback)";
            case VALIDATE_ONLY -> "validation";
            case KEEP_ALIVE_ONLY -> "keep-alive (no fallback)";
        };
    }

    private SessionProfile synchronizeLinkedStateMarker(SessionProfile profile, boolean markAuthenticatedNow) {
        if (accessRepository == null) {
            return profile;
        }
        AuthProfile authProfile = accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        if (authProfile == null) {
            return profile;
        }
        AuthState authState = authProfile.state();
        long updatedAt = authState.lastUpdatedAtEpochMillis();
        if (updatedAt == 0L && markAuthenticatedNow) {
            // An actor that never stores state (Anonymous, manual) keeps its first marker: a new "now" per request
            // would rewrite the profiles document on every request.
            long kept = profile.state().lastUpdatedAtEpochMillis();
            updatedAt = kept > 0L ? kept : clock.millis();
        }
        long lastAuthenticated = updatedAt > 0L ? updatedAt : profile.state().lastAuthenticatedAtEpochMillis();
        SessionState marker = new SessionState(
                Map.of(), lastAuthenticated, authState.expiresAtEpochMillis(), updatedAt);
        if (marker.equals(profile.state())) {
            return profile;
        }
        return repository.updateState(profile.id(), ignored -> marker).orElse(profile);
    }

    private static SessionState linkedState(AuthProfile authProfile) {
        AuthState state = authProfile.state();
        LinkedHashMap<String, String> values = new LinkedHashMap<>(state.variables());
        state.headers().forEach((key, value) -> values.put("header." + key, value));
        state.cookies().forEach((key, value) -> values.put("cookie." + key, value));
        return new SessionState(values, state.lastUpdatedAtEpochMillis(),
                state.expiresAtEpochMillis(), state.lastUpdatedAtEpochMillis());
    }

    private boolean updateLinkedAuthState(SessionProfile profile, Map<String, String> updates) {
        long now = clock.millis();
        return changeLinkedAuthState(profile, old -> {
            LinkedHashMap<String, String> variables = new LinkedHashMap<>(old.variables());
            variables.putAll(updates);
            return variables.equals(old.variables()) ? old : new AuthState(variables, old.headers(), old.cookies(),
                    rolledExpiry(profile, old.expiresAtEpochMillis(), updates, variables, now), now);
        });
    }

    /**
     * The expiry after live extraction replaced {@code updates}: a new session token (injected, and one the login or
     * refresh flow returns) starts the provider's TTL again, never past its JWT {@code exp}. Any other value, and a
     * state without expiry (TTL 0), keeps what it had.
     */
    private long rolledExpiry(SessionProfile profile, long current, Map<String, String> updates, Map<String, String> merged, long now) {
        AuthProvider provider = linkedProvider(profile).orElse(null);
        if (provider == null || current <= 0L) return current;
        if (authManager != null && AuthManager.neverLogsIn(provider)) { // no login names the tokens: any injected value may be one
            return provider.injectionRules().stream().noneMatch(rule -> rule.enabled() && updates.keySet().stream()
                    .anyMatch(key -> references(rule, key))) ? current
                    : authManager.takenExpiry(new AuthState(merged, Map.of(), Map.of(), 0L, 0L), provider);
        }
        if (provider.stateTtlSeconds() <= 0L) return current;
        java.util.Set<String> returned = AuthProviderFlowAnalyzer.loginOutputs(provider, flowsSupplier.get());
        List<String> tokens = updates.entrySet().stream().filter(update -> returned.contains(update.getKey())
                        && provider.injectionRules().stream().anyMatch(rule -> rule.enabled() && references(rule, update.getKey())))
                .map(Map.Entry::getValue).toList();
        if (tokens.isEmpty()) return current;
        long extended = Math.max(current, now + provider.stateTtlSeconds() * 1_000L);
        return JwtExpiry.enabled() ? JwtExpiry.combine(extended, JwtExpiry.refreshAt(tokens, now)) : extended;
    }

    private void clearLinkedAuthState(SessionProfile profile) {
        changeLinkedAuthState(profile, ignored -> AuthState.empty());
    }

    /**
     * Writes the linked actor's state through {@link AuthManager} under its actor lock, so a login or an Access run
     * writing the same actor is never overwritten (lost update). False when the actor is gone.
     */
    private boolean changeLinkedAuthState(SessionProfile profile, java.util.function.UnaryOperator<AuthState> change) {
        if (accessRepository == null) return false;
        if (authManager != null) return authManager.updateState(profile.linkedAuthProfileId(), change).isPresent();
        AuthProfile actor = accessRepository.authProfile(profile.linkedAuthProfileId()).orElse(null);
        if (actor == null) return false; // no shared runtime (tests): nothing else writes the actor
        accessRepository.saveAuthProfile(actor.withState(change.apply(actor.state())));
        return true;
    }

    private void notifyProfileChanged(SessionProfileChangeEvent event) {
        for (Consumer<SessionProfileChangeEvent> listener : profileChangeListeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException ignored) {
                // Session change notifications must not break traffic handling or persistence.
            }
        }
    }

    private Optional<Map<String, String>> runAuthFlow(FlowDefinition flow, SessionProfile profile) {
        long now = clock.millis();
        ExecutionContext context = ExecutionContext.start(
                UUID.randomUUID().toString(),
                flow.id(),
                Map.of("sessionProfileId", profile.id(), "sessionAuthFlow", "true"),
                now);
        for (Map.Entry<String, String> entry : profile.state().values().entrySet()) {
            context = context.withVariable("session." + entry.getKey(), entry.getValue());
        }

        ExecutionResult result = flowEngine.execute(flow, context);
        if (InteractionAbortedException.isAborted(result.failureMessage())) {
            throw new InteractionAbortedException("Session authentication interaction aborted");
        }
        if (!result.success() || result.stepRecords().isEmpty()) {
            return Optional.empty();
        }
        LinkedHashMap<String, String> updates = new LinkedHashMap<>();
        result.finalContext().ifPresent(finalContext ->
                finalContext.variables().forEach((key, value) -> collectSessionVariable(updates, key, value)));
        result.stepRecords().forEach(record -> {
            record.extractedVariables().forEach((key, value) -> collectSessionVariable(updates, key, value));
            applyAuthFlowExtractionRules(profile, record).forEach(updates::put);
        });
        // A successful keep-alive request may intentionally produce no session variables.
        return Optional.of(updates);
    }

    private Map<String, String> applyAuthFlowExtractionRules(SessionProfile profile, StepExecutionRecord record) {
        if (profile.extractionRules().isEmpty()) {
            return Map.of();
        }
        HttpMessageSnapshot requestSnapshot = snapshotFromRaw(record.renderedRequest(), false, record.responseStatusCode());
        HttpMessageSnapshot responseSnapshot = snapshotFromRaw(record.receivedResponse(), true, record.responseStatusCode());
        LinkedHashMap<String, String> updates = new LinkedHashMap<>();
        for (SessionExtractionRule rule : profile.extractionRules()) {
            if (!rule.enabled() || !rule.allowsTool("EXTENSIONS")) {
                continue;
            }
            ExtractionResult result = extractionService.extract(rule.toExtractRule(), requestSnapshot, responseSnapshot);
            if (result.isSuccess() && result.value() != null && !result.value().isEmpty()) {
                updates.put(rule.targetKey(), result.value());
            }
        }
        return updates;
    }

    private static void collectSessionVariable(Map<String, String> updates, String key, String value) {
        if (key == null || value == null || value.isEmpty() || !key.startsWith("session.")) {
            return;
        }
        updates.put(SessionState.normalizeSessionKey(key), value);
    }

    private static HttpMessageSnapshot snapshotFromRaw(String raw, boolean response, int statusCode) {
        String source = raw == null ? "" : raw;
        int split = source.indexOf("\r\n\r\n");
        int separatorLength = 4;
        if (split < 0) {
            split = source.indexOf("\n\n");
            separatorLength = 2;
        }
        String head = split >= 0 ? source.substring(0, split) : source;
        String body = split >= 0 ? source.substring(split + separatorLength) : "";
        String[] lines = head.split("\\r?\\n");
        String statusLine = lines.length > 0 && !lines[0].isBlank()
                ? lines[0]
                : response ? "HTTP/1.1 " + statusCode : "";
        ArrayList<String> headers = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            if (!lines[i].isBlank()) {
                headers.add(lines[i]);
            }
        }
        return new HttpMessageSnapshot(statusLine, headers, body);
    }
}
