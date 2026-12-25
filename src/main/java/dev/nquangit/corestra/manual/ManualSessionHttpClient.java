package dev.nquangit.corestra.manual;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.*;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.session.*;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Isolates manual runs while applying project scope, selection and bound-session checks before every send. */
public final class ManualSessionHttpClient implements HttpClient {
    private final HttpClient delegate;
    private final SessionManager manager;
    private final SessionSelectionService selector;
    private final InjectionService injections;
    private final SessionFlowBindingService bindings;
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private volatile ManualWatchHook watch;

    /** Late-binds the Watch hook run around every final manual send; null removes it. */
    public void setWatchHook(ManualWatchHook hook) { watch = hook; }

    /** Builds a manual boundary around the project routing transport, never around live HTTP handlers. */
    public ManualSessionHttpClient(HttpClient delegate, SessionManager manager, SessionSelectionService selector, InjectionService injections) {
        this.delegate = Objects.requireNonNull(delegate); this.manager = Objects.requireNonNull(manager);
        this.selector = Objects.requireNonNull(selector); this.injections = Objects.requireNonNull(injections);
        bindings = new SessionFlowBindingService(manager, injections, id -> Optional.empty());
    }

    /** Opens a bounded-lifetime run; callers must close it even on cancellation/failure. */
    public Run begin(String runId, ManualRunOptions options, Map<String, String> previousBinding, AtomicBoolean cancelled) {
        Run run = new Run(runId, options, previousBinding, cancelled);
        if (runs.putIfAbsent(runId, run) != null) throw new IllegalStateException("Manual run already active");
        return run;
    }

    /** A single sequential run and its optional pinned session; never persisted. */
    public final class Run implements AutoCloseable {
        private final String id;
        private final ManualRunOptions options;
        private final AtomicBoolean cancelled;
        private Map<String, String> binding;
        private SessionInjectionPlan currentPlan;
        /** What happened to the CSRF fields of the request being sent, for its response; blank = nothing. */
        private String csrf = "";
        private Run(String id, ManualRunOptions options, Map<String, String> previous, AtomicBoolean cancelled) {
            this.id = id; this.options = options; this.cancelled = cancelled;
            binding = previous == null ? Map.of() : Map.copyOf(previous);
        }
        /** Returns runtime binding metadata for an explicit continuation with unchanged options. */
        public Map<String, String> binding() { return binding; }
        /** Removes the runtime registration on completion or cancellation. */
        @Override public void close() { runs.remove(id, this); currentPlan = null; }
        private void check() {
            if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new SessionBindingException("Manual run cancelled");
        }
        private String boundProfile() {
            return SessionExecutionBinding.read(new ExecutionContext(id, id, binding, Map.of(), "", Map.of(), 0, 0)).profileId();
        }
        private ExecutionContext bound(ExecutionContext context) {
            Map<String, String> metadata = new LinkedHashMap<>(context.metadata()); metadata.putAll(binding);
            return new ExecutionContext(context.runId(), context.flowId(), metadata, context.variables(), context.aggregationBuffer(),
                    context.stepHistory(), context.startedAtEpochMillis(), context.completedAtEpochMillis());
        }
    }

    private Run run(ExecutionContext context) {
        Run run = runs.get(context.runId());
        if (run == null) throw new SessionBindingException("Manual execution context is closed or missing");
        run.check(); return run;
    }

    @Override public HttpRequest prepareForExecution(HttpRequest request, ExecutionContext context) {
        try { return prepare(request, context); }
        catch (SessionBindingException refused) { throw refused(refused, request); }
        catch (dev.nquangit.corestra.interaction.InteractionAbortedException aborted) { throw aborted; }
        catch (RuntimeException failed) {
            log(CorestraLog.Level.ERROR, "Manual session preparation failed; request was not sent",
                    () -> CorestraLog.details("Request", describe(request), "Error", CorestraLog.describe(failed)));
            throw new SessionBindingException("Manual session preparation failed; request was not sent");
        }
    }

    /** One-line session summary of a lane run for the Log: mode, profile, and the pinned generation when bound. */
    String sessionSummary(ManualRunOptions options, Map<String, String> binding) {
        try {
            if (binding != null && !binding.isEmpty()) {
                var bound = SessionExecutionBinding.read(ExecutionContext.start("log", "", binding, 0));
                return "pinned to '" + profileName(bound.profileId()) + "' (generation " + bound.generation() + ")";
            }
            return switch (options.mode()) {
                case NONE -> "no session";
                case FIXED -> "fixed '" + profileName(options.profileId()) + "' (pinned on first send)";
                case ASK -> "ask (pinned on first send)";
                case SCOPED -> "scoped by project rules";
            };
        } catch (RuntimeException unreadable) {
            return String.valueOf(options.mode());
        }
    }

    private String profileName(String profileId) {
        return manager.profiles().stream().filter(p -> p.id().equals(profileId)).map(SessionProfile::name)
                .findFirst().orElse("(deleted)");
    }

    /** Every run of an actor goes on with the session of its first send, so running again alone cannot help. */
    private static final String RESET_FIRST = "right-click the actor and choose Reset this actor (or Run menu > Reset runtime), then run from the first step";

    /** Logs a refused send as an ERROR naming the reason (cancellation is not an error) and returns it, with Manual Testing's advice, for rethrow. */
    private static SessionBindingException refused(SessionBindingException refused, HttpRequest request) {
        String reason = refused.getMessage() == null ? "" : refused.getMessage().replace(SessionBindingException.PREFIX, "")
                .replace(SessionBindingException.START_NEW_RUN, RESET_FIRST);
        if (!reason.equals("Manual run cancelled")) {
            log(CorestraLog.Level.ERROR, "Request not sent: " + reason, () -> CorestraLog.details("Request", describe(request)));
        }
        return new SessionBindingException(reason);
    }

    private static String describe(HttpRequest request) {
        try { return request.method() + " " + request.path(); }
        catch (RuntimeException unavailable) { return ""; }
    }

    private static void log(CorestraLog.Level level, String message, java.util.function.Supplier<String> details) {
        if (!CorestraLog.isEnabled(level)) return;
        try { CorestraLog.report(level, CorestraLog.Area.MANUAL_TESTING, "Manual Testing", message, details.get()); }
        catch (RuntimeException ignored) { /* Logging must not change a manual send. */ }
    }

    /** Removes captured identity (Authorization, token parameters, session-like cookies) the way an Anonymous profile does. */
    private static final dev.nquangit.corestra.flow.rule.InjectRule STRIP_IDENTITY = new dev.nquangit.corestra.flow.rule.InjectRule(
            "strip-captured-identity", "Strip captured identity", true, dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_STRIP_IDENTITY, "",
            dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.STATIC, "", new dev.nquangit.corestra.http.inject.IdentityScrubber().config(),
            dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy.OVERWRITE, List.of());

    private HttpRequest prepare(HttpRequest request, ExecutionContext context) {
        Run run = run(context); run.currentPlan = null; run.csrf = "";
        // Before the session: the actor's own session then adds its identity to a request without the capturer's.
        if (run.options.stripIdentity()) request = HttpRequestMutationAdapter.apply(request, injections.applyRequired(List.of(STRIP_IDENTITY), Map.of(),
                new InjectionService.MutableHttpRequest(request.method() + " " + request.path() + " " + request.httpVersion(),
                        request.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), request.bodyToString())));
        HttpRequest original = request;
        if (!run.binding.isEmpty()) {
            ExecutionContext bound = run.bound(context);
            String profile = SessionExecutionBinding.read(bound).profileId();
            return bindings.apply(bound, csrf(profile, request, manager.csrf().enabled(profile) ? bindings.validate(bound, request).rules()
                    : List.of(), context));
        }
        if (run.options.mode() == ManualRunOptions.Mode.NONE) return request;
        SessionTrafficContext traffic = SessionTrafficContexts.fromRequest(request, run.options.tool());
        var config = selector.configuration();
        SessionInjectionPlan plan;
        boolean pin = run.options.mode() == ManualRunOptions.Mode.FIXED || run.options.mode() == ManualRunOptions.Mode.ASK;
        String stripHeader = "";
        if (run.options.mode() == ManualRunOptions.Mode.ASK) plan = selector.chooseExisting(traffic, 300);
        else if (run.options.mode() == ManualRunOptions.Mode.SCOPED && config.matches(traffic)) {
            plan = selector.choose(traffic, config); pin = true; stripHeader = config.stripHeader();
        } else {
            SessionProfile profile = run.options.mode() == ManualRunOptions.Mode.FIXED
                    ? manager.profiles().stream().filter(p -> p.id().equals(run.options.profileId()) && p.enabled()).findFirst()
                            .orElseThrow(() -> new SessionBindingException("Selected Session Profile is disabled or missing"))
                    : manager.selectProfile(traffic).profile().orElse(null);
            if (profile == null) {
                manager.requireNoUnmatchedActor(traffic);
                return request;
            }
            SessionGuard.enter();
            try { plan = manager.prepareInjectionRules(profile, traffic); }
            finally { SessionGuard.exit(); }
            boolean configured = profile.usesLinkedAuthProfile() || profile.injectionRules().stream().anyMatch(r -> r.enabled() && r.allowsTool(traffic.toolTypeName()));
            if (configured || pin) plan = pin ? manager.prepareBoundSession(profile.id(), traffic) : manager.prepareScopedSession(profile.id(), traffic);
        }
        run.check();
        if (pin) {
            var rule = new StepTriggerRule(true, List.of(), List.of(), StepTriggerRule.ExecutionScope.FULL_FLOW, "", true, run.options.additionalOrigins());
            ExecutionContext bound = bindings.bind(context, new SessionRequestSession(plan, traffic), rule);
            run.binding = SessionExecutionBinding.read(bound).metadata();
            SessionInjectionPlan pinned = plan;
            log(CorestraLog.Level.INFO, "Session pinned: '" + profileName(pinned.profileId()) + "' (generation "
                    + pinned.authenticationGeneration() + ")", () -> CorestraLog.details("Request", describe(original),
                    "Mode", run.options.mode(), "Tool", run.options.tool()));
            if (!stripHeader.isBlank()) request = request.withRemovedHeader(stripHeader);
            return bindings.apply(bound, csrf(plan.profileId(), request, plan.rules(), context));
        }
        run.currentPlan = plan;
        SessionInjectionPlan applied = plan;
        log(CorestraLog.Level.DEBUG, "Session applied", () -> CorestraLog.details("Request", describe(original),
                "Profile", profileName(applied.profileId()), "Generation", applied.authenticationGeneration(),
                "Rules", applied.rules().size()));
        request = csrf(plan.profileId(), request, plan.rules(), context);
        if (plan.rules().isEmpty()) return request;
        return HttpRequestMutationAdapter.apply(request, injections.applyRequired(plan.rules(), Map.of(),
                new InjectionService.MutableHttpRequest(request.method() + " " + request.path() + " " + request.httpVersion(),
                        request.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), request.bodyToString())));
    }

    /** The session's own CSRF tokens go in before its rules, as in live traffic. */
    private HttpRequest csrf(String profileId, HttpRequest request, List<dev.nquangit.corestra.flow.rule.InjectRule> rules, ExecutionContext context) {
        var before = new InjectionService.MutableHttpRequest(request.method() + " " + request.path() + " " + request.httpVersion(),
                request.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), request.bodyToString());
        boolean sending = !context.metadata().containsKey(dev.nquangit.corestra.flow.execution.StepExecutor.RENDER_ONLY_STEP);
        var applied = manager.csrf().apply(profileId, csrfHost(request), before, rules, false, sending);
        if (sending) run(context).csrf = dev.nquangit.corestra.session.SessionCsrf.shown(applied);
        var after = applied.request();
        return after == before ? request : HttpRequestMutationAdapter.apply(request,
                dev.nquangit.corestra.http.inject.RequestMutationResult.of(after.requestLine(), after.headers(), after.body(), List.of()));
    }

    private void learnCsrf(SessionInjectionPlan plan, HttpRequest request, HttpResponse response) {
        if (plan == null || response == null || !manager.csrf().enabled(plan.profileId())) return;
        List<String> headers = response.headers().stream().map(h -> h.name() + ": " + h.value()).toList();
        manager.csrf().learn(plan.profileId(), plan.authenticationGeneration(), csrfHost(request), request.path(),
                request.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), headers,
                dev.nquangit.corestra.http.csrf.CsrfTokens.readsBody(headers)
                        ? dev.nquangit.corestra.integration.HttpMessageSnapshots.response(response, List.of()).body() : "");
    }

    private static String csrfHost(HttpRequest request) {
        return dev.nquangit.corestra.http.csrf.CsrfTokens.host(request.httpService().host(), request.httpService().port());
    }

    /** The session a hand-edited request still carries: the lane's, when injecting it again would change nothing. Else null. */
    private SessionInjectionPlan carriedSession(Run run, HttpRequest request) {
        try {
            SessionTrafficContext traffic = SessionTrafficContexts.fromRequest(request, run.options.tool());
            String id = !run.binding.isEmpty() ? run.boundProfile() : switch (run.options.mode()) {
                case FIXED -> run.options.profileId();
                case SCOPED -> manager.selectProfile(traffic).profile().map(SessionProfile::id).orElse("");
                default -> "";
            };
            if (id.isEmpty() || !manager.csrf().enabled(id)) return null;
            SessionInjectionPlan plan = manager.prepareScopedSession(id, traffic);
            var sent = new InjectionService.MutableHttpRequest(request.method() + " " + request.path() + " " + request.httpVersion(),
                    request.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), request.bodyToString());
            var again = injections.apply(plan.rules(), Map.of(), sent);
            return again.requestLine().equals(sent.requestLine()) && again.headers().equals(sent.headers())
                    && again.body().equals(sent.body()) ? plan : null;
        } catch (RuntimeException noSession) { return null; }
    }

    @Override public HttpResponse send(HttpRequest request) { throw new SessionBindingException("Manual requests require a registered execution context"); }

    @Override public HttpResponse send(HttpRequest request, HttpSendMode mode, ExecutionContext context) {
        try {
            Run run = run(context);
            String csrf = run.csrf;
            run.csrf = "";
            HttpResponse response = checkedSend(request, mode, context);
            String header = dev.nquangit.corestra.session.SessionCsrf.KEEP_HEADER;
            if (response != null && response.headers().stream().anyMatch(h -> h.name().equalsIgnoreCase(header)))
                response = response.withRemovedHeader(header); // the target must not speak for Corestra
            return csrf.isEmpty() || response == null ? response : response.withAddedHeader(header, csrf);
        }
        catch (SessionBindingException refused) { throw refused(refused, request); }
    }

    private HttpResponse checkedSend(HttpRequest request, HttpSendMode mode, ExecutionContext context) {
        Run run = run(context);
        // A request edited at a breakpoint is sent as the tester wrote it: no session check, no live extraction (its answer may still bring a CSRF token).
        boolean exact = "true".equals(context.metadata().get(dev.nquangit.corestra.flow.execution.StepExecutor.SEND_EXACT));
        SessionInjectionPlan sentPlan = exact ? null : run.currentPlan;
        if (!exact && !run.binding.isEmpty()) sentPlan = bindings.validate(run.bound(context), request);
        else if (!exact && run.currentPlan != null && !run.currentPlan.rules().isEmpty()) {
            var actual = manager.prepareScopedSession(run.currentPlan.profileId(), SessionTrafficContexts.fromRequest(request, run.options.tool()));
            if (!SessionInjectionFingerprint.sameSession(SessionInjectionFingerprint.of(run.currentPlan), SessionInjectionFingerprint.of(actual)))
                throw new SessionBindingException("Session changed while preparing the manual request");
        }
        run.check();
        SessionGuard.enter();
        try {
            ManualWatchHook hook = watch;
            HttpResponse response = hook == null ? delegate.send(request, mode)
                    : hook.around(context.runId(), request, () -> delegate.send(request, mode));
            SessionInjectionPlan plan = sentPlan;
            if (exact) learnCsrf(carriedSession(run, request), request, response);
            if (plan != null) {
                try {
                    var rules = manager.liveExtractionRules(plan.profileId(), run.options.tool());
                    if (Thread.currentThread().isInterrupted()) return response;
                    learnCsrf(plan, request, response);
                    if (rules.isEmpty()) return response;
                    if (!plan.rules().isEmpty()) {
                        var current = manager.prepareScopedSession(plan.profileId(), SessionTrafficContexts.fromRequest(request, run.options.tool()));
                        if (!SessionInjectionFingerprint.sameSession(SessionInjectionFingerprint.of(plan), SessionInjectionFingerprint.of(current))) return response;
                    }
                    if (Thread.currentThread().isInterrupted()) return response;
                    manager.applyExtractionRulesIfCurrent(plan.profileId(), plan.authenticationGeneration(),
                            SessionTrafficContexts.fromRequest(request, run.options.tool()),
                            dev.nquangit.corestra.integration.HttpMessageSnapshots.request(request, rules),
                            dev.nquangit.corestra.integration.HttpMessageSnapshots.response(response, rules));
                    log(CorestraLog.Level.DEBUG, "Live extraction applied", () -> CorestraLog.details("Request", describe(request),
                            "Profile", profileName(plan.profileId()), "Generation", plan.authenticationGeneration(),
                            "Rules", rules.stream().map(r -> r.targetVariableName()).collect(java.util.stream.Collectors.joining(", "))));
                } catch (RuntimeException ignored) { /* Extraction must not discard a response already received. */ }
            }
            return response;
        } finally { SessionGuard.exit(); }
    }

}
