package dev.nquangit.corestra.integration;

import java.util.function.Predicate;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.handler.HttpHandler;
import burp.api.montoya.http.handler.HttpRequestToBeSent;
import burp.api.montoya.http.handler.HttpResponseReceived;
import burp.api.montoya.http.handler.RequestToBeSentAction;
import burp.api.montoya.http.handler.ResponseReceivedAction;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.http.handler.RequestAction;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.session.LiveAuthRecovery;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.csrf.CsrfTokens;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.session.RequestTemplateRenderer;
import dev.nquangit.corestra.session.SessionCsrf;
import dev.nquangit.corestra.session.SessionInjectionPlan;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfileSelection;
import dev.nquangit.corestra.session.SessionTrafficContext;

import dev.nquangit.corestra.interaction.InteractionAbortedException;
import dev.nquangit.corestra.session.SessionSelectionService;
import dev.nquangit.corestra.session.SessionSelectionConfig;
import dev.nquangit.corestra.session.SessionGuard;
import java.util.function.Consumer;
import java.time.Clock;
import java.util.Optional;
import dev.nquangit.corestra.session.SessionRequestSession;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Project-level Session Handler integration for live Burp/Corestra HTTP traffic.
 */
public final class CorestraSessionHttpHandler implements HttpHandler, AutoCloseable {
    private final SessionManager sessionManager;
    private final InjectionService injectionService;
    private final Map<Integer, SessionRequestMarker> requestMarkers = new LinkedHashMap<>();
    private final Clock clock;
    private final int pendingLimit;
    private final long retentionMillis;
    private volatile boolean closed;
    private final SessionSelectionService sessionSelector;
    private volatile Consumer<String> diagnostics;
    private volatile HttpClient retrySender;
    private final Predicate<SessionTrafficContext> captureSession;
    private CorestraTrafficOrigin origin;
    private volatile java.util.function.BooleanSupplier livePaused = () -> false;
    private volatile SessionDecisions decisions;
    private volatile ProfileVariableFill profileVariables;

    /**
     * Creates a Session Handler HTTP integration.
     *
     * @param sessionManager session manager
     * @param injectionService request mutation service
     */
    public CorestraSessionHttpHandler(SessionManager sessionManager, InjectionService injectionService) {
        this(sessionManager, injectionService, null, message -> { }, traffic -> false, Clock.systemUTC(), 10_000, 600_000);
    }

    /** Creates live handling with optional explicit choice and safe failure diagnostics. */
    public CorestraSessionHttpHandler(SessionManager manager, InjectionService injections,
                                     SessionSelectionService selector, Consumer<String> diagnostics) {
        this(manager, injections, selector, diagnostics, traffic -> false);
    }

    /** Captures handoff metadata only for requests matching a trigger that explicitly inherits a session. */
    public CorestraSessionHttpHandler(SessionManager manager, InjectionService injections,
                                     SessionSelectionService selector, Consumer<String> diagnostics,
                                     Predicate<SessionTrafficContext> captureSession) {
        this(manager, injections, Objects.requireNonNull(selector, "selector"), diagnostics, captureSession,
                Clock.systemUTC(), 10_000, 600_000);
    }

    /** Captures explicitly inherited foreign-extension traffic while bypassing Corestra's own native sends. */
    public CorestraSessionHttpHandler(SessionManager manager, InjectionService injections,
                                     SessionSelectionService selector, java.util.function.Consumer<String> diagnostics,
                                     Predicate<SessionTrafficContext> captureSession, CorestraTrafficOrigin origin) {
        this(manager, injections, selector, diagnostics, captureSession);
        this.origin = Objects.requireNonNull(origin);
    }

    CorestraSessionHttpHandler(SessionManager sessionManager, InjectionService injectionService,
                              Clock clock, int pendingLimit, long retentionMillis) {
        this(sessionManager, injectionService, null, message -> { }, traffic -> false, clock, pendingLimit, retentionMillis);
    }

    private CorestraSessionHttpHandler(SessionManager sessionManager, InjectionService injectionService,
                                       SessionSelectionService selector, Consumer<String> diagnostics,
                                       Predicate<SessionTrafficContext> captureSession,
                                       Clock clock, int pendingLimit, long retentionMillis) {
        this.captureSession = Objects.requireNonNull(captureSession, "captureSession");
        this.sessionSelector = selector;
        this.diagnostics = Objects.requireNonNull(diagnostics, "diagnostics");
        this.sessionManager = Objects.requireNonNull(sessionManager, "sessionManager");
        this.injectionService = Objects.requireNonNull(injectionService, "injectionService");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (pendingLimit < 1 || retentionMillis < 1) {
            throw new IllegalArgumentException("Pending limit and retention must be positive");
        }
        this.pendingLimit = pendingLimit;
        this.retentionMillis = retentionMillis;
    }

    /** While {@code paused} returns true, live traffic passes through untouched: no injection, extraction or re-login. */
    public void setLivePaused(java.util.function.BooleanSupplier paused) {
        this.livePaused = Objects.requireNonNull(paused, "paused");
    }

    /**
     * Applies matching session injection rules before a request is sent.
     *
     * @param requestToBeSent outgoing request
     * @return request action
     */
    @Override
    public RequestToBeSentAction handleHttpRequestToBeSent(HttpRequestToBeSent requestToBeSent) {
        // Everything logged here, including a login this request triggers, carries the message's L-<id> trace.
        try (LogTrace.Scope ignored = openTrace(requestToBeSent::messageId)) {
            Pending decision = new Pending();
            RequestToBeSentAction action = handleRequest(requestToBeSent, decision);
            recordDecision(requestToBeSent, decision, action);
            return action;
        }
    }

    /** What {@link #handleRequest} decided, for the Sessions view's "Why this session" page; null why = not recorded. */
    private static final class Pending {
        String why;
        String profileId;
        String selectedId;
        String outcome;
        List<String> rules = List.of();
        List<String> skipped = List.of();
        HttpResponse response;
        /** The request names a user (actor header or mapped PwnFox colour): failures never send it as anyone else. */
        boolean namesActor;
        /** What goes out before a session changes it: the original, with {@code {{profile.*}}} filled once that ran. */
        HttpRequest request;
    }

    /** Fills {@code {{profile.*}}} in live requests before the session's own rules (null = never); says which variables Proxy leaves out. */
    public void setProfileVariables(ProfileVariableFill fill) {
        this.profileVariables = fill;
    }

    /** Where "Why this session" entries go; null = not recorded. */
    public void setDecisions(SessionDecisions decisions) {
        this.decisions = decisions;
    }

    private void recordDecision(HttpRequestToBeSent request, Pending pending, RequestToBeSentAction action) {
        SessionDecisions log = decisions;
        if (log == null || pending.why == null) return;
        try {
            RequestAction kind = action == null ? RequestAction.CONTINUE : action.action();
            String outcome = pending.outcome != null ? pending.outcome : switch (kind) {
                case DROP -> "dropped";
                case SPOOF_RESPONSE -> "stopped: Corestra response";
                case CONTINUE -> pending.profileId == null ? "sent without session" : "sent with session";
            };
            String profile = pending.profileId == null ? null : profileName(pending.profileId);
            String selected = pending.selectedId == null || pending.selectedId.equals(pending.profileId) ? null
                    : profileName(pending.selectedId);
            log.record(new SessionDecisions.Decision(0, clock.millis(), request.messageId(),
                    request.toolSource().toolType().toolName(), request.method() + " " + requestPath(request),
                    request.httpService() == null ? "" : request.httpService().host(), profile, selected, pending.why,
                    outcome, pending.rules, kind == RequestAction.CONTINUE ? pending.skipped : List.of(), null,
                    kind == RequestAction.CONTINUE ? SessionDecisions.capped(() -> action.request().toByteArray()) : null,
                    pending.response == null ? null : SessionDecisions.capped(pending.response::toByteArray),
                    pending.response == null ? 0 : statusOf(pending.response)));
        } catch (RuntimeException ignored) { /* The view must not affect live traffic. */ }
    }

    private static int statusOf(HttpResponse response) {
        try { return response.statusCode(); } catch (RuntimeException unreadable) { return 0; }
    }

    /** How the request's session was picked, in words. */
    private static String why(SessionTrafficContext context, SessionProfile profile) {
        Optional<String> actor = SessionManager.actorHeader(context);
        if (actor.isPresent()) return SessionManager.ACTOR_HEADER + ": " + actor.get();
        if (profile == null) return "no session profile matches";
        if (profile.isGeneral()) return "General (no other profile matched)";
        return "scope: " + profile.scope().matchReason(context);
    }

    private RequestToBeSentAction handleRequest(HttpRequestToBeSent requestToBeSent, Pending decision) {
        boolean choosingSession = false;
        decision.request = requestToBeSent;
        try {
            takeGeneration(requestToBeSent.messageId());
            if (requestToBeSent.hasHeader(CorestraSessionHandlingAction.INTERACTION_ABORT_HEADER)) {
                reportStopped("Prerequisite interaction aborted");
                return RequestToBeSentAction.drop();
            }
            if (closed) {
                return RequestToBeSentAction.continueWith(withoutActorHeader(requestToBeSent));
            }
            if ((origin != null && origin.owns(requestToBeSent)) || SessionGuard.isActive() || AutoTriggerHttpHandler.hasProxyPipelineMarker(requestToBeSent)) {
                debug("Skipped: Corestra's own request", () -> CorestraLog.details("Request", describe(requestToBeSent),
                        "Reason", origin != null && origin.owns(requestToBeSent) ? "Corestra-origin send"
                                : SessionGuard.isActive() ? "inside a Corestra session/auth run (guard)" : "Auto Trigger proxy pipeline"));
                return RequestToBeSentAction.continueWith(withoutActorHeader(requestToBeSent));
            }
            decision.why = "live session handling is paused (Sessions view)";
            if (livePaused.getAsBoolean()) {
                debug("Skipped: live session handling is paused", () -> CorestraLog.details("Request", describe(requestToBeSent)));
                return RequestToBeSentAction.continueWith(withoutActorHeader(requestToBeSent));
            }
            decision.why = "error before a session was chosen";
            decision.namesActor = requestToBeSent.hasHeader(SessionManager.ACTOR_HEADER);
            // A mapped PwnFox colour selects its user's Session profile by id, only for Burp-scope or that profile's hosts.
            SessionManager.PwnFoxChoice pwnFox = sessionManager.pwnFox(requestContext(requestToBeSent));
            SessionTrafficContext context = pwnFox.context();
            decision.namesActor = SessionManager.actorHeader(context).isPresent()
                    || pwnFox.kind() == SessionManager.PwnFoxKind.USE || pwnFox.kind() == SessionManager.PwnFoxKind.STOP;
            boolean extension = requestToBeSent.toolSource().toolType() == ToolType.EXTENSIONS;
            if (extension && origin == null) { // without the origin tracker Corestra's own sends look like foreign ones
                debug("Skipped: EXTENSIONS tool traffic", () -> CorestraLog.details("Request", describe(requestToBeSent)));
                decision.why = "requests from other extensions are not handled here";
                return RequestToBeSentAction.continueWith(withoutActorHeader(requestToBeSent));
            }
            // Before the session's rules: their signature must cover the filled values, and what they inject is not filled.
            ProfileVariableFill fill = profileVariables;
            if (fill != null) {
                ProfileVariableFill.Result filled = fill.fill(requestToBeSent, context, clock.millis());
                if (filled.problem() != null) {
                    log(CorestraLog.Level.WARN, "Request stopped: profile variables — " + filled.problem(),
                            () -> CorestraLog.details("Request", describe(requestToBeSent), "Message", requestToBeSent.messageId()));
                    decision.why = "the request names a profile's values";
                    decision.outcome = "stopped: Corestra 503 (" + filled.problem() + ")";
                    decision.response = notReadyResponse("profile variables could not be filled", filled.problem());
                    return RequestToBeSentAction.spoof(decision.response);
                }
                filled.warnings().forEach(note -> log(CorestraLog.Level.WARN, note, () -> describe(requestToBeSent)));
                decision.request = filled.request();
                decision.skipped = filled.left();
            }
            // An Auto Trigger rule that inherits the session keeps its legacy path: any matching profile, whatever its sources.
            boolean inheritedByTrigger = extension && captureSession.test(context);
            SessionSelectionConfig choiceConfig = sessionSelector == null ? null : sessionSelector.configuration();
            choosingSession = choiceConfig != null && choiceConfig.matches(context);
            SessionInjectionPlan plan;
            String selectedId;
            if (choosingSession) {
                decision.why = "Send with session: chosen in the dialog";
                plan = sessionSelector.choose(context, choiceConfig);
                if (closed) throw new InteractionAbortedException("Extension unloaded while selecting a session");
                selectedId = plan.profileId();
            } else {
                if (pwnFox.kind() == SessionManager.PwnFoxKind.OUT_OF_SCOPE) {
                    decision.why = "PwnFox " + pwnFox.colour() + ": " + context.host() + " is outside Burp's target scope and '"
                            + pwnFox.profile().name() + "' conditions";
                    return RequestToBeSentAction.continueWith(withoutActorHeader(decision.request));
                }
                if (pwnFox.kind() == SessionManager.PwnFoxKind.STOP) {
                    decision.why = "PwnFox " + pwnFox.colour();
                    log(CorestraLog.Level.WARN, "Request stopped: PwnFox " + pwnFox.colour() + " — " + pwnFox.problem(),
                            () -> CorestraLog.details("Request", describe(requestToBeSent), "Message", requestToBeSent.messageId()));
                    decision.outcome = "stopped: Corestra 503 (" + pwnFox.problem() + ")";
                    decision.response = notReadyResponse("no session for PwnFox " + pwnFox.colour(), pwnFox.problem());
                    return RequestToBeSentAction.spoof(decision.response);
                }
                SessionProfileSelection selection = pwnFox.kind() == SessionManager.PwnFoxKind.USE
                        ? SessionProfileSelection.of(pwnFox.profile(), List.of())
                        : inheritedByTrigger ? sessionManager.selectProfile(context) : sessionManager.selectLiveProfile(context);
                decision.why = pwnFox.kind() == SessionManager.PwnFoxKind.USE
                        ? "PwnFox " + pwnFox.colour() + " → " + pwnFox.profile().name()
                        : why(context, selection.profile().orElse(null));
                if (selection.profile().isEmpty()) {
                    Optional<String> actorProblem = sessionManager.unmatchedActorProblem(context);
                    if (actorProblem.isPresent()) { // asked for a user Corestra cannot send as: never send another one
                        String actor = SessionManager.actorHeader(context).orElse("");
                        log(CorestraLog.Level.WARN, "Request stopped: " + SessionManager.ACTOR_HEADER + ": " + actor
                                + " — " + actorProblem.get(), () -> CorestraLog.details("Request", describe(requestToBeSent),
                                "Message", requestToBeSent.messageId()));
                        decision.outcome = "stopped: Corestra 503 (" + actorProblem.get() + ")";
                        decision.response = notReadyResponse("no session for " + SessionManager.ACTOR_HEADER
                                + ": " + actor, actorProblem.get());
                        return RequestToBeSentAction.spoof(decision.response);
                    }
                    debug("Skipped: no session profile matches", () -> CorestraLog.details("Request", describe(requestToBeSent),
                            "Tool", context.toolTypeName() + " (a profile applies only to the sources picked under Scope > Requests from)"));
                    noteDebug(requestToBeSent.messageId(), ResponseDebugHeaders.Note.none(context.toolTypeName()));
                    decision.why = "no session profile matches this " + requestToBeSent.toolSource().toolType().toolName()
                            + " request";
                    return RequestToBeSentAction.continueWith(withoutActorHeader(decision.request));
                }
                selectedId = selection.profile().orElseThrow().id();
                plan = sessionManager.prepareInjectionRules(selection.profile().orElseThrow(), context);
                decision.profileId = plan.profileId();
                decision.selectedId = selectedId;
                if (!plan.ready()) {
                    RequestToBeSentAction stopped = notReady(plan, requestToBeSent, decision);
                    if (stopped != null) return stopped;
                    decision.outcome = "sent anyway: session not ready (" + plan.notReady() + ")";
                }
            }
            decision.profileId = plan.profileId();
            decision.selectedId = selectedId;
            List<InjectRule> rules = plan.rules();
            MutableHttpRequest mutable = new MutableHttpRequest(
                    decision.request.method() + " " + requestPath(decision.request) + " "
                            + requestVersion(decision.request),
                    selectionHeaders(decision.request, choosingSession && !rules.isEmpty() ? choiceConfig.stripHeader() : ""),
                    decision.request.bodyToString());
            // Repeater request templates: {{auth.*}}, {{credentials.*}}, {{session.*}}, {{totp:...}} written in the
            // request resolve from the session chosen for this send, before its injection rules run.
            // CSRF fields first, so a value the user typed as {{…}} or an injection rule sets wins over the automatic one.
            CsrfTokens.Applied csrf = sessionManager.csrf().apply(plan.profileId(), csrfHost(context), mutable, rules,
                    context.toolTypeName().equals("PROXY"), true);
            noteCsrf(requestToBeSent.messageId(), context.toolTypeName(), csrf);
            Templated rendered = renderTemplates(csrf.request(), plan.profileId(), context);
            MutableHttpRequest templated = rendered.request();
            if (rules.isEmpty() && templated == mutable) {
                noteDebug(requestToBeSent.messageId(), debugNote(plan, selectedId, choosingSession, context, 0, List.of(), false));
                HttpRequest stripped = withoutActorHeader(decision.request);
                rememberGeneration(requestToBeSent.messageId(), plan, context, stripped, !sessionManager.csrf().enabled(plan.profileId()) ? null
                        : BeforeSession.of(mutable, RequestMutationResult.of(mutable.requestLine(), mutable.headers(), mutable.body(), List.of())));
                debugApplied("Session selected; nothing to inject", plan, requestToBeSent);
                decision.rules = csrfNotes(csrf);
                decision.skipped = Stream.concat(decision.skipped.stream(), notApplied(csrf, rendered, List.of()).stream()).toList();
                if (decision.outcome == null) decision.outcome = "sent with session (nothing to inject)";
                return RequestToBeSentAction.continueWith(stripped);
            }
            RequestMutationResult mutated = rules.isEmpty()
                    ? RequestMutationResult.of(templated.requestLine(), templated.headers(), templated.body(), List.of())
                    : choosingSession
                    ? injectionService.applyRequired(rules, java.util.Map.of(), templated)
                    : injectionService.apply(rules, java.util.Map.of(), templated);
            warnProblems(mutated, plan.profileId(), requestToBeSent.messageId());
            decision.rules = rules.stream().map(rule -> rule.name().isBlank() ? String.valueOf(rule.target()) : rule.name()).toList();
            decision.rules = Stream.concat(csrfNotes(csrf).stream(), decision.rules.stream()).toList();
            decision.skipped = Stream.concat(decision.skipped.stream(), notApplied(csrf, rendered, mutated.problems()).stream()).toList();
            noteDebug(requestToBeSent.messageId(), debugNote(plan, selectedId, choosingSession, context,
                    rules.size() - mutated.problems().size(), mutated.problems(), templated != mutable));
            HttpRequest modified = HttpRequestMutationAdapter.apply(decision.request, mutated);
            if (choosingSession && closed) throw new InteractionAbortedException("Extension unloaded while preparing the selected session");
            rememberGeneration(requestToBeSent.messageId(), plan, context, modified, BeforeSession.of(mutable, mutated));
            warnIfLogoutLike(plan.profileId(), requestToBeSent);
            debugApplied("Session applied", plan, requestToBeSent);
            return RequestToBeSentAction.continueWith(modified);
        } catch (InteractionAbortedException exception) {
            reportStopped(exception.getMessage());
            decision.outcome = "dropped (" + exception.getMessage() + ")";
            return RequestToBeSentAction.drop();
        } catch (RuntimeException failure) {
            if (choosingSession) {
                reportStopped("Selected session could not be applied; request stopped");
                decision.outcome = "dropped (the selected session could not be applied)";
                return RequestToBeSentAction.drop();
            }
            if (decision.namesActor) { // never send a request naming a user with the captured identity instead
                LiveResendPolicy.NotReady policy = decision.profileId == null ? LiveResendPolicy.NotReady.BLOCK
                        : sessionManager.liveResendPolicy(decision.profileId).map(live -> live.policy().notReady())
                        .orElse(LiveResendPolicy.NotReady.BLOCK);
                log(CorestraLog.Level.ERROR, "Session could not be applied to a request naming a user: " + describe(requestToBeSent),
                        () -> CorestraLog.details("Message", requestToBeSent.messageId(), "When not ready", policy,
                                "Error", CorestraLog.describe(failure)));
                if (policy == LiveResendPolicy.NotReady.BLOCK) {
                    decision.outcome = "stopped: Corestra 503 (session could not be applied: " + failure.getMessage() + ")";
                    decision.response = notReadyResponse("session could not be applied", String.valueOf(failure.getMessage()));
                    return RequestToBeSentAction.spoof(decision.response);
                }
                if (policy == LiveResendPolicy.NotReady.DROP) {
                    decision.outcome = "dropped (session could not be applied)";
                    return RequestToBeSentAction.drop();
                }
            }
            decision.profileId = null;
            decision.outcome = "sent without session (error: " + failure.getMessage() + ")";
            try {
                log(CorestraLog.Level.ERROR, "Request sent without session: " + describe(requestToBeSent),
                        () -> CorestraLog.details("Message", requestToBeSent.messageId(), "Error", CorestraLog.describe(failure)));
            } catch (RuntimeException ignored) { /* The request is still sent. */ }
            try { return RequestToBeSentAction.continueWith(withoutActorHeader(decision.request)); }
            catch (RuntimeException stillFailing) { // the actor headers could not be removed: never send them on
                return decision.namesActor ? RequestToBeSentAction.drop() : RequestToBeSentAction.continueWith(decision.request);
            }
        }
    }

    /**
     * A request whose session is not ready: by the profile's live policy, a Corestra error response (default), a drop,
     * or null to send it anyway (WARN). Never sends the captured or stale identity unless the user chose to.
     */
    private RequestToBeSentAction notReady(SessionInjectionPlan plan, HttpRequestToBeSent request, Pending decision) {
        String name = profileName(plan.profileId());
        LiveResendPolicy.NotReady action = sessionManager.liveResendPolicy(plan.profileId())
                .map(live -> live.policy().notReady()).orElse(LiveResendPolicy.NotReady.BLOCK);
        String verb = switch (action) {
            case BLOCK -> "Request stopped (Corestra response)";
            case DROP -> "Request dropped";
            case SEND -> "Request sent anyway";
        };
        log(CorestraLog.Level.WARN, verb + ": session '" + name + "' not ready (" + plan.notReady() + ")",
                () -> CorestraLog.details("Request", describe(request), "Message", request.messageId(),
                        "When not ready", action, "Change it", "Live traffic > When the session is not ready"));
        decision.outcome = switch (action) {
            case BLOCK -> "stopped: Corestra 503 (session not ready: " + plan.notReady() + ")";
            case DROP -> "dropped (session not ready: " + plan.notReady() + ")";
            case SEND -> null;
        };
        return switch (action) {
            case BLOCK -> RequestToBeSentAction.spoof(decision.response =
                    notReadyResponse("session '" + name + "' not ready", plan.notReady()));
            case DROP -> RequestToBeSentAction.drop();
            case SEND -> null;
        };
    }

    /** The response Burp shows for a stopped request: "Corestra: session 'Alice' not ready (login failed: …)". */
    static String notReadyText(String what, String reason) {
        String body = WireText.of("Corestra: " + what + " (" + reason + ")\n"
                + "The request was not sent. Sessions view (rail) shows the session; Log has the details.\n");
        return WireText.of("HTTP/1.1 503 Service Unavailable\r\nContent-Type: text/plain; charset=utf-8\r\n"
                + StoppedResponse.HEADER + ": " + (what + " (" + reason + ")").replaceAll("[\\r\\n]+", " ") + "\r\n"
                + "Content-Length: " + body.length() + "\r\n\r\n" + body); // one char = one byte
    }

    private static HttpResponse notReadyResponse(String what, String reason) {
        return HttpResponse.httpResponse(notReadyText(what, reason));
    }

    /** WARN (never blocks) when a session goes into a request its live resend policy treats as logout-like. */
    private void warnIfLogoutLike(String profileId, HttpRequestToBeSent request) {
        try {
            String path = requestPath(request);
            SessionManager.LivePolicy live = sessionManager.liveResendPolicy(profileId).orElse(null);
            if (live == null || !live.policy().ignores(path)) return;
            CorestraLog.warn(CorestraLog.Area.SESSION, live.subject(), "Session injected into logout-like request "
                    + describe(request) + " — this may end " + live.subject() + "'s session",
                    CorestraLog.details("Request", describe(request), "Message", request.messageId(), "Profile",
                            profileName(profileId), "Policy", live.owner(), "Ignore regex", live.policy().ignorePathRegex()));
        } catch (RuntimeException ignored) { /* Logging must not affect live traffic. */ }
    }

    private void debugApplied(String message, SessionInjectionPlan plan, HttpRequestToBeSent request) {
        debug(message, () -> CorestraLog.details("Request", describe(request), "Profile", profileName(plan.profileId()),
                "Generation", plan.authenticationGeneration(),
                "Rules", plan.rules().stream().map(rule -> rule.name().isBlank() ? String.valueOf(rule.target()) : rule.name()).collect(Collectors.joining(", "))));
    }

    private String profileName(String profileId) {
        return sessionManager.profiles().stream().filter(profile -> profile.id().equals(profileId))
                .map(SessionProfile::name).findFirst().orElse("(deleted)");
    }

    private static String describe(HttpRequestToBeSent request) {
        return request.toolSource().toolType().name() + " " + request.method() + " " + requestPath(request);
    }

    private static LogTrace.Scope openTrace(java.util.function.IntSupplier messageId) {
        try {
            return LogTrace.open(LogTrace.live(messageId.getAsInt()));
        } catch (RuntimeException unavailable) {
            return LogTrace.open(LogTrace.current());
        }
    }

    private static void debug(String message, java.util.function.Supplier<String> details) {
        log(CorestraLog.Level.DEBUG, message, details);
    }

    private static void log(CorestraLog.Level level, String message, java.util.function.Supplier<String> details) {
        if (!CorestraLog.isEnabled(level)) return;
        try {
            CorestraLog.report(level, CorestraLog.Area.SESSION, "Session Handler", message, details.get());
        } catch (RuntimeException ignored) { /* Logging must not affect live traffic. */ }
    }

    /** A request with its placeholders rendered, and in words those left as written on purpose. */
    private record Templated(MutableHttpRequest request, List<String> left) { }

    /** What the session did not do to the request, in words. */
    private static List<String> notApplied(CsrfTokens.Applied csrf, Templated rendered, List<String> problems) {
        return Stream.of(csrf.missing().stream().map(note -> "CSRF " + note), rendered.left().stream(), problems.stream())
                .flatMap(notes -> notes).toList();
    }

    /** {@code request} with session placeholders rendered (the same instance when none was), except those Proxy leaves out. */
    private Templated renderTemplates(MutableHttpRequest request, String profileId, SessionTrafficContext context) {
        boolean inLine = RequestTemplateRenderer.hasPlaceholder(request.requestLine());
        boolean inHeaders = request.headers().stream().anyMatch(RequestTemplateRenderer::hasPlaceholder);
        boolean inBody = RequestTemplateRenderer.hasPlaceholder(request.body());
        // A browser percent-encodes what the user types into its address bar or a form.
        boolean proxy = "PROXY".equalsIgnoreCase(context.toolTypeName());
        boolean lineEncoded = proxy && RequestTemplateRenderer.hasEncodedBraces(request.requestLine());
        boolean bodyEncoded = proxy && ProfileVariableFill.isForm(request.headers()) && RequestTemplateRenderer.hasEncodedBraces(request.body());
        if (!inLine && !inHeaders && !inBody && !lineEncoded && !bodyEncoded) {
            return new Templated(request, List.of());
        }
        // Any page behind the proxy can write a placeholder into a request of its own.
        ProfileVariableFill fill = profileVariables;
        java.util.function.Function<String, String> leftOut = fill == null ? key -> null : fill.leftOut(context);
        Map<String, String> left = new java.util.LinkedHashMap<>();
        java.util.function.Predicate<String> allowed = key -> {
            String reason = leftOut.apply(key);
            if (reason != null) left.put(key, reason);
            return reason == null;
        };
        boolean[] changed = {false};
        Map<String, String> values = new dev.nquangit.corestra.http.transform.DynamicValues()
                .overlay(sessionManager.requestTemplateValues(profileId));
        long now = clock.millis();
        java.util.LinkedHashSet<String> unresolved = new java.util.LinkedHashSet<>();
        java.util.function.Function<RequestTemplateRenderer.Rendered, String> keep = rendered -> {
            changed[0] |= rendered.changed();
            unresolved.addAll(rendered.unresolved());
            return rendered.text();
        };
        java.util.function.UnaryOperator<String> render = text -> keep.apply(RequestTemplateRenderer.render(text, values, now, allowed));
        String line = lineEncoded ? keep.apply(RequestTemplateRenderer.renderEncoded(request.requestLine(), values, now, allowed))
                : request.requestLine();
        String body = bodyEncoded ? keep.apply(RequestTemplateRenderer.renderEncoded(request.body(), values, now, allowed))
                : request.body();
        MutableHttpRequest result = new MutableHttpRequest(render.apply(line),
                request.headers().stream().map(render).toList(),
                WireText.edited(request.body(), render.apply(body)));
        if (!unresolved.isEmpty()) {
            try {
                diagnostics.accept("Corestra: request template left unresolved for this session: " + String.join(", ", unresolved));
            } catch (RuntimeException ignored) { /* Logging must not block the send. */ }
        }
        left.entrySet().stream().findFirst().ifPresent(first ->
                fill.note(ProfileVariableFill.shown(first.getKey()), context, first.getValue()));
        return new Templated(changed[0] ? result : request, ProfileVariableFill.inWords(left));
    }

    /** Header lines minus the selection header and Corestra's own actor marker, which must never reach the target. */
    private static List<String> selectionHeaders(HttpRequest request, String stripHeader) {
        return request.headers().stream()
                .filter(header -> stripHeader.isBlank() || !header.name().equalsIgnoreCase(stripHeader))
                .filter(header -> !header.name().equalsIgnoreCase(SessionManager.ACTOR_HEADER)
                        && !header.name().equalsIgnoreCase(SessionManager.PWNFOX_HEADER))
                .map(header -> header.name() + ": " + header.value()).toList();
    }

    private static HttpRequest withoutActorHeader(HttpRequest request) {
        return stripActorHeader(request);
    }

    /**
     * {@code request} without any copy of {@value SessionManager#ACTOR_HEADER}, {@value SessionManager#PWNFOX_HEADER} or
     * {@value SessionCsrf#KEEP_HEADER}
     * (Burp removes one copy per call).
     */
    public static HttpRequest stripActorHeader(HttpRequest request) {
        for (String name : List.of(SessionManager.ACTOR_HEADER, SessionManager.PWNFOX_HEADER,
                SessionCsrf.KEEP_HEADER)) {
            for (int i = 0; i < 64 && request != null && request.hasHeader(name); i++) {
                request = request.withRemovedHeader(name);
            }
        }
        return request;
    }

    /** The target must not speak for Corestra: {@code response} without any copy of {@value SessionCsrf#KEEP_HEADER}. */
    public static HttpResponse withoutCsrfHeader(HttpResponse response) {
        return response == null ? null : ResponseDebugHeaders.without(response, SessionCsrf.KEEP_HEADER);
    }

    /** Rules that did not apply would otherwise leave the request going out with no session and no reason. */
    private void warnProblems(RequestMutationResult result, String profileId, int messageId) {
        List<String> problems = result.problems();
        if (problems.isEmpty()) return;
        log(CorestraLog.Level.WARN, problems.size() + " session rule(s) of '" + profileName(profileId) + "' did not apply",
                () -> CorestraLog.details("Message", messageId, "Rules", String.join("\n", problems)));
    }

    private void reportStopped(String message) {
        try { diagnostics.accept("Corestra stopped request: " + message); }
        catch (RuntimeException ignored) { /* Logging must not override the drop action. */ }
    }

    /**
     * Applies matching session extraction rules after a response is received.
     *
     * @param responseReceived received response
     * @return response action
     */
    @Override
    public ResponseReceivedAction handleHttpResponseReceived(HttpResponseReceived responseReceived) {
        // Re-login and resend run inside the message's trace, so the auth flow's entries carry L-<id> too.
        try (LogTrace.Scope ignored = openTrace(responseReceived::messageId)) {
            ResponseReceivedAction action = handleResponse(responseReceived);
            ResponseReceivedAction decorated = withDebugHeaders(action, responseReceived.messageId());
            SessionDecisions log = decisions;
            if (log != null && decorated != null && decorated.response() != null) {
                log.update(responseReceived.messageId(), entry -> entry.withResponse(
                        SessionDecisions.capped(() -> decorated.response().toByteArray()), statusOf(decorated.response())));
            }
            return decorated;
        }
    }

    // --- Optional debug headers (ResponseDebugHeaders, off by default) ---

    private final Map<Integer, ResponseDebugHeaders.Note> debugNotes = new LinkedHashMap<>();
    private final Map<Integer, String> reloginNotes = new LinkedHashMap<>();
    private final Map<Integer, String> csrfHeaders = new LinkedHashMap<>();

    private ResponseDebugHeaders.Note debugNote(SessionInjectionPlan plan, String selectedId, boolean chosen,
            SessionTrafficContext context, int applied, List<String> problems, boolean templated) {
        return new ResponseDebugHeaders.Note(profileName(plan.profileId()), profileName(selectedId), chosen ? "choice" : "scope",
                context.toolTypeName(), plan.authenticationGeneration(), Math.max(0, applied), problems, templated);
    }

    private void noteDebug(int messageId, ResponseDebugHeaders.Note note) {
        if (!ResponseDebugHeaders.isEnabled()) return;
        synchronized (debugNotes) {
            debugNotes.put(messageId, note);
            while (debugNotes.size() > pendingLimit) debugNotes.remove(debugNotes.keySet().iterator().next());
        }
    }

    /** Burp shows the request as typed, so the response says what was sent instead; the browser's only when a token was replaced. */
    private void noteCsrf(int messageId, String tool, CsrfTokens.Applied csrf) {
        String shown = tool.equals("SCANNER") || tool.equals("PROXY") && csrf.replaced().isEmpty() ? "" : SessionCsrf.shown(csrf);
        synchronized (debugNotes) {
            csrfHeaders.remove(messageId);
            if (!shown.isEmpty()) csrfHeaders.put(messageId, shown);
            while (csrfHeaders.size() > pendingLimit) csrfHeaders.remove(csrfHeaders.keySet().iterator().next());
        }
    }

    private void noteRelogin(int messageId, String note) {
        SessionDecisions log = decisions;
        if (log != null) log.update(messageId, entry -> entry.withRelogin(note));
        if (!ResponseDebugHeaders.isEnabled()) return;
        synchronized (debugNotes) {
            reloginNotes.put(messageId, note);
            while (reloginNotes.size() > pendingLimit) reloginNotes.remove(reloginNotes.keySet().iterator().next());
        }
    }

    private ResponseReceivedAction withDebugHeaders(ResponseReceivedAction action, int messageId) {
        ResponseDebugHeaders.Note note;
        String relogin, csrf;
        synchronized (debugNotes) {
            note = debugNotes.remove(messageId);
            relogin = reloginNotes.remove(messageId);
            csrf = csrfHeaders.remove(messageId);
        }
        if (!ResponseDebugHeaders.isEnabled()) note = null;
        if (action == null || action.response() == null) return action;
        try {
            HttpResponse received = action.response(), decorated = withoutCsrfHeader(received);
            if (note == null && csrf == null && decorated == received) return action;
            if (note != null) decorated = ResponseDebugHeaders.apply(decorated, note, relogin);
            if (csrf != null) decorated = decorated.withAddedHeader(SessionCsrf.KEEP_HEADER, csrf);
            return action.annotations() == null ? ResponseReceivedAction.continueWith(decorated)
                    : ResponseReceivedAction.continueWith(decorated, action.annotations());
        } catch (RuntimeException failure) {
            log(CorestraLog.Level.WARN, "Debug headers could not be added; response delivered without them",
                    () -> CorestraLog.details("Message", messageId, "Error", CorestraLog.describe(failure)));
            return action;
        }
    }

    private ResponseReceivedAction handleResponse(HttpResponseReceived responseReceived) {
        try {
            // Montoya guarantees the same message ID across request and response callbacks.
            // The initiating request may be a copy, and AutoTrigger removes the proxy marker
            // before transmission. Only requests admitted here may update live session state.
            SessionRequestMarker marker = takeGeneration(responseReceived.messageId());
            if (closed || marker == null || livePaused.getAsBoolean() || StoppedResponse.is(responseReceived)) {
                return ResponseReceivedAction.continueWith(responseReceived);
            }
            HttpRequest initiating = responseReceived.initiatingRequest();
            if (AutoTriggerHttpHandler.hasProxyPipelineMarker(initiating)) {
                return ResponseReceivedAction.continueWith(responseReceived);
            }

            List<ExtractRule> liveRules = sessionManager.liveExtractionRules(marker.profileId(), marker.toolTypeName());
            List<ExtractRule> binaryRules = liveRules.stream()
                    .filter(rule -> rule.extractorType() == ExtractRule.ExtractorType.BODY_RAW).toList();
            // Built only when a failure rule or an extraction rule reads it: most responses need neither.
            HttpMessageSnapshot[] snapshot = new HttpMessageSnapshot[1];
            java.util.function.Supplier<HttpMessageSnapshot> liveResponse = () -> snapshot[0] != null ? snapshot[0]
                    : (snapshot[0] = responseSnapshot(responseReceived, binaryRules));
            SessionTrafficContext context = requestContext(initiating, marker.toolTypeName());

            // User-configured "session lost" conditions take precedence: a failure page must not be
            // treated as a source of fresh session values.
            LiveAuthRecovery.Request live = new LiveAuthRecovery.Request(marker.toolTypeName(), initiating.method(),
                    requestPath(initiating), responseReceived.messageId());
            // SessionManager logs the match, the policy decision and the re-login; resending is logged here.
            LiveAuthRecovery recovery = sessionManager.recoverFromLiveFailure(marker.profileId(),
                    marker.authenticationGeneration(), responseReceived.statusCode(),
                    () -> liveResponse.get().regexInput(ExtractRule.RegexSource.FULL_MESSAGE), live);
            if (recovery.detected()) {
                if (recovery.resend() && !closed) {
                    Optional<HttpResponse> retried = resendWithCurrentSession(marker, initiating, context, binaryRules, live,
                            recovery.outcome() == LiveAuthRecovery.Outcome.REAUTHENTICATED);
                    if (retried.isPresent()) {
                        return ResponseReceivedAction.continueWith(retried.get());
                    }
                }
                noteRelogin(responseReceived.messageId(), "session lost, not resent");
                return ResponseReceivedAction.continueWith(responseReceived);
            }
            learnCsrf(marker.profileId(), marker.authenticationGeneration(), context, responseReceived.initiatingRequest(), responseReceived, liveResponse);
            if (liveRules.isEmpty()) return ResponseReceivedAction.continueWith(responseReceived);
            Map<String, String> before = CorestraLog.isEnabled(CorestraLog.Level.DEBUG) ? stateValues(marker.profileId()) : null;
            sessionManager.applyExtractionRulesIfCurrent(
                    marker.profileId(),
                    marker.authenticationGeneration(),
                    context,
                    requestSnapshot(initiating, binaryRules),
                    liveResponse.get());
            if (before != null) {
                debug("Live extraction checked", () -> {
                    Map<String, String> after = stateValues(marker.profileId());
                    return CorestraLog.details("Request", live.describe(), "Profile", profileName(marker.profileId()),
                            "Generation", marker.authenticationGeneration(),
                            "Updated keys", after.entrySet().stream().filter(e -> !e.getValue().equals(before.get(e.getKey())))
                                    .map(Map.Entry::getKey).collect(Collectors.joining(", ")));
                });
            }
        } catch (RuntimeException failure) {
            // Session handling must never break the live response.
            log(CorestraLog.Level.WARN, "Session handling failed for a response; delivered unchanged",
                    () -> CorestraLog.details("Message", responseReceived.messageId(), "Error", CorestraLog.describe(failure)));
        }
        return ResponseReceivedAction.continueWith(responseReceived);
    }

    private static List<String> csrfNotes(CsrfTokens.Applied csrf) {
        return Stream.concat(csrf.replaced().stream(), csrf.kept().stream()).map(note -> "CSRF " + note).toList();
    }

    private static String csrfHost(SessionTrafficContext context) {
        return CsrfTokens.host(context.host(), context.port());
    }

    private void learnCsrf(String profileId, long generation, SessionTrafficContext context, HttpRequest sent, HttpResponse received,
                           java.util.function.Supplier<HttpMessageSnapshot> response) {
        if (!sessionManager.csrf().enabled(profileId)) return;
        List<String> headers = received.headers().stream().map(header -> header.name() + ": " + header.value()).toList();
        sessionManager.csrf().learn(profileId, generation, csrfHost(context), requestPath(sent), headerLines(sent), headers,
                CsrfTokens.readsBody(headers) ? response.get().body() : ""); // a download is not turned into text
    }

    private Map<String, String> stateValues(String profileId) {
        return sessionManager.profiles().stream().filter(profile -> profile.id().equals(profileId)).findFirst()
                .map(sessionManager::displayStateValues).orElse(Map.of());
    }

    /**
     * Re-applies the profile's current injection rules to the failed request and sends it once.
     * The resend is a Corestra-origin send, so neither this handler nor Auto Trigger reprocesses it.
     */
    private Optional<HttpResponse> resendWithCurrentSession(SessionRequestMarker marker, HttpRequest initiating,
                                                            SessionTrafficContext context, List<ExtractRule> binaryRules,
                                                            LiveAuthRecovery.Request live, boolean judgesRelogin) {
        HttpClient sender = retrySender;
        if (sender == null) {
            log(CorestraLog.Level.INFO, "Not resent: no resend transport is available", () -> CorestraLog.details("Request", live.describe()));
            return Optional.empty();
        }
        Optional<SessionProfile> profile = sessionManager.profiles().stream()
                .filter(candidate -> candidate.id().equals(marker.profileId())).findFirst();
        if (profile.isEmpty()) {
            log(CorestraLog.Level.INFO, "Not resent: the session profile no longer exists", () -> CorestraLog.details("Request", live.describe()));
            return Optional.empty();
        }
        try {
            SessionInjectionPlan plan = sessionManager.prepareInjectionRules(profile.get(), context);
            if (!plan.ready() && sessionManager.liveResendPolicy(plan.profileId()).map(policy -> policy.policy().notReady())
                    .orElse(LiveResendPolicy.NotReady.BLOCK) != LiveResendPolicy.NotReady.SEND) {
                log(CorestraLog.Level.WARN, "Not resent: session '" + profile.get().name() + "' not ready (" + plan.notReady() + ")",
                        () -> CorestraLog.details("Request", live.describe()));
                return Optional.empty();
            }
            CsrfTokens.Applied csrf = marker.before() == null ? null : sessionManager.csrf().apply(plan.profileId(), csrfHost(context),
                    marker.before().restore(initiating), plan.rules(), false, true);
            MutableHttpRequest mutable = csrf != null ? renderTemplates(csrf.request(), plan.profileId(), context).request()
                    : new MutableHttpRequest(initiating.method() + " " + requestPath(initiating) + " " + requestVersion(initiating),
                            headerLines(initiating), initiating.bodyToString());
            RequestMutationResult resent = injectionService.apply(plan.rules(), java.util.Map.of(), mutable);
            warnProblems(resent, plan.profileId(), live.messageId());
            HttpRequest retry = HttpRequestMutationAdapter.apply(initiating, resent);
            HttpResponse response = sender.send(retry);
            if (response == null) {
                log(CorestraLog.Level.WARN, "Resend after re-login got no response; the original response was delivered",
                        () -> CorestraLog.details("Request", live.describe(), "Profile", profile.get().name()));
                return Optional.empty();
            }
            if (csrf != null) noteCsrf(live.messageId(), context.toolTypeName(), csrf); // the first send no longer counts
            noteRelogin(live.messageId(), "session lost, re-login, resent" + (csrf == null || csrf.replaced().isEmpty() ? ""
                    : "; CSRF this time: " + String.join("; ", csrf.replaced())) + (csrf == null || csrf.missing().isEmpty() ? ""
                    : "; CSRF field sent as written: " + String.join("; ", csrf.missing())));
            log(CorestraLog.Level.INFO, "Resent " + live.describe() + " after re-login: HTTP " + response.statusCode(),
                    () -> CorestraLog.details("Request", live.describe(), "Message", live.messageId(),
                            "Profile", profile.get().name(), "Generation", plan.authenticationGeneration(),
                            "Status", response.statusCode()));
            HttpMessageSnapshot retriedSnapshot = HttpMessageSnapshots.response(response, binaryRules);
            if (judgesRelogin) { // the request that triggered the re-login tells whether it helped
                sessionManager.checkResentResponse(plan.profileId(), response.statusCode(),
                        retriedSnapshot.regexInput(ExtractRule.RegexSource.FULL_MESSAGE), live);
            }
            learnCsrf(plan.profileId(), plan.authenticationGeneration(), context, retry, response, () -> retriedSnapshot);
            sessionManager.applyExtractionRulesIfCurrent(plan.profileId(), plan.authenticationGeneration(), context,
                    requestSnapshot(retry, binaryRules), retriedSnapshot);
            return Optional.of(response);
        } catch (RuntimeException failure) {
            log(CorestraLog.Level.WARN, "Resend after re-login failed; the original response was delivered",
                    () -> CorestraLog.details("Request", live.describe(), "Profile", profile.get().name(),
                            "Error", CorestraLog.describe(failure)));
            return Optional.empty();
        }
    }

    /**
     * Sets the transport used to resend a live request once after re-authentication. Without it,
     * recovery still re-authenticates but the original failed response is delivered.
     *
     * @param sender Corestra-origin transport, or {@code null} to disable resending
     */
    public void setRetrySender(HttpClient sender) {
        this.retrySender = sender;
    }

    /**
     * A test send of "Use for live traffic…": what Session profile {@code profile} injected (rules that ran, rules that
     * changed nothing), why it was not sent ({@code notReady}, blank when sent), the request sent and its response.
     */
    public record Probe(String profile, List<String> rules, List<String> skipped, String notReady, HttpRequest sent,
                        HttpResponse response) { }

    /**
     * Sends {@code request} (e.g. picked from Proxy history) once as live traffic would go with Session profile
     * {@code profileId}: login on demand, templates, its injection rules; through the Corestra-origin resend transport,
     * so no handler reprocesses it. A session that is not ready is reported, not sent. Call off the EDT.
     */
    public Probe probe(String profileId, HttpRequest request) {
        HttpClient sender = retrySender;
        if (sender == null) throw new IllegalStateException("No transport is available for a test send");
        SessionProfile profile = sessionManager.profiles().stream().filter(p -> p.id().equals(profileId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("The session profile no longer exists"));
        boolean keep = request.hasHeader(SessionCsrf.KEEP_HEADER);
        HttpRequest captured = stripActorHeader(request);
        SessionTrafficContext context = requestContext(captured, "PROXY");
        SessionInjectionPlan plan = sessionManager.prepareInjectionRules(profile, context);
        String name = profileName(plan.profileId());
        if (!plan.ready()) return new Probe(name, List.of(), List.of(), plan.notReady(), null, null);
        CsrfTokens.Applied csrf = sessionManager.csrf().apply(plan.profileId(), csrfHost(context),
                new MutableHttpRequest(captured.method() + " " + requestPath(captured) + " " + requestVersion(captured),
                        keep ? headerLines(request) : headerLines(captured), captured.bodyToString()), plan.rules(), false, true);
        Templated rendered = renderTemplates(csrf.request(), plan.profileId(), context);
        RequestMutationResult mutated = injectionService.apply(plan.rules(), java.util.Map.of(), rendered.request());
        HttpRequest sent = HttpRequestMutationAdapter.apply(captured, mutated);
        HttpResponse response = sender.send(sent);
        CorestraLog.info(CorestraLog.Area.SESSION, name, "Test send as '" + name + "': " + captured.method() + " "
                + requestPath(captured) + " → " + (response == null ? "no response" : "HTTP " + response.statusCode()), "");
        return new Probe(name, Stream.concat(csrfNotes(csrf).stream(), plan.rules().stream().map(rule -> rule.name().isBlank()
                ? String.valueOf(rule.target()) : rule.name())).toList(), notApplied(csrf, rendered, mutated.problems()), "", sent, response);
    }

    /**
     * Replaces the diagnostics sink (e.g. Burp's extension error log).
     *
     * @param sink message consumer
     */
    public void setDiagnostics(Consumer<String> sink) {
        this.diagnostics = Objects.requireNonNull(sink, "sink");
    }

    private static SessionTrafficContext requestContext(HttpRequestToBeSent request) {
        return requestContext(request, request.toolSource().toolType().name());
    }

    private static SessionTrafficContext requestContext(HttpRequest request, String toolTypeName) {
        return SessionTrafficContexts.fromRequest(request, toolTypeName);
    }

    private static HttpMessageSnapshot requestSnapshot(HttpRequest request, List<ExtractRule> rules) {
        return HttpMessageSnapshots.request(request, rules);
    }

    private static HttpMessageSnapshot responseSnapshot(HttpResponseReceived response, List<ExtractRule> rules) {
        return HttpMessageSnapshots.response(response, rules);
    }

    private static List<String> headerLines(HttpRequest request) {
        return request.headers().stream()
                .map(header -> header.name() + ": " + header.value())
                .collect(Collectors.toList());
    }



    private static String requestPath(HttpRequest request) {
        return request != null && request.path() != null && !request.path().isBlank() ? request.path() : "/";
    }


    private static String requestVersion(HttpRequest request) {
        String version = request.httpVersion();
        return version == null || version.isBlank() ? "HTTP/1.1" : version;
    }

    private static String requestVersion(HttpResponseReceived response) {
        String version = response.httpVersion();
        return version == null || version.isBlank() ? "HTTP/1.1" : version;
    }

    /**
     * Cheap check whether any enabled Auto Trigger inherits the session; while false, requests skip the capture test
     * (which re-reads the prepared request). Default: always check.
     */
    public void setInheritingTriggers(java.util.function.BooleanSupplier exist) {
        this.inheritingTriggers = Objects.requireNonNull(exist, "exist");
    }

    private volatile java.util.function.BooleanSupplier inheritingTriggers = () -> true;

    private void rememberGeneration(int messageId, SessionInjectionPlan plan,
                                    SessionTrafficContext context, HttpRequest prepared, BeforeSession before) {
        if (closed || plan.profileId().isBlank()) return;
        // Computed outside the lock: Burp sends many requests in parallel and every one of them passes here.
        boolean capture = inheritingTriggers.getAsBoolean() && captureSession.test(context);
        if (!capture && inheritingTriggers.getAsBoolean()) {
            var actual = SessionTrafficContexts.fromRequest(prepared, context.toolTypeName());
            capture = captureSession.test(new SessionTrafficContext(actual.toolTypeName(), actual.burpInScope(),
                    actual.method(), actual.host(), actual.path(), SessionRequestSession.matchHeaders(context.headers(), actual.headers()),
                    actual.body(), actual.scheme(), actual.port()));
        }
        storeMarker(messageId, plan, context, capture, before);
    }

    private synchronized void storeMarker(int messageId, SessionInjectionPlan plan, SessionTrafficContext context,
                                          boolean capture, BeforeSession before) {
        if (!closed) {
            pruneExpired();
            requestMarkers.put(messageId, new SessionRequestMarker(
                    plan.profileId(), plan.authenticationGeneration(), context.toolTypeName(), clock.millis(),
                    capture ? new SessionRequestSession(plan, context) : null, before, plan.rules()));
            while (requestMarkers.size() > pendingLimit) {
                requestMarkers.remove(requestMarkers.keySet().iterator().next());
            }
        }
    }

    /** Returns the prepared session for this exact live request and releases selector headers while preserving its response marker. */
    public synchronized Optional<SessionRequestSession> takeSessionForRequest(int messageId) {
        pruneExpired();
        SessionRequestMarker marker = requestMarkers.get(messageId);
        if (closed || marker == null || marker.session() == null) return Optional.empty();
        requestMarkers.put(messageId, new SessionRequestMarker(marker.profileId(), marker.authenticationGeneration(),
                marker.toolTypeName(), marker.createdAtMillis(), null, marker.before(), marker.rules()));
        return Optional.of(marker.session());
    }

    /** The Session profile (bind target included) this handler applied to the live request {@code messageId}, if any. */
    public synchronized Optional<String> sessionProfileId(int messageId) {
        SessionRequestMarker marker = requestMarkers.get(messageId);
        return closed || marker == null ? Optional.empty() : Optional.of(marker.profileId());
    }

    /** What the session wrote into the live request {@code messageId}; empty when no session was applied. */
    Optional<SessionWrites> sessionWrites(int messageId) {
        SessionRequestMarker marker;
        synchronized (this) { marker = closed ? null : requestMarkers.get(messageId); }
        return marker == null ? Optional.empty() : Optional.of(SessionWrites.of(profileName(marker.profileId()), marker.rules()));
    }

    /**
     * Auto Trigger changed or stopped this request after its session was applied: "Why this session" must show what
     * really went out. {@code sent} = the request as sent, null when it was stopped.
     */
    void noteTrigger(int messageId, String what, HttpRequest sent) {
        SessionDecisions log = decisions;
        if (log == null) return;
        byte[] bytes = sent == null ? null : SessionDecisions.capped(sent::toByteArray);
        log.update(messageId, entry -> entry.withOutcome(sent == null ? what : entry.outcome() + "; " + what, bytes));
    }

    private synchronized SessionRequestMarker takeGeneration(int messageId) {
        pruneExpired();
        return requestMarkers.remove(messageId);
    }

    private void pruneExpired() {
        long now = clock.millis();
        var iterator = requestMarkers.values().iterator();
        while (iterator.hasNext()) {
            if (now - iterator.next().createdAtMillis() < retentionMillis) {
                break;
            }
            iterator.remove();
        }
    }

    /** Releases pending request contexts when the extension unloads. */
    @Override
    public synchronized void close() {
        closed = true;
        requestMarkers.clear();
        synchronized (debugNotes) {
            debugNotes.clear();
            reloginNotes.clear();
            csrfHeaders.clear();
        }
    }

    private record SessionRequestMarker(String profileId, long authenticationGeneration,
                                        String toolTypeName, long createdAtMillis, SessionRequestSession session,
                                        BeforeSession before, List<InjectRule> rules) {
    }

    /**
     * A live request before and after the session was put in, so a resend starts again from the placeholders and values it
     * was written with. A body the session left alone is not kept.
     */
    private record BeforeSession(MutableHttpRequest before, MutableHttpRequest after) {
        static BeforeSession of(MutableHttpRequest before, RequestMutationResult after) {
            boolean sameBody = Objects.equals(before.body(), after.body());
            return new BeforeSession(new MutableHttpRequest(before.requestLine(), before.headers(), sameBody ? "" : before.body()),
                    new MutableHttpRequest(after.requestLine(), after.headers(), sameBody ? "" : after.body()));
        }

        /** {@code sent} with every part (line, header name, body) still as the session left it put back; parts others changed stay. */
        MutableHttpRequest restore(HttpRequest sent) {
            String line = sent.method() + " " + requestPath(sent) + " " + requestVersion(sent);
            String body = Objects.requireNonNullElse(sent.bodyToString(), "");
            Map<String, List<String>> now = byName(headerLines(sent)), left = byName(after.headers()), first = byName(before.headers());
            LinkedHashMap<String, List<String>> headers = new LinkedHashMap<>(now);
            first.forEach((name, lines) -> headers.putIfAbsent(name, List.of()));
            headers.replaceAll((name, lines) -> !name.equals("content-length")
                    && lines.equals(left.getOrDefault(name, List.of())) ? first.getOrDefault(name, List.of()) : lines);
            return new MutableHttpRequest(withoutVersion(line).equals(withoutVersion(after.requestLine())) ? before.requestLine() : line,
                    headers.values().stream().flatMap(List::stream).toList(), body.equals(after.body()) ? before.body() : body);
        }

        private static String withoutVersion(String line) {
            return line.substring(0, Math.max(0, line.lastIndexOf(' ')));
        }

        private static Map<String, List<String>> byName(List<String> lines) {
            return lines.stream().collect(Collectors.groupingBy(line -> line.substring(0, Math.max(0, line.indexOf(':')))
                    .strip().toLowerCase(java.util.Locale.ROOT), LinkedHashMap::new, Collectors.toList()));
        }
    }
}
