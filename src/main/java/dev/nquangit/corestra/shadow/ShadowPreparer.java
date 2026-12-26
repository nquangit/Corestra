package dev.nquangit.corestra.shadow;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthStore;
import dev.nquangit.corestra.auth.runtime.AuthEnsureResult;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.WireText;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.session.SessionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Turns a live request into the request an actor sends, the way Access Testing does: log the actor in when its state
 * is missing or stale ({@code AuthManager.ensureAuth}), strip the captured identity ({@code IdentityScrubber}: the names
 * the provider's rules and the actor's state set, plus the well-known identity names), then apply the actor's auth
 * ({@link AuthInjectionRuleRenderer}: provider rules, manual headers/cookies, AWS SigV4 last). An Anonymous profile only
 * strips. The {@code X-Corestra-User} header is always removed.
 */
public final class ShadowPreparer implements ShadowEngine.Preparer {
    private final AuthStore auth;
    private final Function<String, AuthEnsureResult> ensure;
    private final InjectionService injections;
    private final AuthInjectionRuleRenderer renderer;

    /**
     * @param auth       Auth Profiles and Providers
     * @param ensure     Auth Profile id → logged-in profile ({@code authManager.ensureAuth(id, "", Map.of(), STRICT)})
     * @param injections applies the rendered rules
     */
    public ShadowPreparer(AuthStore auth, Function<String, AuthEnsureResult> ensure, InjectionService injections,
                          AuthInjectionRuleRenderer renderer) {
        this.auth = Objects.requireNonNull(auth);
        this.ensure = Objects.requireNonNull(ensure);
        this.injections = Objects.requireNonNull(injections);
        this.renderer = Objects.requireNonNull(renderer);
    }

    @Override
    public ShadowRequest prepare(String actorId, ShadowRequest original) {
        AuthProfile profile = usableActor(auth, actorId);
        if (!profile.manualAuth()) {
            AuthEnsureResult ensured = ensure.apply(actorId);
            if (ensured.failed()) throw new IllegalStateException("login failed: " + ensured.reason());
            profile = ensured.updatedProfile().orElse(profile);
        }
        // As Access: a manual actor ignores any provider; an Anonymous one strips its provider's names.
        AuthProvider provider = profile.manualAuth() && !profile.anonymous() ? null
                : auth.authProvider(profile.anonymous() ? profile.anonymousOf() : profile.providerId()).orElse(null);
        List<InjectRule> rules = new ArrayList<>();
        if (!profile.anonymous()) rules.add(AuthInjectionRuleRenderer.stripCapturedIdentityRule(profile, provider));
        rules.addAll(renderer.render(profile, provider));
        List<String> headers = original.headers().stream().filter(line -> !isActorHeader(line)).toList();
        RequestMutationResult result = injections.apply(rules, Map.of(), new InjectionService.MutableHttpRequest(
                original.requestLine(), headers, original.body(), original.authority()));
        if (!result.problems().isEmpty()) {
            CorestraLog.warn(CorestraLog.Area.SHADOW, profile.name(), "Some auth rules did not change the replayed request",
                    String.join("\n", result.problems()));
        }
        String body = WireText.edited(original.body(), result.body());
        List<String> sentHeaders = result.headers().stream().map(line -> !body.equals(original.body()) && named(line, "Content-Length")
                ? "Content-Length: " + body.length() : WireText.keepBytes(line)).toList(); // one char = one byte
        return original.with(WireText.keepBytes(result.requestLine()), sentHeaders, body);
    }

    /** The stored Auth Profile; {@link IllegalStateException} with the reason when it is deleted, archived or disabled. */
    public static AuthProfile usableActor(AuthStore auth, String actorId) {
        AuthProfile profile = auth.authProfile(actorId).orElseThrow(() -> new IllegalStateException("Auth Profile was deleted"));
        String archived = auth.archivedReason(profile);
        if (!archived.isEmpty()) throw new IllegalStateException(archived);
        if (!profile.enabled()) throw new IllegalStateException("'" + profile.name() + "' is disabled");
        return profile;
    }

    /** Corestra's actor header and PwnFox's colour: routing hints for Burp, never for the target. */
    private static boolean isActorHeader(String line) {
        return named(line, SessionManager.ACTOR_HEADER) || named(line, SessionManager.PWNFOX_HEADER);
    }

    private static boolean named(String line, String name) {
        int colon = line.indexOf(':');
        return colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase(name);
    }
}
