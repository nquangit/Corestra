package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.flow.StepTriggerRule;
import dev.nquangit.corestra.flow.execution.ExecutionContext;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.session.SessionBindingException;
import dev.nquangit.corestra.session.SessionExecutionBinding;
import dev.nquangit.corestra.session.SessionInjectionFingerprint;
import dev.nquangit.corestra.session.SessionInjectionPlan;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionRequestSession;
import dev.nquangit.corestra.session.SessionTrafficContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntFunction;

/** Carries the initiating session across trigger phases and validates every actual send. */
public final class SessionFlowBindingService {
    /** Run metadata: the injection rules, with values, read from the triggering request. */
    private static final String REQUEST_RULES = "corestra.requestSession.rules";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final SessionManager manager;
    private final InjectionService injections;
    private final IntFunction<Optional<SessionRequestSession>> liveSessions;

    /** Creates a binding boundary using the session handler's bounded live-request registry. */
    public SessionFlowBindingService(SessionManager manager, InjectionService injections,
                                     IntFunction<Optional<SessionRequestSession>> liveSessions) {
        this.manager = Objects.requireNonNull(manager);
        this.injections = Objects.requireNonNull(injections);
        this.liveSessions = Objects.requireNonNull(liveSessions);
    }

    /** Finds the session captured for this exact Burp message ID, never by host/path or thread. */
    public Optional<SessionRequestSession> liveSession(int messageId) { return liveSessions.apply(messageId); }

    /** The Auth Profile behind the session applied to the triggering request; blank when its profile is standalone. */
    String linkedAuthProfileId(SessionRequestSession source) {
        return manager.profiles().stream().filter(profile -> profile.id().equals(source.profileId()))
                .map(profile -> profile.linkedAuthProfileId()).findFirst().orElse("");
    }

    /** Binds an execution after checking that the initiating session is still the same valid session. */
    public ExecutionContext bind(ExecutionContext context, SessionRequestSession source, StepTriggerRule rule) {
        try {
            SessionTrafficContext origin = source.originalTraffic();
            SessionInjectionPlan current = manager.prepareBoundSession(source.profileId(), origin);
            if (!SessionInjectionFingerprint.sameSession(source.fingerprint(), fingerprint(current))) throw new SessionBindingException("Initiating session changed before the flow started");
            return bound(context, current, origin, rule, Map.of());
        } catch (SessionBindingException exception) { throw exception; }
        catch (RuntimeException exception) { throw new SessionBindingException("Could not bind the initiating session"); }
    }

    /**
     * Binds an execution to the session the triggering request itself carries. The rules live in the run's own
     * metadata: no Session profile is involved, so nothing outside the run can change or invalidate them.
     */
    public ExecutionContext bindRequestSession(ExecutionContext context, List<InjectRule> rules,
                                               SessionTrafficContext origin, StepTriggerRule rule) {
        try {
            return bound(context, new SessionInjectionPlan("request:" + rule.sessionProviderId(), 0, rules), origin, rule,
                    Map.of(REQUEST_RULES, MAPPER.writeValueAsString(rules)));
        } catch (JsonProcessingException | RuntimeException exception) {
            throw new SessionBindingException("Could not bind the triggering request's own session");
        }
    }

    private ExecutionContext bound(ExecutionContext context, SessionInjectionPlan plan, SessionTrafficContext origin,
                                   StepTriggerRule rule, Map<String, String> extra) {
        String host = origin.host();
        if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
        List<String> allowed = new ArrayList<>();
        allowed.add(SessionExecutionBinding.normalizeOrigin(origin.scheme() + "://" + host + ":" + origin.port()));
        allowed.addAll(rule.sessionOrigins());
        var binding = new SessionExecutionBinding(plan.profileId(), plan.authenticationGeneration(),
                fingerprint(plan), origin.toolTypeName(), allowed);
        Map<String, String> metadata = new LinkedHashMap<>(context.metadata());
        metadata.putAll(binding.metadata());
        metadata.putAll(extra);
        return new ExecutionContext(context.runId(), context.flowId(), metadata, context.variables(),
                context.aggregationBuffer(), context.stepHistory(), context.startedAtEpochMillis(), context.completedAtEpochMillis());
    }

    /** Validates destination, enabled state, TTL, complete rules and auth epoch without re-login. */
    public SessionInjectionPlan validate(ExecutionContext context, HttpRequest request) {
        var binding = SessionExecutionBinding.read(context);
        SessionTrafficContext traffic = SessionTrafficContexts.fromRequest(request, binding.tool());
        binding.requireDestination(traffic);
        String own = context.metadata().get(REQUEST_RULES);
        if (own != null) {
            try {
                return new SessionInjectionPlan(binding.profileId(), 0, List.of(MAPPER.readValue(own, InjectRule[].class)));
            } catch (JsonProcessingException exception) { throw new SessionBindingException("Invalid execution binding"); }
        }
        SessionInjectionPlan plan = manager.prepareBoundSession(binding.profileId(), traffic);
        if (plan.authenticationGeneration() != binding.generation()
                || !SessionInjectionFingerprint.sameSession(binding.fingerprint(), fingerprint(plan))) {
            throw new SessionBindingException("Authentication changed during this flow; start a new run with the current session"
                    + manager.lastAuthChange(binding.profileId()).map(cause -> "; cause: " + cause.describe()).orElse(""));
        }
        return plan;
    }

    /** Applies the bound session after ordinary step injection, so stored auth cannot override it. */
    public HttpRequest apply(ExecutionContext context, HttpRequest request) {
        try {
            var plan = validate(context, request);
            var mutable = new InjectionService.MutableHttpRequest(request.method() + " " + request.path() + " "
                    + request.httpVersion(), request.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), request.bodyToString());
            HttpRequest prepared = HttpRequestMutationAdapter.apply(request, injections.applyRequired(plan.rules(), Map.of(), mutable));
            validate(context, prepared);
            return prepared;
        } catch (SessionBindingException exception) { throw exception; }
        catch (RuntimeException exception) { throw new SessionBindingException("Bound session injection failed; request was not sent: " + exception.getMessage()); }
    }

    private String fingerprint(SessionInjectionPlan plan) { return SessionInjectionFingerprint.of(plan); }
}
