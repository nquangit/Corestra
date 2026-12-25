package dev.nquangit.corestra.auth.runtime;

import java.util.function.Function;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.TimeUnit;
import dev.nquangit.corestra.session.SessionBindingException;
import dev.nquangit.corestra.interaction.InteractionAbortedException;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.AuthStore;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.http.transform.JwtExpiry;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Ensures configured AuthProfiles have usable authentication state before access-test execution.
 */
public final class AuthManager {
    private final AuthStore accessRepository;
    private final AuthFlowRunner authFlowRunner;
    private final AuthRuleEvaluator authRuleEvaluator;
    private final Clock clock;
    private final ConcurrentHashMap<String, ReentrantLock> locksByProfileId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> authenticationEpochs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, KeepAliveBackoff> keepAliveBackoffs = new ConcurrentHashMap<>();
    private final AuthKeepAliveEvaluator keepAliveEvaluator;
    /** Last login/refresh attempt per actor (the epoch advance), for "why did authentication change". */
    private final ConcurrentHashMap<String, dev.nquangit.corestra.session.AuthChangeCause> lastAuthentications =
            new ConcurrentHashMap<>();

    /**
     * Creates an auth manager.
     *
     * @param accessRepository access repository storing auth profiles/providers
     * @param authFlowRunner auth flow runner
     * @param authRuleEvaluator auth rule evaluator
     * @param clock clock used for freshness checks and state timestamps
     */
    public AuthManager(
            AuthStore accessRepository,
            AuthFlowRunner authFlowRunner,
            AuthRuleEvaluator authRuleEvaluator,
            Clock clock) {
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository");
        this.authFlowRunner = Objects.requireNonNull(authFlowRunner, "authFlowRunner");
        this.authRuleEvaluator = Objects.requireNonNull(authRuleEvaluator, "authRuleEvaluator");
        this.keepAliveEvaluator = new AuthKeepAliveEvaluator(authRuleEvaluator);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Ensures an auth profile has usable auth state.
     *
     * @param authProfileId auth profile id
     * @param environmentId environment id
     * @param env environment variables
     * @param renderMode render mode for auth flow variable rendering
     * @return ensure result
     */
    public AuthEnsureResult ensureAuth(
            String authProfileId,
            String environmentId,
            Map<String, String> env,
            RenderMode renderMode) {
        String normalizedId = normalizeRequiredText(authProfileId, "authProfileId");
        AuthProfile initialProfile = accessRepository.authProfile(normalizedId).orElse(null);
        if (initialProfile == null) {
            return AuthEnsureResult.failed(normalizedId, "Auth profile not found (deleted)",
                    Optional.empty(), List.of());
        }
        String archived = accessRepository.archivedReason(initialProfile);
        if (!archived.isEmpty()) return AuthEnsureResult.failed(normalizedId, archived, Optional.of(initialProfile), List.of());
        Optional<String> ended = takeAgainProblem(normalizedId);
        if (ended.isPresent()) return AuthEnsureResult.failed(normalizedId, ended.get(), Optional.of(initialProfile), List.of());
        warnPastExpiry(initialProfile);
        if (isManual(initialProfile)) {
            return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.MANUAL,
                    "Manual auth profile", initialProfile, List.of());
        }
        AuthProvider initialProvider = accessRepository.authProvider(initialProfile.providerId()).orElse(null);
        if (initialProvider == null) {
            return AuthEnsureResult.failed(normalizedId,
                    "Auth provider not found (deleted)",
                    Optional.of(initialProfile),
                    List.of());
        }
        if (!initialProvider.enabled()) {
            return AuthEnsureResult.failed(normalizedId,
                    "Auth provider is disabled: " + initialProvider.name(),
                    Optional.of(initialProfile),
                    List.of());
        }
        if (!renews(initialProvider) && initialProvider.fallbackPolicy() != AuthFallbackPolicy.MANUAL_ONLY
                && holdsValues(initialProfile.state())) {
            return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.VALID,
                    "The stored session is used until it expires or the target refuses it", initialProfile, List.of());
        }
        if (stateFresh(initialProfile.state()) && !initialProvider.keepAlive().enabled()) {
            return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.VALID,
                    "Auth state is still valid", initialProfile, List.of());
        }

        ReentrantLock lock = locksByProfileId.computeIfAbsent(normalizedId, ignored -> new ReentrantLock());
        lock.lock();
        try {
            AuthProfile profile = accessRepository.authProfile(normalizedId).orElse(null);
            if (profile == null) {
                return AuthEnsureResult.failed(normalizedId, "Auth profile not found (deleted)",
                        Optional.empty(), List.of());
            }
            if (isManual(profile)) {
                return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.MANUAL,
                        "Manual auth profile", profile, List.of());
            }
            AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
            if (provider == null) {
                return AuthEnsureResult.failed(normalizedId,
                        "Auth provider not found (deleted)",
                        Optional.of(profile),
                        List.of());
            }
            if (!provider.enabled()) {
                return AuthEnsureResult.failed(normalizedId,
                        "Auth provider is disabled: " + provider.name(),
                        Optional.of(profile),
                        List.of());
            }
            if (provider.keepAlive().enabled()) {
                KeepAliveBackoff backoff = currentBackoff(profile, provider);
                if (backoff != null && backoff.authenticationFailed()) {
                    return maintainAuth(normalizedId, environmentId, env, renderMode);
                }
            }
            if (stateFresh(profile.state())) {
                return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.VALID,
                        "Auth state was refreshed by another thread", profile, List.of());
            }
            if (provider.keepAlive().enabled()) {
                return maintainAuth(normalizedId, environmentId, env, renderMode);
            }
            return ensureWithProvider(
                    profile,
                    provider,
                    environmentVariables(environmentId, env),
                    Objects.requireNonNullElse(renderMode, RenderMode.STRICT));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Maintains an actor's existing session on a scheduler tick, regardless of local TTL.
     * Providers without keep-alive retain their previous forced-authentication behavior.
     * Empty state uses the original auth policy; transient keep-alive failures never re-login.
     */
    public AuthEnsureResult maintainAuth(String authProfileId, String environmentId,
                                         Map<String, String> env, RenderMode renderMode) {
        String id = normalizeRequiredText(authProfileId, "authProfileId");
        ReentrantLock lock = locksByProfileId.computeIfAbsent(id, ignored -> new ReentrantLock());
        lock.lock();
        try {
            AuthProfile profile = accessRepository.authProfile(id).orElse(null);
            if (profile == null || isManual(profile) || !accessRepository.archivedReason(profile).isEmpty()) {
                return forceAuth(id, environmentId, env, renderMode);
            }
            AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
            if (provider == null || !provider.enabled() || !provider.keepAlive().enabled()) {
                return forceAuth(id, environmentId, env, renderMode);
            }
            RenderMode mode = Objects.requireNonNullElse(renderMode, RenderMode.STRICT);
            Map<String, String> variables = environmentVariables(environmentId, env);
            KeepAliveBackoff backoff = currentBackoff(profile, provider);
            if (backoff != null && clock.millis() < backoff.nextAttemptAt()) {
                return deferred(profile, backoff, "Authentication maintenance is backing off", List.of());
            }
            if (!hasAcquiredState(profile.state())) {
                return authenticateForMaintenance(profile, provider, variables, mode);
            }
            return maintainKeepAlive(profile, provider, variables, mode);
        } finally {
            lock.unlock();
        }
    }

    /** Returns an actor epoch that advances before every login/refresh attempt, including failed attempts. */
    public long authenticationEpoch(String profileId) {
        var epoch = authenticationEpochs.get(profileId);
        return epoch == null ? 0 : epoch.get();
    }

    /** Why this actor's {@link #authenticationEpoch epoch} last advanced (which login/refresh, from which trace). */
    public Optional<dev.nquangit.corestra.session.AuthChangeCause> lastAuthentication(String profileId) {
        return Optional.ofNullable(profileId == null ? null : lastAuthentications.get(profileId));
    }

    /** Reads an existing actor under its auth lock, without running login/refresh or waiting indefinitely. */
    public <T> T inspectExistingProfile(String profileId, Function<AuthProfile, T> reader) {
        ReentrantLock lock = locksByProfileId.computeIfAbsent(profileId, ignored -> new ReentrantLock());
        boolean acquired = false;
        try {
            acquired = lock.tryLock(5, TimeUnit.SECONDS);
            if (!acquired) throw new SessionBindingException("Actor maintenance did not finish within five seconds");
            return reader.apply(accessRepository.authProfile(profileId).orElse(null));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SessionBindingException("Session validation interrupted");
        } finally { if (acquired) lock.unlock(); }
    }

    /** Reports whether another execution is updating this actor's authentication state. */
    public boolean isAuthenticationInProgress(String profileId) {
        ReentrantLock lock = locksByProfileId.get(profileId);
        return lock != null && lock.isLocked();
    }

    private AuthEnsureResult maintainKeepAlive(AuthProfile profile, AuthProvider provider,
                                               Map<String, String> env, RenderMode mode) {
        KeepAliveBackoff backoff = currentBackoff(profile, provider);
        if (backoff != null && clock.millis() < backoff.nextAttemptAt()) {
            return deferred(profile, backoff, "Keep-alive is backing off", List.of());
        }
        AuthFlowRunResult run;
        long started = System.nanoTime();
        try {
            run = authFlowRunner.runAuthFlow(provider.keepAlive().flowId(), profile, provider,
                    env, AuthFlowPurpose.KEEP_ALIVE, mode);
        } catch (InteractionAbortedException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            logAttempt(CorestraLog.Level.ERROR, profile, provider, AuthFlowPurpose.KEEP_ALIVE, started,
                    "failed", CorestraLog.describe(exception));
            return deferred(profile, recordBackoff(profile, provider),
                    "Keep-alive execution failed: " + exception.getMessage(), List.of());
        }
        if (InteractionAbortedException.isAborted(run.reason())) {
            throw new InteractionAbortedException("Keep-alive interaction aborted");
        }
        AuthKeepAliveEvaluator.Result evaluation = keepAliveEvaluator.evaluate(provider.keepAlive(), run);
        boolean alive = evaluation.outcome() == AuthKeepAliveEvaluator.Outcome.ALIVE;
        logAttempt(alive ? CorestraLog.Level.INFO : CorestraLog.Level.WARN, profile, provider, AuthFlowPurpose.KEEP_ALIVE,
                started, alive ? "succeeded" : evaluation.outcome() == AuthKeepAliveEvaluator.Outcome.EXPIRED
                        ? "found the session expired" : "failed", evaluation.reason());
        if (evaluation.outcome() == AuthKeepAliveEvaluator.Outcome.ALIVE) {
            AuthProfile updated = updateAuthState(profile, provider, run);
            accessRepository.saveAuthProfile(updated);
            keepAliveBackoffs.remove(profile.id());
            return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.KEPT_ALIVE,
                    evaluation.reason(), updated, evaluation.warnings());
        }
        if (evaluation.outcome() == AuthKeepAliveEvaluator.Outcome.EXPIRED) {
            if (!canLogIn(provider)) { // no policy can bring another one
                recordBackoff(profile, provider, true);
                return AuthEnsureResult.failed(profile.id(), "Session expired: " + evaluation.reason() + "; " + TAKE_AGAIN,
                        Optional.of(profile), evaluation.warnings());
            }
            return authenticateForMaintenance(profile, provider, env, mode);
        }
        return deferred(profile, recordBackoff(profile, provider), evaluation.reason(), evaluation.warnings());
    }

    private AuthEnsureResult authenticateForMaintenance(AuthProfile profile, AuthProvider provider,
                                                         Map<String, String> env, RenderMode mode) {
        AuthEnsureResult result;
        try {
            result = ensureWithProvider(profile, provider, env, mode);
        } catch (InteractionAbortedException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            result = AuthEnsureResult.failed(profile.id(), "Authentication failed: " + exception.getMessage(),
                    Optional.of(profile), List.of());
        }
        if (result.failed()) recordBackoff(profile, provider, true);
        else keepAliveBackoffs.remove(profile.id());
        return result;
    }

    private static boolean hasAcquiredState(AuthState state) {
        return state.lastUpdatedAtEpochMillis() > 0 || !state.variables().isEmpty()
                || !state.headers().isEmpty() || !state.cookies().isEmpty();
    }

    private KeepAliveBackoff currentBackoff(AuthProfile profile, AuthProvider provider) {
        KeepAliveBackoff backoff = keepAliveBackoffs.get(profile.id());
        if (backoff != null && (!backoff.flowId().equals(provider.keepAlive().flowId())
                || !backoff.state().equals(profile.state()))) {
            keepAliveBackoffs.remove(profile.id(), backoff);
            return null;
        }
        return backoff;
    }

    private KeepAliveBackoff recordBackoff(AuthProfile profile, AuthProvider provider) {
        return recordBackoff(profile, provider, false);
    }

    private KeepAliveBackoff recordBackoff(AuthProfile profile, AuthProvider provider, boolean authenticationFailed) {
        KeepAliveBackoff previous = currentBackoff(profile, provider);
        int failures = previous == null ? 1 : Math.min(5, previous.failures() + 1);
        long delay = Math.min(300_000L, 30_000L << (failures - 1));
        KeepAliveBackoff next = new KeepAliveBackoff(provider.keepAlive().flowId(), profile.state(),
                failures, clock.millis() + delay, authenticationFailed);
        keepAliveBackoffs.put(profile.id(), next);
        return next;
    }

    private AuthEnsureResult deferred(AuthProfile profile, KeepAliveBackoff backoff,
                                       String reason, List<String> warnings) {
        long seconds = Math.max(0, (backoff.nextAttemptAt() - clock.millis() + 999) / 1_000);
        if (backoff.authenticationFailed() || !hasAcquiredState(profile.state())) {
            return AuthEnsureResult.failed(profile.id(), reason + "; retry in " + seconds
                    + "s. Authentication has not been established." + accessRepository.authProvider(profile.providerId())
                    .filter(provider -> !canLogIn(provider)).map(provider -> " To replace the session, " + TAKE_AGAIN).orElse(""), Optional.of(profile), warnings);
        }
        return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.DEFERRED,
                reason + "; retry in " + seconds + "s. Existing auth state is unchanged.", profile, warnings);
    }

    private record KeepAliveBackoff(String flowId, AuthState state, int failures,
                                    long nextAttemptAt, boolean authenticationFailed) { }

    /** Returns the current maintenance backoff deadline, or zero, without waiting for auth I/O. */
    public long maintenanceRetryAtEpochMillis(String authProfileId) {
        AuthProfile profile = accessRepository.authProfile(authProfileId).orElse(null);
        if (profile == null) return 0L;
        AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
        if (provider == null || !provider.keepAlive().enabled()) return 0L;
        KeepAliveBackoff backoff = keepAliveBackoffs.get(profile.id());
        return backoff == null || !backoff.flowId().equals(provider.keepAlive().flowId())
                || !backoff.state().equals(profile.state()) ? 0L : backoff.nextAttemptAt();
    }

    /**
     * Runs the configured provider policy even when the current state is still fresh.
     * Used by explicit auth actions and legacy scheduler maintenance without keep-alive.
     *
     * @param authProfileId auth profile id
     * @param environmentId environment id
     * @param env environment variables
     * @param renderMode render mode for auth flow variables
     * @return ensure result
     */
    public AuthEnsureResult forceAuth(
            String authProfileId,
            String environmentId,
            Map<String, String> env,
            RenderMode renderMode) {
        return withProvider(authProfileId, (profile, provider) -> ensureWithProvider(profile, provider,
                environmentVariables(environmentId, env), Objects.requireNonNullElse(renderMode, RenderMode.STRICT)));
    }

    /**
     * Runs exactly one of the provider's flows on demand, with no fallback: a failed refresh never logs in, a failed
     * validation or keep-alive changes nothing. Fresh state does not skip the run.
     *
     * @param authProfileId auth profile id
     * @param purpose the flow to run
     * @return run result; failed with the reason when the flow cannot run ({@link #runProblem})
     */
    public AuthEnsureResult run(String authProfileId, AuthFlowPurpose purpose) {
        Objects.requireNonNull(purpose, "purpose");
        return withProvider(authProfileId, (profile, provider) -> {
            Optional<String> problem = runProblem(profile, provider, purpose);
            if (problem.isPresent()) {
                return AuthEnsureResult.failed(profile.id(), problem.get(), Optional.of(profile), List.of());
            }
            Map<String, String> env = Map.of();
            return switch (purpose) {
                case LOGIN -> login(profile, provider, env, RenderMode.STRICT, List.of());
                case REFRESH -> refreshOnly(profile, provider, env, RenderMode.STRICT, List.of());
                case VALIDATE -> validateOnly(profile, provider, env);
                case KEEP_ALIVE -> keepAliveOnly(profile, provider, env);
            };
        });
    }

    /**
     * Replaces an actor's auth state with a hand-edited one, under the actor lock so it never interleaves with a login.
     *
     * @param authProfileId auth profile id
     * @param expectedUpdatedAt the state's {@code lastUpdatedAtEpochMillis} the edit was based on
     * @param next the new state; its expiry is replaced when it belonged to the old values ({@link #editedExpiry})
     * @return the problem when nothing was saved (actor missing, or its state changed since it was read)
     */
    public Optional<String> replaceState(String authProfileId, long expectedUpdatedAt, AuthState next) {
        Objects.requireNonNull(next, "next");
        String id = normalizeRequiredText(authProfileId, "authProfileId");
        ReentrantLock lock = locksByProfileId.computeIfAbsent(id, ignored -> new ReentrantLock());
        lock.lock();
        try {
            AuthProfile profile = accessRepository.authProfile(id).orElse(null);
            if (profile == null) return Optional.of("Auth profile not found (deleted)");
            if (profile.state().lastUpdatedAtEpochMillis() != expectedUpdatedAt) {
                return Optional.of("The state changed while you were editing it (login, refresh or live extract). Reloaded; edit again.");
            }
            long expiresAt = next.expiresAtEpochMillis() != profile.state().expiresAtEpochMillis() ? next.expiresAtEpochMillis() // set by hand
                    : editedExpiry(profile.state(), next, accessRepository.authProvider(profile.providerId()).orElse(null), clock.millis());
            AuthState stored = new AuthState(next.variables(), next.headers(), next.cookies(), expiresAt, next.lastUpdatedAtEpochMillis());
            accessRepository.saveAuthProfile(new AuthProfile(profile.id(), profile.name(), profile.role(),
                    profile.providerId(), profile.credentials(), stored, profile.enabled(), profile.totpReuse(), profile.archived()));
            warnEndedJwt(profile.name(), stored, accessRepository.authProvider(profile.providerId()).orElse(null), clock.millis());
            return Optional.empty();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Changes an actor's auth state under the actor lock, so it never interleaves with a login or another write (live
     * extraction, expire, clear). Nothing is written when {@code change} returns an equal state.
     *
     * @return the actor after the change, or empty when it does not exist
     */
    public Optional<AuthProfile> updateState(String authProfileId, java.util.function.UnaryOperator<AuthState> change) {
        Objects.requireNonNull(change, "change");
        String id = normalizeRequiredText(authProfileId, "authProfileId");
        ReentrantLock lock = locksByProfileId.computeIfAbsent(id, ignored -> new ReentrantLock());
        lock.lock();
        try {
            AuthProfile profile = accessRepository.authProfile(id).orElse(null);
            if (profile == null) return Optional.empty();
            AuthState next = change.apply(profile.state());
            if (next == null || next.equals(profile.state())) return Optional.of(profile);
            AuthProfile updated = new AuthProfile(profile.id(), profile.name(), profile.role(), profile.providerId(),
                    profile.credentials(), next, profile.enabled(), profile.totpReuse(), profile.archived());
            accessRepository.saveAuthProfile(updated);
            return Optional.of(updated);
        } finally {
            lock.unlock();
        }
    }

    /** What to do when no flow can bring a new session. */
    private static final String TAKE_AGAIN = "log in with the browser, then right-click a request it sent > Corestra > Take session for";

    /**
     * Whether nothing ever authenticates this provider's users: no login or refresh flow, and no other flow its policy
     * would run on an expired session. Their session is brought by hand, so the provider's TTL (when to log in again)
     * says nothing.
     */
    public static boolean neverLogsIn(AuthProvider provider) {
        return !canLogIn(provider) && !renews(provider);
    }

    /** Whether a flow of {@code provider} can bring a new session at all: by policy, on a lost session, or run by hand. */
    public static boolean canLogIn(AuthProvider provider) {
        return !(provider.loginFlowId() + provider.refreshFlowId()).isBlank();
    }

    /** Whether a flow of {@code provider} renews or checks the session by itself once it expired. */
    public static boolean renews(AuthProvider provider) {
        return provider.keepAlive().enabled() || switch (provider.fallbackPolicy()) {
            case MANUAL_ONLY -> false;
            case LOGIN_ONLY -> !provider.loginFlowId().isBlank();
            case REFRESH_THEN_LOGIN -> !(provider.loginFlowId() + provider.refreshFlowId()).isBlank();
            case VALIDATE_THEN_REFRESH_THEN_LOGIN ->
                    !(provider.loginFlowId() + provider.refreshFlowId() + provider.validateFlowId()).isBlank();
        };
    }

    private static boolean holdsValues(AuthState state) {
        return !state.variables().isEmpty() || !state.headers().isEmpty() || !state.cookies().isEmpty();
    }

    /**
     * Why the stored session of a user nothing can log in must be brought again: a JWT it sends is past its {@code exp}.
     * Any other passed expiry (the TTL of an earlier login or validation) proves nothing, so it is empty then.
     */
    public Optional<String> takeAgainProblem(String authProfileId) {
        AuthProfile profile = accessRepository.authProfile(authProfileId).orElse(null);
        if (profile == null || !pastExpiryByHand(profile)) return Optional.empty();
        AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
        OptionalLong ended = jwtEnd(profile.state(), provider);
        if (ended.isEmpty() || ended.getAsLong() > clock.millis()) return Optional.empty();
        return Optional.of("the session of '" + profile.name() + "' expired at " + time(ended.getAsLong())
                + " and " + (isManual(profile) ? "a manual Auth Profile" : "Auth Provider '" + provider.name() + "'")
                + " cannot log in: " + TAKE_AGAIN + ". If the target still accepts it: Session Handler > State > Expiry > Never");
    }

    /** Whether {@code profile}'s session is sent although its stored expiry passed: nothing logs it in and no JWT in it ended. */
    public boolean sentPastExpiry(AuthProfile profile) {
        return pastExpiryByHand(profile) && takeAgainProblem(profile.id()).isEmpty();
    }

    /** Whether {@code profile}'s stored session is used until it is replaced, as no flow renews it by itself. */
    public boolean usedUntilReplaced(AuthProfile profile) {
        AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
        return holdsValues(profile.state()) && (isManual(profile) || provider != null && !renews(provider))
                && takeAgainProblem(profile.id()).isEmpty();
    }

    /** Whether the provider's policy has no flow to run for {@code authProfileId}, so forcing it changes nothing. */
    public boolean policyRunsNothing(String authProfileId) {
        AuthProfile profile = accessRepository.authProfile(authProfileId).orElse(null);
        AuthProvider provider = profile == null ? null : accessRepository.authProvider(profile.providerId()).orElse(null);
        return profile != null && (isManual(profile) || provider != null && (provider.fallbackPolicy() == AuthFallbackPolicy.MANUAL_ONLY
                || !renews(provider) && holdsValues(profile.state())));
    }

    private boolean pastExpiryByHand(AuthProfile profile) {
        long expiresAt = profile.state().expiresAtEpochMillis();
        if (profile.anonymous() || !holdsValues(profile.state()) || expiresAt <= 0L || expiresAt > clock.millis()) return false;
        return isManual(profile) || accessRepository.authProvider(profile.providerId())
                .filter(provider -> provider.enabled() && neverLogsIn(provider)).isPresent();
    }

    /** Says once per stored expiry that it passed and the session is sent anyway. Silent while a JWT in it is still valid. */
    public void warnPastExpiry(AuthProfile profile) {
        if (!sentPastExpiry(profile)) return;
        long expiresAt = profile.state().expiresAtEpochMillis();
        if (jwtEnd(profile.state(), accessRepository.authProvider(profile.providerId()).orElse(null)).isPresent()
                || Long.valueOf(expiresAt).equals(warnedPastExpiry.put(profile.id(), expiresAt))) return;
        CorestraLog.warn(CorestraLog.Area.AUTH, profile.name(), "The stored expiry of '" + profile.name() + "' passed at " + time(expiresAt)
                + ", but no flow logs this user in, so the session is still sent. If the target refuses it: " + TAKE_AGAIN
                + ". If it still works: Session Handler > State > Expiry > Never", "");
    }

    private final ConcurrentHashMap<String, Long> warnedPastExpiry = new ConcurrentHashMap<>();

    /** The earliest {@code exp} of a JWT among the values {@code state} sends. */
    private static OptionalLong jwtEnd(AuthState state, AuthProvider provider) {
        return sentValues(state, provider).stream().map(JwtExpiry::expiresAt).flatMapToLong(OptionalLong::stream).min();
    }

    private static String time(long epochMillis) {
        return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault())
                .format(java.time.Instant.ofEpochMilli(epochMillis));
    }

    /** What to do when the target refuses the session of a user nothing can log in; empty when a flow can. */
    public Optional<String> takeAgainHint(String authProfileId) {
        return accessRepository.authProfile(authProfileId).filter(profile -> !isManual(profile))
                .flatMap(profile -> accessRepository.authProvider(profile.providerId())).filter(provider -> !canLogIn(provider))
                .map(provider -> "Auth Provider '" + provider.name() + "' cannot log in: " + TAKE_AGAIN);
    }

    private static List<String> withTakeAgain(AuthProvider provider, List<String> messages) {
        if (!provider.loginFlowId().isBlank()) return messages;
        List<String> all = new ArrayList<>(messages);
        all.add(TAKE_AGAIN);
        return all;
    }

    /**
     * Stores a session the user logged in elsewhere (read from one of its requests) as this actor's current one, under
     * the actor lock. It counts as a login: the {@link #authenticationEpoch epoch} advances, keep-alive backoff ends.
     *
     * @param taken the values read; its expiry and update time are not used
     * @param source where they were read, for "why did authentication change"
     * @return the actor after the change, or empty when it does not exist
     */
    public Optional<AuthProfile> takeSession(String authProfileId, AuthState taken, String source) {
        String id = normalizeRequiredText(authProfileId, "authProfileId");
        ReentrantLock lock = locksByProfileId.computeIfAbsent(id, ignored -> new ReentrantLock());
        lock.lock();
        try {
            AuthProfile profile = accessRepository.authProfile(id).orElse(null);
            if (profile == null) return Optional.empty();
            AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
            authenticationEpochs.computeIfAbsent(id, ignored -> new AtomicLong()).incrementAndGet();
            lastAuthentications.put(id, new dev.nquangit.corestra.session.AuthChangeCause(
                    "session taken from " + source, LogTrace.current(), clock.millis()));
            keepAliveBackoffs.remove(id);
            return updateState(id, old -> afterTaking(old, taken, provider));
        } finally {
            lock.unlock();
        }
    }

    /**
     * {@code old} once {@code taken} replaced its values. Like a login, values live extraction read in the old session
     * are dropped and anything else the request did not carry is kept. {@code provider} is null for a manual profile.
     */
    public AuthState afterTaking(AuthState old, AuthState taken, AuthProvider provider) {
        LinkedHashMap<String, String> variables = new LinkedHashMap<>(old.variables());
        if (provider != null) { // where nothing logs in, only a token of the old session goes: nothing would bring the rest back
            variables.keySet().removeIf(key -> provider.liveExtractKeys().contains(key) && (!neverLogsIn(provider) || csrfToken(provider, key)));
        }
        variables.putAll(taken.variables());
        LinkedHashMap<String, String> headers = new LinkedHashMap<>(old.headers());
        headers.putAll(taken.headers());
        LinkedHashMap<String, String> cookies = new LinkedHashMap<>(old.cookies());
        cookies.putAll(taken.cookies());
        long expiresAt = takenExpiry(taken, provider);
        // the user was told this JWT has ended and stores it anyway (a clock may be wrong): 0 = send it
        return new AuthState(variables, headers, cookies, expiresAt <= clock.millis() ? 0L : expiresAt, clock.millis());
    }

    /** The provider's TTL when a flow renews the session afterwards, never past a JWT's {@code exp}; 0 = not known. */
    public long takenExpiry(AuthState taken, AuthProvider provider) {
        boolean renewed = provider != null && renews(provider);
        long expiresAt = renewed ? resolvedExpiresAt(Map.of(), provider.stateTtlSeconds()) : 0L;
        if (renewed && expiresAt == 0L) return 0L; // TTL 0 = log in every time
        return jwtExpiry(expiresAt, taken, provider, clock.millis());
    }

    /**
     * The expiry to store with a hand-edited state whose expiry the user did not set: when the values changed and no flow
     * renews the session, it is read from the new ones (JWT {@code exp}, else 0 = not known), as the old one belonged to
     * the old values. Kept while the JWTs sent are the same. A JWT pasted although it has ended is sent, as in {@link #afterTaking}.
     *
     * @param provider null for a manual profile
     */
    public static long editedExpiry(AuthState before, AuthState edited, AuthProvider provider, long now) {
        boolean sameValues = before.variables().equals(edited.variables()) && before.headers().equals(edited.headers())
                && before.cookies().equals(edited.cookies());
        if (sameValues || provider != null && renews(provider)) return edited.expiresAtEpochMillis();
        List<String> jwts = sentJwts(edited, provider);
        if (!jwts.isEmpty() && jwts.equals(sentJwts(before, provider))) return before.expiresAtEpochMillis();
        long expiresAt = jwtExpiry(0L, edited, provider, now);
        return expiresAt <= now ? 0L : expiresAt;
    }

    /** What to tell a user who just stored {@code state} by hand: it holds a JWT that has ended and is sent anyway. Empty otherwise. */
    public static Optional<String> endedJwtNote(AuthState state, AuthProvider provider, long now) {
        long expiresAt = state.expiresAtEpochMillis(); // past = requests stop; ahead = another JWT (a refresh token) still lives
        if (expiresAt > 0L && expiresAt <= now || provider != null && renews(provider)) return Optional.empty();
        OptionalLong end = jwtEnd(state, provider);
        return end.isEmpty() || end.getAsLong() > now ? Optional.empty()
                : Optional.of("a JWT in it ended at " + time(end.getAsLong()) + "; it is sent anyway");
    }

    /** Leaves {@link #endedJwtNote} in the Log: a 401 it causes would otherwise read as a correct denial. */
    public static void warnEndedJwt(String name, AuthState state, AuthProvider provider, long now) {
        endedJwtNote(state, provider, now).ifPresent(note -> CorestraLog.warn(CorestraLog.Area.AUTH, name,
                "Session of '" + name + "' saved: " + note, ""));
    }

    private static List<String> sentJwts(AuthState state, AuthProvider provider) {
        return sentValues(state, provider).stream().filter(value -> JwtExpiry.expiresAt(value).isPresent()).sorted().toList();
    }

    private static long jwtExpiry(long expiresAt, AuthState state, AuthProvider provider, long now) {
        if (!JwtExpiry.enabled()) return expiresAt;
        OptionalLong refresh = JwtExpiry.refreshAt(sentValues(state, provider), now);
        // Ended or about to: no time to plan a login, but still the session's end where nothing renews it.
        return expiresAt == 0L && refresh.isEmpty() ? jwtEnd(state, provider).orElse(0L) : JwtExpiry.combine(expiresAt, refresh);
    }

    /** The stored values requests carry: every header and cookie, and the variables an enabled rule uses. */
    private static List<String> sentValues(AuthState state, AuthProvider provider) {
        List<String> values = new ArrayList<>(state.headers().values());
        values.addAll(state.cookies().values());
        if (provider != null) values.addAll(JwtExpiry.referencedValues(state.variables(), enabledTemplates(provider)));
        return values;
    }

    /** Whether auth variable {@code key} is an anti-CSRF token, by its name or where a rule sends it: every page brings one, so a request may lack it. */
    public static boolean csrfToken(AuthProvider provider, String key) {
        return csrfLike(key) || provider.injectionRules().stream().anyMatch(rule -> rule.enabled() && csrfLike(rule.target())
                && !JwtExpiry.referencedValues(Map.of(key, ""), List.of(rule.valueTemplate())).isEmpty());
    }

    private static boolean csrfLike(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("csrf") || lower.contains("xsrf");
    }

    private static List<String> enabledTemplates(AuthProvider provider) {
        return provider.injectionRules().stream().filter(rule -> rule.enabled()).map(rule -> rule.valueTemplate()).toList();
    }

    /** Why {@link #run} cannot run {@code purpose} for this actor now, or empty when it can. */
    public Optional<String> runProblem(String authProfileId, AuthFlowPurpose purpose) {
        AuthProfile profile = accessRepository.authProfile(authProfileId).orElse(null);
        if (profile == null) return Optional.of("Auth profile not found (deleted)");
        String archived = accessRepository.archivedReason(profile);
        if (!archived.isEmpty()) return Optional.of(archived);
        if (isManual(profile)) return Optional.of("Manual Auth Profile: it has no auth flows");
        AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
        if (provider == null) return Optional.of("Auth provider not found (deleted)");
        if (!provider.enabled()) return Optional.of("Auth provider is disabled: " + provider.name());
        return runProblem(profile, provider, purpose);
    }

    private static Optional<String> runProblem(AuthProfile profile, AuthProvider provider, AuthFlowPurpose purpose) {
        String flowId = switch (purpose) {
            case LOGIN -> provider.loginFlowId();
            case REFRESH -> provider.refreshFlowId();
            case VALIDATE -> provider.validateFlowId();
            case KEEP_ALIVE -> provider.keepAlive().enabled() ? provider.keepAlive().flowId() : "";
        };
        if (flowId.isBlank()) {
            return Optional.of(purpose == AuthFlowPurpose.KEEP_ALIVE
                    ? "Keep-alive is not enabled on Auth Provider '" + provider.name() + "'"
                    : "Auth Provider '" + provider.name() + "' has no " + purpose.name().toLowerCase(java.util.Locale.ROOT) + " flow");
        }
        if (purpose != AuthFlowPurpose.LOGIN && !hasAcquiredState(profile.state())) {
            return Optional.of("No auth state yet: log in first");
        }
        return Optional.empty();
    }

    /** Looks up the actor and its enabled provider under the actor lock, then runs {@code work}. */
    private AuthEnsureResult withProvider(String authProfileId,
                                          java.util.function.BiFunction<AuthProfile, AuthProvider, AuthEnsureResult> work) {
        String normalizedId = normalizeRequiredText(authProfileId, "authProfileId");
        ReentrantLock lock = locksByProfileId.computeIfAbsent(normalizedId, ignored -> new ReentrantLock());
        lock.lock();
        try {
            AuthProfile profile = accessRepository.authProfile(normalizedId).orElse(null);
            if (profile == null) {
                return AuthEnsureResult.failed(normalizedId, "Auth profile not found (deleted)",
                        Optional.empty(), List.of());
            }
            String archived = accessRepository.archivedReason(profile);
            if (!archived.isEmpty()) return AuthEnsureResult.failed(normalizedId, archived, Optional.of(profile), List.of());
            if (isManual(profile)) {
                return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.MANUAL,
                        "Manual auth profile", profile, List.of());
            }
            AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
            if (provider == null) {
                return AuthEnsureResult.failed(normalizedId,
                        "Auth provider not found (deleted)", Optional.of(profile), List.of());
            }
            if (!provider.enabled()) {
                return AuthEnsureResult.failed(normalizedId,
                        "Auth provider is disabled: " + provider.name(), Optional.of(profile), List.of());
            }
            return work.apply(profile, provider);
        } finally {
            lock.unlock();
        }
    }

    private AuthEnsureResult validateOnly(AuthProfile profile, AuthProvider provider, Map<String, String> env) {
        FlowAttempt validate = attempt(provider.validateFlowId(), profile, provider, env, AuthFlowPurpose.VALIDATE,
                RenderMode.STRICT);
        if (!validate.success()) {
            return AuthEnsureResult.failed(profile.id(), String.join("; ", validate.allMessages()),
                    Optional.of(profile), validate.warnings());
        }
        AuthProfile updated = updateAuthState(profile, provider, validate.runResult());
        accessRepository.saveAuthProfile(updated);
        return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.VALID, validate.reason(), updated,
                validate.warnings());
    }

    /** One keep-alive flow, ignoring the scheduler backoff (the user asked for it now). Never logs in. */
    private AuthEnsureResult keepAliveOnly(AuthProfile profile, AuthProvider provider, Map<String, String> env) {
        long started = System.nanoTime();
        AuthFlowRunResult run;
        try {
            run = authFlowRunner.runAuthFlow(provider.keepAlive().flowId(), profile, provider,
                    env, AuthFlowPurpose.KEEP_ALIVE, RenderMode.STRICT);
        } catch (RuntimeException failure) {
            if (!(failure instanceof InteractionAbortedException)) {
                logAttempt(CorestraLog.Level.ERROR, profile, provider, AuthFlowPurpose.KEEP_ALIVE, started, "failed",
                        CorestraLog.describe(failure));
            }
            throw failure;
        }
        if (InteractionAbortedException.isAborted(run.reason())) {
            throw new InteractionAbortedException("Keep-alive interaction aborted");
        }
        AuthKeepAliveEvaluator.Result evaluation = keepAliveEvaluator.evaluate(provider.keepAlive(), run);
        AuthKeepAliveEvaluator.Outcome outcome = evaluation.outcome();
        boolean alive = outcome == AuthKeepAliveEvaluator.Outcome.ALIVE;
        logAttempt(alive ? CorestraLog.Level.INFO : CorestraLog.Level.WARN, profile, provider, AuthFlowPurpose.KEEP_ALIVE,
                started, alive ? "succeeded" : outcome == AuthKeepAliveEvaluator.Outcome.EXPIRED
                        ? "found the session expired" : "failed", evaluation.reason());
        if (!alive) {
            return AuthEnsureResult.failed(profile.id(), outcome == AuthKeepAliveEvaluator.Outcome.EXPIRED
                    ? "Session expired: " + evaluation.reason() : evaluation.reason(),
                    Optional.of(profile), evaluation.warnings());
        }
        AuthProfile updated = updateAuthState(profile, provider, run);
        accessRepository.saveAuthProfile(updated);
        keepAliveBackoffs.remove(profile.id());
        return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.KEPT_ALIVE, evaluation.reason(), updated,
                evaluation.warnings());
    }

    /**
     * Forces the auth action requested by a target retry policy.
     *
     * <p>Unlike {@link #ensureAuth(String, String, Map, RenderMode)}, this method intentionally does not skip
     * execution when the current state appears fresh because the target response already indicated auth failure.</p>
     *
     * @param authProfileId auth profile id
     * @param environmentId environment id
     * @param env environment variables
     * @param renderMode render mode for auth flow variable rendering
     * @param retryPolicy target retry policy to execute
     * @return retry auth result
     */
    public AuthEnsureResult retryAuth(
            String authProfileId,
            String environmentId,
            Map<String, String> env,
            RenderMode renderMode,
            AuthRetryPolicy retryPolicy) {
        String normalizedId = normalizeRequiredText(authProfileId, "authProfileId");
        AuthRetryPolicy policy = Objects.requireNonNullElse(retryPolicy, AuthRetryPolicy.NO_RETRY);
        AuthProfile initialProfile = accessRepository.authProfile(normalizedId).orElse(null);
        if (initialProfile == null) {
            return AuthEnsureResult.failed(normalizedId, "Auth profile not found (deleted)",
                    Optional.empty(), List.of());
        }
        String archived = accessRepository.archivedReason(initialProfile);
        if (!archived.isEmpty()) return AuthEnsureResult.failed(normalizedId, archived, Optional.of(initialProfile), List.of());
        if (policy == AuthRetryPolicy.NO_RETRY) {
            return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.SKIPPED,
                    "Target auth retry is disabled", initialProfile, List.of());
        }
        if (isManual(initialProfile)) {
            return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.SKIPPED,
                    "Manual auth profile is not retried automatically", initialProfile, List.of());
        }

        ReentrantLock lock = locksByProfileId.computeIfAbsent(normalizedId, ignored -> new ReentrantLock());
        lock.lock();
        try {
            AuthProfile profile = accessRepository.authProfile(normalizedId).orElse(null);
            if (profile == null) {
                return AuthEnsureResult.failed(normalizedId, "Auth profile not found (deleted)",
                        Optional.empty(), List.of());
            }
            if (isManual(profile)) {
                return AuthEnsureResult.success(normalizedId, AuthEnsureStatus.SKIPPED,
                        "Manual auth profile is not retried automatically", profile, List.of());
            }
            AuthProvider provider = accessRepository.authProvider(profile.providerId()).orElse(null);
            if (provider == null) {
                return AuthEnsureResult.failed(normalizedId,
                        "Auth provider not found (deleted)",
                        Optional.of(profile),
                        List.of());
            }
            if (!provider.enabled()) {
                return AuthEnsureResult.failed(normalizedId,
                        "Auth provider is disabled: " + provider.name(),
                        Optional.of(profile),
                        List.of());
            }

            Map<String, String> retryEnv = environmentVariables(environmentId, env);
            RenderMode mode = Objects.requireNonNullElse(renderMode, RenderMode.STRICT);
            return switch (policy) {
                case NO_RETRY -> AuthEnsureResult.success(profile.id(), AuthEnsureStatus.SKIPPED,
                        "Target auth retry is disabled", profile, List.of());
                case REFRESH_AND_RETRY_ONCE -> refreshOnly(profile, provider, retryEnv, mode, List.of());
                case LOGIN_AND_RETRY_ONCE -> login(profile, provider, retryEnv, mode, List.of());
                case REFRESH_THEN_LOGIN_AND_RETRY_ONCE -> refreshThenLogin(profile, provider, retryEnv, mode, List.of());
            };
        } finally {
            lock.unlock();
        }
    }

    private AuthEnsureResult ensureWithProvider(
            AuthProfile profile,
            AuthProvider provider,
            Map<String, String> env,
            RenderMode renderMode) {
        AuthFallbackPolicy policy = provider.fallbackPolicy();
        if (policy != AuthFallbackPolicy.MANUAL_ONLY && !renews(provider) && holdsValues(profile.state())) {
            return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.SKIPPED, "Auth Provider '" + provider.name()
                    + "' has no flow its policy can run, the stored session is kept. To replace it, " + TAKE_AGAIN, profile, List.of());
        }
        return switch (policy) {
            case MANUAL_ONLY -> AuthEnsureResult.success(profile.id(), AuthEnsureStatus.MANUAL,
                    "Auth provider is configured for manual-only state", profile, List.of());
            case LOGIN_ONLY -> login(profile, provider, env, renderMode, List.of());
            case REFRESH_THEN_LOGIN -> refreshThenLogin(profile, provider, env, renderMode, List.of());
            case VALIDATE_THEN_REFRESH_THEN_LOGIN -> validateThenRefreshThenLogin(profile, provider, env, renderMode);
        };
    }

    private AuthEnsureResult validateThenRefreshThenLogin(
            AuthProfile profile,
            AuthProvider provider,
            Map<String, String> env,
            RenderMode renderMode) {
        FlowAttempt validate = attempt(provider.validateFlowId(), profile, provider, env, AuthFlowPurpose.VALIDATE, renderMode);
        if (validate.success()) {
            AuthProfile updated = updateAuthState(profile, provider, validate.runResult());
            accessRepository.saveAuthProfile(updated);
            return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.VALID,
                    validate.reason(), updated, validate.warnings());
        }
        return refreshThenLogin(profile, provider, env, renderMode, validate.allMessages());
    }

    private AuthEnsureResult refreshThenLogin(
            AuthProfile profile,
            AuthProvider provider,
            Map<String, String> env,
            RenderMode renderMode,
            List<String> priorMessages) {
        FlowAttempt refresh = attempt(provider.refreshFlowId(), profile, provider, env, AuthFlowPurpose.REFRESH, renderMode);
        List<String> messages = combined(priorMessages, refresh.allMessages());
        if (refresh.success()) {
            AuthProfile updated = updateAuthState(profile, provider, refresh.runResult());
            accessRepository.saveAuthProfile(updated);
            return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.REFRESHED,
                    refresh.reason(), updated, refresh.warnings());
        }
        return login(profile, provider, env, renderMode, messages);
    }

    private AuthEnsureResult refreshOnly(
            AuthProfile profile,
            AuthProvider provider,
            Map<String, String> env,
            RenderMode renderMode,
            List<String> priorMessages) {
        FlowAttempt refresh = attempt(provider.refreshFlowId(), profile, provider, env, AuthFlowPurpose.REFRESH, renderMode);
        List<String> messages = combined(priorMessages, refresh.allMessages());
        if (refresh.success()) {
            AuthProfile updated = updateAuthState(profile, provider, refresh.runResult());
            accessRepository.saveAuthProfile(updated);
            return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.REFRESHED,
                    refresh.reason(), updated, refresh.warnings());
        }
        return AuthEnsureResult.failed(profile.id(), String.join("; ", withTakeAgain(provider, messages)), Optional.of(profile), combined(priorMessages, refresh.warnings()));
    }

    private AuthEnsureResult login(
            AuthProfile profile,
            AuthProvider provider,
            Map<String, String> env,
            RenderMode renderMode,
            List<String> priorMessages) {
        FlowAttempt login = attempt(provider.loginFlowId(), profile, provider, env, AuthFlowPurpose.LOGIN, renderMode);
        List<String> messages = combined(priorMessages, login.allMessages());
        if (login.success()) {
            AuthProfile updated = updateAuthState(withoutLiveValues(profile, provider), provider, login.runResult());
            accessRepository.saveAuthProfile(updated);
            return AuthEnsureResult.success(profile.id(), AuthEnsureStatus.LOGGED_IN,
                    login.reason(), updated, combined(priorMessages, login.warnings()));
        }
        return AuthEnsureResult.failed(profile.id(), String.join("; ", withTakeAgain(provider, messages)),
                Optional.of(profile), combined(priorMessages, login.warnings()));
    }

    private FlowAttempt attempt(
            String flowId,
            AuthProfile profile,
            AuthProvider provider,
            Map<String, String> env,
            AuthFlowPurpose purpose,
            RenderMode renderMode) {
        if (purpose == AuthFlowPurpose.LOGIN || purpose == AuthFlowPurpose.REFRESH) {
            authenticationEpochs.computeIfAbsent(profile.id(), ignored -> new AtomicLong()).incrementAndGet();
            lastAuthentications.put(profile.id(), new dev.nquangit.corestra.session.AuthChangeCause(
                    purpose + " of '" + profile.name() + "' (" + provider.name() + ")", LogTrace.current(), clock.millis()));
        }
        long started = System.nanoTime();
        AuthFlowRunResult runResult;
        try {
            runResult = authFlowRunner.runAuthFlow(flowId, profile, provider, env, purpose, renderMode);
        } catch (RuntimeException failure) {
            if (!(failure instanceof InteractionAbortedException)) {
                logAttempt(CorestraLog.Level.ERROR, profile, provider, purpose, started, "failed", CorestraLog.describe(failure));
            }
            throw failure;
        }
        if (InteractionAbortedException.isAborted(runResult.reason())) {
            logAttempt(CorestraLog.Level.INFO, profile, provider, purpose, started, "was aborted", "");
            throw new InteractionAbortedException("Authentication interaction was aborted");
        }
        AuthRuleEvaluationResult evaluation = authRuleEvaluator.evaluate(provider, purpose, runResult);
        FlowAttempt attempt = new FlowAttempt(runResult, evaluation);
        logAttempt(attempt.success() ? CorestraLog.Level.INFO : CorestraLog.Level.WARN, profile, provider, purpose, started,
                attempt.success() ? "succeeded" : "failed", attempt.success() ? attempt.reason() : String.join("; ", attempt.allMessages()));
        return attempt;
    }

    /** One Log entry per auth flow attempt; the trace active here says who triggered it. Never throws. */
    private static void logAttempt(CorestraLog.Level level, AuthProfile actor, AuthProvider provider, AuthFlowPurpose purpose,
                                   long startedNanos, String outcome, String reason) {
        if (!CorestraLog.isEnabled(level)) return;
        try {
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            String trigger = LogTrace.current();
            CorestraLog.report(level, CorestraLog.Area.AUTH, actor.name(),
                    purpose + " " + outcome + " for '" + actor.name() + "' (" + provider.name() + ")"
                            + (level == CorestraLog.Level.INFO || reason == null || reason.isBlank() ? "" : ": " + reason),
                    CorestraLog.details("Actor", actor.name(), "Provider", provider.name(), "Purpose", purpose,
                            "Triggered by", trigger.isEmpty() ? "(no trace: direct action)" : trigger,
                            "Duration", millis + " ms", "Reason", reason));
        } catch (RuntimeException ignored) { /* Logging must not change an authentication outcome. */ }
    }

    /** A login starts a new session: what live extraction read in the old one (CSRF tokens) must not follow into it. */
    private static AuthProfile withoutLiveValues(AuthProfile profile, AuthProvider provider) {
        AuthState old = profile.state();
        LinkedHashMap<String, String> variables = new LinkedHashMap<>(old.variables());
        variables.keySet().removeAll(provider.liveExtractKeys());
        return new AuthProfile(profile.id(), profile.name(), profile.role(), profile.providerId(), profile.credentials(),
                new AuthState(variables, old.headers(), old.cookies(), old.expiresAtEpochMillis(), old.lastUpdatedAtEpochMillis()),
                profile.enabled(), profile.totpReuse(), profile.archived());
    }

    private AuthProfile updateAuthState(
            AuthProfile profile,
            AuthProvider provider,
            AuthFlowRunResult runResult) {
        AuthState oldState = profile.state();
        LinkedHashMap<String, String> variables = new LinkedHashMap<>(oldState.variables());
        Map<String, String> extracted = AuthState.normalizeVariables(runResult.extractedVariables());
        variables.putAll(extracted);
        boolean byHand = neverLogsIn(provider); // only a validation gets here: its TTL would end a session nothing renews
        long expiresAt = resolvedExpiresAt(extracted, byHand ? 0L : provider.stateTtlSeconds());
        // TTL 0 means "authenticate every target" here, so a JWT must never turn it into reuse.
        if (JwtExpiry.enabled() && (expiresAt > 0L || byHand)) {
            expiresAt = JwtExpiry.combine(expiresAt, JwtExpiry.refreshAt(
                    JwtExpiry.referencedValues(variables, enabledTemplates(provider)), clock.millis()));
        }
        AuthState updatedState = new AuthState(
                variables,
                oldState.headers(),
                oldState.cookies(),
                expiresAt,
                clock.millis());
        return new AuthProfile(
                profile.id(),
                profile.name(),
                profile.role(),
                profile.providerId(),
                profile.credentials(),
                updatedState,
                profile.enabled(),
                profile.totpReuse(),
                // the user may archive it while its login runs
                accessRepository.authProfile(profile.id()).map(AuthProfile::archived).orElse(profile.archived()));
    }

    private static final long SECONDS_LIMIT = 100_000_000_000L;

    private Optional<Long> parseExpiresAt(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            long parsed = Long.parseLong(value.strip());
            if (parsed < 0L) return Optional.empty();
            // OAuth/JWT expiries are epoch seconds; as milliseconds they land in 1970 and every request re-logs in.
            // Any real millisecond time is above 1e11 (1973), any seconds value below it (year 5138).
            if (parsed < SECONDS_LIMIT && clock.millis() >= SECONDS_LIMIT) parsed = Math.multiplyExact(parsed, 1_000L);
            return Optional.of(parsed);
        } catch (NumberFormatException | ArithmeticException ignored) {
            return Optional.empty();
        }
    }

    private long resolvedExpiresAt(Map<String, String> extracted, long fallbackTtlSeconds) {
        Optional<Long> absolute = parseExpiresAt(extracted.get("expiresAt"));
        if (absolute.isPresent()) return absolute.get();
        String relative = extracted.containsKey("expiresIn")
                ? extracted.get("expiresIn") : extracted.get("expires_in");
        if (relative != null && !relative.isBlank()) {
            try {
                long seconds = Long.parseLong(relative.strip());
                if (seconds >= 0L) return Math.addExact(clock.millis(), Math.multiplyExact(seconds, 1_000L));
            } catch (NumberFormatException | ArithmeticException ignored) {
                // Fall through to the provider TTL.
            }
        }
        try {
            return fallbackTtlSeconds <= 0L ? 0L
                    : Math.addExact(clock.millis(), Math.multiplyExact(fallbackTtlSeconds, 1_000L));
        } catch (ArithmeticException ignored) {
            return Long.MAX_VALUE;
        }
    }

    private boolean stateFresh(AuthState state) {
        return state != null
                && state.expiresAtEpochMillis() > 0L
                && state.expiresAtEpochMillis() > clock.millis();
    }

    private boolean isManual(AuthProfile profile) {
        return profile.manualAuth(); // manual and Anonymous profiles never log in
    }

    private Map<String, String> environmentVariables(String environmentId, Map<String, String> env) {
        LinkedHashMap<String, String> variables = new LinkedHashMap<>();
        if (env != null) {
            env.forEach((key, value) -> {
                if (key != null && !key.isBlank()) {
                    variables.put(key.strip(), Objects.requireNonNullElse(value, ""));
                }
            });
        }
        if (environmentId != null && !environmentId.isBlank()) {
            variables.put("environmentId", environmentId.strip());
        }
        return Map.copyOf(variables);
    }

    private List<String> combined(List<String> first, List<String> second) {
        ArrayList<String> combined = new ArrayList<>();
        if (first != null) {
            first.stream().filter(message -> message != null && !message.isBlank()).forEach(combined::add);
        }
        if (second != null) {
            second.stream().filter(message -> message != null && !message.isBlank()).forEach(combined::add);
        }
        return List.copyOf(combined);
    }

    private static String normalizeRequiredText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.strip();
    }

    private record FlowAttempt(AuthFlowRunResult runResult, AuthRuleEvaluationResult evaluation) {
        private boolean success() {
            return evaluation.success();
        }

        private String reason() {
            return evaluation.reason().isBlank() ? runResult.reason() : evaluation.reason();
        }

        private List<String> warnings() {
            return evaluation.warnings();
        }

        private List<String> allMessages() {
            List<String> messages = new ArrayList<>();
            if (!runResult.reason().isBlank()) {
                messages.add(runResult.reason());
            }
            if (!evaluation.reason().isBlank() && !evaluation.reason().equals(runResult.reason())) {
                messages.add(evaluation.reason());
            }
            messages.addAll(evaluation.warnings());
            return List.copyOf(messages);
        }
    }
}
