package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.access.auth.AuthInjectionLocation;
import dev.nquangit.corestra.access.auth.AuthInjectionMode;
import dev.nquangit.corestra.access.auth.AuthInjectionRule;
import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.auth.AuthProvider;
import dev.nquangit.corestra.access.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.access.variable.RenderMode;
import dev.nquangit.corestra.access.variable.RenderResult;
import dev.nquangit.corestra.access.variable.ScopedVariableStore;
import dev.nquangit.corestra.access.variable.TemplateRenderer;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy;
import dev.nquangit.corestra.http.inject.AwsSigV4Config;
import dev.nquangit.corestra.http.inject.AwsSigV4Signer;
import dev.nquangit.corestra.http.inject.QueryParameterInjector;

import java.time.Clock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class AuthProviderRequestApplier {
    private final TemplateRenderer templateRenderer;
    private final QueryParameterInjector queryParameterInjector = new QueryParameterInjector();

    AuthProviderRequestApplier(TemplateRenderer templateRenderer) {
        this.templateRenderer = Objects.requireNonNull(templateRenderer, "templateRenderer");
    }

    AuthProviderApplicationResult apply(
            StoredRequestTemplate request,
            AuthProvider provider,
            ScopedVariableStore store,
            RenderMode mode) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(mode, "mode");

        if (!provider.enabled() || provider.injectionRules().isEmpty()) {
            return new AuthProviderApplicationResult(request, List.of());
        }

        StoredRequestTemplate current = request;
        List<String> warnings = new ArrayList<>();
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (!rule.enabled() || rule.location() == AuthInjectionLocation.AWS_SIGV4) {
                continue; // signed by sign(...) once the request is final
            }
            RenderedRuleText target = renderRuleText(rule, "target", rule.target(), store, mode, warnings);
            if (target.hasUnresolvedVariables() || target.value().isBlank()) {
                warnings.add("Auth injection rule '" + rule.name() + "': skipped because target is blank or unresolved");
                continue;
            }

            RenderedRuleText value = renderRuleText(rule, "value", rule.valueTemplate(), store, mode, warnings);
            current = applyRule(current, rule, target.value().strip(), value.value(), warnings);
        }
        return new AuthProviderApplicationResult(current, warnings);
    }

    /**
     * Signs the final request with every enabled {@link AuthInjectionLocation#AWS_SIGV4} rule, rendered with the
     * actor's {@code {{credentials.*}}} and {@code {{auth.*}}}. Call it after every other request change.
     */
    AuthProviderApplicationResult sign(StoredRequestTemplate request, AuthProvider provider, AuthProfile actor) {
        Objects.requireNonNull(request, "request");
        StoredRequestTemplate current = request;
        List<String> warnings = new ArrayList<>();
        if (provider == null || actor == null || !provider.enabled()) {
            return new AuthProviderApplicationResult(current, warnings);
        }
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (!rule.enabled() || rule.location() != AuthInjectionLocation.AWS_SIGV4) {
                continue;
            }
            String config = AuthInjectionRuleRenderer.renderSigV4Config(rule, actor).orElse(null);
            if (config == null) {
                warnings.add("Auth injection rule '" + rule.name()
                        + "': AWS SigV4 signing skipped — a credentials/auth placeholder is unresolved");
                continue;
            }
            try {
                AwsSigV4Signer.Result signed = new AwsSigV4Signer(Clock.systemUTC()).sign(
                        current.method() + " " + current.pathAndQuery() + " HTTP/1.1",
                        current.headerLines(), current.body(), current.authority(), AwsSigV4Config.parse(config));
                current = copyWithHeaders(current, signed.headers());
            } catch (IllegalArgumentException failure) {
                // Parser and signer messages never contain the config text or secrets.
                warnings.add("Auth injection rule '" + rule.name() + "': AWS SigV4 signing skipped — "
                        + failure.getMessage());
            }
        }
        return new AuthProviderApplicationResult(current, warnings);
    }

    private StoredRequestTemplate applyRule(
            StoredRequestTemplate request,
            AuthInjectionRule rule,
            String target,
            String value,
            List<String> warnings) {
        AuthInjectionLocation location = Objects.requireNonNullElse(rule.location(), AuthInjectionLocation.HEADER);
        return switch (location) {
            case HEADER -> withHeader(request, target, value, rule.mode());
            case COOKIE -> withCookie(request, target, value, rule.mode());
            case QUERY -> withQueryParameter(request, target, value, rule.mode());
            case BODY_JSON, BODY_FORM, PATH, AWS_SIGV4 -> {
                warnings.add("Auth injection rule '" + rule.name() + "': " + location
                        + " injection is not supported; use HEADER, COOKIE, or QUERY");
                yield request;
            }
        };
    }

    private StoredRequestTemplate withHeader(
            StoredRequestTemplate request,
            String name,
            String value,
            AuthInjectionMode mode) {
        List<String> headers = new ArrayList<>(request.headerLines());
        boolean present = headerExists(headers, name);
        AuthInjectionMode writeMode = Objects.requireNonNullElse(mode, AuthInjectionMode.OVERRIDE);
        if (writeMode == AuthInjectionMode.SKIP_IF_PRESENT && present) {
            return request;
        }
        if (writeMode == AuthInjectionMode.OVERRIDE) {
            headers.removeIf(header -> {
                HeaderLine line = HeaderLine.parse(header);
                return line != null && line.name().equalsIgnoreCase(name);
            });
        }
        headers.add(name + ": " + value);
        return copyWithHeaders(request, headers);
    }

    private StoredRequestTemplate withCookie(
            StoredRequestTemplate request,
            String name,
            String value,
            AuthInjectionMode mode) {
        List<String> preservedHeaders = new ArrayList<>();
        LinkedHashMap<String, String> cookies = new LinkedHashMap<>();
        for (String header : request.headerLines()) {
            HeaderLine line = HeaderLine.parse(header);
            if (line != null && "cookie".equalsIgnoreCase(line.name())) {
                parseCookies(line.value(), cookies);
            } else {
                preservedHeaders.add(header);
            }
        }

        boolean present = cookies.containsKey(name);
        AuthInjectionMode writeMode = Objects.requireNonNullElse(mode, AuthInjectionMode.OVERRIDE);
        if (writeMode == AuthInjectionMode.SKIP_IF_PRESENT && present) {
            return request;
        }
        cookies.put(name, value);
        if (!cookies.isEmpty()) {
            preservedHeaders.add("Cookie: " + cookieHeader(cookies));
        }
        return copyWithHeaders(request, preservedHeaders);
    }

    private StoredRequestTemplate withQueryParameter(
            StoredRequestTemplate request,
            String name,
            String value,
            AuthInjectionMode mode) {
        AuthInjectionMode writeMode = Objects.requireNonNullElse(mode, AuthInjectionMode.OVERRIDE);
        WriteStrategy strategy = switch (writeMode) {
            case OVERRIDE -> WriteStrategy.OVERWRITE;
            case APPEND -> WriteStrategy.APPEND;
            case SKIP_IF_PRESENT -> WriteStrategy.SKIP_IF_PRESENT;
        };
        QueryParameterInjector.InjectionOutcome outcome = queryParameterInjector.inject(
                request.pathAndQuery(), name, value, strategy);
        if (outcome.skipped()) {
            return request;
        }
        return new StoredRequestTemplate(
                request.method(),
                request.scheme(),
                request.host(),
                request.port(),
                outcome.target(),
                request.headerLines(),
                request.body());
    }

    private RenderedRuleText renderRuleText(
            AuthInjectionRule rule,
            String label,
            String template,
            ScopedVariableStore store,
            RenderMode mode,
            List<String> warnings) {
        RenderResult result = templateRenderer.render(Objects.requireNonNullElse(template, ""), store, mode);
        warnings.addAll(result.warnings());
        if (result.hasUnresolvedVariables()) {
            warnings.add("Auth injection rule '" + rule.name() + "': unresolved variables in " + label
                    + " template were preserved");
        }
        return new RenderedRuleText(result.rendered(), result.hasUnresolvedVariables());
    }

    private boolean headerExists(List<String> headers, String name) {
        for (String header : headers) {
            HeaderLine line = HeaderLine.parse(header);
            if (line != null && line.name().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    private void parseCookies(String value, Map<String, String> cookies) {
        if (value == null || value.isBlank()) {
            return;
        }
        for (String part : value.split(";")) {
            String trimmed = part.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            int equalsIndex = trimmed.indexOf('=');
            if (equalsIndex < 1) {
                cookies.put(trimmed, "");
            } else {
                cookies.put(trimmed.substring(0, equalsIndex).strip(), trimmed.substring(equalsIndex + 1).strip());
            }
        }
    }

    private String cookieHeader(Map<String, String> cookies) {
        List<String> parts = new ArrayList<>();
        cookies.forEach((key, value) -> parts.add(key + "=" + value));
        return String.join("; ", parts);
    }

    private StoredRequestTemplate copyWithHeaders(StoredRequestTemplate request, List<String> headers) {
        return new StoredRequestTemplate(
                request.method(),
                request.scheme(),
                request.host(),
                request.port(),
                request.pathAndQuery(),
                headers,
                request.body());
    }

    private record RenderedRuleText(String value, boolean hasUnresolvedVariables) {
        private RenderedRuleText {
            value = Objects.requireNonNull(value, "value");
        }
    }

    private record HeaderLine(String name, String value) {
        private HeaderLine {
            name = Objects.requireNonNull(name, "name");
            value = Objects.requireNonNull(value, "value");
        }

        private static HeaderLine parse(String raw) {
            int colonIndex = raw == null ? -1 : raw.indexOf(':');
            if (colonIndex < 0) {
                return null;
            }
            return new HeaderLine(raw.substring(0, colonIndex).strip(), raw.substring(colonIndex + 1).strip());
        }

        @Override
        public String toString() {
            if (value.isEmpty()) {
                return name;
            }
            return name + ": " + value;
        }
    }
}
