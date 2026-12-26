package dev.nquangit.corestra.auth.runtime;

import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.RenderResult;
import dev.nquangit.corestra.variable.ScopedVariableStore;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.variable.VariableScope;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.inject.IdentityScrubber;
import dev.nquangit.corestra.session.RequestTemplateRenderer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Renders one shared Auth Profile and Auth Provider into ordinary request injection rules. */
public final class AuthInjectionRuleRenderer {
    private static final java.util.regex.Pattern CREDENTIALS_PLACEHOLDER =
            java.util.regex.Pattern.compile("\\{\\{\\s*credentials\\.[^{}]*\\}\\}");
    private final TemplateRenderer templateRenderer;

    /** Creates a renderer using the standard scoped-variable resolver. */
    public AuthInjectionRuleRenderer() {
        this(new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider())));
    }

    /** Creates a renderer with an explicit template renderer. */
    public AuthInjectionRuleRenderer(TemplateRenderer templateRenderer) {
        this.templateRenderer = Objects.requireNonNull(templateRenderer, "templateRenderer");
    }

    /**
     * Renders provider rules plus manual profile headers and cookies.
     * Unresolved or unsupported provider rules are omitted so live Burp traffic is never broken.
     */
    public List<InjectRule> render(AuthProfile profile, AuthProvider provider) {
        Objects.requireNonNull(profile, "profile");
        if (profile.anonymous()) return List.of(anonymousRule(provider));
        ArrayList<InjectRule> rendered = new ArrayList<>();
        if (provider != null && provider.enabled()) {
            ScopedVariableStore store = authStore(profile);
            for (AuthInjectionRule rule : provider.injectionRules()) {
                renderProviderRule(rule, store, profile).ifPresent(rendered::add);
            }
        }
        profile.state().headers().forEach((name, value) -> rendered.add(staticRule(
                "linked-header-" + name, "Manual auth header", InjectRule.Target.REQUEST_HEADER,
                name, value, InjectRule.WriteStrategy.OVERWRITE)));
        profile.state().cookies().forEach((name, value) -> rendered.add(staticRule(
                "linked-cookie-" + name, "Manual auth cookie", InjectRule.Target.REQUEST_COOKIE,
                name, value, InjectRule.WriteStrategy.OVERWRITE)));
        return List.copyOf(rendered);
    }

    private java.util.Optional<InjectRule> renderProviderRule(
            AuthInjectionRule rule,
            ScopedVariableStore store,
            AuthProfile profile) {
        if (rule == null || !rule.enabled()) {
            return java.util.Optional.empty();
        }
        if (rule.location() == AuthInjectionLocation.AWS_SIGV4) {
            return renderSigV4Config(rule, profile).map(config -> staticRule("linked-provider-" + rule.id(),
                    rule.name(), InjectRule.Target.REQUEST_AWS_SIGV4, "", config, InjectRule.WriteStrategy.OVERWRITE));
        }
        InjectRule.Target target = switch (rule.location()) {
            case HEADER -> InjectRule.Target.REQUEST_HEADER;
            case COOKIE -> InjectRule.Target.REQUEST_COOKIE;
            case QUERY -> InjectRule.Target.REQUEST_QUERY_PARAMETER;
            case BODY_JSON, BODY_FORM, PATH, AWS_SIGV4 -> null;
        };
        if (target == null) {
            return java.util.Optional.empty();
        }
        RenderResult selector = templateRenderer.render(rule.target(), store, RenderMode.STRICT);
        RenderResult value = templateRenderer.render(rule.valueTemplate(), store, RenderMode.STRICT);
        if (!selector.isSuccess() || selector.rendered().isBlank() || !value.isSuccess()) {
            return java.util.Optional.empty();
        }
        InjectRule.WriteStrategy strategy = switch (rule.mode()) {
            case OVERRIDE -> InjectRule.WriteStrategy.OVERWRITE;
            case APPEND -> InjectRule.WriteStrategy.APPEND;
            case SKIP_IF_PRESENT -> InjectRule.WriteStrategy.SKIP_IF_PRESENT;
        };
        return java.util.Optional.of(staticRule(
                "linked-provider-" + rule.id(), rule.name(), target,
                selector.rendered().strip(), value.rendered(), strategy));
    }

    /**
     * Renders an {@link AuthInjectionLocation#AWS_SIGV4} rule's config block with the user's
     * {@code {{credentials.*}}} and {@code {{auth.*}}} values; empty when any placeholder is unresolved.
     */
    public static java.util.Optional<String> renderSigV4Config(AuthInjectionRule rule, AuthProfile profile) {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        authStoreValues(profile).forEach((key, value) -> values.put("auth." + key, value));
        profile.credentials().forEach((key, value) -> values.put("credentials." + key, value));
        RequestTemplateRenderer.Rendered rendered =
                RequestTemplateRenderer.render(rule.valueTemplate(), values, System.currentTimeMillis());
        return rendered.unresolved().isEmpty() ? java.util.Optional.of(rendered.text()) : java.util.Optional.empty();
    }

    /**
     * Returns a rule's value template as the Access template checks should see it: an AWS SigV4 block's
     * {@code {{credentials.*}}} placeholders (rendered per user at send time) are replaced by a stand-in.
     */
    public static String checkableValueTemplate(AuthInjectionRule rule) {
        return rule.location() == AuthInjectionLocation.AWS_SIGV4
                ? CREDENTIALS_PLACEHOLDER.matcher(rule.valueTemplate()).replaceAll("credential")
                : rule.valueTemplate();
    }

    private static final java.util.regex.Pattern TOTP_PLACEHOLDER =
            java.util.regex.Pattern.compile("\\{\\{\\s*totp:\\s*([^{}|]+?)\\s*(?:\\|[^{}]*)?\\}\\}");

    /**
     * Secrets the provider's enabled header/cookie/query rules render as {@code {{totp:…}}} codes for {@code profile}, so
     * a send path can reserve their windows ({@code TotpReplayGuard.sendTime}) before it takes the profile lock.
     */
    public static List<String> totpSecrets(AuthProfile profile, AuthProvider provider) {
        if (profile == null || profile.anonymous() || provider == null || !provider.enabled()) return List.of();
        ScopedVariableStore store = authStore(profile);
        java.util.LinkedHashSet<String> secrets = new java.util.LinkedHashSet<>();
        for (AuthInjectionRule rule : provider.injectionRules()) {
            if (rule == null || !rule.enabled() || rule.location() == AuthInjectionLocation.AWS_SIGV4) continue;
            java.util.regex.Matcher matcher = TOTP_PLACEHOLDER.matcher(rule.target() + "\n" + rule.valueTemplate());
            while (matcher.find()) {
                dev.nquangit.corestra.variable.ScopedVariableRef.tryParse(matcher.group(1)).flatMap(store::resolve)
                        .ifPresent(secrets::add);
            }
        }
        return List.copyOf(secrets);
    }

    private static ScopedVariableStore authStore(AuthProfile profile) {
        return ScopedVariableStore.builder().scope(VariableScope.AUTH, authStoreValues(profile)).build();
    }

    private static LinkedHashMap<String, String> authStoreValues(AuthProfile profile) {
        LinkedHashMap<String, String> authValues = new LinkedHashMap<>(profile.state().variables());
        profile.state().headers().forEach((key, value) -> authValues.put("header." + key, value));
        profile.state().cookies().forEach((key, value) -> authValues.put("cookie." + key, value));
        return authValues;
    }

    /** Id of {@link #stripCapturedIdentityRule}; a plan holding only this rule carries no session. */
    public static final String STRIP_CAPTURED_IDENTITY_ID = "strip-captured-identity";

    /**
     * Removes the identity a request was captured with (the names {@code provider}'s rules and {@code profile}'s manual
     * state set, plus well-known identity names) before that user's session is injected; the provider option
     * "Strip captured identity".
     */
    public static InjectRule stripCapturedIdentityRule(AuthProfile profile, AuthProvider provider) {
        return staticRule(STRIP_CAPTURED_IDENTITY_ID, "Strip captured identity", InjectRule.Target.REQUEST_STRIP_IDENTITY, "",
                identityScrubber(profile, provider).config(), InjectRule.WriteStrategy.OVERWRITE);
    }

    /** Stands in for {@code rule} while its value is not known yet: removes the field it sets, and nothing else. */
    public static InjectRule removeTargetRule(AuthInjectionRule rule) {
        AuthInjectionLocation location = rule.location();
        java.util.Set<String> target = java.util.Set.of(rule.target().strip());
        IdentityScrubber scrubber = IdentityScrubber.only(
                location == AuthInjectionLocation.AWS_SIGV4 ? SIGV4_HEADERS : location == AuthInjectionLocation.HEADER ? target : java.util.Set.of(),
                location == AuthInjectionLocation.QUERY ? target : java.util.Set.of(),
                location == AuthInjectionLocation.COOKIE ? target : java.util.Set.of());
        return staticRule("linked-provider-" + rule.id(), rule.name(), InjectRule.Target.REQUEST_STRIP_IDENTITY, "",
                scrubber.config(), InjectRule.WriteStrategy.OVERWRITE);
    }

    private static final java.util.Set<String> SIGV4_HEADERS =
            java.util.Set.of("Authorization", "X-Amz-Date", "X-Amz-Security-Token", "X-Amz-Content-Sha256");

    /**
     * The one rule of an Anonymous profile: removes {@code provider}'s auth material (every header, query parameter and
     * cookie name its injection rules set, AWS SigV4 headers) plus the well-known identity names ({@link IdentityScrubber}).
     * A deleted provider leaves the well-known names only.
     */
    public static InjectRule anonymousRule(AuthProvider provider) {
        return staticRule("anonymous-strip", "Remove auth (Anonymous)", InjectRule.Target.REQUEST_STRIP_IDENTITY, "",
                identityScrubber(null, provider).config(), InjectRule.WriteStrategy.OVERWRITE);
    }

    /**
     * A scrubber that removes captured identity plus every header, query parameter and cookie name {@code provider}'s
     * rules or {@code profile}'s manual auth state will set, so a rule using {@code SKIP_IF_PRESENT} or {@code APPEND}
     * never keeps the captured identity. Both may be null.
     */
    public static IdentityScrubber identityScrubber(AuthProfile profile, AuthProvider provider) {
        java.util.LinkedHashSet<String> headers = new java.util.LinkedHashSet<>();
        java.util.LinkedHashSet<String> query = new java.util.LinkedHashSet<>();
        java.util.LinkedHashSet<String> cookies = new java.util.LinkedHashSet<>();
        if (provider != null) {
            for (AuthInjectionRule rule : provider.injectionRules()) {
                String target = Objects.requireNonNullElse(rule.target(), "").strip();
                AuthInjectionLocation location = Objects.requireNonNullElse(rule.location(), AuthInjectionLocation.HEADER);
                if (location == AuthInjectionLocation.AWS_SIGV4) {
                    headers.addAll(SIGV4_HEADERS);
                    continue;
                }
                if (target.isEmpty() || hasPlaceholder(target)) continue;
                switch (location) {
                    case HEADER -> {
                        if (!"cookie".equalsIgnoreCase(target)) headers.add(target);
                    }
                    case QUERY -> query.add(target);
                    case COOKIE -> cookies.add(target);
                    default -> { }
                }
            }
        }
        if (profile != null && profile.state() != null) {
            profile.state().cookies().keySet().forEach(name -> {
                if (!hasPlaceholder(name)) cookies.add(name);
            });
            profile.state().headers().keySet().forEach(name -> {
                if (!hasPlaceholder(name) && !"cookie".equalsIgnoreCase(name)) headers.add(name);
            });
        }
        return new IdentityScrubber(headers, query, cookies);
    }

    private static boolean hasPlaceholder(String value) {
        int open = value.indexOf("{{");
        return open >= 0 && value.indexOf("}}", open + 2) > open;
    }

    private static InjectRule staticRule(
            String id,
            String name,
            InjectRule.Target target,
            String selector,
            String value,
            InjectRule.WriteStrategy strategy) {
        return new InjectRule(id, name, true, target, selector, InjectRule.ValueSourceType.STATIC,
                "", value, strategy, List.of());
    }
}
