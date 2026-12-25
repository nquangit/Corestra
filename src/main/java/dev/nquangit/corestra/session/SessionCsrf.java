package dev.nquangit.corestra.session;

import dev.nquangit.corestra.diagnostics.CorestraLog;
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

/** CSRF tokens per Session profile and login: another login starts empty. Runtime only. */
public final class SessionCsrf {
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

    private CsrfTokens tokens(String profileId, long login) {
        return held.compute(profileId, (id, old) -> old != null && old.generation() == login ? old
                : new Held(login, new CsrfTokens(injections))).tokens();
    }

    /** {@code request} with this session's tokens in its CSRF fields; the same instance when nothing changes. */
    public CsrfTokens.Applied apply(String profileId, String host, MutableHttpRequest request) {
        CsrfFields config = fields.apply(profileId);
        if (!config.enabled()) return new CsrfTokens.Applied(request, List.of(), List.of());
        CsrfTokens.Applied applied = tokens(profileId, generation.applyAsLong(profileId)).apply(config, host, request);
        String line = request.requestLine();
        if (!applied.replaced().isEmpty()) CorestraLog.info(CorestraLog.Area.SESSION, names.apply(profileId),
                "CSRF token replaced: " + String.join(", ", applied.replaced()), CorestraLog.details("Request", line, "Host", host));
        if (!applied.missing().isEmpty()) CorestraLog.warn(CorestraLog.Area.SESSION, names.apply(profileId),
                "CSRF token not replaced, request sent as written: " + String.join("; ", applied.missing()),
                CorestraLog.details("Request", line, "Host", host));
        return applied;
    }

    /** Remembers the tokens of a response to a request sent with login {@code login}; one of an older login is ignored. */
    public void learn(String profileId, long login, String host, String target, List<String> headers, String body) {
        CsrfFields config = fields.apply(profileId);
        if (!config.enabled() || generation.applyAsLong(profileId) != login) return;
        Set<String> found = tokens(profileId, login).learn(config, host, target, headers, body);
        if (!found.isEmpty()) CorestraLog.debug(CorestraLog.Area.SESSION, names.apply(profileId), "CSRF token received: "
                + String.join(", ", found), () -> CorestraLog.details("Page", target, "Host", host));
    }

    /** Whether the profile's Auth Provider replaces CSRF tokens. */
    public boolean enabled(String profileId) {
        return fields.apply(profileId).enabled();
    }
}
