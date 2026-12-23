package dev.nquangit.corestra.integration.watch;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.HttpRequestMutationAdapter;
import dev.nquangit.corestra.integration.SessionTrafficContexts;
import dev.nquangit.corestra.session.SessionGuard;
import dev.nquangit.corestra.session.SessionInjectionPlan;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionTrafficContext;
import dev.nquangit.corestra.watch.WatchDefinition;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * Accounts of multi-account watches: applies an Auth Profile's session to a probe the way a FIXED Manual Testing lane
 * does (the linked Session profile: {@link SessionManager#prepareInjectionRules} then
 * {@link SessionManager#prepareBoundSession}, rules applied in required mode) and detects which account sent a live
 * request.
 */
public final class WatchAccounts implements MontoyaWatchProbeClient.AccountSession {
    /** Tool the probe's session rules are rendered for (as Manual Testing's default). */
    static final String TOOL = "REPEATER";

    private final SessionManager sessions;
    private final InjectionService injections;
    private final Function<String, String> names;

    /**
     * @param sessions   session manager
     * @param injections injection service
     * @param names      Auth Profile id → name, null when deleted
     */
    public WatchAccounts(SessionManager sessions, InjectionService injections, Function<String, String> names) {
        this.sessions = Objects.requireNonNull(sessions);
        this.injections = Objects.requireNonNull(injections);
        this.names = Objects.requireNonNull(names);
    }

    @Override
    public HttpRequest apply(String authProfileId, HttpRequest probe) {
        String account = Objects.requireNonNullElse(names.apply(authProfileId), "(deleted profile)");
        SessionProfile profile = sessions.linkedProfile(authProfileId)
                .orElseThrow(() -> new IllegalStateException("no Session profile is linked to '" + account + "'"));
        String archived = sessions.archivedReason(profile);
        if (!archived.isEmpty()) throw new IllegalStateException(archived);
        if (!profile.enabled()) {
            throw new IllegalStateException("Session profile '" + profile.name() + "' of '" + account
                    + "' is disabled; enable it in Session Handler");
        }
        SessionTrafficContext traffic = SessionTrafficContexts.fromRequest(probe, TOOL);
        SessionGuard.enter();
        try {
            sessions.prepareInjectionRules(profile, traffic); // logs in when the session is missing or expired
        } finally {
            SessionGuard.exit();
        }
        SessionInjectionPlan plan = sessions.prepareBoundSession(profile.id(), traffic);
        CorestraLog.debug(CorestraLog.Area.WATCH, account, "Probe session applied", () -> CorestraLog.details(
                "Session profile", profile.name(), "Generation", plan.authenticationGeneration(), "Rules", plan.rules().size()));
        if (plan.rules().isEmpty()) return probe;
        return HttpRequestMutationAdapter.apply(probe, injections.applyRequired(plan.rules(), Map.of(),
                new InjectionService.MutableHttpRequest(probe.method() + " " + probe.path() + " " + probe.httpVersion(),
                        probe.headers().stream().map(h -> h.name() + ": " + h.value()).toList(), probe.bodyToString())));
    }

    /** The linked Session profile of the account, or the profile it is bound to (named in {@code boundFrom}). */
    @Override
    public dev.nquangit.corestra.watch.WatchProbeClient.ProbeSession probeSession(String authProfileId) {
        SessionProfile own = sessions.linkedProfile(authProfileId).orElse(null);
        if (own == null) return null;
        SessionProfile used = sessions.boundTarget(own.id()).orElse(null);
        return used == null ? new dev.nquangit.corestra.watch.WatchProbeClient.ProbeSession(own.id(), own.name(), null)
                : new dev.nquangit.corestra.watch.WatchProbeClient.ProbeSession(used.id(), used.name(), own.name());
    }

    /**
     * The account of {@code watch} that sent a live request, or null.
     *
     * @param watch       watch
     * @param headerLines the live request's header lines
     * @param messageId   Burp message id (for the session the Session Handler applied), or -1
     * @param liveSession message id → Session profile id the Session Handler used for it (may be null)
     */
    public String triggering(WatchDefinition watch, List<String> headerLines, int messageId,
                             IntFunction<Optional<String>> liveSession) {
        if (watch == null || watch.actors().isEmpty()) return null;
        String sessionAccount = null;
        if (liveSession != null && messageId >= 0) {
            sessionAccount = liveSession.apply(messageId)
                    .flatMap(id -> sessions.profiles().stream().filter(p -> p.id().equals(id)).findFirst())
                    .filter(SessionProfile::usesLinkedAuthProfile).map(SessionProfile::linkedAuthProfileId).orElse(null);
        }
        return triggering(watch.actors(), headerLines, names, sessionAccount);
    }

    /** Pure detection: the {@link SessionManager#ACTOR_HEADER} names the account, else the session's account. */
    static String triggering(List<String> actors, List<String> headerLines, Function<String, String> names,
                             String sessionAccount) {
        for (String line : headerLines == null ? List.<String>of() : headerLines) {
            int colon = line.indexOf(':');
            if (colon <= 0 || !line.substring(0, colon).strip().equalsIgnoreCase(SessionManager.ACTOR_HEADER)) continue;
            String user = line.substring(colon + 1).strip().toLowerCase(Locale.ROOT);
            for (String actor : actors) {
                String name = names.apply(actor);
                if (name != null && name.strip().toLowerCase(Locale.ROOT).equals(user)) return actor;
            }
        }
        return sessionAccount != null && actors.contains(sessionAccount) ? sessionAccount : null;
    }
}
