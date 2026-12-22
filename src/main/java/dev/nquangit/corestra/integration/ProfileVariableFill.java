package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.persistence.ProfileVariableConfig;
import dev.nquangit.corestra.session.RequestTemplateRenderer;
import dev.nquangit.corestra.session.SessionTrafficContext;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** Fills {@code {{profile.*}}} in live Repeater, Intruder and (when switched on, for allowed hosts) Proxy requests. */
public final class ProfileVariableFill {
    private final Supplier<ProfileVariableConfig> config;
    private volatile Unfilled lastUnfilled;
    private volatile Runnable unfilledListener = () -> { };

    public ProfileVariableFill(Supplier<ProfileVariableConfig> config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * A Proxy request whose placeholder was sent as it is.
     *
     * @param placeholder the first one, e.g. {@code {{profile.alice.auth.token}}}
     * @param settings settings at that time; a note about other settings is out of date
     */
    public record Unfilled(String placeholder, String host, ProfileVariableConfig settings) { }

    /** The request to send, or why it must not be sent. */
    record Result(HttpRequest request, String problem, Set<String> warnings) { }

    /** The last Proxy request left as it was under the current settings, or null. */
    public Unfilled lastUnfilled() {
        Unfilled last = lastUnfilled;
        return last != null && last.settings().equals(config.get()) ? last : null;
    }

    /** Runs (on the traffic thread) when {@link #lastUnfilled} names another placeholder or host. */
    public void setUnfilledListener(Runnable listener) {
        unfilledListener = Objects.requireNonNull(listener, "listener");
    }

    /** {@code request} filled, unchanged when it has no placeholder or its tool or host is not allowed, or a problem. */
    Result fill(HttpRequest request, SessionTrafficContext context, long now) {
        String path = Objects.requireNonNullElse(request.path(), "/");
        List<String> sent = request.headers().stream().map(header -> header.name() + ": " + header.value()).toList();
        String placeholder = RequestTemplateRenderer.firstProfilePlaceholder(path);
        for (String header : sent) {
            if (placeholder == null) placeholder = RequestTemplateRenderer.firstProfilePlaceholder(header);
        }
        if (placeholder == null) placeholder = RequestTemplateRenderer.firstProfilePlaceholder(context.body());
        if (placeholder == null) return new Result(request, null, Set.of());
        ProfileVariableConfig settings = config.get();
        if (!settings.allows(context.toolTypeName(), context.burpInScope(), context.host())) {
            if ("PROXY".equalsIgnoreCase(context.toolTypeName())) {
                Unfilled unfilled = new Unfilled(placeholder, context.host(), settings);
                if (!unfilled.equals(lastUnfilled)) {
                    lastUnfilled = unfilled;
                    unfilledListener.run();
                }
            }
            return new Result(request, null, Set.of());
        }
        try {
            ProfileValues.Values values = ProfileValues.over(Map.of());
            Set<String> problems = new LinkedHashSet<>();
            boolean form = sent.stream().map(line -> line.toLowerCase(Locale.ROOT))
                    .anyMatch(line -> line.startsWith("content-type:") && line.contains("x-www-form-urlencoded"));
            UnaryOperator<String> raw = text -> rendered(RequestTemplateRenderer.renderProfiles(text, values, now), values, problems);
            UnaryOperator<String> encoded = text ->
                    rendered(RequestTemplateRenderer.renderEncodedProfiles(text, values, now), values, problems);
            String filledPath = encoded.apply(raw.apply(path));
            List<String> headers = sent.stream().map(raw).toList();
            String body = raw.apply(context.body());
            if (form) body = encoded.apply(body);
            // A stored value never starts a header or request of its own.
            if (hasLineBreak(filledPath) || headers.stream().anyMatch(ProfileVariableFill::hasLineBreak)) {
                problems.add("a value with a line break cannot go into the request line or a header");
            }
            if (!problems.isEmpty()) return new Result(null, String.join("; ", problems), Set.of());
            String line = request.method() + " " + filledPath + " " + request.httpVersion();
            return new Result(HttpRequestMutationAdapter.apply(request,
                    RequestMutationResult.of(line, headers, body, List.of())), null, new LinkedHashSet<>(values.warnings()));
        } catch (RuntimeException failure) { // never send the placeholder or a half-filled request
            return new Result(null, "could not be filled: " + failure.getMessage(), Set.of());
        }
    }

    private static boolean hasLineBreak(String text) {
        return text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0;
    }

    private static String rendered(RequestTemplateRenderer.Rendered result, ProfileValues.Values values, Set<String> problems) {
        for (String placeholder : result.unresolved()) {
            List<String> missing = ProfileValues.keysIn(placeholder).stream().map(values::problem).filter(Objects::nonNull).toList();
            if (missing.isEmpty()) problems.add(placeholder + ": its transform failed");
            else problems.addAll(missing);
        }
        return result.text();
    }
}
