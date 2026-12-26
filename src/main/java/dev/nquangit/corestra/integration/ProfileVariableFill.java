package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.persistence.ProfileVariableConfig;
import dev.nquangit.corestra.session.RequestTemplateRenderer;
import dev.nquangit.corestra.session.SessionTrafficContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Fills {@code {{profile.*}}} in live Repeater, Intruder and (when switched on, for allowed hosts) Proxy requests. Also
 * says which variables of a request's own session stay as written in Proxy ({@link #leftOut}).
 */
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
     * @param reason why it was not filled
     * @param settings settings at that time; a note about other settings is out of date
     */
    public record Unfilled(String placeholder, String host, String reason, ProfileVariableConfig settings) { }

    /** The request to send, or why it must not be sent; {@code left} = the placeholders sent as written, in words. */
    record Result(HttpRequest request, String problem, Set<String> warnings, List<String> left) { }

    /**
     * "{{auth.token}} sent as written: variables in Proxy are off" for the first 20 keys of {@code left}: the notes are
     * kept per request, and any page can write thousands of variables into one.
     */
    static List<String> inWords(Map<String, String> left) {
        List<String> notes = new ArrayList<>();
        for (Map.Entry<String, String> entry : left.entrySet()) {
            if (notes.size() == 20) {
                notes.add("… and " + (left.size() - 20) + " more sent as written");
                break;
            }
            notes.add(shown(entry.getKey()) + " sent as written: " + entry.getValue());
        }
        return notes;
    }

    /** The placeholder of {@code key}, cut: a page can make a name as long as it likes. */
    static String shown(String key) {
        return RequestTemplateRenderer.placeholder(key.length() > 100 ? key.substring(0, 100) + "…" : key);
    }

    /** Whether the body of a request with these header lines is percent-encoded. */
    static boolean isForm(List<String> headers) {
        return headers.stream().map(line -> line.toLowerCase(Locale.ROOT))
                .anyMatch(line -> line.startsWith("content-type:") && line.contains("x-www-form-urlencoded"));
    }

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
        if (placeholder == null) return new Result(request, null, Set.of(), List.of());
        ProfileVariableConfig settings = config.get();
        if (!isProxy(context) && !settings.allows(context.toolTypeName(), context.burpInScope(), context.host())) {
            return new Result(request, null, Set.of(), List.of());
        }
        try { // in Proxy, leftOut says per placeholder why it stays
            ProfileValues.Values values = ProfileValues.over(Map.of());
            Set<String> problems = new LinkedHashSet<>();
            Map<String, String> left = new LinkedHashMap<>();
            Function<String, String> leftOut = leftOut(context);
            Predicate<String> allowed = key -> {
                String reason = leftOut.apply(key);
                if (reason != null) left.put(key, reason);
                return reason == null;
            };
            UnaryOperator<String> raw = text -> rendered(RequestTemplateRenderer.renderProfiles(text, values, now, allowed), values, problems);
            UnaryOperator<String> encoded = text ->
                    rendered(RequestTemplateRenderer.renderEncodedProfiles(text, values, now, allowed), values, problems);
            String filledPath = encoded.apply(raw.apply(path));
            List<String> headers = sent.stream().map(raw).toList();
            String body = raw.apply(context.body());
            if (isForm(sent)) body = encoded.apply(body);
            left.entrySet().stream().findFirst()
                    .ifPresent(first -> note(shown(first.getKey()), context, first.getValue()));
            // A stored value never starts a header or request of its own.
            if (hasLineBreak(filledPath) || headers.stream().anyMatch(ProfileVariableFill::hasLineBreak)) {
                problems.add("a value with a line break cannot go into the request line or a header");
            }
            if (!problems.isEmpty()) return new Result(null, String.join("; ", problems), Set.of(), List.of());
            if (filledPath.equals(path) && headers.equals(sent) && body.equals(context.body())) {
                return new Result(request, null, Set.of(), inWords(left));
            }
            String line = request.method() + " " + filledPath + " " + request.httpVersion();
            return new Result(HttpRequestMutationAdapter.apply(request,
                    RequestMutationResult.of(line, headers, body, List.of())), null, new LinkedHashSet<>(values.warnings()), inWords(left));
        } catch (RuntimeException failure) { // never send the placeholder or a half-filled request
            return new Result(null, "could not be filled: " + failure.getMessage(), Set.of(), List.of());
        }
    }

    /**
     * Why the variable with a given key ({@code credentials.password}) stays as written in a Proxy request: the switch is
     * off, does not cover the host, or leaves that kind out. Null = it is filled, as always for the other tools.
     */
    Function<String, String> leftOut(SessionTrafficContext context) {
        ProfileVariableConfig settings = config.get();
        return key -> isProxy(context) ? why(key, context, settings) : null;
    }

    private static String why(String key, SessionTrafficContext context, ProfileVariableConfig settings) {
        if (!settings.proxy()) return "variables in Proxy are off";
        if (!settings.allows(context.toolTypeName(), context.burpInScope(), context.host())) {
            return "the host is not in " + settings.scopeText();
        }
        ProfileVariableConfig.Variable kind = settings.leftOut(key);
        return kind == null ? null : kind.label() + " variables are off in Proxy";
    }

    private static boolean isProxy(SessionTrafficContext context) {
        return "PROXY".equalsIgnoreCase(context.toolTypeName());
    }

    /** Tells the user (Sessions view) that a Proxy request went out with {@code placeholder} in it. */
    void note(String placeholder, SessionTrafficContext context, String reason) {
        Unfilled unfilled = new Unfilled(placeholder, context.host(), reason, config.get());
        if (unfilled.equals(lastUnfilled)) return;
        lastUnfilled = unfilled;
        unfilledListener.run();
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
