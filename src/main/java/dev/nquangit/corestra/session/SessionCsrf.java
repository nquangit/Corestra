package dev.nquangit.corestra.session;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import dev.nquangit.corestra.http.csrf.CsrfTokens;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** CSRF tokens per Session profile and login: another login starts empty. Runtime only. */
public final class SessionCsrf {
    /** On a request: send its CSRF fields as written, whatever its value (to test a wrong token). Never reaches the target. */
    public static final String KEEP_HEADER = "X-Corestra-Csrf";

    private record Held(long generation, CsrfTokens tokens) { }

    private final Function<String, CsrfFields> fields;
    private final ToLongFunction<String> generation;
    private final Function<String, String> names;
    private final InjectionService injections = new InjectionService();
    private final Map<String, Held> held = new ConcurrentHashMap<>();

    /** {@code fields}, {@code generation} and {@code names} answer per Session profile id. */
    SessionCsrf(Function<String, CsrfFields> fields, ToLongFunction<String> generation, Function<String, String> names) {
        this.fields = fields;
        this.generation = generation;
        this.names = names;
    }

    /** The store of login {@code login} or, when that is over, of the newer one. */
    private Held held(String profileId, long login) {
        return held.compute(profileId, (id, old) -> old != null && old.generation() >= login ? old : new Held(login, new CsrfTokens(injections)));
    }

    /**
     * {@code request}, about to be sent, with this session's tokens in its CSRF fields; the same instance when nothing changes.
     * {@code rules} = the injection rules that run next: a field one of them overwrites is theirs. {@code browser} = the browser
     * wrote the request, so a token this session received stays. {@code sending} false = it is only shown: nothing is logged
     * and no token counts as used.
     */
    public CsrfTokens.Applied apply(String profileId, String host, MutableHttpRequest request, List<InjectRule> rules,
                                    boolean browser, boolean sending) {
        CsrfFields config = fields.apply(profileId);
        List<String> headers = request.headers().stream()
                .filter(line -> !line.regionMatches(true, 0, KEEP_HEADER + ":", 0, KEEP_HEADER.length() + 1)).toList();
        if (headers.size() < request.headers().size()) return new CsrfTokens.Applied(
                new MutableHttpRequest(request.requestLine(), headers, request.body()), List.of(),
                config.enabled() ? List.of("fields sent as written (" + KEEP_HEADER + ")") : List.of(), List.of());
        if (!config.enabled()) return new CsrfTokens.Applied(request, List.of(), List.of(), List.of());
        CsrfTokens.Applied applied = held(profileId, generation.applyAsLong(profileId)).tokens().apply(config, host, request,
                (target, name) -> rules.stream().anyMatch(rule -> rule.writeStrategy() == InjectRule.WriteStrategy.OVERWRITE
                        && (rule.target() == target && name.equalsIgnoreCase(rule.targetSelector())
                        || target == InjectRule.Target.REQUEST_COOKIE && rule.target() == InjectRule.Target.REQUEST_HEADER
                        && "cookie".equalsIgnoreCase(rule.targetSelector()))),
                browser, sending);
        if (!sending) return applied;
        String line = request.requestLine();
        if (!applied.replaced().isEmpty()) CorestraLog.info(CorestraLog.Area.SESSION, names.apply(profileId),
                "CSRF token replaced: " + String.join(", ", applied.replaced()), CorestraLog.details("Request", line, "Host", host));
        if (!applied.kept().isEmpty()) CorestraLog.debug(CorestraLog.Area.SESSION, names.apply(profileId),
                "CSRF token " + String.join(", ", applied.kept()), () -> CorestraLog.details("Request", line, "Host", host));
        if (!applied.missing().isEmpty()) CorestraLog.warn(CorestraLog.Area.SESSION, names.apply(profileId),
                "CSRF field sent as written: " + String.join("; ", applied.missing()),
                CorestraLog.details("Request", line, "Host", host));
        return applied;
    }

    /** {@code applied} as the value of the {@link #KEEP_HEADER} shown on the response, where the request is shown as typed; blank = nothing to say. */
    public static String shown(CsrfTokens.Applied applied) {
        return Stream.of(applied.replaced().isEmpty() ? "" : "replaced " + String.join(", ", applied.replaced())
                                + "; add the request header " + KEEP_HEADER + ": keep to send your own value",
                        applied.missing().isEmpty() ? "" : "sent as written: " + String.join("; ", applied.missing()),
                        String.join("; ", applied.kept()))
                .filter(part -> !part.isEmpty()).collect(Collectors.joining(" | ")).replaceAll("[^ -~]", "?");
    }

    /** Remembers the tokens of a response to a request ({@code sent} = its header lines) of login {@code login}; one of an older login is ignored. */
    public void learn(String profileId, long login, String host, String target, List<String> sent, List<String> headers, String body) {
        CsrfFields config = fields.apply(profileId);
        if (!config.enabled() || generation.applyAsLong(profileId) != login) return;
        Held held = held(profileId, login);
        if (held.generation() != login) return;
        Set<String> found = held.tokens().learn(config, host, target, sent, headers, body);
        if (!found.isEmpty()) CorestraLog.debug(CorestraLog.Area.SESSION, names.apply(profileId), "CSRF token received: "
                + String.join(", ", found), () -> CorestraLog.details("Page", target, "Host", host));
    }

    /** Whether the profile's Auth Provider replaces CSRF tokens. */
    public boolean enabled(String profileId) {
        return fields.apply(profileId).enabled();
    }
}
